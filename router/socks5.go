package main

import (
	"context"
	"crypto/subtle"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"net/netip"
	"strconv"
	"strings"
	"time"
)

const (
	socksVer    = 0x05
	authNoAuth  = 0x00
	authUserPwd = 0x02
	methodNone  = 0xFF

	cmdConnect      = 0x01
	cmdUDPAssociate = 0x03

	atypIPv4   = 0x01
	atypDomain = 0x03
	atypIPv6   = 0x04

	repSuccess          = 0x00
	repGeneralFailure   = 0x01
	repHostUnreachable  = 0x04
	repConnRefused      = 0x05
	repCmdNotSupported  = 0x07
	repAddrNotSupported = 0x08
)

// targetAddr is a SOCKS5 destination: either a literal IP or a domain name.
type targetAddr struct {
	host string // non-empty for ATYP_DOMAIN
	ip   netip.Addr
	port uint16
}

func (t targetAddr) isDomain() bool { return t.host != "" }

func (t targetAddr) portInt() int { return int(t.port) }

func (t targetAddr) addrPort() string {
	if t.isDomain() {
		return net.JoinHostPort(t.host, strconv.Itoa(int(t.port)))
	}
	return net.JoinHostPort(t.ip.String(), strconv.Itoa(int(t.port)))
}

func (t targetAddr) socksBytes() ([]byte, error) {
	out := make([]byte, 0, 1+16+2)
	out = append(out, 0)
	switch {
	case t.isDomain():
		if len(t.host) == 0 || len(t.host) > 255 {
			return nil, errors.New("domain too long")
		}
		out[0] = atypDomain
		out = append(out, byte(len(t.host)))
		out = append(out, t.host...)
	case t.ip.Is4():
		b := t.ip.As4()
		out[0] = atypIPv4
		out = append(out, b[:]...)
	case t.ip.Is6():
		b := t.ip.As16()
		out[0] = atypIPv6
		out = append(out, b[:]...)
	default:
		return nil, errors.New("invalid target address")
	}
	out = binary.BigEndian.AppendUint16(out, t.port)
	return out, nil
}

