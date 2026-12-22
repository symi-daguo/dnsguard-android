package filter

import "testing"

func TestHostsStyleRules(t *testing.T) {
	m := New()
	added := m.Load(`
# comment
0.0.0.0 ads.example.com
127.0.0.1 tracker.example.net
::1 ipv6.example.org
0.0.0.0 localhost
`)
	if added != 3 {
		t.Fatalf("added = %d, want 3 (localhost must be skipped)", added)
	}
	if m.Match("ads.example.com") != Block {
		t.Error("ads.example.com should be blocked")
	}
	if m.Match("sub.ads.example.com") != Block {
		t.Error("sub.ads.example.com should be blocked")
	}
	if m.Match("example.com") != None {
		t.Error("example.com should not be blocked")
	}
}

func TestAdGuardStyleRules(t *testing.T) {
	m := New()
	m.Load(`
[Adblock Plus 2.0]
! title
||ads.example.com^
||track.example.net^$important
@@||allow.example.com^
||foo.example.org^$client=192.168.1.1
|https://url-rule.example.com/banner.js
`)
	if m.Match("ads.example.com") != Block {
		t.Error("||ads.example.com^ should block")
	}
	if m.Match("x.ads.example.com") != Block {
		t.Error("subdomain should block")
	}
	if m.Match("allow.example.com") != Allow {
		t.Error("@@ rule should allow")
	}
	if m.Match("foo.example.org") != None {
		t.Error("$client modifier is unsupported and must be skipped")
	}
	if m.Match("url-rule.example.com") != None {
		t.Error("URL rules are unsupported and must be skipped")
	}
}

func TestAllowOverridesBlock(t *testing.T) {
	m := New()
	m.Load("||example.com^\n@@||good.example.com^\n")
	if m.Match("bad.example.com") != Block {
		t.Error("bad.example.com should be blocked")
	}
	if m.Match("good.example.com") != Allow {
		t.Error("good.example.com should be allowed")
	}
	if m.Match("deep.good.example.com") != Allow {
		t.Error("subdomain of allowed host should be allowed")
	}
}

func TestImportantOverridesAllow(t *testing.T) {
	m := New()
	m.Load("@@||example.com^\n||ads.example.com^$important\n")
	if m.Match("ads.example.com") != Block {
		t.Error("$important must override the whitelist")
	}
	if m.Match("www.example.com") != Allow {
		t.Error("non-important part stays allowed")
	}
}

func TestBareDomainLine(t *testing.T) {
	m := New()
	if n := m.Load("ads.example.com\n"); n != 1 {
		t.Fatalf("added = %d, want 1", n)
	}
	if m.Match("ads.example.com") != Block {
		t.Error("bare domain should block")
	}
}

func TestReloadReplacesRules(t *testing.T) {
	m := New()
	m.Load("||old.example.com^")
	m.Replace("||new.example.com^")
	if m.Match("old.example.com") != None {
		t.Error("old rule must be gone after Replace")
	}
	if m.Match("new.example.com") != Block {
		t.Error("new rule must apply")
	}
}

func TestDnstypeModifier(t *testing.T) {
	m := New()
	n := m.Load("||ads.example.com^$dnstype=HTTPS")
	if n != 1 {
		t.Fatalf("want 1 rule, got %d", n)
	}
	// Only HTTPS (65) is blocked; A must pass.
	if got := m.MatchType("ads.example.com", 65); got != Block {
		t.Fatalf("HTTPS should be blocked, got %v", got)
	}
	if got := m.MatchType("ads.example.com", 1); got != None {
		t.Fatalf("A should not match a dnstype=HTTPS rule, got %v", got)
	}
	if got := m.Match("ads.example.com"); got != None {
		t.Fatalf("Match() without qtype must ignore typed rules, got %v", got)
	}
}

func TestDenyallowModifier(t *testing.T) {
	m := New()
	n := m.Load("||example.com^$denyallow=cdn.example.com")
	if n != 1 {
		t.Fatalf("want 1 rule, got %d", n)
	}
	if got := m.Match("ads.example.com"); got != Block {
		t.Fatalf("ads.example.com should block, got %v", got)
	}
	if got := m.Match("cdn.example.com"); got != Allow {
		t.Fatalf("cdn.example.com is denyallow-exempt, got %v", got)
	}
}

func TestUnsupportedModifierSkipsWholeRule(t *testing.T) {
	m := New()
	// $client is still unsupported: the rule must be skipped, not half-applied.
	if n := m.Load("||ads.example.com^$client=192.168.1.9"); n != 0 {
		t.Fatalf("rule with unsupported modifier must be skipped, got %d", n)
	}
}
