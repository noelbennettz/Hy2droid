package main

import (
	"context"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/netip"
	"time"
)

type Route int

const (
	RouteDirect Route = iota
	RouteProxy
)

// Server is the single split-routing module between tun2socks and the
// Hysteria core: SOCKS5 in, rules + DNS interception, direct or core out.
type Server struct {
	cfg      *Config
	rules    *Rules
	resolver *DNSResolver
	dialer   net.Dialer
}

func NewServer(cfg *Config) (*Server, error) {
	rules, err := loadRules(cfg.Rules.List)
	if err != nil {
		return nil, err
	}
	return newServerWithRules(cfg, rules), nil
}

func newServerWithRules(cfg *Config, rules *Rules) *Server {
	s := &Server{
		cfg:    cfg,
		rules:  rules,
		dialer: net.Dialer{Timeout: 10 * time.Second, KeepAlive: 30 * time.Second},
	}
	s.resolver = newDNSResolver(rules, cfg.DNS, cfg.Rules.Final, cfg.Proxy, func(ctx context.Context, network, target string) (net.Conn, error) {
		t, err := targetFromHostPort(target)
		if err != nil {
			return nil, err
		}
		return dialSOCKS5(ctx, cfg.Proxy, t)
	})
	return s
}

func (s *Server) dialProxy(ctx context.Context, target targetAddr) (net.Conn, error) {
	return dialSOCKS5(ctx, s.cfg.Proxy, target)
}

// Listen binds the configured loopback SOCKS5 listener.
func (s *Server) Listen() (net.Listener, error) {
	return net.Listen("tcp", s.cfg.Listen.Addr())
}

// Serve accepts SOCKS5 connections until ctx is cancelled.
func (s *Server) Serve(ctx context.Context) error {
	ln, err := s.Listen()
	if err != nil {
		return err
	}
	return s.ServeListener(ctx, ln)
}

// ServeListener serves on an existing listener (used by tests with port 0).
func (s *Server) ServeListener(ctx context.Context, ln net.Listener) error {
	log.Printf("listening on %s (list=%s final=%s direct_dns=%v proxy_dns=%v)",
		ln.Addr(), s.cfg.Rules.List, s.cfg.Rules.Final, s.cfg.DNS.Direct, s.cfg.DNS.Proxy)
	go func() {
		<-ctx.Done()
		ln.Close()
	}()
	for {
		conn, err := ln.Accept()
		if err != nil {
			if ctx.Err() != nil {
				return nil
			}
			return err
		}
		go s.handleConn(ctx, conn)
	}
}

func (s *Server) handleConn(ctx context.Context, conn net.Conn) {
	defer conn.Close()
	if err := s.negotiate(conn); err != nil {
		return
	}
	var head [3]byte
	if _, err := io.ReadFull(conn, head[:]); err != nil {
		return
	}
	if head[0] != socksVer || head[2] != 0 {
		return
	}
	target, err := readTarget(conn)
	if err != nil {
		_ = writeReply(conn, repAddrNotSupported, nil, 0)
		return
	}
	switch head[1] {
	case cmdConnect:
		s.handleConnect(ctx, conn, target)
	case cmdUDPAssociate:
		s.handleUDPAssociate(ctx, conn)
	default:
		_ = writeReply(conn, repCmdNotSupported, nil, 0)
	}
}

func (s *Server) negotiate(conn net.Conn) error {
	var greet [2]byte
	if _, err := io.ReadFull(conn, greet[:]); err != nil {
		return err
	}
	if greet[0] != socksVer {
		return errors.New("unsupported SOCKS version")
	}
	methods := make([]byte, int(greet[1]))
	if _, err := io.ReadFull(conn, methods); err != nil {
		return err
	}
	hasAuth := false
	hasNone := false
	for _, m := range methods {
		switch m {
		case authUserPwd:
			hasAuth = true
		case authNoAuth:
			hasNone = true
		}
	}
	needAuth := s.cfg.Listen.Username != "" || s.cfg.Listen.Password != ""
	method := byte(methodNone)
	if needAuth && hasAuth {
		method = authUserPwd
	} else if !needAuth && hasNone {
		method = authNoAuth
	} else if needAuth && hasNone && !hasAuth {
		// The engine always offers username/password when configured; refusing
		// a no-auth offer is the whole point.
		method = methodNone
	}
	if _, err := conn.Write([]byte{socksVer, method}); err != nil {
		return err
	}
	if method == methodNone {
		return errors.New("no acceptable SOCKS method")
	}
	if method == authNoAuth {
		return nil
	}
	var hdr [2]byte
	if _, err := io.ReadFull(conn, hdr[:]); err != nil {
		return err
	}
	if hdr[0] != 0x01 {
		return errors.New("unsupported auth version")
	}
	user := make([]byte, int(hdr[1]))
	if _, err := io.ReadFull(conn, user); err != nil {
		return err
	}
	var plen [1]byte
	if _, err := io.ReadFull(conn, plen[:]); err != nil {
		return err
	}
	pass := make([]byte, int(plen[0]))
	if _, err := io.ReadFull(conn, pass); err != nil {
		return err
	}
	ok := constantTimeEqual(string(user), s.cfg.Listen.Username) &&
		constantTimeEqual(string(pass), s.cfg.Listen.Password)
	if !ok {
		_, _ = conn.Write([]byte{0x01, 0x01})
		return errors.New("SOCKS authentication failed")
	}
	_, err := conn.Write([]byte{0x01, 0x00})
	return err
}

