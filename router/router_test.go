package main

import (
	"context"
	"encoding/binary"
	"fmt"
	"io"
	"net"
	"net/netip"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

// --- fake DNS upstream ---

type fakeDNS struct {
	udp      *net.UDPConn
	tcp      net.Listener
	ip       netip.Addr
	byName   map[string]netip.Addr
	udpCount atomic.Int32
	tcpCount atomic.Int32
}

func startFakeDNS(t *testing.T, ip netip.Addr) *fakeDNS {
	t.Helper()
	udp, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 0})
	if err != nil {
		t.Fatal(err)
	}
	tcp, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	d := &fakeDNS{udp: udp, tcp: tcp, ip: ip, byName: map[string]netip.Addr{}}
	go func() {
		buf := make([]byte, 4096)
		for {
			n, src, err := udp.ReadFromUDP(buf)
			if err != nil {
				return
			}
			d.udpCount.Add(1)
			resp := d.answer(buf[:n])
			_, _ = udp.WriteToUDP(resp, src)
		}
	}()
	go func() {
		for {
			c, err := tcp.Accept()
			if err != nil {
				return
			}
			go func(c net.Conn) {
				defer c.Close()
				var l [2]byte
				for {
					if _, err := io.ReadFull(c, l[:]); err != nil {
						return
					}
					q := make([]byte, binary.BigEndian.Uint16(l[:]))
					if _, err := io.ReadFull(c, q); err != nil {
						return
					}
					d.tcpCount.Add(1)
					resp := d.answer(q)
					out := make([]byte, 2+len(resp))
					binary.BigEndian.PutUint16(out[:2], uint16(len(resp)))
					copy(out[2:], resp)
					if _, err := c.Write(out); err != nil {
						return
					}
				}
			}(c)
		}
	}()
	t.Cleanup(func() {
		udp.Close()
		tcp.Close()
	})
	return d
}

func (d *fakeDNS) answer(query []byte) []byte {
	name, _, _, err := parseQuestion(query)
	if err != nil {
		return servfail(query)
	}
	ip := d.ip
	if v, ok := d.byName[strings.ToLower(name)]; ok {
		ip = v
	}
	return dnsAnswer(query, ip)
}

func dnsAnswer(query []byte, ip netip.Addr) []byte {
	_, _, qend, err := parseQuestion(query)
	if err != nil {
		return servfail(query)
	}
	resp := make([]byte, 0, qend+16)
	resp = append(resp, query[:12]...)
	resp[2] = 0x81 // QR, RD
	resp[3] = 0x80 // RA, NOERROR
	binary.BigEndian.PutUint16(resp[4:6], 1)
	binary.BigEndian.PutUint16(resp[6:8], 1)
	binary.BigEndian.PutUint16(resp[8:10], 0)
	binary.BigEndian.PutUint16(resp[10:12], 0)
	resp = append(resp, query[12:qend]...)
	resp = append(resp, 0xC0, 0x0C, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4)
	a := ip.As4()
	resp = append(resp, a[:]...)
	return resp
}

func (d *fakeDNS) udpAddr() string { return d.udp.LocalAddr().String() }
func (d *fakeDNS) tcpAddr() string { return d.tcp.Addr().String() }

// --- echo servers ---

func startEchoTCP(t *testing.T, addr string) string {
	t.Helper()
	ln, err := net.Listen("tcp", addr)
	if err != nil {
		t.Fatal(err)
	}
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go func(c net.Conn) {
				defer c.Close()
				_, _ = io.Copy(c, c)
			}(c)
		}
	}()
	t.Cleanup(func() { ln.Close() })
	return ln.Addr().String()
}

func startEchoUDP(t *testing.T) *net.UDPConn {
	t.Helper()
	sock, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 0})
	if err != nil {
		t.Fatal(err)
	}
	go func() {
		buf := make([]byte, 65535)
		for {
			n, src, err := sock.ReadFromUDP(buf)
			if err != nil {
				return
			}
			_, _ = sock.WriteToUDP(buf[:n], src)
		}
	}()
	t.Cleanup(func() { sock.Close() })
	return sock
}

// --- fake Hysteria core: authenticated SOCKS5 server with echo outbounds ---