// targetFromHostPort turns "host:port" (used for DNS resolvers) into a target.
func targetFromHostPort(s string) (targetAddr, error) {
	host, portStr, err := net.SplitHostPort(s)
	if err != nil {
		return targetAddr{}, err
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port <= 0 || port > 65535 {
		return targetAddr{}, fmt.Errorf("invalid port in %q", s)
	}
	if ip, err := netip.ParseAddr(strings.Trim(host, "[]")); err == nil {
		return targetAddr{ip: ip.Unmap(), port: uint16(port)}, nil
	}
	return targetAddr{host: host, port: uint16(port)}, nil
}

func parseTargetBytes(b []byte) (targetAddr, int, error) {
	if len(b) < 1 {
		return targetAddr{}, 0, errors.New("empty address")
	}
	atyp := b[0]
	switch atyp {
	case atypIPv4:
		if len(b) < 1+4+2 {
			return targetAddr{}, 0, errors.New("short IPv4 address")
		}
		var a [4]byte
		copy(a[:], b[1:5])
		return targetAddr{ip: netip.AddrFrom4(a), port: binary.BigEndian.Uint16(b[5:7])}, 7, nil
	case atypIPv6:
		if len(b) < 1+16+2 {
			return targetAddr{}, 0, errors.New("short IPv6 address")
		}
		var a [16]byte
		copy(a[:], b[1:17])
		return targetAddr{ip: netip.AddrFrom16(a).Unmap(), port: binary.BigEndian.Uint16(b[17:19])}, 19, nil
	case atypDomain:
		if len(b) < 2 {
			return targetAddr{}, 0, errors.New("short domain address")
		}
		n := int(b[1])
		if n == 0 || len(b) < 2+n+2 {
			return targetAddr{}, 0, errors.New("bad domain address")
		}
		host := string(b[2 : 2+n])
		port := binary.BigEndian.Uint16(b[2+n : 4+n])
		return targetAddr{host: host, port: port}, 4 + n, nil
	default:
		return targetAddr{}, 0, fmt.Errorf("unsupported address type 0x%02x", atyp)
	}
}

func readTarget(r io.Reader) (targetAddr, error) {
	var atyp [1]byte
	if _, err := io.ReadFull(r, atyp[:]); err != nil {
		return targetAddr{}, err
	}
	switch atyp[0] {
	case atypIPv4:
		buf := make([]byte, 4+2)
		if _, err := io.ReadFull(r, buf); err != nil {
			return targetAddr{}, err
		}
		var a [4]byte
		copy(a[:], buf[:4])
		return targetAddr{ip: netip.AddrFrom4(a), port: binary.BigEndian.Uint16(buf[4:6])}, nil
	case atypIPv6:
		buf := make([]byte, 16+2)
		if _, err := io.ReadFull(r, buf); err != nil {
			return targetAddr{}, err
		}
		var a [16]byte
		copy(a[:], buf[:16])
		return targetAddr{ip: netip.AddrFrom16(a).Unmap(), port: binary.BigEndian.Uint16(buf[16:18])}, nil
	case atypDomain:
		var lb [1]byte
		if _, err := io.ReadFull(r, lb[:]); err != nil {
			return targetAddr{}, err
		}
		n := int(lb[0])
		if n == 0 {
			return targetAddr{}, errors.New("empty domain")
		}
		buf := make([]byte, n+2)
		if _, err := io.ReadFull(r, buf); err != nil {
			return targetAddr{}, err
		}
		return targetAddr{host: string(buf[:n]), port: binary.BigEndian.Uint16(buf[n : n+2])}, nil
	default:
		return targetAddr{}, fmt.Errorf("unsupported address type 0x%02x", atyp)
	}
}

// --- client side: router -> Hysteria core (or a test SOCKS5 server) ---

func dialSOCKS5(ctx context.Context, ep Endpoint, target targetAddr) (net.Conn, error) {
	d := net.Dialer{}
	conn, err := d.DialContext(ctx, "tcp", ep.Addr())
	if err != nil {
		return nil, err
	}
	if dl, ok := ctx.Deadline(); ok {
		_ = conn.SetDeadline(dl)
	}
	if _, err := socks5ClientHandshake(conn, ep, cmdConnect, target); err != nil {
		conn.Close()
		return nil, err
	}
	if dl, ok := ctx.Deadline(); ok {
		_ = conn.SetDeadline(dl)
	} else {
		_ = conn.SetDeadline(time.Time{})
	}
	return conn, nil
}

func socks5UDPAssociate(ctx context.Context, ep Endpoint) (net.Conn, *net.UDPAddr, error) {
	d := net.Dialer{}
	conn, err := d.DialContext(ctx, "tcp", ep.Addr())
	if err != nil {
		return nil, nil, err
	}
	if dl, ok := ctx.Deadline(); ok {
		_ = conn.SetDeadline(dl)
	}
	bound, err := socks5ClientHandshake(conn, ep, cmdUDPAssociate, targetAddr{ip: netip.AddrFrom4([4]byte{}), port: 0})
	if err != nil {
		conn.Close()
		return nil, nil, err
	}
	_ = conn.SetDeadline(time.Time{})
	ip := bound.ip
	if !ip.IsValid() || ip.IsUnspecified() {
		addr, _ := netip.ParseAddr(ep.Address)
		if addr.IsUnspecified() || !addr.IsValid() {
			addr = netip.MustParseAddr("127.0.0.1")
		}
		ip = addr
	}
	relay := &net.UDPAddr{IP: net.IP(ip.AsSlice()), Port: int(bound.port)}
	return conn, relay, nil
}

func socks5ClientHandshake(conn net.Conn, ep Endpoint, cmd byte, target targetAddr) (targetAddr, error) {
	methods := []byte{authNoAuth}
	if ep.Username != "" || ep.Password != "" {
		methods = []byte{authUserPwd}
	}
	greet := append([]byte{socksVer, byte(len(methods))}, methods...)
	if _, err := conn.Write(greet); err != nil {
		return targetAddr{}, err
	}
	var resp [2]byte
	if _, err := io.ReadFull(conn, resp[:]); err != nil {
		return targetAddr{}, err
	}
	if resp[0] != socksVer {
		return targetAddr{}, errors.New("bad SOCKS version")
	}
	if resp[1] == authUserPwd {
		if err := writeUserPass(conn, ep.Username, ep.Password); err != nil {
			return targetAddr{}, err
		}
		if err := readUserPassReply(conn); err != nil {
			return targetAddr{}, err
		}
	} else if resp[1] != authNoAuth {
		return targetAddr{}, errors.New("SOCKS method rejected")
	}
	req := []byte{socksVer, cmd, 0}
	addr, err := target.socksBytes()
	if err != nil {
		return targetAddr{}, err
	}
	req = append(req, addr...)
	if _, err := conn.Write(req); err != nil {
		return targetAddr{}, err
	}
	rep, bound, err := readReply(conn)
	if err != nil {
		return targetAddr{}, err
	}
	if rep != repSuccess {
		return targetAddr{}, fmt.Errorf("SOCKS request failed with code 0x%02x", rep)
	}
	return bound, nil
}

func writeUserPass(w io.Writer, user, pass string) error {
	if len(user) > 255 {
		user = user[:255]
	}
	if len(pass) > 255 {
		pass = pass[:255]
	}
	buf := make([]byte, 0, 3+len(user)+len(pass))
	buf = append(buf, 0x01, byte(len(user)))
	buf = append(buf, user...)
	buf = append(buf, byte(len(pass)))
	buf = append(buf, pass...)
	_, err := w.Write(buf)
	return err
}

func readUserPassReply(r io.Reader) error {
	var resp [2]byte
	if _, err := io.ReadFull(r, resp[:]); err != nil {
		return err
	}
	if resp[0] != 0x01 || resp[1] != 0x00 {
		return errors.New("SOCKS authentication failed")
	}
	return nil
}

func readReply(r io.Reader) (byte, targetAddr, error) {
	var head [3]byte
	if _, err := io.ReadFull(r, head[:]); err != nil {
		return 0, targetAddr{}, err
	}
	if head[0] != socksVer {
		return 0, targetAddr{}, errors.New("bad SOCKS reply version")
	}
	bound, err := readTarget(r)
	if err != nil {
		return 0, targetAddr{}, err
	}
	return head[1], bound, nil
}

func writeReply(w io.Writer, rep byte, ip net.IP, port int) error {
	addr := targetAddr{port: uint16(port)}
	if ip4 := ip.To4(); ip4 != nil {
		addr.ip = netip.AddrFrom4([4]byte(ip4))
	} else if ip16 := ip.To16(); ip16 != nil {
		addr.ip = netip.AddrFrom16([16]byte(ip16))
	} else {
		addr.ip = netip.AddrFrom4([4]byte{0, 0, 0, 0})
	}
	body, err := addr.socksBytes()
	if err != nil {
		return err
	}
	out := append([]byte{socksVer, rep, 0}, body...)
	_, err = w.Write(out)
	return err
}

func constantTimeEqual(a, b string) bool {
	return subtle.ConstantTimeCompare([]byte(a), []byte(b)) == 1
}
