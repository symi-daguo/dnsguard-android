package routing

import "testing"

func TestRoutePriority(t *testing.T) {
	r := New()
	r.LoadCN("cn\nbaidu.com\nqq.com")
	r.LoadGFW("google.com\nyoutube.com")

	cases := map[string]Route{
		"www.baidu.com":   CN,
		"baidu.com":       CN,
		"www.google.com":  GFW,
		"google.com":      GFW,
		"example.org":     Default,
		"www.qq.com":      CN,
	}
	for domain, want := range cases {
		if got := r.Route(domain); got != want {
			t.Errorf("Route(%q) = %v, want %v", domain, got, want)
		}
	}
}

func TestGFWWinsOverCN(t *testing.T) {
	r := New()
	r.LoadCN("example.com")
	r.LoadGFW("example.com")
	if r.Route("example.com") != GFW {
		t.Fatal("gfwlist must take priority over chnlist")
	}
}

func TestLoadAcceptsAdGuardAndComments(t *testing.T) {
	r := New()
	n := r.LoadGFW("# comment\n! another\n||google.com^\n\nyoutube.com\n")
	if n != 2 {
		t.Fatalf("loaded = %d, want 2", n)
	}
	if r.Route("www.google.com") != GFW {
		t.Error("||google.com^ should be routed to GFW")
	}
}

func TestEmptyListsRouteDefault(t *testing.T) {
	r := New()
	if r.Route("anything.com") != Default {
		t.Fatal("empty lists must yield Default")
	}
}