type fakeCore struct {
	ln       net.Listener
	user     string
	pass     string
	echoTCP  string
	dnsTCP   string
	udpDNSIP netip.Addr

	mu       sync.Mutex
	connects []string
}

func startFakeCore(t *testing.T, user, pass, echoTCP, dnsTCP string) *fakeCore {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	c := &fakeCore{ln: ln, user: user, pass: pass, echoTCP: echoTCP, dnsTCP: dnsTCP}
	go func() {
		for {
			conn, err := ln.Accept()
			if err != nil {
				return
			}
			go c.handle(conn)
		}
	}()
	t.Cleanup(func() { ln.Close() })
	return c
}

func (c *fakeCore) port() int { return c.ln.Addr().(*net.TCPAddr).Port }

func (c *fakeCore) record(s string) {
	c.mu.Lock()
	c.connects = append(c.connects, s)
	c.mu.Unlock()
}

func (c *fakeCore) recorded() []string {
	c.mu.Lock()
	defer c.mu.Unlock()
	return append([]string(nil), c.connects...)
}

func (c *fakeCore) handle(conn net.Conn) {
	defer conn.Close()
	var greet [2]byte
	if _, err := io.ReadFull(conn, greet[:]); err != nil || greet[0] != 5 {
		return
	}
	methods := make([]byte, int(greet[1]))
	if _, err := io.ReadFull(conn, methods); err != nil {
		return
	}
	if _, err := conn.Write([]byte{5, 2}); err != nil {
		return
	}
	var hdr [2]byte
	if _, err := io.ReadFull(conn, hdr[:]); err != nil {
		return
	}
	user := make([]byte, int(hdr[1]))
	if _, err := io.ReadFull(conn, user); err != nil {
		return
	}
	var pl [1]byte
	if _, err := io.ReadFull(conn, pl[:]); err != nil {
		return
	}
	pass := make([]byte, int(pl[0]))
	if _, err := io.ReadFull(conn, pass); err != nil {
		return
	}
	if string(user) != c.user || string(pass) != c.pass {
		_, _ = conn.Write([]byte{1, 1})
		return
	}
	if _, err := conn.Write([]byte{1, 0}); err != nil {
		return
	}
	var head [3]byte
	if _, err := io.ReadFull(conn, head[:]); err != nil {
		return
	}
	target, err := readTarget(conn)
	if err != nil {
		return
	}
	switch head[1] {
	case cmdConnect:
		c.record(target.addrPort())
		// Map every CONNECT to the echo server; port 53 goes to the fake TCP
		// DNS server so proxy-channel DNS resolves without a real network.
		dest := c.echoTCP
		if target.port == 53 && c.dnsTCP != "" {
			dest = c.dnsTCP
		}
		up, err := net.Dial("tcp", dest)
		if err != nil {
			_, _ = conn.Write([]byte{5, 5, 0, 1, 0, 0, 0, 0, 0, 0})
			return
		}
		defer up.Close()
		_ = writeReply(conn, repSuccess, net.IPv4(127, 0, 0, 1), 1080)
		relay(conn, up)
	case cmdUDPAssociate:
		c.record("udp")
		udp, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 0})
		if err != nil {
			return
		}
		defer udp.Close()
		_ = writeReply(conn, repSuccess, net.IPv4(127, 0, 0, 1), udp.LocalAddr().(*net.UDPAddr).Port)
		go func() {
			_, _ = io.Copy(io.Discard, conn)
			udp.Close()
		}()
		buf := make([]byte, 65535)
		for {
			n, src, err := udp.ReadFromUDP(buf)
			if err != nil {
				return
			}
			srcT, data, ok := parseUDPRequest(buf[:n])
			if !ok {
				continue
			}
			if srcT.port == 53 && c.udpDNSIP.IsValid() && len(data) >= 12 {
				data = dnsAnswer(data, c.udpDNSIP)
			}
			reply, err := encodeUDPPacket(srcT, data)
			if err != nil {
				continue
			}
			_, _ = udp.WriteToUDP(reply, src)
		}
	default:
		_ = writeReply(conn, repCmdNotSupported, nil, 0)
	}
}

