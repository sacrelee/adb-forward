package main

import (
	"bytes"
	"errors"
	"golang.org/x/crypto/ssh"
	"net"
	"os"
	"strings"
	"testing"
	"time"
)

// Explicit connectivity check with a user-provided profile and trusted host key.
// No password, authentication or request for remote forwarding is sent.
func TestLiveHost(t *testing.T) {
	file := os.Getenv("CARADB_TEST_PROFILE")
	if file == "" {
		t.Skip("no live fixture configured")
	}
	data, err := os.ReadFile(file)
	if err != nil {
		t.Fatal("profile unavailable")
	}
	p, err := parse(string(data))
	if err != nil {
		t.Fatal(err)
	}
	if ip := os.Getenv("CARADB_TEST_ENDPOINT_IP"); ip != "" {
		_, port, _ := net.SplitHostPort(p.endpoint)
		p.endpoint = net.JoinHostPort(ip, port)
	}
	pub, err := os.ReadFile(os.Getenv("CARADB_TEST_HOST_PUB"))
	if err != nil {
		t.Fatal("host public key unavailable")
	}
	expected, _, _, _, err := ssh.ParseAuthorizedKey(pub)
	if err != nil {
		t.Fatal("host public key invalid")
	}
	r := request{Host: os.Getenv("CARADB_TEST_HOST"), Port: 22, User: "test", Listen: 35555}
	verified := false
	target, e := p.target(r)
	if e != nil {
		t.Fatal(e)
	}
	err = dialPeer(p, target, func(c net.Conn) error {
		defer c.Close()
		c.SetDeadline(time.Now().Add(8 * time.Second))
		cfg := &ssh.ClientConfig{User: "test", HostKeyAlgorithms: []string{expected.Type()}, HostKeyCallback: func(_ string, _ net.Addr, k ssh.PublicKey) error {
			verified = bytes.Equal(k.Marshal(), expected.Marshal())
			return errors.New("verification only")
		}}
		_, _, _, _ = ssh.NewClientConn(c, net.JoinHostPort(r.Host, "22"), cfg)
		return nil
	})
	if err != nil {
		if strings.Contains(err.Error(), "握手未完成") {
			t.Fatal("no WireGuard handshake")
		}
		t.Fatal("target unreachable via tunnel")
	}
	if !verified {
		t.Fatal("could not verify expected SSH host identity")
	}
	t.Log("WireGuard tunnel and exact SSH host key verified")
}
