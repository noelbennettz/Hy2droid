package main

import (
	"context"
	"errors"
	"io"
	"net"
	"net/netip"
	"sync"
	"sync/atomic"
)

type proxyUDP struct {
	control net.Conn
	sock    *net.UDPConn
}

type udpSession struct {
	s          *Server
	ctx        context.Context
	clientSock *net.UDPConn
	clientAddr atomic.Pointer[net.UDPAddr]

	mu      sync.Mutex
	direct4 *net.UDPConn
	direct6 *net.UDPConn
	proxy   *proxyUDP
	closed  bool
}

func (s *Server) handleUDPAssociate(ctx context.Context, conn net.Conn) {
	clientSock, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 0})
	if err != nil {
		_ = writeReply(conn, repGeneralFailure, nil, 0)
		return
	}
	port := clientSock.LocalAddr().(*net.UDPAddr).Port
	if err := writeReply(conn, repSuccess, net.IPv4(127, 0, 0, 1), port); err != nil {
		clientSock.Close()
		return
	}
	sctx, cancel := context.WithCancel(ctx)
	defer cancel()
	sess := &udpSession{s: s, ctx: sctx, clientSock: clientSock}
	defer sess.close()

	// The TCP control connection owns the association: closing it ends the UDP
	// relay; cancelling the context wakes the UDP read below.
	go func() {
		_, _ = io.Copy(io.Discard, conn)
		cancel()
	}()
	go func() {
		<-sctx.Done()
		sess.close()
	}()

	buf := make([]byte, 65535)
	for {
		n, src, err := clientSock.ReadFromUDP(buf)
		if err != nil {
			if sctx.Err() != nil {
				return
			}
			return
		}
		if sess.clientAddr.Load() == nil {
			sess.clientAddr.Store(src)
		}
		pkt := buf[:n]
		target, data, ok := parseUDPRequest(pkt)
		if !ok {
			continue
		}
		sess.dispatch(target, data)
	}
}

// parseUDPRequest parses RSV(2) FRAG(1) ATYP DST.ADDR DST.PORT DATA.
func parseUDPRequest(pkt []byte) (targetAddr, []byte, bool) {
	if len(pkt) < 4 || pkt[0] != 0 || pkt[1] != 0 {
		return targetAddr{}, nil, false
	}
	if pkt[2] != 0 {
		// Fragmented datagrams are not supported; silently dropping them is
		// what RFC 1928 asks for.
		return targetAddr{}, nil, false
	}
	t, used, err := parseTargetBytes(pkt[3:])
	if err != nil {
		return targetAddr{}, nil, false
	}
	return t, pkt[3+used:], true
}

func parseUDPReply(pkt []byte) (targetAddr, []byte, bool) {
	return parseUDPRequest(pkt)
}

func encodeUDPPacket(src targetAddr, payload []byte) ([]byte, error) {
	body, err := src.socksBytes()
	if err != nil {
		return nil, err
	}
	out := make([]byte, 0, 3+len(body)+len(payload))
	out = append(out, 0, 0, 0)
	out = append(out, body...)
	out = append(out, payload...)
	return out, nil
}

func (s *udpSession) dispatch(target targetAddr, data []byte) {
	if target.port == 53 {
		// DNS over UDP arriving through the association: answer locally and
		// keep the resolver's source address so the client accepts the reply.
		resp := s.s.resolver.Resolve(s.ctx, data)
		if len(resp) > 0 {
			s.reply(target, resp)
		}
		return
	}
	route, resolved, err := s.s.decide(s.ctx, target)
	if err != nil {
		return
	}
	switch route {
	case RouteDirect:
		ip := resolved
		if !ip.IsValid() {
			if target.isDomain() {
				ip, err = s.s.resolver.ResolveHost(s.ctx, target.host)
				if err != nil {
					return
				}
			} else {
				ip = target.ip
			}
		}
		sock, err := s.directSocket(ip)
		if err != nil {
			return
		}
		_, _ = sock.WriteToUDP(data, &net.UDPAddr{IP: net.IP(ip.AsSlice()), Port: target.portInt()})
	case RouteProxy:
		p, err := s.proxyAssociation()
		if err != nil {
			return
		}
		hdr, err := target.socksBytes()
		if err != nil {
			return
		}
		pkt := make([]byte, 0, 3+len(hdr)+len(data))
		pkt = append(pkt, 0, 0, 0)
		pkt = append(pkt, hdr...)
		pkt = append(pkt, data...)
		_, _ = p.sock.Write(pkt)
	}
}

func (s *udpSession) reply(src targetAddr, payload []byte) {
	client := s.clientAddr.Load()
	if client == nil {
		return
	}
	pkt, err := encodeUDPPacket(src, payload)
	if err != nil {
		return
	}
	_, _ = s.clientSock.WriteToUDP(pkt, client)
}

func (s *udpSession) directSocket(ip netip.Addr) (*net.UDPConn, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.closed {
		return nil, errors.New("session closed")
	}
	if ip.Is4() {
		if s.direct4 != nil {
			return s.direct4, nil
		}
		sock, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4zero, Port: 0})
		if err != nil {
			return nil, err
		}
		s.direct4 = sock
		go s.directReadLoop(sock)
		return sock, nil
	}
	if s.direct6 != nil {
		return s.direct6, nil
	}
	sock, err := net.ListenUDP("udp6", &net.UDPAddr{IP: net.IPv6unspecified, Port: 0})
	if err != nil {
		return nil, err
	}
	s.direct6 = sock
	go s.directReadLoop(sock)
	return sock, nil
}

func (s *udpSession) directReadLoop(sock *net.UDPConn) {
	buf := make([]byte, 65535)
	for {
		n, src, err := sock.ReadFromUDP(buf)
		if err != nil {
			return
		}
		srcIP, ok := netip.AddrFromSlice(src.IP)
		if !ok {
			continue
		}
		ip := srcIP.Unmap()
		s.reply(targetAddr{ip: ip, port: uint16(src.Port)}, buf[:n])
	}
}

func (s *udpSession) proxyAssociation() (*proxyUDP, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.closed {
		return nil, errors.New("session closed")
	}
	if s.proxy != nil {
		return s.proxy, nil
	}
	control, relay, err := socks5UDPAssociate(s.ctx, s.s.cfg.Proxy)
	if err != nil {
		return nil, err
	}
	network := "udp6"
	if relay.IP.To4() != nil {
		network = "udp4"
	}
	sock, err := net.DialUDP(network, nil, relay)
	if err != nil {
		control.Close()
		return nil, err
	}
	p := &proxyUDP{control: control, sock: sock}
	s.proxy = p
	go s.proxyReadLoop(sock)
	return p, nil
}

func (s *udpSession) proxyReadLoop(sock *net.UDPConn) {
	buf := make([]byte, 65535)
	for {
		n, err := sock.Read(buf)
		if err != nil {
			return
		}
		src, data, ok := parseUDPReply(buf[:n])
		if !ok {
			continue
		}
		s.reply(src, data)
	}
}

func (s *udpSession) close() {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.closed {
		return
	}
	s.closed = true
	_ = s.clientSock.Close()
	if s.direct4 != nil {
		_ = s.direct4.Close()
	}
	if s.direct6 != nil {
		_ = s.direct6.Close()
	}
	if s.proxy != nil {
		_ = s.proxy.sock.Close()
		_ = s.proxy.control.Close()
	}
}
