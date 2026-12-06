package suffix

import "testing"

func TestSetMatchesDomainAndSubdomains(t *testing.T) {
	s := New()
	s.Add("example.com")

	cases := map[string]bool{
		"example.com":     true,
		"www.example.com": true,
		"a.b.example.com": true,
		"EXAMPLE.COM":     true,
		"example.com.":    true,
		"notexample.com":  false,
		"example.com.evil.net": false,
		"com":                  false,
		"":                     false,
	}
	for domain, want := range cases {
		if got := s.Contains(domain); got != want {
			t.Errorf("Contains(%q) = %v, want %v", domain, got, want)
		}
	}
}

func TestSetLenAndDedup(t *testing.T) {
	s := New()
	s.Add("example.com")
	s.Add("example.com")
	s.Add("www.example.com")
	if s.Len() != 2 {
		t.Fatalf("Len() = %d, want 2", s.Len())
	}
}

func TestSetAddReturnsWhetherNew(t *testing.T) {
	s := New()
	if !s.Add("example.com") {
		t.Fatal("first Add should report true")
	}
	if s.Add("example.com") {
		t.Fatal("duplicate Add should report false")
	}
}

func TestSetIgnoresInvalid(t *testing.T) {
	s := New()
	for _, line := range []string{"", "   ", "!!comment", "http://x.com/", "a b.com"} {
		if s.Add(line) {
			t.Errorf("Add(%q) should be rejected", line)
		}
	}
	if s.Len() != 0 {
		t.Fatalf("Len() = %d, want 0", s.Len())
	}
}