// --- test server setup ---

func mustRanges(t *testing.T, cidrs ...string) []ipRange {
	t.Helper()
	var out []ipRange
	for _, c := range cidrs {
		p := netip.MustParsePrefix(c)
		out = append(out, ipRange{start: p.Masked().Addr(), end: lastAddr(p.Masked()), v4: p.Addr().Is4()})
	}
	return mergeRanges(out)
}

func startTestRouter(t *testing.T, rules *Rules, dns *fakeDNS, core *fakeCore) Endpoint {
	t.Helper()
	cfg := &Config{
		Listen: Endpoint{Address: "127.0.0.1", Port: 0, Username: "router-user", Password: "router-pass"},
		Proxy:  Endpoint{Address: "127.0.0.1", Port: core.port(), Username: "core-user", Password: "core-pass"},
		DNS:    DNSConfig{Direct: []string{dns.udpAddr()}, Proxy: []string{"1.1.1.1:53"}},
		Rules:  RulesConfig{List: "test", Final: "proxy"},
	}
	srv := newServerWithRules(cfg, rules)
	ln, err := srv.Listen()
	if err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	go func() { _ = srv.ServeListener(ctx, ln) }()
	t.Cleanup(cancel)
	port := ln.Addr().(*net.TCPAddr).Port
	cfg.Listen.Port = port
	return cfg.Listen
}

func containsString(list []string, want string) bool {
	for _, s := range list {
		if s == want {
			return true
		}
	}
	return false
}

func portOf(t *testing.T, addr string) int {
	t.Helper()
	_, ps, err := net.SplitHostPort(addr)
	if err != nil {
		t.Fatal(err)
	}
	var p int
	if _, err := fmt.Sscanf(ps, "%d", &p); err != nil {
		t.Fatal(err)
	}
	return p
}

func testRules(t *testing.T, domains []string, cidrs ...string) *Rules {
	t.Helper()
	dm := map[string]struct{}{}
	for _, d := range domains {
		dm[d] = struct{}{}
	}
	r := &Rules{domains: dm, v4: mustRanges(t, cidrs...)}
	for _, rng := range r.v4 {
		if !rng.v4 {
			t.Fatal("test helper expects IPv4 ranges only")
		}
	}
	return r
}

func readEcho(t *testing.T, conn net.Conn, payload string) {
	t.Helper()
	_ = conn.SetDeadline(time.Now().Add(3 * time.Second))
	if _, err := conn.Write([]byte(payload)); err != nil {
		t.Fatal(err)
	}
	buf := make([]byte, len(payload))
	if _, err := io.ReadFull(conn, buf); err != nil {
		t.Fatal(err)
	}
	if string(buf) != payload {
		t.Fatalf("echo: got %q want %q", buf, payload)
	}
}

func TestTCPDirectIPAndProxyAndDomains(t *testing.T) {
	echoTCP := startEchoTCP(t, "127.0.0.2:0")
	echoPort := portOf(t, echoTCP)
	dns := startFakeDNS(t, netip.MustParseAddr("198.51.100.7"))
	dns.byName["direct.test"] = netip.MustParseAddr("127.0.0.2")
	core := startFakeCore(t, "core-user", "core-pass", echoTCP, dns.tcpAddr())
	rules := testRules(t, []string{"direct.test"}, "127.0.0.2/32")
	router := startTestRouter(t, rules, dns, core)
	ctx := context.Background()

	// Literal IP inside the direct CIDR goes direct.
	c, err := dialSOCKS5(ctx, router, targetAddr{ip: netip.MustParseAddr("127.0.0.2"), port: uint16(echoPort)})
	if err != nil {
		t.Fatal(err)
	}
	readEcho(t, c, "direct-ip")
	c.Close()
	if got := core.recorded(); len(got) != 0 {
		t.Fatalf("direct IP flow hit the proxy: %v", got)
	}

	// Unlisted IP goes through the proxy.
	c, err = dialSOCKS5(ctx, router, targetAddr{ip: netip.MustParseAddr("203.0.113.10"), port: 8080})
	if err != nil {
		t.Fatal(err)
	}
	readEcho(t, c, "proxy-ip")
	c.Close()
	if got := core.recorded(); len(got) == 0 || got[len(got)-1] != "203.0.113.10:8080" {
		t.Fatalf("proxy flow target not seen by core: %v", got)
	}

	// Domain in the direct list resolves via direct DNS and dials direct.
	before := len(core.recorded())
	c, err = dialSOCKS5(ctx, router, targetAddr{host: "direct.test", port: uint16(echoPort)})
	if err != nil {
		t.Fatal(err)
	}
	readEcho(t, c, "direct-domain")
	c.Close()
	if got := core.recorded(); len(got) != before {
		t.Fatalf("direct domain flow hit the proxy: %v", got[before:])
	}

	// Unlisted domain goes through the proxy with the domain preserved.
	c, err = dialSOCKS5(ctx, router, targetAddr{host: "example.test", port: 443})
	if err != nil {
		t.Fatal(err)
	}
	readEcho(t, c, "proxy-domain")
	c.Close()
	if got := core.recorded(); !containsString(got, "example.test:443") {
		t.Fatalf("proxy domain target not seen by core: %v", got)
	}
}

