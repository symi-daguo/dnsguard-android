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
