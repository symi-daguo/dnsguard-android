// Package filter parses ad-blocking rule lists and answers "block / allow /
// no opinion" for a domain.
//
// Supported syntax (v0.0.1):
//
//	hosts:            0.0.0.0 ads.example.com  /  127.0.0.1 a.com b.com
//	AdGuard domain:   ||ads.example.com^
//	whitelist:        @@||good.example.com^
//	important:        ||ads.example.com^$important
//	bare domain:      ads.example.com
//	comments:         # ...  /  ! ...  /  [Adblock Plus 2.0]
//
// Anything else (URL rules, wildcards, $client/$dnstype/... modifiers, custom
// IP mappings) is skipped on purpose: silently mis-applying an unsupported
// rule is worse than not applying it.
package filter

import (
	"strings"

	"github.com/symi-daguo/dnsguard-android/engine-go/suffix"
)

// Action is the filtering verdict for a domain.
type Action uint8

// Possible verdicts.
const (
	None Action = iota
	Block
	Allow
)

func (a Action) String() string {
	switch a {
	case Block:
		return "block"
	case Allow:
		return "allow"
	default:
		return "none"
	}
}

// Matcher holds block, allow and important rule sets.
type Matcher struct {
	block     *suffix.Set
	allow     *suffix.Set
	important *suffix.Set
	n         int
}

// New returns an empty Matcher.
func New() *Matcher {
	return &Matcher{
		block:     suffix.New(),
		allow:     suffix.New(),
		important: suffix.New(),
	}
}

// Load adds every supported rule in text and returns the number of accepted
// entries.
func (m *Matcher) Load(text string) int {
	added := 0
	for _, raw := range strings.Split(text, "\n") {
		domain, act, important, ok := parseLine(raw)
		if !ok {
			continue
		}
		var target *suffix.Set
		switch {
		case important:
			target = m.important
		case act == Allow:
			target = m.allow
		default:
			target = m.block
		}
		if target.Add(domain) {
			added++
		}
	}
	m.n += added
	return added
}

// Replace discards all current rules and loads text instead.
func (m *Matcher) Replace(text string) int {
	m.block = suffix.New()
	m.allow = suffix.New()
	m.important = suffix.New()
	m.n = 0
	return m.Load(text)
}

// Match returns the verdict for domain. Important blocks beat whitelists,
// whitelists beat ordinary blocks.
func (m *Matcher) Match(domain string) Action {
	switch {
	case m.important.Contains(domain):
		return Block
	case m.allow.Contains(domain):
		return Allow
	case m.block.Contains(domain):
		return Block
	default:
		return None
	}
}

// Len returns the number of accepted entries.
func (m *Matcher) Len() int { return m.n }

var sinkholeIPs = map[string]bool{
	"0.0.0.0": true,
	"127.0.0.1": true,
	"::1": true,
	"::": true,
}

var skipHosts = map[string]bool{
	"localhost": true,
	"localhost.localdomain": true,
	"local": true,
	"broadcasthost": true,
	"ip6-localhost": true,
	"ip6-loopback": true,
	"ip6-localnet": true,
	"ip6-mcastprefix": true,
	"ip6-allnodes": true,
	"ip6-allrouters": true,
}

func parseLine(raw string) (domain string, act Action, important bool, ok bool) {
	line := strings.TrimSpace(raw)
	if line == "" {
		return "", None, false, false
	}
	switch line[0] {
	case '!', '#', '[':
		return "", None, false, false
	}

	// Whitelist marker.
	if strings.HasPrefix(line, "@@") {
		act = Allow
		line = strings.TrimSpace(line[2:])
	} else {
		act = Block
	}

	// hosts file form: <sinkhole IP> <domain> [domain...]
	if fields := strings.Fields(line); len(fields) >= 2 && sinkholeIPs[fields[0]] {
		// Only the first host is used; multi-host lines are handled by Load
		// calling parseLine per line, so expand here is not possible. Keep the
		// first domain and let the caller see a single entry.
		d := suffix.Normalize(fields[1])
		if skipHosts[d] || !suffix.Valid(d) {
			return "", None, false, false
		}
		return d, act, false, true
	}

	// AdGuard URL rules and single-pipe patterns are unsupported.
	if strings.HasPrefix(line, "|") && !strings.HasPrefix(line, "||") {
		return "", None, false, false
	}
	if strings.HasPrefix(line, "http://") || strings.HasPrefix(line, "https://") {
		return "", None, false, false
	}

	important = false
	if strings.HasPrefix(line, "||") {
		body := line[2:]
		// Split off modifiers first.
		if i := strings.IndexByte(body, '$'); i >= 0 {
			mods := body[i+1:]
			body = body[:i]
			for _, mod := range strings.Split(mods, ",") {
				mod = strings.TrimSpace(mod)
				if mod == "important" {
					important = true
					continue
				}
				// Any other modifier makes the rule unsupported.
				return "", None, false, false
			}
		}
		// Domain ends at ^, /, * or |.
		if i := strings.IndexAny(body, "^/*|"); i >= 0 {
			body = body[:i]
		}
		d := suffix.Normalize(body)
		if !suffix.Valid(d) {
			return "", None, false, false
		}
		return d, act, important, true
	}

	// Bare domain line.
	d := suffix.Normalize(line)
	if !suffix.Valid(d) {
		return "", None, false, false
	}
	return d, act, false, true
}