func TestUDPDirectProxyAndDNSIntercept(t *testing.T) {
	echoTCP := startEchoTCP(t, "127.0.0.1:0")
	echoUDP := startEchoUDP(t)
	dns := startFakeDNS(t, netip.MustParseAddr("127.0.0.1"))
	core := startFakeCore(t, "core-user", "core-pass", echoTCP, dns.tcpAddr())
	rules := testRules(t, []string{"direct.test"}, "127.0.0.1/32")
	router := startTestRouter(t, rules, dns, core)
	ctx := context.Background()

	control, relay, err := socks5UDPAssociate(ctx, router)
	if err != nil {
		t.Fatal(err)
	}
	defer control.Close()
	client, err := net.DialUDP("udp4", nil, relay)
	if err != nil {
		t.Fatal(err)
	}
	defer client.Close()
	_ = client.SetDeadline(time.Now().Add(3 * time.Second))
	echoPort := echoUDP.LocalAddr().(*net.UDPAddr).Port

	sendRecv := func(target targetAddr, payload []byte) (targetAddr, []byte) {
		t.Helper()
		pkt, err := encodeUDPPacket(target, payload)
		if err != nil {
			t.Fatal(err)
		}
		if _, err := client.Write(pkt); err != nil {
			t.Fatal(err)
		}
		buf := make([]byte, 65535)
		n, err := client.Read(buf)
		if err != nil {
			t.Fatal(err)
		}
		src, data, ok := parseUDPReply(buf[:n])
		if !ok {
			t.Fatalf("bad UDP reply: %v", buf[:n])
		}
		return src, append([]byte(nil), data...)
	}

	// Direct UDP target.
	src, data := sendRecv(targetAddr{ip: netip.MustParseAddr("127.0.0.1"), port: uint16(echoPort)}, []byte("udp-direct"))
	if data[0] != 'u' || string(data) != "udp-direct" || src.port != uint16(echoPort) {
		t.Fatalf("direct UDP reply mismatch: %v from %v", data, src)
	}
	// Proxy UDP target.
	target := targetAddr{ip: netip.MustParseAddr("203.0.113.10"), port: 5353}
	src, data = sendRecv(target, []byte("udp-proxy"))
	if string(data) != "udp-proxy" || src.ip != target.ip || src.port != target.port {
		t.Fatalf("proxy UDP reply mismatch: %q from %v", data, src)
	}

	// DNS query to a resolver address is answered by the router itself.
	q, err := buildQuery("direct.test", 1)
	if err != nil {
		t.Fatal(err)
	}
	binary.BigEndian.PutUint16(q[:2], 0x1234)
	dnsTarget := targetAddr{ip: netip.MustParseAddr("9.9.9.9"), port: 53}
	src, data = sendRecv(dnsTarget, q)
	if src.ip != dnsTarget.ip || src.port != 53 {
		t.Fatalf("DNS reply source = %v, want %v", src, dnsTarget)
	}
	if binary.BigEndian.Uint16(data[:2]) != 0x1234 || respRcode(data) != 0 {
		t.Fatalf("DNS reply id/rcode wrong: %x", data[:12])
	}
	if dns.udpCount.Load() == 0 {
		t.Fatal("direct DNS upstream was never queried")
	}
	// The listener is owned by the association and the router closes it when
	// the control connection ends; closing here simply ends the test.
}

