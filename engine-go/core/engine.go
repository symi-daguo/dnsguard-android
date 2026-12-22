// Package core wires the filter, routing and stats packages into a real DNS
// server built on AdguardTeam/dnsproxy (Apache-2.0).
//
// The engine keeps a single dnsproxy.Proxy. Per-request routing is done by
// setting DNSContext.CustomUpstreamConfig, which dnsproxy's Resolve honours
// instead of the default upstreams. That way each group keeps its own cache
// and we do not need a second proxy hop or a separate ChinaDNS process.
package core

import (
	"context"
	"fmt"
	"github.com/c2h5oh/datasize"
	"log/slog"
	"net"
	"strings"
	"sync/atomic"
	"time"

	"github.com/AdguardTeam/dnsproxy/proxy"
	"github.com/AdguardTeam/dnsproxy/upstream"
	"github.com/miekg/dns"

	"github.com/symi-daguo/dnsguard-android/engine-go/filter"
	"github.com/symi-daguo/dnsguard-android/engine-go/routing"
	"github.com/symi-daguo/dnsguard-android/engine-go/stats"
	"github.com/symi-daguo/dnsguard-android/engine-go/suffix"
)

// Version is the engine version, kept in sync with the Android app.
const Version = "0.0.1"

// Config is the JSON-friendly engine configuration.
type Config struct {
	Listen           []string `json:"listen"`
	CNUpstreams      []string `json:"cnUpstreams"`
	GFWUpstreams     []string `json:"gfwUpstreams"`
	DefaultUpstreams []string `json:"defaultUpstreams"`
	Fallbacks        []string `json:"fallbacks"`
	Bootstrap        []string `json:"bootstrap"`
	CacheEnabled     bool     `json:"cacheEnabled"`
	CacheSizeBytes   int      `json:"cacheSizeBytes"`
	CacheMinTTL      uint32   `json:"cacheMinTTL"`
	CacheMaxTTL      uint32   `json:"cacheMaxTTL"`
	BlockMode        string   `json:"blockMode"`
	EnableEDNS       bool     `json:"enableEdns"`
	DNSSEC           bool     `json:"dnssec"`
	MaxGoroutines    uint     `json:"maxGoroutines"`
	UpstreamMode     string   `json:"upstreamMode"`
	TimeoutSeconds   int      `json:"timeoutSeconds"`
	RingCapacity     int      `json:"ringCapacity"`
}

// DefaultConfig returns a conservative configuration suitable for a phone.
func DefaultConfig() Config {
	return Config{
		Listen:           []string{"127.0.0.1:5353"},
		CNUpstreams:      []string{"223.5.5.5:53", "119.29.29.29:53"},
		GFWUpstreams:     []string{"https://dns.google/dns-query", "https://cloudflare-dns.com/dns-query"},
		DefaultUpstreams: nil,
		Fallbacks:        []string{"223.5.5.5:53"},
		Bootstrap:        []string{"223.5.5.5:53"},
		CacheEnabled:     true,
		CacheSizeBytes:   4 * 1024 * 1024,
		CacheMinTTL:      60,
		CacheMaxTTL:      3600,
		BlockMode:        "nxdomain",
		EnableEDNS:       false,
		DNSSEC:           false,
		MaxGoroutines:    512,
		UpstreamMode:     "load_balance",
		TimeoutSeconds:   5,
		RingCapacity:     2000,
	}
}

func (c *Config) applyDefaults() {
	d := DefaultConfig()
	if len(c.Listen) == 0 {
		c.Listen = d.Listen
	}
	if len(c.CNUpstreams) == 0 {
		c.CNUpstreams = d.CNUpstreams
	}
	if len(c.DefaultUpstreams) == 0 {
		c.DefaultUpstreams = c.CNUpstreams
	}
	if c.CacheSizeBytes <= 0 {
		c.CacheSizeBytes = d.CacheSizeBytes
	}
	if c.BlockMode == "" {
		c.BlockMode = d.BlockMode
	}
	if c.UpstreamMode == "" {
		c.UpstreamMode = d.UpstreamMode
	}
	if c.TimeoutSeconds <= 0 {
		c.TimeoutSeconds = d.TimeoutSeconds
	}
	if c.RingCapacity <= 0 {
		c.RingCapacity = d.RingCapacity
	}
	if c.MaxGoroutines == 0 {
		c.MaxGoroutines = d.MaxGoroutines
	}
}

// Engine is a running (or startable) DNS filtering server.
type Engine struct {
	cfg       Config
	matcher   atomic.Pointer[filter.Matcher]
	router    atomic.Pointer[routing.Router]
	collector *stats.Collector
	logger    *slog.Logger

	proxy     *proxy.Proxy
	cnCustom  *proxy.CustomUpstreamConfig
	gfwCustom *proxy.CustomUpstreamConfig
}

