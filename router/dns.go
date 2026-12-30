package main

import (
	"context"
	"encoding/binary"
	"errors"
	"fmt"
	"net"
	"net/netip"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

type Channel int

const (
	ChannelDirect Channel = iota
	ChannelProxy
)

const (
	maxCacheEntries = 4096
	maxIPEntries    = 16384
	directTimeout   = 2500 * time.Millisecond
	proxyTimeout    = 4500 * time.Millisecond
)

type dnsKey struct {
	name  string
	qtype uint16
}

type cacheEntry struct {
	resp    []byte
	qend    int
	expires time.Time
}

type ipEntry struct {
	domain  string
	expires time.Time
}

// DNSResolver answers the queries intercepted from the TUN and keeps the
// IP -> domain mapping that domain rules need once names are gone.
//
// Channel choice mirrors the route of the domain itself: listed direct domains
// are resolved on the underlying network (local CDN answers), everything else
// through the proxy unless the final route is direct.
type DNSResolver struct {
	rules     *Rules
	final     string
	direct    []string
	proxy     []string
	proxyExit Endpoint
	dialProxy func(ctx context.Context, network, target string) (net.Conn, error)

	mu        sync.RWMutex
	cache     map[dnsKey]cacheEntry
	ipDomains map[netip.Addr]ipEntry
	seq       atomic.Uint32
}

func newDNSResolver(rules *Rules, cfg DNSConfig, final string, proxyExit Endpoint, dialProxy func(context.Context, string, string) (net.Conn, error)) *DNSResolver {
	direct := append([]string(nil), cfg.Direct...)
	if len(direct) == 0 {
		direct = []string{"1.1.1.1:53"}
	}
	proxy := append([]string(nil), cfg.Proxy...)
	if len(proxy) == 0 {
		proxy = []string{"1.1.1.1:53"}
	}
	return &DNSResolver{
		rules:     rules,
		final:     final,
		direct:    direct,
		proxy:     proxy,
		proxyExit: proxyExit,
		dialProxy: dialProxy,
		cache:     make(map[dnsKey]cacheEntry),
		ipDomains: make(map[netip.Addr]ipEntry),
	}
}

func (r *DNSResolver) channelForDomain(name string) Channel {
	if r.rules.MatchDomain(name) || r.final == "direct" {
		return ChannelDirect
	}
	return ChannelProxy
}

// DomainForIP returns the most recent domain resolved to addr, if still fresh.
func (r *DNSResolver) DomainForIP(addr netip.Addr) string {
	if !addr.IsValid() {
		return ""
	}
	addr = addr.Unmap()
	now := time.Now()
	r.mu.RLock()
	e, ok := r.ipDomains[addr]
	r.mu.RUnlock()
	if !ok {
		return ""
	}
	if now.After(e.expires) {
		r.mu.Lock()
		if cur, still := r.ipDomains[addr]; still && cur.expires.Equal(e.expires) {
			delete(r.ipDomains, addr)
		}
		r.mu.Unlock()
		return ""
	}
	return e.domain
}

// Resolve answers one DNS query (wire format). It never returns nil: failures
// become SERVFAIL so the client gets a fast, honest answer instead of a hang.
func (r *DNSResolver) Resolve(ctx context.Context, query []byte) []byte {
	name, qtype, qend, err := parseQuestion(query)
	if err != nil {
		return servfail(query)
	}
	key := dnsKey{name: strings.ToLower(name), qtype: qtype}
	now := time.Now()
	r.mu.RLock()
	e, ok := r.cache[key]
	r.mu.RUnlock()
	if ok && now.Before(e.expires) {
		resp := append([]byte(nil), e.resp...)
		binary.BigEndian.PutUint16(resp[0:2], binary.BigEndian.Uint16(query[0:2]))
		if e.qend <= len(resp) && qend == e.qend {
			copy(resp[12:qend], query[12:qend])
		}
		return resp
	}

	upstream := append([]byte(nil), query...)
	id := uint16(r.seq.Add(1))
	binary.BigEndian.PutUint16(upstream[0:2], id)
	ch := r.channelForDomain(name)
	resp, err := r.exchange(ctx, ch, upstream)
	if ch == ChannelProxy && !validResponse(resp, err, upstream, id) {
		// A server that blocks DNS over TCP to the public resolver must not turn
		// into "the whole tunnel has no DNS": fall back to the underlying network
		// resolver rather than failing every lookup.
		resp, err = r.exchange(ctx, ChannelDirect, upstream)
	}
	if !validResponse(resp, err, upstream, id) {
		return servfail(query)
	}
	binary.BigEndian.PutUint16(resp[0:2], binary.BigEndian.Uint16(query[0:2]))

	ips, minTTL, ok := answerIPs(resp)
	if ok {
		rcode := respRcode(resp)
		if len(ips) > 0 && (rcode == 0 || rcode == 3) {
			r.mu.Lock()
			for _, ip := range ips {
				r.ipDomains[ip] = ipEntry{domain: key.name, expires: now.Add(time.Duration(minTTL) * time.Second)}
			}
			if len(r.ipDomains) > maxIPEntries {
				r.evictIPLocked(now)
			}
			r.mu.Unlock()
		}
		// Cache NOERROR and NXDOMAIN too: empty AAAA answers (NODATA) are
		// common and without them every such lookup would pay a round trip.
		if rcode == 0 || rcode == 3 {
			ttl := minTTL
			if ttl == 0 {
				ttl = 30
			}
			r.store(key, resp, qend, now.Add(time.Duration(ttl)*time.Second))
		}
	}
	return resp
}

func (r *DNSResolver) store(key dnsKey, resp []byte, qend int, expires time.Time) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if len(r.cache) >= maxCacheEntries {
		now := time.Now()
		for k, e := range r.cache {
			if now.After(e.expires) {
				delete(r.cache, k)
			}
		}
		if len(r.cache) >= maxCacheEntries {
			// Still full of live entries: drop an arbitrary one rather than
			// growing without bound.
			for k := range r.cache {
				delete(r.cache, k)
				break
			}
		}
	}
	r.cache[key] = cacheEntry{resp: append([]byte(nil), resp...), qend: qend, expires: expires}
}