func TestTCPDNSInterceptAndIPDomainMapping(t *testing.T) {
	echoTCP := startEchoTCP(t, "127.0.0.2:0")
	echoPort := portOf(t, echoTCP)
	dns := startFakeDNS(t, netip.MustParseAddr("127.0.0.2"))
	core := startFakeCore(t, "core-user", "core-pass", echoTCP, dns.tcpAddr())
	// The IP list is empty: 127.0.0.2 can only go direct if the router maps the
	// DNS answer back to the listed domain.
	rules := testRules(t, []string{"mapped.test"})
	router := startTestRouter(t, rules, dns, core)
	ctx := context.Background()

	conn, err := dialSOCKS5(ctx, router, targetAddr{ip: netip.MustParseAddr("9.9.9.9"), port: 53})
	if err != nil {
		t.Fatal(err)
	}
	q, err := buildQuery("mapped.test", 1)
	if err != nil {
		t.Fatal(err)
	}
	binary.BigEndian.PutUint16(q[:2], 0x4242)
	frame := make([]byte, 2+len(q))
	binary.BigEndian.PutUint16(frame[:2], uint16(len(q)))
	copy(frame[2:], q)
	_ = conn.SetDeadline(time.Now().Add(3 * time.Second))
	if _, err := conn.Write(frame); err != nil {
		t.Fatal(err)
	}
	var lb [2]byte
	if _, err := io.ReadFull(conn, lb[:]); err != nil {
		t.Fatal(err)
	}
	resp := make([]byte, binary.BigEndian.Uint16(lb[:]))
	if _, err := io.ReadFull(conn, resp); err != nil {
		t.Fatal(err)
	}
	conn.Close()
	ips, _, ok := answerIPs(resp)
	if !ok || len(ips) != 1 || ips[0] != netip.MustParseAddr("127.0.0.2") {
		t.Fatalf("DNS TCP answer = %v, want 127.0.0.2", ips)
	}

	// Now connect to the resolved IP; the router must recall mapped.test and
	// route it direct even though no IP rule matches.
	c, err := dialSOCKS5(ctx, router, targetAddr{ip: netip.MustParseAddr("127.0.0.2"), port: uint16(echoPort)})
	if err != nil {
		t.Fatal(err)
	}
	readEcho(t, c, "mapped")
	c.Close()
	if got := core.recorded(); len(got) != 0 {
		t.Fatalf("mapped direct domain was proxied: %v", got)
	}
}