// decide returns the route for a flow. For a direct route caused by a domain
// target, resolved carries the address to dial; for a proxy route of a domain
// target the caller forwards the domain itself so the server resolves it.
func (s *Server) decide(ctx context.Context, t targetAddr) (route Route, resolved netip.Addr, err error) {
	if t.isDomain() {
		if s.rules.MatchDomain(t.host) {
			return RouteDirect, netip.Addr{}, nil
		}
		if s.cfg.Rules.Final == "direct" {
			return RouteDirect, netip.Addr{}, nil
		}
		// Not a listed domain: the IP rules may still redirect it, so resolve
		// once (through the proxy-channel resolver) and test the CIDR list.
		ip, rerr := s.resolver.ResolveHost(ctx, t.host)
		if rerr == nil && s.rules.MatchIP(ip) {
			return RouteDirect, ip, nil
		}
		return RouteProxy, netip.Addr{}, nil
	}
	if d := s.resolver.DomainForIP(t.ip); d != "" && s.rules.MatchDomain(d) {
		return RouteDirect, netip.Addr{}, nil
	}
	if s.rules.MatchIP(t.ip) {
		return RouteDirect, netip.Addr{}, nil
	}
	if s.cfg.Rules.Final == "direct" {
		return RouteDirect, netip.Addr{}, nil
	}
	return RouteProxy, netip.Addr{}, nil
}

func (s *Server) handleConnect(ctx context.Context, conn net.Conn, target targetAddr) {
	if target.port == 53 {
		if err := writeReply(conn, repSuccess, nil, 0); err != nil {
			return
		}
		s.serveTCPDNS(ctx, conn)
		return
	}
	route, resolved, err := s.decide(ctx, target)
	if err != nil {
		_ = writeReply(conn, repGeneralFailure, nil, 0)
		return
	}
	switch route {
	case RouteDirect:
		ip := resolved
		if !ip.IsValid() {
			if target.isDomain() {
				ip, err = s.resolver.ResolveHost(ctx, target.host)
				if err != nil {
					_ = writeReply(conn, repHostUnreachable, nil, 0)
					return
				}
			} else {
				ip = target.ip
			}
		}
		upstream, derr := s.dialer.DialContext(ctx, "tcp", net.JoinHostPort(ip.String(), fmt.Sprint(target.portInt())))
		if derr != nil {
			_ = writeReply(conn, replyForDialError(derr), nil, 0)
			return
		}
		if err := writeReply(conn, repSuccess, nil, 0); err != nil {
			upstream.Close()
			return
		}
		relay(conn, upstream)
		upstream.Close()
	case RouteProxy:
		upstream, derr := s.dialProxy(ctx, target)
		if derr != nil {
			log.Printf("proxy dial %s: %v", target.addrPort(), derr)
			_ = writeReply(conn, replyForDialError(derr), nil, 0)
			return
		}
		if err := writeReply(conn, repSuccess, nil, 0); err != nil {
			upstream.Close()
			return
		}
		relay(conn, upstream)
		upstream.Close()
	}
}

func replyForDialError(err error) byte {
	var ne net.Error
	if errors.As(err, &ne) && ne.Timeout() {
		return repHostUnreachable
	}
	return repConnRefused
}

func relay(a, b net.Conn) {
	done := make(chan struct{}, 2)
	go func() {
		_, _ = io.Copy(b, a)
		closeWrite(b)
		done <- struct{}{}
	}()
	go func() {
		_, _ = io.Copy(a, b)
		closeWrite(a)
		done <- struct{}{}
	}()
	<-done
	<-done
}

func closeWrite(c net.Conn) {
	type halfCloser interface{ CloseWrite() error }
	if hc, ok := c.(halfCloser); ok {
		_ = hc.CloseWrite()
		return
	}
	_ = c.Close()
}

func (s *Server) serveTCPDNS(ctx context.Context, conn net.Conn) {
	var lenBuf [2]byte
	for {
		if ctx.Err() != nil {
			return
		}
		if _, err := io.ReadFull(conn, lenBuf[:]); err != nil {
			return
		}
		n := int(binary.BigEndian.Uint16(lenBuf[:]))
		if n < 12 {
			return
		}
		query := make([]byte, n)
		if _, err := io.ReadFull(conn, query); err != nil {
			return
		}
		resp := s.resolver.Resolve(ctx, query)
		out := make([]byte, 2+len(resp))
		binary.BigEndian.PutUint16(out[:2], uint16(len(resp)))
		copy(out[2:], resp)
		if _, err := conn.Write(out); err != nil {
			return
		}
	}
}