// New builds an Engine. It does not bind sockets; call Start for that.
func New(cfg Config, logger *slog.Logger) (*Engine, error) {
	cfg.applyDefaults()
	if logger == nil {
		logger = slog.Default()
	}
	e := &Engine{
		cfg:       cfg,
		collector: stats.New(cfg.RingCapacity),
		logger:    logger,
	}
	e.matcher.Store(filter.New())
	e.router.Store(routing.New())

	opts := &upstream.Options{
		Logger:  logger,
		Timeout: time.Duration(cfg.TimeoutSeconds) * time.Second,
	}
	if len(cfg.Bootstrap) > 0 {
		br, err := upstream.NewUpstreamResolver(cfg.Bootstrap[0], opts.Clone())
		if err != nil {
			return nil, fmt.Errorf("bootstrap %q: %w", cfg.Bootstrap[0], err)
		}
		opts.Bootstrap = br
	}

	defaultUC, err := proxy.ParseUpstreamsConfig(cfg.DefaultUpstreams, opts)
	if err != nil {
		return nil, fmt.Errorf("default upstreams: %w", err)
	}

	var fallbackUC *proxy.UpstreamConfig
	if len(cfg.Fallbacks) > 0 {
		fallbackUC, err = proxy.ParseUpstreamsConfig(cfg.Fallbacks, opts.Clone())
		if err != nil {
			return nil, fmt.Errorf("fallbacks: %w", err)
		}
	}

	if len(cfg.CNUpstreams) > 0 {
		uc, err := proxy.ParseUpstreamsConfig(cfg.CNUpstreams, opts.Clone())
		if err != nil {
			return nil, fmt.Errorf("cn upstreams: %w", err)
		}
		e.cnCustom = proxy.NewCustomUpstreamConfig(uc, cfg.CacheEnabled, datasize.ByteSize(cfg.CacheSizeBytes), cfg.EnableEDNS)
	}
	if len(cfg.GFWUpstreams) > 0 {
		uc, err := proxy.ParseUpstreamsConfig(cfg.GFWUpstreams, opts.Clone())
		if err != nil {
			return nil, fmt.Errorf("gfw upstreams: %w", err)
		}
		e.gfwCustom = proxy.NewCustomUpstreamConfig(uc, cfg.CacheEnabled, datasize.ByteSize(cfg.CacheSizeBytes), cfg.EnableEDNS)
	}

	udpAddrs, tcpAddrs, err := listenAddrs(cfg.Listen)
	if err != nil {
		return nil, err
	}

	mode := proxy.UpstreamModeLoadBalance
	switch cfg.UpstreamMode {
	case "parallel":
		mode = proxy.UpstreamModeParallel
	case "fastest_addr":
		mode = proxy.UpstreamModeFastestAddr
	}

	p, err := proxy.New(&proxy.Config{
		Logger:                 logger,
		RequestHandler:         e,
		UpstreamConfig:         defaultUC,
		Fallbacks:              fallbackUC,
		UDPListenAddr:          udpAddrs,
		TCPListenAddr:          tcpAddrs,
		CacheEnabled:           cfg.CacheEnabled,
		CacheSizeBytes:         datasize.ByteSize(cfg.CacheSizeBytes),
		CacheMinTTL:            cfg.CacheMinTTL,
		CacheMaxTTL:            cfg.CacheMaxTTL,
		DNSSECEnabled:          cfg.DNSSEC,
		EnableEDNSClientSubnet: cfg.EnableEDNS,
		MaxGoroutines:          cfg.MaxGoroutines,
		UpstreamMode:           mode,
		RefuseAny:              true,
	})
	if err != nil {
		return nil, fmt.Errorf("proxy.New: %w", err)
	}
	e.proxy = p
	return e, nil
}

func listenAddrs(specs []string) (udp []*net.UDPAddr, tcp []*net.TCPAddr, err error) {
	for _, spec := range specs {
		host, port, err := net.SplitHostPort(spec)
		if err != nil {
			return nil, nil, fmt.Errorf("listen %q: %w", spec, err)
		}
		if host == "" {
			host = "0.0.0.0"
		}
		u, err := net.ResolveUDPAddr("udp", net.JoinHostPort(host, port))
		if err != nil {
			return nil, nil, fmt.Errorf("resolve udp %q: %w", spec, err)
		}
		t, err := net.ResolveTCPAddr("tcp", net.JoinHostPort(host, port))
		if err != nil {
			return nil, nil, fmt.Errorf("resolve tcp %q: %w", spec, err)
		}
		udp = append(udp, u)
		tcp = append(tcp, t)
	}
	return udp, tcp, nil
}

