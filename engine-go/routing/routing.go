// Package routing decides which upstream group a domain should use.
//
// Two lists drive the decision: a GFW list (domains that must go to the
// overseas group) and a CHN list (domains that stay on the domestic group).
// GFW wins over CHN; anything unlisted falls back to the default group.
package routing

import (
	"strings"

	"github.com/symi-daguo/dnsguard-android/engine-go/suffix"
)

// Route is the upstream group selected for a domain.
type Route uint8

// Possible routes.
const (
	Default Route = iota
	CN
	GFW
)

func (r Route) String() string {
	switch r {
	case CN:
		return "cn"
	case GFW:
		return "gfw"
	default:
		return "default"
	}
}

// Router holds the two suffix sets.
type Router struct {
	cn  *suffix.Set
	gfw *suffix.Set
}

// New returns an empty Router.
func New() *Router {
	return &Router{cn: suffix.New(), gfw: suffix.New()}
}

// LoadCN adds domestic domains and returns the number of new entries.
func (r *Router) LoadCN(text string) int { return load(r.cn, text) }

// LoadGFW adds overseas domains and returns the number of new entries.
func (r *Router) LoadGFW(text string) int { return load(r.gfw, text) }

// ReplaceCN swaps the domestic list.
func (r *Router) ReplaceCN(text string) int {
	r.cn = suffix.New()
	return load(r.cn, text)
}

// ReplaceGFW swaps the overseas list.
func (r *Router) ReplaceGFW(text string) int {
	r.gfw = suffix.New()
	return load(r.gfw, text)
}

// Route returns the group for domain.
func (r *Router) Route(domain string) Route {
	switch {
	case r.gfw.Contains(domain):
		return GFW
	case r.cn.Contains(domain):
		return CN
	default:
		return Default
	}
}

// Counts returns the sizes of both lists.
func (r *Router) Counts() (cn, gfw int) { return r.cn.Len(), r.gfw.Len() }

func load(s *suffix.Set, text string) int {
	n := 0
	for _, raw := range strings.Split(text, "\n") {
		line := strings.TrimSpace(raw)
		if line == "" {
			continue
		}
		switch line[0] {
		case '!', '#', '[':
			continue
		}
		line = strings.TrimPrefix(line, "@@")
		line = strings.TrimPrefix(line, "||")
		if i := strings.IndexAny(line, "^/$"); i >= 0 {
			line = line[:i]
		}
		if s.Add(line) {
			n++
		}
	}
	return n
}
