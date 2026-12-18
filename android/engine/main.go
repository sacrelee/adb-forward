package main

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/netip"
	"os"
	"strings"
	"sync"
	"time"

	"golang.org/x/crypto/ssh"
	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

const localADB = "127.0.0.1:5555"

type report func(kind, message string)

var intervention = errors.New("manual confirmation")
var outputLock sync.Mutex

func emit(kind, message string) {
	outputLock.Lock()
	defer outputLock.Unlock()
	_ = json.NewEncoder(os.Stdout).Encode(map[string]string{"kind": kind, "message": message})
}
func main() {
	reader := bufio.NewReaderSize(os.Stdin, 128*1024)
	line, err := reader.ReadSlice('\n')
	var r request
	if err != nil || json.Unmarshal(line, &r) != nil {
		emit("error", "配置读取失败")
		return
	}
	p, err := parse(r.Config)
	if err != nil {
		emit("error", err.Error())
		return
	}
	if r.Mode == "check" {
		emit("config", p.addr.String()+" · "+p.identity())
		return
	}
	if r.Mode != "run" {
		emit("error", "无效的操作")
		return
	}
	// EOF ties the tunnel lifetime to the foreground service, including process death.
	go func() { _, _ = io.Copy(io.Discard, reader); os.Exit(0) }()
	timeout := time.AfterFunc(40*time.Second, func() { emit("error", "连接超时，已关闭本次尝试"); os.Exit(1) })
	err = run(p, r, localADB, func(k, v string) {
		if k == "active" {
			timeout.Stop()
		}
		emit(k, v)
	})
	if err != nil && !errors.Is(err, intervention) {
		msg := err.Error()
		if r.Password != "" {
			msg = strings.ReplaceAll(msg, r.Password, "[隐藏]")
		}
		emit("error", msg)
	}
}

func run(p profile, r request, local string, notify report) error {
	target, err := p.target(r)
	if err != nil {
		return err
	}
	notify("checking", "检查本机 ADB")
	probe, err := net.DialTimeout("tcp4", local, 2*time.Second)
	if err != nil {
		return fmt.Errorf("ADB 未就绪，请检查网络调试开关 · %w", err)
	}
	probe.Close()
	notify("wireguard", "连接 WireGuard")
	return dialPeer(p, target, func(raw net.Conn) error {
		return forward(raw, r, notify, local)
	})
}

