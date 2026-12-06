package core

import (
	"context"
	"net"
	"testing"
	"time"

	"github.com/miekg/dns"

	"github.com/symi-daguo/dnsguard-android/engine-go/filter"
	"github.com/symi-daguo/dnsguard-android/engine-go/routing"
)

// startFakeDNS runs a UDP DNS server that answers every A query with ip.
func startFakeDNS(t *testing.T, ip string) string {
	t.Helper()
	pc, err := net.ListenPacket("udp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	srv := &dns.Server{
		PacketConn: pc,
		Handler: dns.HandlerFunc(func(w dns.ResponseWriter, r *dns.Msg) {
			m := new(dns.Msg)
			m.SetReply(r)
			if len(r.Question) > 0 && r.Question[0].Qtype == dns.TypeA {
				m.Answer = append(m.Answer, &dns.A{
					Hdr: dns.RR_Header{
						Name: r.Question[0].Name, Rrtype: dns.TypeA,
						Class: dns.ClassINET, Ttl: 60,
					},
					A: net.ParseIP(ip),
				})
			}
			_ = w.WriteMsg(m)
		}),
	}
	go func() { _ = srv.ActivateAndServe() }()
	t.Cleanup(func() { _ = srv.Shutdown() })
	return pc.LocalAddr().String()
}

func query(t *testing.T, server, name string, qtype uint16) *dns.Msg {
	t.Helper()
	c := &dns.Client{Timeout: 5 * time.Second}
	m := new(dns.Msg)
	m.SetQuestion(dns.Fqdn(name), qtype)
	res, _, err := c.Exchange(m, server)
	if err != nil {
		t.Fatalf("exchange %s: %v", name, err)
	}
	return res
}

func newTestEngine(t *testing.T, blockMode string) (*Engine, string) {
	t.Helper()
	cn := startFakeDNS(t, "10.0.0.1")
	gfw := startFakeDNS(t, "10.0.0.2")

	cfg := DefaultConfig()
	cfg.Listen = []string{"127.0.0.1:0"}
	cfg.CNUpstreams = []string{cn}
	cfg.GFWUpstreams = []string{gfw}
	cfg.DefaultUpstreams = []string{cn}
	cfg.Fallbacks = nil
	cfg.Bootstrap = nil
	cfg.CacheEnabled = false
	cfg.BlockMode = blockMode

	e, err := New(cfg, nil)
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	m := filter.New()
	m.Load("||blocked.test^")
	e.SetMatcher(m)
	r := routing.New()
	r.LoadCN("cn.test")
	r.LoadGFW("gfw.test")
	e.SetRouter(r)

	if err := e.Start(context.Background()); err != nil {
		t.Fatalf("Start: %v", err)
	}
	t.Cleanup(func() { _ = e.Shutdown(context.Background()) })

	addrs := e.Addrs()
	if len(addrs) == 0 {
		t.Fatal("no listen address")
	}
	return e, addrs[0]
}

func TestBlockedDomainReturnsNXDOMAIN(t *testing.T) {
	_, addr := newTestEngine(t, "nxdomain")
	res := query(t, addr, "blocked.test", dns.TypeA)
	if res.Rcode != dns.RcodeNameError {
		t.Fatalf("rcode = %s, want NXDOMAIN", dns.RcodeToString[res.Rcode])
	}
	if len(res.Answer) != 0 {
		t.Fatalf("blocked answer must be empty, got %v", res.Answer)
	}
}

func TestBlockModeZero(t *testing.T) {
	_, addr := newTestEngine(t, "zero")
	res := query(t, addr, "blocked.test", dns.TypeA)
	if res.Rcode != dns.RcodeSuccess || len(res.Answer) != 1 {
		t.Fatalf("want one A record, got rcode=%s answers=%d", dns.RcodeToString[res.Rcode], len(res.Answer))
	}
	a, ok := res.Answer[0].(*dns.A)
	if !ok || !a.A.Equal(net.IPv4zero) {
		t.Fatalf("want 0.0.0.0, got %v", res.Answer[0])
	}
}

func TestRoutingSelectsUpstreamGroup(t *testing.T) {
	e, addr := newTestEngine(t, "nxdomain")

	cases := []struct {
		name   string
		wantIP string
	}{
		{"cn.test", "10.0.0.1"},
		{"gfw.test", "10.0.0.2"},
		{"unlisted.test", "10.0.0.1"},
	}
	for _, tc := range cases {
		res := query(t, addr, tc.name, dns.TypeA)
		if res.Rcode != dns.RcodeSuccess || len(res.Answer) != 1 {
			t.Fatalf("%s: rcode=%s answers=%d", tc.name, dns.RcodeToString[res.Rcode], len(res.Answer))
		}
		a := res.Answer[0].(*dns.A)
		if a.A.String() != tc.wantIP {
			t.Errorf("%s resolved to %s, want %s (wrong upstream group)", tc.name, a.A, tc.wantIP)
		}
	}

	c := e.Collector().Counters()
	if c.Blocked != 0 {
		t.Errorf("Blocked = %d, want 0", c.Blocked)
	}
	if c.GFW != 1 {
		t.Errorf("GFW = %d, want 1", c.GFW)
	}
	if c.CN != 1 {
		t.Errorf("CN = %d, want 1", c.CN)
	}
	if c.DefaultRoute != 1 {
		t.Errorf("DefaultRoute = %d, want 1", c.DefaultRoute)
	}
}

func TestStatsRecordBlockedAndAllowed(t *testing.T) {
	e, addr := newTestEngine(t, "nxdomain")
	query(t, addr, "blocked.test", dns.TypeA)
	query(t, addr, "cn.test", dns.TypeA)

	c := e.Collector().Counters()
	if c.Total != 2 || c.Blocked != 1 || c.Allowed != 1 {
		t.Fatalf("counters = %+v, want total 2 / blocked 1 / allowed 1", c)
	}
	recent := e.Collector().Recent(10)
	if len(recent) != 2 {
		t.Fatalf("recent = %d, want 2", len(recent))
	}
	if recent[0].Domain != "cn.test" || recent[0].Action != "allow" {
		t.Errorf("newest entry = %+v", recent[0])
	}
	if recent[1].Action != "block" {
		t.Errorf("oldest entry = %+v", recent[1])
	}
}

func TestSubdomainOfBlockedDomainIsBlocked(t *testing.T) {
	_, addr := newTestEngine(t, "nxdomain")
	res := query(t, addr, "deep.sub.blocked.test", dns.TypeA)
	if res.Rcode != dns.RcodeNameError {
		t.Fatalf("subdomain should be blocked, rcode=%s", dns.RcodeToString[res.Rcode])
	}
}

func TestTCPListenerWorks(t *testing.T) {
	e, _ := newTestEngine(t, "nxdomain")
	tcpAddrs := e.TCPAddrs()
	if len(tcpAddrs) == 0 {
		t.Fatal("no TCP listen address")
	}
	c := &dns.Client{Net: "tcp", Timeout: 5 * time.Second}
	m := new(dns.Msg)
	m.SetQuestion("cn.test.", dns.TypeA)
	res, _, err := c.Exchange(m, tcpAddrs[0])
	if err != nil {
		t.Fatalf("tcp exchange: %v", err)
	}
	if res.Rcode != dns.RcodeSuccess || len(res.Answer) != 1 {
		t.Fatalf("tcp answer wrong: %v", res)
	}
}
