package main

import (
	"encoding/json"
	"fmt"
	"net"
	"os"
	"strconv"
)

// Endpoint is one loopback SOCKS5 side: the listener we expose to
// tun2socks, or the Hysteria core we forward proxied traffic to.
type Endpoint struct {
	Address  string `json:"address"`
	Port     int    `json:"port"`
	Username string `json:"username"`
	Password string `json:"password"`
}

func (e Endpoint) Addr() string {
	return net.JoinHostPort(e.Address, strconv.Itoa(e.Port))
}

// DNSConfig lists upstream resolvers as host:port. Direct resolvers are those
// of the underlying network; proxy resolvers are queried through Hysteria.
type DNSConfig struct {
	Direct []string `json:"direct"`
	Proxy  []string `json:"proxy"`
}

// RulesConfig selects the embedded direct list and the route for everything
// that does not match it ("proxy" or "direct").
type RulesConfig struct {
	List  string `json:"list"`
	Final string `json:"final"`
}

type Config struct {
	Listen Endpoint    `json:"listen"`
	Proxy  Endpoint    `json:"proxy"`
	DNS    DNSConfig   `json:"dns"`
	Rules  RulesConfig `json:"rules"`
}

func loadConfig(path string) (*Config, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var cfg Config
	if err := json.Unmarshal(data, &cfg); err != nil {
		return nil, fmt.Errorf("parse config: %w", err)
	}
	if cfg.Listen.Address == "" {
		cfg.Listen.Address = "127.0.0.1"
	}
	if cfg.Listen.Port <= 0 || cfg.Listen.Port > 65535 {
		return nil, fmt.Errorf("invalid listen port %d", cfg.Listen.Port)
	}
	if cfg.Proxy.Address == "" {
		cfg.Proxy.Address = "127.0.0.1"
	}
	if cfg.Proxy.Port <= 0 || cfg.Proxy.Port > 65535 {
		return nil, fmt.Errorf("invalid proxy port %d", cfg.Proxy.Port)
	}
	if cfg.Rules.List == "" {
		cfg.Rules.List = "none"
	}
	if cfg.Rules.Final == "" {
		cfg.Rules.Final = "proxy"
	}
	if cfg.Rules.Final != "proxy" && cfg.Rules.Final != "direct" {
		return nil, fmt.Errorf("invalid final route %q", cfg.Rules.Final)
	}
	if cfg.DNS.Proxy == nil {
		cfg.DNS.Proxy = []string{"1.1.1.1:53"}
	}
	return &cfg, nil
}
