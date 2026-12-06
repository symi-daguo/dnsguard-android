package stats

import "testing"

func TestCounters(t *testing.T) {
	c := New(10)
	c.Record(Entry{Domain: "a.com", Action: "block"})
	c.Record(Entry{Domain: "b.com", Action: "allow", Route: "cn"})
	c.Record(Entry{Domain: "c.com", Action: "allow", Route: "gfw", Cached: true})

	s := c.Counters()
	if s.Total != 3 {
		t.Errorf("Total = %d, want 3", s.Total)
	}
	if s.Blocked != 1 {
		t.Errorf("Blocked = %d, want 1", s.Blocked)
	}
	if s.CN != 1 || s.GFW != 1 {
		t.Errorf("CN/GFW = %d/%d, want 1/1", s.CN, s.GFW)
	}
	if s.Cached != 1 {
		t.Errorf("Cached = %d, want 1", s.Cached)
	}
}

func TestRingBufferKeepsMostRecent(t *testing.T) {
	c := New(2)
	c.Record(Entry{Domain: "1.com"})
	c.Record(Entry{Domain: "2.com"})
	c.Record(Entry{Domain: "3.com"})

	got := c.Recent(10)
	if len(got) != 2 {
		t.Fatalf("len = %d, want 2", len(got))
	}
	if got[0].Domain != "3.com" || got[1].Domain != "2.com" {
		t.Fatalf("order = %s,%s; want newest first 3.com,2.com", got[0].Domain, got[1].Domain)
	}
}

func TestRecentRespectsLimit(t *testing.T) {
	c := New(10)
	for i := 0; i < 5; i++ {
		c.Record(Entry{Domain: "x.com"})
	}
	if len(c.Recent(3)) != 3 {
		t.Fatal("Recent(3) must return 3 entries")
	}
	if len(c.Recent(0)) != 0 {
		t.Fatal("Recent(0) must return none")
	}
}

func TestClientAggregation(t *testing.T) {
	c := New(10)
	c.Record(Entry{Client: "192.168.1.5", Action: "block"})
	c.Record(Entry{Client: "192.168.1.5", Action: "allow"})
	c.Record(Entry{Client: "192.168.1.6", Action: "allow"})

	clients := c.Clients()
	if len(clients) != 2 {
		t.Fatalf("clients = %d, want 2", len(clients))
	}
	for _, cl := range clients {
		if cl.Client == "192.168.1.5" && (cl.Queries != 2 || cl.Blocked != 1) {
			t.Fatalf("aggregate wrong: %+v", cl)
		}
	}
}
