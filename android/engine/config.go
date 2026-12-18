// A single wg-quick peer. No shell hooks and no changes to Android routing.
package main

import (
	"crypto/ecdh"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"net"
	"net/netip"
	"regexp"
	"strconv"
	"strings"
)

type profile struct {
	addr                           netip.Addr
	private, public, psk, endpoint string
	allowed                        []netip.Prefix
	mtu, keepalive                 int
}
type request struct {
	Mode, Config, User, Host, Password, Pin string
	Port, Listen                            int
}

func key(s string) (string, error) {
	b, e := base64.StdEncoding.DecodeString(s)
	if e != nil || len(b) != 32 || string(b) == string(make([]byte, 32)) {
		return "", errors.New("WireGuard 密钥无效，请检查配置")
	}
	return hex.EncodeToString(b), nil
}

func parse(text string) (profile, error) {
	p := profile{mtu: 1280, keepalive: 25}
	section := ""
	var seenPeer, seenInterface bool
	for i, line := range strings.Split(strings.TrimPrefix(text, "\ufeff"), "\n") {
		invalid := fmt.Errorf("第 %d 行配置格式错误或字段不支持", i+1)
		line = strings.TrimSpace(strings.SplitN(line, "#", 2)[0])
		switch strings.ToLower(line) {
		case "":
			continue
		case "[interface]":
			if seenInterface {
				return p, invalid
			}
			seenInterface = true
			section = "i"
			continue
		case "[peer]":
			if seenPeer {
				return p, errors.New("请导入仅包含一个 Peer 的车机专用配置")
			}
			seenPeer = true
			section = "p"
			continue
		}
		k, v, ok := strings.Cut(line, "=")
		v = strings.TrimSpace(v)
		if !ok || v == "" {
			return p, invalid
		}
		var err error
		switch section + "." + strings.ToLower(strings.TrimSpace(k)) {
		case "i.address":
			for _, a := range strings.Split(v, ",") {
				ip, err := netip.ParseAddr(strings.TrimSpace(strings.SplitN(a, "/", 2)[0]))
				if err != nil {
					return p, invalid
				}
				if ip.Is4() && !p.addr.IsValid() {
					p.addr = ip
				}
			}
		case "i.privatekey":
			p.private, err = key(v)
		case "i.mtu":
			p.mtu, err = strconv.Atoi(v)
			if err != nil || p.mtu < 576 || p.mtu > 1500 {
				return p, invalid
			}
		case "i.dns", "i.listenport", "i.table", "i.saveconfig":
			continue
		case "p.publickey":
			p.public, err = key(v)
		case "p.presharedkey":
			p.psk, err = key(v)
		case "p.endpoint":
			h, port, e := net.SplitHostPort(v)
			n, e2 := strconv.Atoi(port)
			if e != nil || e2 != nil || n < 1 || n > 65535 || h == "" || strings.ContainsAny(h, " \t\r\n") {
				return p, invalid
			}
			p.endpoint = v
		case "p.allowedips":
			for _, s := range strings.Split(v, ",") {
				prefix, e := netip.ParsePrefix(strings.TrimSpace(s))
				if e != nil {
					return p, invalid
				}
				p.allowed = append(p.allowed, prefix)
			}
		case "p.persistentkeepalive":
			if v == "off" {
				v = "0"
			}
			p.keepalive, err = strconv.Atoi(v)
			if err != nil || p.keepalive < 0 || p.keepalive > 65535 {
				return p, invalid
			}
		default:
			return p, invalid
		}
		if err != nil {
			return p, err
		}
	}
	if !p.addr.Is4() || p.addr.IsUnspecified() || p.private == "" || p.public == "" || p.endpoint == "" || len(p.allowed) == 0 {
		return p, errors.New("配置需包含 IPv4 Address、PrivateKey、PublicKey、Endpoint 和 AllowedIPs")
	}
	return p, nil
}

func (p profile) identity() string {
	raw, _ := hex.DecodeString(p.private)
	priv, _ := ecdh.X25519().NewPrivateKey(raw)
	return base64.StdEncoding.EncodeToString(priv.PublicKey().Bytes())
}

func (p profile) target(r request) (netip.AddrPort, error) {
	ip, err := netip.ParseAddr(r.Host)
	if err != nil || !ip.Is4() || !ip.IsGlobalUnicast() || p.addr == ip {
		return netip.AddrPort{}, errors.New("请填写其他设备的 SSH 隧道 IPv4 地址")
	}
	if r.Port < 1 || r.Port > 65535 || r.Listen < 1024 || r.Listen > 65535 || !regexp.MustCompile(`^[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}$`).MatchString(r.User) {
		return netip.AddrPort{}, errors.New("请检查 SSH 用户名和端口，远端监听端口须在 1024 至 65535 之间")
	}
	for _, a := range p.allowed {
		if a.Contains(ip) {
			return netip.AddrPortFrom(ip, uint16(r.Port)), nil
		}
	}
	return netip.AddrPort{}, errors.New("WireGuard AllowedIPs 没有包含 SSH 地址")
}
