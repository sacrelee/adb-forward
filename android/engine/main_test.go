package main

import (
	"crypto/ecdh"
	"crypto/ed25519"
	"crypto/rand"
	"encoding/base64"
	"errors"
	"fmt"
	"io"
	"net"
	"net/netip"
	"regexp"
	"strings"
	"testing"
	"time"

	"golang.org/x/crypto/ssh"
	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

func fixture() (string, *ecdh.PrivateKey, *ecdh.PrivateKey) {
	a, _ := ecdh.X25519().GenerateKey(rand.Reader)
	b, _ := ecdh.X25519().GenerateKey(rand.Reader)
	return fmt.Sprintf("[Interface]\nPrivateKey = %s\nAddress = 192.0.2.2/32\n[Peer]\nPublicKey=%s\nEndpoint=127.0.0.1:12345\nAllowedIPs=192.0.2.1/32\n", base64.StdEncoding.EncodeToString(a.Bytes()), base64.StdEncoding.EncodeToString(b.PublicKey().Bytes())), a, b
}
func TestConfig(t *testing.T) {
	s, a, _ := fixture()
	p, e := parse(s)
	if e != nil || p.identity() != base64.StdEncoding.EncodeToString(a.PublicKey().Bytes()) {
		t.Fatal("import")
	}
	for _, bad := range []string{s + "[Peer]\n", s + "PostUp = true", s + "PrivateKey=bad", s + "PersistentKeepalive=-1"} {
		if _, e := parse(bad); e == nil {
			t.Fatal("unsafe input accepted")
		}
	}
	for _, bad := range []request{{Host: "192.0.2.3", User: "demo", Listen: 35555, Port: 22}, {Host: "192.0.2.1", User: "dev", Listen: 1, Port: 22}} {
		if _, e := p.target(bad); e == nil {
			t.Fatal("bad route accepted")
		}
	}
}

func TestTunnel(t *testing.T) {
	s, a, b := fixture()
	p, _ := parse(s)
	tun, n, e := netstack.CreateNetTUN([]netip.Addr{netip.MustParseAddr("192.0.2.1")}, nil, 1280)
	if e != nil {
		t.Fatal(e)
	}
	d := device.NewDevice(tun, conn.NewDefaultBind(), device.NewLogger(device.LogLevelSilent, ""))
	defer d.Close()
	if d.IpcSet(fmt.Sprintf("private_key=%x\npublic_key=%x\nallowed_ip=192.0.2.2/32\n", b.Bytes(), a.PublicKey().Bytes())) != nil || d.Up() != nil {
		t.Fatal("start peer")
	}
	stats, _ := d.IpcGet()
	port := regexp.MustCompile("listen_port=([0-9]+)").FindStringSubmatch(stats)[1]
	p.endpoint = "127.0.0.1:" + port
	listener, e := n.ListenTCPAddrPort(netip.MustParseAddrPort("192.0.2.1:22"))
	if e != nil {
		t.Fatal(e)
	}
	defer listener.Close()
	echo, e := net.Listen("tcp4", "127.0.0.1:0")
	if e != nil {
		t.Fatal(e)
	}
	defer echo.Close()
	go func() {
		for {
			c, e := echo.Accept()
			if e != nil {
				return
			}
			go func() { defer c.Close(); io.Copy(c, c) }()
		}
	}()
	_, priv, _ := ed25519.GenerateKey(rand.Reader)
	signer, _ := ssh.NewSignerFromKey(priv)
	cfg := &ssh.ServerConfig{PasswordCallback: func(u ssh.ConnMetadata, pw []byte) (*ssh.Permissions, error) {
		if string(pw) == "example" && u.User() == "test" {
			return nil, nil
		}
		return nil, errors.New("denied")
	}}
	cfg.AddHostKey(signer)
	result := make(chan error, 1)
	registered := make(chan struct{})
	go func() {
		for {
			raw, e := listener.Accept()
			if e != nil {
				return
			}
			// A cancelled key prompt can take its userspace network down before
			// TCP FIN arrives. An incomplete handshake must not block Accept.
			go func(raw net.Conn) {
				defer raw.Close()
				raw.SetDeadline(time.Now().Add(10 * time.Second))
				c, channels, requests, e := ssh.NewServerConn(raw, cfg)
				if e != nil {
					return
				}
				go func() {
					for ch := range channels {
						ch.Reject(ssh.Prohibited, "disabled")
					}
				}()
				req := <-requests
				var bind struct {
					Addr string
					Port uint32
				}
				if req == nil || req.Type != "tcpip-forward" || ssh.Unmarshal(req.Payload, &bind) != nil || bind.Addr != "127.0.0.1" || bind.Port != 35555 {
					result <- errors.New("unexpected listener")
					c.Close()
					return
				}
				req.Reply(true, nil)
				// Wait until ListenTCP has registered the listener after reading the reply.
				<-registered
				external, _, e := c.OpenChannel("forwarded-tcpip", ssh.Marshal(&struct {
					Addr   string
					Port   uint32
					From   string
					Client uint32
				}{bind.Addr, bind.Port, "198.51.100.2", 50001}))
				if e != nil {
					result <- e
					c.Close()
					return
				}
				_, _ = external.Write([]byte("denied"))
				if n, _ := external.Read(make([]byte, 8)); n != 0 {
					result <- errors.New("accepted external origin")
					c.Close()
					return
				}
				ch, _, e := c.OpenChannel("forwarded-tcpip", ssh.Marshal(&struct {
					Addr   string
					Port   uint32
					From   string
					Client uint32
				}{bind.Addr, bind.Port, "127.0.0.1", 50000}))
				if e == nil {
					payload := strings.Repeat("local echo", 2048)
					_, e = io.WriteString(ch, payload)
					if e == nil {
						buf := make([]byte, len(payload))
						_, e = io.ReadFull(ch, buf)
						if string(buf) != payload {
							e = errors.New("echo mismatch")
						}
					}
					ch.Close()
				}
				result <- e
				c.Close()
			}(raw)
		}
	}()
	r := request{User: "test", Host: "192.0.2.1", Port: 22, Listen: 35555, Password: "example"}
	for _, test := range []struct{ pin, pass, want string }{{"", "example", "trust"}, {"wrong", "example", "changed"}, {ssh.FingerprintSHA256(signer.PublicKey()), "bad", "auth"}} {
		r.Pin = test.pin
		r.Password = test.pass
		state := ""
		err := run(p, r, echo.Addr().String(), func(k, v string) { state = k })
		if !errors.Is(err, intervention) || state != test.want {
			t.Fatalf("got %s %v want %s", state, err, test.want)
		}
		// Reusing this peer immediately can trigger the WireGuard flood guard.
		time.Sleep(2 * device.HandshakeInitationRate)
	}
	r.Password = "example"
	err := run(p, r, echo.Addr().String(), func(k, v string) {
		if k == "active" {
			close(registered)
		}
	})
	if err == nil || !strings.Contains(err.Error(), "断开") {
		t.Fatalf("disconnect %v", err)
	}
	select {
	case e := <-result:
		if e != nil {
			t.Fatal(e)
		}
	case <-time.After(time.Second):
		t.Fatal("no echo")
	}
}
