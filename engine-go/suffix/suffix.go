// Package suffix implements an immutable-after-publish domain suffix set.
//
// A Set matches a domain itself and all of its subdomains, but never a
// look-alike such as "notexample.com" for "example.com". Labels are walked
// from the TLD downwards, which makes matching O(number of labels).
//
// A Set is NOT safe for concurrent Add and Contains. The engine builds a set
// fully and then publishes it atomically, so readers only ever see finished
// sets.
package suffix

import "strings"

type node struct {
	children map[string]*node
	terminal bool
}

// Set is a collection of domain suffixes.
type Set struct {
	root *node
	n    int
}

// New returns an empty Set.
func New() *Set {
	return &Set{root: &node{}}
}

// Normalize lowercases, trims surrounding space and removes the root dot.
func Normalize(domain string) string {
	return strings.TrimSuffix(strings.ToLower(strings.TrimSpace(domain)), ".")
}

// Valid reports whether domain is a plausible bare domain name. It rejects
// URLs, comments, whitespace and empty labels. Non-ASCII (IDN in Unicode
// form) is accepted.
func Valid(domain string) bool {
	if domain == "" {
		return false
	}
	if strings.ContainsAny(domain, " \t\r\n/\\:@|*?\"'<>(),;") {
		return false
	}
	for _, label := range strings.Split(domain, ".") {
		if label == "" {
			return false
		}
		for _, r := range label {
			switch {
			case r >= 'a' && r <= 'z', r >= '0' && r <= '9', r == '-', r == '_', r > 127:
			default:
				return false
			}
		}
	}
	return true
}

// Add inserts domain and reports whether it was new. Invalid input is
// rejected and returns false.
func (s *Set) Add(domain string) bool {
	d := Normalize(domain)
	if !Valid(d) {
		return false
	}
	labels := strings.Split(d, ".")
	cur := s.root
	for i := len(labels) - 1; i >= 0; i-- {
		if cur.children == nil {
			cur.children = make(map[string]*node)
		}
		next, ok := cur.children[labels[i]]
		if !ok {
			next = &node{}
			cur.children[labels[i]] = next
		}
		cur = next
	}
	if cur.terminal {
		return false
	}
	cur.terminal = true
	s.n++
	return true
}

// Contains reports whether domain or any of its parent suffixes is present.
func (s *Set) Contains(domain string) bool {
	d := Normalize(domain)
	if d == "" {
		return false
	}
	labels := strings.Split(d, ".")
	cur := s.root
	for i := len(labels) - 1; i >= 0; i-- {
		if cur.children == nil {
			return false
		}
		next, ok := cur.children[labels[i]]
		if !ok {
			return false
		}
		cur = next
		if cur.terminal {
			return true
		}
	}
	return false
}

// Len returns the number of distinct entries added.
func (s *Set) Len() int {
	return s.n
}