// Start binds the listeners and begins serving.
func (e *Engine) Start(ctx context.Context) error {
	if err := e.proxy.Start(ctx); err != nil {
		return fmt.Errorf("start: %w", err)
	}
	return nil
}

// Shutdown stops serving and releases upstreams.
func (e *Engine) Shutdown(ctx context.Context) error {
	return e.proxy.Shutdown(ctx)
}

// Addrs returns the effective UDP listen addresses (useful with port 0).
func (e *Engine) Addrs() []string {
	var out []string
	for _, a := range e.proxy.Addrs(proxy.ProtoUDP) {
		out = append(out, a.String())
	}
	return out
}

// TCPAddrs returns the effective TCP listen addresses. With port 0 the TCP
// port differs from the UDP port, so callers must not assume they match.
func (e *Engine) TCPAddrs() []string {
	var out []string
	for _, a := range e.proxy.Addrs(proxy.ProtoTCP) {
		out = append(out, a.String())
	}
	return out
}

// SetMatcher atomically publishes a new rule set.
func (e *Engine) SetMatcher(m *filter.Matcher) {
	if m != nil {
		e.matcher.Store(m)
	}
}

// SetRouter atomically publishes new routing lists.
func (e *Engine) SetRouter(r *routing.Router) {
	if r != nil {
		e.router.Store(r)
	}
}

// Collector exposes the stats collector.
func (e *Engine) Collector() *stats.Collector { return e.collector }

// ServeDNS implements proxy.Handler.
func (e *Engine) ServeDNS(ctx context.Context, p *proxy.Proxy, dctx *proxy.DNSContext) error {
	if dctx.Req == nil || len(dctx.Req.Question) == 0 {
		return proxy.DefaultHandler{}.ServeDNS(ctx, p, dctx)
	}
	start := time.Now()
	q := dctx.Req.Question[0]
	domain := suffix.Normalize(q.Name)
	client := ""
	if dctx.Addr.IsValid() {
		client = dctx.Addr.Addr().String()
	}

	if e.matcher.Load().MatchType(domain, q.Qtype) == filter.Block {
		dctx.Res = blockReply(dctx.Req, e.cfg.BlockMode)
		e.collector.Record(stats.Entry{
			Client:     client,
			Domain:     domain,
			QType:      dns.TypeToString[q.Qtype],
			Action:     "block",
			Route:      "-",
			DurationMS: elapsedMS(start),
		})
		return nil
	}

	route := e.router.Load().Route(domain)
	switch route {
	case routing.GFW:
		if e.gfwCustom != nil {
			dctx.CustomUpstreamConfig = e.gfwCustom
		}
	case routing.CN:
		if e.cnCustom != nil {
			dctx.CustomUpstreamConfig = e.cnCustom
		}
	}

	err := p.Resolve(ctx, dctx)

	entry := stats.Entry{
		Client:     client,
		Domain:     domain,
		QType:      dns.TypeToString[q.Qtype],
		Action:     "allow",
		Route:      route.String(),
		DurationMS: elapsedMS(start),
	}
	if dctx.Upstream != nil {
		entry.Upstream = dctx.Upstream.Address()
	}
	if qs := dctx.QueryStatistics(); qs != nil {
		for _, u := range qs.Main() {
			if u != nil && u.IsCached {
				entry.Cached = true
			}
		}
	}
	if err != nil {
		entry.Error = err.Error()
	}
	e.collector.Record(entry)
	return err
}

func elapsedMS(start time.Time) float64 {
	return float64(time.Since(start).Microseconds()) / 1000.0
}

func blockReply(req *dns.Msg, mode string) *dns.Msg {
	m := new(dns.Msg)
	m.SetReply(req)
	m.Authoritative = true
	m.RecursionAvailable = true
	q := req.Question[0]

	if strings.EqualFold(mode, "zero") {
		switch q.Qtype {
		case dns.TypeA:
			m.Answer = append(m.Answer, &dns.A{
				Hdr: dns.RR_Header{Name: q.Name, Rrtype: dns.TypeA, Class: dns.ClassINET, Ttl: 60},
				A:   net.IPv4zero,
			})
			return m
		case dns.TypeAAAA:
			m.Answer = append(m.Answer, &dns.AAAA{
				Hdr:  dns.RR_Header{Name: q.Name, Rrtype: dns.TypeAAAA, Class: dns.ClassINET, Ttl: 60},
				AAAA: net.IPv6zero,
			})
			return m
		}
	}
	m.Rcode = dns.RcodeNameError
	return m
}