func (r *DNSResolver) evictIPLocked(now time.Time) {
	for ip, e := range r.ipDomains {
		if now.After(e.expires) {
			delete(r.ipDomains, ip)
		}
	}
	if len(r.ipDomains) <= maxIPEntries {
		return
	}
	for ip := range r.ipDomains {
		delete(r.ipDomains, ip)
		if len(r.ipDomains) <= maxIPEntries {
			break
		}
	}
}

func (r *DNSResolver) exchange(ctx context.Context, ch Channel, query []byte) ([]byte, error) {
	if ch == ChannelDirect {
		return r.directExchange(ctx, query)
	}
	return r.proxyExchange(ctx, query)
}

func (r *DNSResolver) directExchange(ctx context.Context, query []byte) ([]byte, error) {
	var lastErr error
	for _, server := range r.direct {
		cctx, cancel := context.WithTimeout(ctx, directTimeout)
		resp, err := queryUDP(cctx, server, query)
		cancel()
		if err == nil && len(resp) >= 12 && resp[2]&0x02 != 0 {
			cctx, cancel = context.WithTimeout(ctx, directTimeout)
			resp, err = queryTCPDirect(cctx, server, query)
			cancel()
		}
		if err == nil && len(resp) >= 12 {
			return resp, nil
		}
		lastErr = err
	}
	if lastErr == nil {
		lastErr = errors.New("no direct DNS server")
	}
	return nil, lastErr
}

func (r *DNSResolver) proxyExchange(ctx context.Context, query []byte) ([]byte, error) {
	var lastErr error
	for _, server := range r.proxy {
		// UDP through the core's SOCKS5 UDP association is one QUIC datagram
		// round trip. A fresh TCP CONNECT to :53 per lookup doubled that, so UDP
		// is tried first and TCP stays as the fallback for servers that need it.
		id := binary.BigEndian.Uint16(query[0:2])
		cctx, cancel := context.WithTimeout(ctx, 2*time.Second)
		resp, err := querySOCKS5UDP(cctx, r.proxyExit, server, query)
		cancel()
		if validResponse(resp, err, query, id) {
			return resp, nil
		}
		cctx, cancel = context.WithTimeout(ctx, proxyTimeout)
		resp, err = queryTCPVia(r.dialProxy, cctx, server, query)
		cancel()
		if validResponse(resp, err, query, id) {
			return resp, nil
		}
		lastErr = err
	}
	if lastErr == nil {
		lastErr = errors.New("no proxy DNS server")
	}
	return nil, lastErr
}