func TestProxyChannelDNSAndAuthFailure(t *testing.T) {
	echoTCP := startEchoTCP(t, "127.0.0.1:0")
	dns := startFakeDNS(t, netip.MustParseAddr("198.51.100.9"))
	core := startFakeCore(t, "core-user", "core-pass", echoTCP, dns.tcpAddr())
	core.udpDNSIP = netip.MustParseAddr("198.51.100.9")
	rules := testRules(t, nil)
	router := startTestRouter(t, rules, dns, core)
	ctx := context.Background()

	// Unlisted names resolve through the proxy channel (core CONNECT 1.1.1.1:53
	// -> fake TCP DNS).
	conn, err := dialSOCKS5(ctx, router, targetAddr{ip: netip.MustParseAddr("9.9.9.9"), port: 53})
	if err != nil {
		t.Fatal(err)
	}
	q, _ := buildQuery("foreign.test", 1)
	frame := append(binary.BigEndian.AppendUint16(nil, uint16(len(q))), q...)
	_ = conn.SetDeadline(time.Now().Add(3 * time.Second))
	if _, err := conn.Write(frame); err != nil {
		t.Fatal(err)
	}
	var lb [2]byte
	if _, err := io.ReadFull(conn, lb[:]); err != nil {
		t.Fatal(err)
	}
	resp := make([]byte, binary.BigEndian.Uint16(lb[:]))
	if _, err := io.ReadFull(conn, resp); err != nil {
		t.Fatal(err)
	}
	conn.Close()
	ips, _, _ := answerIPs(resp)
	if len(ips) != 1 || ips[0] != netip.MustParseAddr("198.51.100.9") {
		t.Fatalf("proxy DNS answer = %v", ips)
	}
	var sawDNS bool
	for _, c := range core.recorded() {
		if strings.HasPrefix(c, "1.1.1.1:53") || c == "udp" {
			sawDNS = true
		}
	}
	if !sawDNS {
		t.Fatalf("DNS query did not go through core: %v", core.recorded())
	}
	if directBefore := dns.udpCount.Load(); directBefore != 0 {
		// The proxy channel succeeded, so the direct resolver must be untouched.
		t.Fatalf("direct resolver was queried %d times on a successful proxy lookup", directBefore)
	}

	// Bad router credentials are rejected during negotiation.
	raw, err := net.Dial("tcp", net.JoinHostPort(router.Address, fmt.Sprint(router.Port)))
	if err != nil {
		t.Fatal(err)
	}
	defer raw.Close()
	_, _ = raw.Write([]byte{5, 1, 0}) // offer no-auth only
	var mr [2]byte
	if _, err := io.ReadFull(raw, mr[:]); err != nil {
		t.Fatal(err)
	}
	if mr[1] != 0xFF {
		t.Fatalf("router accepted no-auth: method 0x%02x", mr[1])
	}
}

func TestRulesFilesLoad(t *testing.T) {
	for _, id := range []string{"none", "china", "iran", "russia"} {
		r, err := loadRules(id)
		if err != nil {
			t.Fatalf("loadRules(%s): %v", id, err)
		}
		if id == "none" && (len(r.domains) != 0 || len(r.v4) != 0 || len(r.v6) != 0) {
			t.Fatalf("none list should be empty")
		}
		if id != "none" && (len(r.domains) == 0 || len(r.v4) == 0) {
			t.Fatalf("%s list is empty: %d domains %d v4", id, len(r.domains), len(r.v4))
		}
	}
	if _, err := loadRules("bogus"); err == nil {
		t.Fatal("unknown list should fail")
	}
	china, _ := loadRules("china")
	if !china.MatchDomain("www.baidu.com") || !china.MatchDomain("baidu.com") {
		t.Fatal("china list should match baidu.com suffixes")
	}
	if china.MatchDomain("example.com") {
		t.Fatal("china list should not match example.com")
	}
}

func TestProxyDNSFailureFallsBackToDirect(t *testing.T) {
	echoTCP := startEchoTCP(t, "127.0.0.1:0")
	directDNS := startFakeDNS(t, netip.MustParseAddr("198.51.100.11"))
	// The fake core has no TCP DNS mapping: CONNECT to :53 reaches the echo
	// server, whose reply is not a valid DNS answer, so the proxy channel fails.
	core := startFakeCore(t, "core-user", "core-pass", echoTCP, "")
	rules := testRules(t, nil)
	cfg := &Config{
		Listen: Endpoint{Address: "127.0.0.1", Port: 0, Username: "u", Password: "p"},
		Proxy:  Endpoint{Address: "127.0.0.1", Port: core.port(), Username: "core-user", Password: "core-pass"},
		DNS:    DNSConfig{Direct: []string{directDNS.udpAddr()}, Proxy: []string{"1.1.1.1:53"}},
		Rules:  RulesConfig{List: "test", Final: "proxy"},
	}
	srv := newServerWithRules(cfg, rules)
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	q, _ := buildQuery("foreign.test", 1)
	resp := srv.resolver.Resolve(ctx, q)
	if len(resp) < 12 || respRcode(resp) != 0 {
		t.Fatalf("resolve with failing proxy DNS: rcode %d, len %d", respRcode(resp), len(resp))
	}
	ips, _, _ := answerIPs(resp)
	if len(ips) != 1 || ips[0] != netip.MustParseAddr("198.51.100.11") {
		t.Fatalf("fallback answer = %v, want 198.51.100.11", ips)
	}
	if directDNS.udpCount.Load() == 0 {
		t.Fatal("direct fallback was not queried")
	}
}