func dialPeer(p profile, target netip.AddrPort, use func(net.Conn) error) error {
	ep, err := net.ResolveUDPAddr("udp", p.endpoint)
	if err != nil {
		return fmt.Errorf("WireGuard 入口解析失败 · %w", err)
	}
	tun, network, err := netstack.CreateNetTUN([]netip.Addr{p.addr}, nil, p.mtu)
	if err != nil {
		return errors.New("无法创建应用内网络")
	}
	dev := device.NewDevice(tun, conn.NewDefaultBind(), device.NewLogger(device.LogLevelSilent, ""))
	defer dev.Close()
	settings := fmt.Sprintf("private_key=%s\npublic_key=%s\nendpoint=%s\nallowed_ip=%s/32\npersistent_keepalive_interval=%d\n", p.private, p.public, ep, target.Addr(), p.keepalive)
	if p.psk != "" {
		settings += "preshared_key=" + p.psk + "\n"
	}
	// UAPI errors may contain key material. Never send them to the UI.
	if dev.IpcSet(settings) != nil {
		return errors.New("WireGuard 拒绝配置，请检查密钥和 Peer")
	}
	if err = dev.Up(); err != nil {
		return fmt.Errorf("WireGuard UDP 启动失败 · %w", err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 13*time.Second)
	defer cancel()
	raw, err := network.DialContextTCPAddrPort(ctx, target)
	if err != nil {
		stats, _ := dev.IpcGet()
		if strings.Contains(stats, "last_handshake_time_sec=0\n") {
			return errors.New("WireGuard 握手未完成，请检查车机 UDP 出网、Endpoint、密钥和服务端 Peer")
		}
		return fmt.Errorf("WireGuard 已握手，SSH 地址或端口不可达 · %w", err)
	}
	return use(raw)
}

func forward(raw net.Conn, r request, notify report, local string) error {
	defer raw.Close()
	notify("ssh", "验证 SSH 主机")
	raw.SetDeadline(time.Now().Add(15 * time.Second))
	var prompt bool
	cfg := &ssh.ClientConfig{
		User: r.User,
		HostKeyCallback: func(host string, remote net.Addr, key ssh.PublicKey) error {
			fingerprint := ssh.FingerprintSHA256(key)
			if r.Pin == fingerprint {
				return nil
			}
			prompt = true
			if r.Pin == "" {
				notify("trust", fingerprint)
			} else {
				notify("changed", "SSH 主机指纹已变更，已阻止登录。请核实后再重置指纹。")
			}
			return intervention
		},
		Auth: []ssh.AuthMethod{ssh.Password(r.Password), ssh.KeyboardInteractive(func(user, instruction string, questions []string, echo []bool) ([]string, error) {
			if len(questions) != 1 || len(echo) != 1 || echo[0] || !strings.Contains(strings.ToLower(questions[0]), "password") {
				return nil, errors.New("不支持多因素认证")
			}
			return []string{r.Password}, nil
		})},
	}
	cc, ch, rq, err := ssh.NewClientConn(raw, raw.RemoteAddr().String(), cfg)
	if prompt {
		return intervention
	}
	if err != nil {
		if strings.Contains(err.Error(), "unable to authenticate") {
			notify("auth", "SSH 认证失败，请核实用户名、密码和登录方式")
			return intervention
		}
		return fmt.Errorf("SSH 握手失败 · %w", err)
	}
	client := ssh.NewClient(cc, ch, rq)
	defer client.Close()
	listener, err := client.ListenTCP(&net.TCPAddr{IP: net.IPv4(127, 0, 0, 1), Port: r.Listen})
	if err != nil {
		return fmt.Errorf("SSH 远端监听 %d 失败，检查端口占用和转发权限 · %w", r.Listen, err)
	}
	raw.SetDeadline(time.Time{})
	notify("active", fmt.Sprintf("远端 127.0.0.1:%d → 车机 ADB", r.Listen))
	done := make(chan struct{})
	defer close(done)
	go func() {
		tick := time.NewTicker(15 * time.Second)
		defer tick.Stop()
		for {
			select {
			case <-done:
				return
			case <-tick.C:
				raw.SetDeadline(time.Now().Add(45 * time.Second))
				_, _, e := client.SendRequest("keepalive@openssh.com", true, nil)
				if e != nil {
					raw.Close()
					return
				}
				raw.SetDeadline(time.Time{})
			}
		}
	}()
	slots := make(chan struct{}, 8)
	for {
		remote, e := listener.Accept()
		if e != nil {
			return fmt.Errorf("SSH 隧道已断开 · %w", e)
		}
		// Some servers override the requested bind address via GatewayPorts.
		// Only clients local to the trusted SSH host should reach adbd.
		origin, ok := remote.RemoteAddr().(*net.TCPAddr)
		if !ok || !origin.IP.IsLoopback() {
			remote.Close()
			notify("warning", "已拒绝非本机来源，请检查服务器 GatewayPorts 设置")
			continue
		}
		select {
		case slots <- struct{}{}:
		default:
			remote.Close()
			continue
		}
		go func() {
			defer func() { <-slots }()
			defer remote.Close()
			adb, e := net.DialTimeout("tcp4", local, 3*time.Second)
			if e != nil {
				notify("warning", "转发已建立，但车机 ADB 无法连接 · "+e.Error())
				return
			}
			defer adb.Close()
			notify("traffic", "ADB 客户端已接入")
			go func() { io.Copy(remote, adb); remote.Close() }()
			io.Copy(adb, remote)
		}()
	}
}