// querySOCKS5UDP sends one UDP datagram (a DNS query) through the core's
// SOCKS5 UDP association and waits for the matching reply.
func querySOCKS5UDP(ctx context.Context, ep Endpoint, server string, query []byte) ([]byte, error) {
	target, err := targetFromHostPort(server)
	if err != nil {
		return nil, err
	}
	ctrl, relay, err := socks5UDPAssociate(ctx, ep)
	if err != nil {
		return nil, err
	}
	defer ctrl.Close()
	network := "udp6"
	if relay.IP.To4() != nil {
		network = "udp4"
	}
	sock, err := net.DialUDP(network, nil, relay)
	if err != nil {
		return nil, err
	}
	defer sock.Close()
	if dl, ok := ctx.Deadline(); ok {
		_ = sock.SetDeadline(dl)
	}
	pkt, err := encodeUDPPacket(target, query)
	if err != nil {
		return nil, err
	}
	if _, err := sock.Write(pkt); err != nil {
		return nil, err
	}
	buf := make([]byte, 4096)
	wantID := binary.BigEndian.Uint16(query[0:2])
	for {
		n, err := sock.Read(buf)
		if err != nil {
			return nil, err
		}
		_, data, ok := parseUDPReply(buf[:n])
		if !ok || len(data) < 12 {
			continue
		}
		if binary.BigEndian.Uint16(data[0:2]) != wantID {
			continue
		}
		return append([]byte(nil), data...), nil
	}
}

// validResponse rejects transport errors and payloads that are not a DNS
// response to this query (wrong ID, missing QR bit, different question).
func validResponse(resp []byte, err error, query []byte, id uint16) bool {
	if err != nil || len(resp) < 12 || resp[2]&0x80 == 0 {
		return false
	}
	if binary.BigEndian.Uint16(resp[0:2]) != id || binary.BigEndian.Uint16(resp[4:6]) != 1 {
		return false
	}
	qn, qt, _, qerr := parseQuestion(query)
	rn, rt, _, rerr := parseQuestion(resp)
	if qerr != nil || rerr != nil {
		return false
	}
	return strings.EqualFold(qn, rn) && qt == rt
}

func queryUDP(ctx context.Context, server string, query []byte) ([]byte, error) {
	d := net.Dialer{}
	conn, err := d.DialContext(ctx, "udp", server)
	if err != nil {
		return nil, err
	}
	defer conn.Close()
	if dl, ok := ctx.Deadline(); ok {
		_ = conn.SetDeadline(dl)
	}
	if _, err := conn.Write(query); err != nil {
		return nil, err
	}
	buf := make([]byte, 4096)
	n, err := conn.Read(buf)
	if err != nil {
		return nil, err
	}
	if n < 12 || binary.BigEndian.Uint16(buf[0:2]) != binary.BigEndian.Uint16(query[0:2]) {
		return nil, fmt.Errorf("short or mismatched DNS reply from %s", server)
	}
	return buf[:n], nil
}

func queryTCPDirect(ctx context.Context, server string, query []byte) ([]byte, error) {
	d := net.Dialer{}
	conn, err := d.DialContext(ctx, "tcp", server)
	if err != nil {
		return nil, err
	}
	defer conn.Close()
	if dl, ok := ctx.Deadline(); ok {
		_ = conn.SetDeadline(dl)
	}
	return dnsTCPExchange(conn, query)
}

func queryTCPVia(dial func(context.Context, string, string) (net.Conn, error), ctx context.Context, server string, query []byte) ([]byte, error) {
	conn, err := dial(ctx, "tcp", server)
	if err != nil {
		return nil, err
	}
	defer conn.Close()
	if dl, ok := ctx.Deadline(); ok {
		_ = conn.SetDeadline(dl)
	}
	return dnsTCPExchange(conn, query)
}

