// Command enginecli runs the DNSGuard engine on a desktop for development and
// verification. It is not shipped in the APK.
//
//	go run ./cmd/enginecli -listen 127.0.0.1:5353 -rules rules.txt -cn chnlist.txt -gfw gfwlist.txt
package main

import (
	"context"
	"encoding/json"
	"flag"
	"fmt"
	"log"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/symi-daguo/dnsguard-android/engine-go/core"
	"github.com/symi-daguo/dnsguard-android/engine-go/filter"
	"github.com/symi-daguo/dnsguard-android/engine-go/routing"
)

func main() {
	var (
		listen   = flag.String("listen", "127.0.0.1:5353", "listen address host:port")
		rules    = flag.String("rules", "", "path to ad-blocking rule list")
		cnList   = flag.String("cn", "", "path to domestic domain list")
		gfwList  = flag.String("gfw", "", "path to overseas domain list")
		cnDNS    = flag.String("cn-dns", "223.5.5.5:53", "domestic upstream")
		gfwDNS   = flag.String("gfw-dns", "https://dns.google/dns-query", "overseas upstream")
		block    = flag.String("block-mode", "nxdomain", "nxdomain or zero")
		interval = flag.Duration("stats", 10*time.Second, "stats print interval, 0 disables")
	)
	flag.Parse()

	cfg := core.DefaultConfig()
	cfg.Listen = []string{*listen}
	cfg.CNUpstreams = []string{*cnDNS}
	cfg.GFWUpstreams = []string{*gfwDNS}
	cfg.DefaultUpstreams = []string{*cnDNS}
	cfg.BlockMode = *block

	e, err := core.New(cfg, nil)
	if err != nil {
		log.Fatalf("engine: %v", err)
	}

	m := filter.New()
	if *rules != "" {
		text, err := os.ReadFile(*rules)
		if err != nil {
			log.Fatalf("read rules: %v", err)
		}
		log.Printf("loaded %d filter entries", m.Load(string(text)))
	}
	e.SetMatcher(m)

	r := routing.New()
	if *cnList != "" {
		text, err := os.ReadFile(*cnList)
		if err != nil {
			log.Fatalf("read cn list: %v", err)
		}
		log.Printf("loaded %d CN domains", r.LoadCN(string(text)))
	}
	if *gfwList != "" {
		text, err := os.ReadFile(*gfwList)
		if err != nil {
			log.Fatalf("read gfw list: %v", err)
		}
		log.Printf("loaded %d GFW domains", r.LoadGFW(string(text)))
	}
	e.SetRouter(r)

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	if err := e.Start(ctx); err != nil {
		log.Fatalf("start: %v", err)
	}
	log.Printf("DNSGuard engine %s listening on %v (tcp %v)", core.Version, e.Addrs(), e.TCPAddrs())

	if *interval > 0 {
		go func() {
			t := time.NewTicker(*interval)
			defer t.Stop()
			for {
				select {
				case <-ctx.Done():
					return
				case <-t.C:
					b, _ := json.Marshal(e.Collector().Counters())
					fmt.Printf("stats %s\n", b)
				}
			}
		}()
	}

	<-ctx.Done()
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_ = e.Shutdown(shutdownCtx)
	log.Print("stopped")
}
