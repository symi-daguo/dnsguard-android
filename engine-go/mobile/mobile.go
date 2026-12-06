// Package mobile is the gomobile bind surface consumed by the Android app.
//
// Only types supported by gomobile are exposed (string, int, bool, error).
// Complex payloads travel as JSON strings so the Kotlin side can decode them
// with kotlinx.serialization.
//
// Build:
//
//	gomobile bind -target=android/arm64 -androidapi 26 -o engine.aar ./mobile
package mobile

import (
	"context"
	"encoding/json"
	"sync"

	"github.com/symi-daguo/dnsguard-android/engine-go/core"
	"github.com/symi-daguo/dnsguard-android/engine-go/filter"
	"github.com/symi-daguo/dnsguard-android/engine-go/routing"
)

var (
	mu       sync.Mutex
	eng      *core.Engine
	rulesTxt string
	cnTxt    string
	gfwTxt   string
)

// Version returns the engine version.
func Version() string { return core.Version }

// DefaultConfigJson returns the built-in default configuration as JSON.
func DefaultConfigJson() string {
	b, _ := json.Marshal(core.DefaultConfig())
	return string(b)
}

// Start parses configJSON, builds the engine and starts serving. Calling it
// while already running returns an error; call Stop first.
func Start(configJSON string) error {
	mu.Lock()
	defer mu.Unlock()
	if eng != nil {
		return errAlreadyRunning
	}
	cfg := core.DefaultConfig()
	if configJSON != "" {
		if err := json.Unmarshal([]byte(configJSON), &cfg); err != nil {
			return err
		}
	}
	e, err := core.New(cfg, nil)
	if err != nil {
		return err
	}
	applyLists(e)
	if err := e.Start(context.Background()); err != nil {
		return err
	}
	eng = e
	return nil
}

// Stop shuts the engine down. It is safe to call when not running.
func Stop() error {
	mu.Lock()
	defer mu.Unlock()
	if eng == nil {
		return nil
	}
	err := eng.Shutdown(context.Background())
	eng = nil
	return err
}

// IsRunning reports whether the engine is serving.
func IsRunning() bool {
	mu.Lock()
	defer mu.Unlock()
	return eng != nil
}

// ListenAddrs returns the effective UDP addresses as a JSON array.
func ListenAddrs() string {
	mu.Lock()
	defer mu.Unlock()
	if eng == nil {
		return "[]"
	}
	b, _ := json.Marshal(eng.Addrs())
	return string(b)
}

// TcpListenAddrs returns the effective TCP addresses as a JSON array.
func TcpListenAddrs() string {
	mu.Lock()
	defer mu.Unlock()
	if eng == nil {
		return "[]"
	}
	b, _ := json.Marshal(eng.TCPAddrs())
	return string(b)
}

// SetRules replaces the whole rule set and returns the number of accepted
// entries. The text is kept so a later Start re-applies it.
func SetRules(text string) int {
	mu.Lock()
	defer mu.Unlock()
	rulesTxt = text
	m := filter.New()
	n := m.Load(text)
	if eng != nil {
		eng.SetMatcher(m)
	}
	return n
}

// SetRoutingLists replaces both routing lists and returns {"cn":n,"gfw":m}.
func SetRoutingLists(cnText, gfwText string) string {
	mu.Lock()
	defer mu.Unlock()
	cnTxt, gfwTxt = cnText, gfwText
	r := routing.New()
	cn := r.LoadCN(cnText)
	gfw := r.LoadGFW(gfwText)
	if eng != nil {
		eng.SetRouter(r)
	}
	b, _ := json.Marshal(map[string]int{"cn": cn, "gfw": gfw})
	return string(b)
}

// RuleCount returns the number of accepted filter entries.
func RuleCount() int {
	mu.Lock()
	defer mu.Unlock()
	m := filter.New()
	return m.Load(rulesTxt)
}

// StatsJson returns lifetime counters.
func StatsJson() string {
	mu.Lock()
	defer mu.Unlock()
	if eng == nil {
		return "{}"
	}
	b, _ := json.Marshal(eng.Collector().Counters())
	return string(b)
}

// RecentJson returns up to limit recent queries, newest first.
func RecentJson(limit int) string {
	mu.Lock()
	defer mu.Unlock()
	if eng == nil {
		return "[]"
	}
	b, _ := json.Marshal(eng.Collector().Recent(limit))
	return string(b)
}

// ClientsJson returns per-client aggregates, busiest first.
func ClientsJson() string {
	mu.Lock()
	defer mu.Unlock()
	if eng == nil {
		return "[]"
	}
	b, _ := json.Marshal(eng.Collector().Clients())
	return string(b)
}

// ResetStats clears counters and the recent-query buffer.
func ResetStats() {
	mu.Lock()
	defer mu.Unlock()
	if eng != nil {
		eng.Collector().Reset()
	}
}

func applyLists(e *core.Engine) {
	m := filter.New()
	m.Load(rulesTxt)
	e.SetMatcher(m)
	r := routing.New()
	r.LoadCN(cnTxt)
	r.LoadGFW(gfwTxt)
	e.SetRouter(r)
}

type constError string

func (e constError) Error() string { return string(e) }

const errAlreadyRunning = constError("engine already running")