func dnsTCPExchange(conn net.Conn, query []byte) ([]byte, error) {
	if len(query) > 0xFFFF {
		return nil, errors.New("DNS query too large")
	}
	frame := make([]byte, 2+len(query))
	binary.BigEndian.PutUint16(frame[0:2], uint16(len(query)))
	copy(frame[2:], query)
	if _, err := conn.Write(frame); err != nil {
		return nil, err
	}
	var lenBuf [2]byte
	if _, err := readFull(conn, lenBuf[:]); err != nil {
		return nil, err
	}
	n := int(binary.BigEndian.Uint16(lenBuf[:]))
	if n < 12 || n > 65535 {
		return nil, errors.New("invalid DNS TCP reply length")
	}
	resp := make([]byte, n)
	if _, err := readFull(conn, resp); err != nil {
		return nil, err
	}
	if binary.BigEndian.Uint16(resp[0:2]) != binary.BigEndian.Uint16(query[0:2]) {
		return nil, errors.New("mismatched DNS TCP reply id")
	}
	return resp, nil
}

func readFull(conn net.Conn, buf []byte) (int, error) {
	// io.ReadFull without importing io elsewhere in this file.
	total := 0
	for total < len(buf) {
		n, err := conn.Read(buf[total:])
		total += n
		if err != nil {
			return total, err
		}
		if n == 0 {
			return total, errors.New("short read")
		}
	}
	return total, nil
}

// ResolveHost resolves hostname to one address for a direct dial.
func (r *DNSResolver) ResolveHost(ctx context.Context, host string) (netip.Addr, error) {
	if ip, err := netip.ParseAddr(strings.Trim(host, "[]")); err == nil {
		return ip.Unmap(), nil
	}
	q, err := buildQuery(host, 1)
	if err != nil {
		return netip.Addr{}, err
	}
	binary.BigEndian.PutUint16(q[0:2], uint16(r.seq.Add(1)))
	resp := r.Resolve(ctx, q)
	if len(resp) < 12 || respRcode(resp) != 0 {
		return netip.Addr{}, fmt.Errorf("resolve %s: no answer", host)
	}
	// Answers may be in any order; prefer IPv4 because the direct lists and
	// most local networks are IPv4-first.
	qend, err := questionEnd(resp)
	if err != nil {
		return netip.Addr{}, err
	}
	ips, _, ok := answerIPsAt(resp, qend)
	if !ok || len(ips) == 0 {
		return netip.Addr{}, fmt.Errorf("resolve %s: empty answer", host)
	}
	for _, ip := range ips {
		if ip.Is4() {
			return ip, nil
		}
	}
	return ips[0], nil
}

func buildQuery(host string, qtype uint16) ([]byte, error) {
	name := strings.TrimSuffix(strings.ToLower(host), ".")
	if name == "" || len(name) > 253 {
		return nil, fmt.Errorf("invalid DNS name %q", host)
	}
	msg := make([]byte, 12, 12+len(name)+6)
	binary.BigEndian.PutUint16(msg[4:6], 1) // QDCOUNT
	msg[2] = 0x01                           // RD
	parts := strings.Split(name, ".")
	for _, label := range parts {
		if label == "" || len(label) > 63 {
			return nil, fmt.Errorf("invalid DNS label in %q", host)
		}
		msg = append(msg, byte(len(label)))
		msg = append(msg, label...)
	}
	msg = append(msg, 0)
	msg = binary.BigEndian.AppendUint16(msg, qtype)
	msg = binary.BigEndian.AppendUint16(msg, 1) // IN
	return msg, nil
}

func parseQuestion(msg []byte) (name string, qtype uint16, qend int, err error) {
	if len(msg) < 12 || binary.BigEndian.Uint16(msg[4:6]) < 1 {
		return "", 0, 0, errors.New("short DNS query")
	}
	name, next, err := readName(msg, 12)
	if err != nil {
		return "", 0, 0, err
	}
	if next+4 > len(msg) {
		return "", 0, 0, errors.New("truncated DNS question")
	}
	return name, binary.BigEndian.Uint16(msg[next : next+2]), next + 4, nil
}

