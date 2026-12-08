// Package stats collects query counters, a bounded ring buffer of recent
// queries and per-client aggregates. Everything stays in memory; the Android
// layer decides what to persist.
package stats

import (
	"sort"
	"sync"
	"time"
)

// Entry is one resolved (or blocked) query.
type Entry struct {
	Time       int64   `json:"time"`
	Client     string  `json:"client"`
	Domain     string  `json:"domain"`
	QType      string  `json:"qtype"`
	Action     string  `json:"action"`
	Route      string  `json:"route"`
	Upstream   string  `json:"upstream"`
	DurationMS float64 `json:"durationMs"`
	Cached     bool    `json:"cached"`
	Error      string  `json:"error,omitempty"`
}

// Counters are lifetime totals since the engine started.
type Counters struct {
	Total        uint64 `json:"total"`
	Blocked      uint64 `json:"blocked"`
	Allowed      uint64 `json:"allowed"`
	CN           uint64 `json:"cn"`
	GFW          uint64 `json:"gfw"`
	DefaultRoute uint64 `json:"defaultRoute"`
	Cached       uint64 `json:"cached"`
	Errors       uint64 `json:"errors"`
}

// ClientStat aggregates queries per client address.
type ClientStat struct {
	Client   string `json:"client"`
	Queries  uint64 `json:"queries"`
	Blocked  uint64 `json:"blocked"`
	LastSeen int64  `json:"lastSeen"`
}

// maxClients caps the per-client aggregate map so a busy LAN cannot grow it without bound.
const maxClients = 256

// Collector is safe for concurrent use.
type Collector struct {
	mu       sync.Mutex
	capacity int
	ring     []Entry
	head     int
	count    int
	counters Counters
	clients  map[string]*ClientStat
}

// New returns a Collector keeping at most capacity recent entries.
func New(capacity int) *Collector {
	if capacity < 1 {
		capacity = 1
	}
	return &Collector{
		capacity: capacity,
		ring:     make([]Entry, capacity),
		clients:  make(map[string]*ClientStat),
	}
}

// Record stores one query.
func (c *Collector) Record(e Entry) {
	if e.Time == 0 {
		e.Time = time.Now().UnixMilli()
	}
	c.mu.Lock()
	defer c.mu.Unlock()

	c.counters.Total++
	switch e.Action {
	case "block":
		c.counters.Blocked++
	default:
		c.counters.Allowed++
	}
	switch e.Route {
	case "cn":
		c.counters.CN++
	case "gfw":
		c.counters.GFW++
	default:
		c.counters.DefaultRoute++
	}
	if e.Cached {
		c.counters.Cached++
	}
	if e.Error != "" {
		c.counters.Errors++
	}

	c.ring[c.head] = e
	c.head = (c.head + 1) % c.capacity
	if c.count < c.capacity {
		c.count++
	}

	if e.Client != "" {
		cl, ok := c.clients[e.Client]
		if !ok {
			// Bound the map: a LAN-facing engine can observe many source addresses, and
			// an unbounded map is a slow memory leak. Evict the least recently seen.
			if len(c.clients) >= maxClients {
				oldestKey, oldestSeen := "", int64(1)<<62
				for k, v := range c.clients {
					if v.LastSeen < oldestSeen {
						oldestKey, oldestSeen = k, v.LastSeen
					}
				}
				delete(c.clients, oldestKey)
			}
			cl = &ClientStat{Client: e.Client}
			c.clients[e.Client] = cl
		}
		cl.Queries++
		if e.Action == "block" {
			cl.Blocked++
		}
		cl.LastSeen = e.Time
	}
}

// Counters returns a snapshot of the totals.
func (c *Collector) Counters() Counters {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.counters
}

// Recent returns up to limit entries, newest first.
func (c *Collector) Recent(limit int) []Entry {
	c.mu.Lock()
	defer c.mu.Unlock()
	if limit <= 0 || c.count == 0 {
		return nil
	}
	if limit > c.count {
		limit = c.count
	}
	out := make([]Entry, 0, limit)
	for i := 0; i < limit; i++ {
		idx := (c.head - 1 - i + 2*c.capacity) % c.capacity
		out = append(out, c.ring[idx])
	}
	return out
}

// Clients returns per-client aggregates, busiest first.
func (c *Collector) Clients() []ClientStat {
	c.mu.Lock()
	defer c.mu.Unlock()
	out := make([]ClientStat, 0, len(c.clients))
	for _, cl := range c.clients {
		out = append(out, *cl)
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].Queries == out[j].Queries {
			return out[i].Client < out[j].Client
		}
		return out[i].Queries > out[j].Queries
	})
	return out
}

// Reset clears counters, ring buffer and client aggregates.
func (c *Collector) Reset() {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.counters = Counters{}
	c.head = 0
	c.count = 0
	c.clients = make(map[string]*ClientStat)
}