func questionEnd(msg []byte) (int, error) {
	_, _, qend, err := parseQuestion(msg)
	return qend, err
}

// readName decodes a DNS name at off, following compression pointers with a
// hop limit, and returns the offset just past the name in the original stream.
func readName(msg []byte, off int) (string, int, error) {
	var labels []string
	next := off
	jumped := false
	jumps := 0
	for {
		if off >= len(msg) {
			return "", 0, errors.New("DNS name out of bounds")
		}
		l := int(msg[off])
		if l == 0 {
			if !jumped {
				next = off + 1
			}
			break
		}
		if l&0xC0 == 0xC0 {
			if off+1 >= len(msg) {
				return "", 0, errors.New("truncated DNS pointer")
			}
			if !jumped {
				next = off + 2
				jumped = true
			}
			jumps++
			if jumps > 16 {
				return "", 0, errors.New("DNS pointer loop")
			}
			off = ((l & 0x3F) << 8) | int(msg[off+1])
			continue
		}
		if l&0xC0 != 0 {
			return "", 0, errors.New("invalid DNS label")
		}
		off++
		if off+l > len(msg) {
			return "", 0, errors.New("truncated DNS label")
		}
		labels = append(labels, string(msg[off:off+l]))
		off += l
	}
	return strings.Join(labels, "."), next, nil
}

// answerIPsAt walks the answer section and returns A/AAAA addresses plus the
// smallest TTL across the records (bounded so a hostile TTL cannot pin cache).
func answerIPsAt(msg []byte, qend int) ([]netip.Addr, uint32, bool) {
	if len(msg) < 12 || qend < 12 || qend > len(msg) {
		return nil, 0, false
	}
	ancount := int(binary.BigEndian.Uint16(msg[6:8]))
	off := qend
	var ips []netip.Addr
	minTTL := uint32(0)
	for i := 0; i < ancount && i < 128; i++ {
		_, next, err := readName(msg, off)
		if err != nil || next+10 > len(msg) {
			break
		}
		typ := binary.BigEndian.Uint16(msg[next : next+2])
		ttl := binary.BigEndian.Uint32(msg[next+4 : next+8])
		rdlen := int(binary.BigEndian.Uint16(msg[next+8 : next+10]))
		rdata := next + 10
		if rdata+rdlen > len(msg) {
			break
		}
		if ttl > 0 && (minTTL == 0 || ttl < minTTL) {
			minTTL = ttl
		}
		switch {
		case typ == 1 && rdlen == 4:
			ips = append(ips, netip.AddrFrom4([4]byte(msg[rdata:rdata+4])))
		case typ == 28 && rdlen == 16:
			ips = append(ips, netip.AddrFrom16([16]byte(msg[rdata:rdata+16])))
		}
		off = rdata + rdlen
	}
	if minTTL > 86400 {
		minTTL = 86400
	}
	return ips, minTTL, true
}

func answerIPs(msg []byte) ([]netip.Addr, uint32, bool) {
	qend, err := questionEnd(msg)
	if err != nil {
		return nil, 0, false
	}
	return answerIPsAt(msg, qend)
}

func respRcode(msg []byte) int {
	if len(msg) < 12 {
		return -1
	}
	return int(msg[3] & 0x0F)
}

func servfail(query []byte) []byte {
	if len(query) < 12 {
		return make([]byte, 12)
	}
	resp := append([]byte(nil), query...)
	resp[2] = (query[2] & 0x01) | 0x80 // QR=1, keep RD
	resp[3] = 0x80 | 0x02              // RA=1, RCODE=SERVFAIL
	binary.BigEndian.PutUint16(resp[4:6], binary.BigEndian.Uint16(query[4:6]))
	resp[6], resp[7] = 0, 0
	resp[8], resp[9] = 0, 0
	resp[10], resp[11] = 0, 0
	if qend, err := questionEnd(query); err == nil && qend <= len(resp) {
		return resp[:qend]
	}
	return resp[:12]
}
