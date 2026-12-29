package main

import (
	"context"
	"errors"
	"math/rand/v2"
	"net"
	"net/netip"
	"strings"
	"sync"
	"time"

	"golang.org/x/net/dns/dnsmessage"
)

// resolver: tünelin içinden ad çözer. Ağ yığınının kendi çözücüsü kaybolan bir UDP paketinde 5 saniye bekliyor ve
// her bağlantıda adı baştan soruyordu; sayfa açılışları bu yüzden takılıyordu. Burada soru kısa aralıklarla yinelenir,
// yanıtlar süreleri boyunca saklanır ve aynı ad için tek soru sorulur.
type resolver struct {
	dial   func(server netip.Addr) (net.Conn, error)
	tunnel []netip.Addr // sunucunun bildirdiği DNS sunucuları
	backup []netip.Addr // onlar susarsa yine tünelin içinden sorulanlar
	v6     bool

	mu      sync.Mutex
	entries map[string]*entry
}

type entry struct {
	ready   chan struct{}
	addrs   []netip.Addr
	err     error
	expires time.Time
}

type answer struct {
	addrs []netip.Addr
	ttl   time.Duration
	found bool
}

const (
	minTTL     = time.Minute
	maxTTL     = 30 * time.Minute
	maxEntries = 512
)

var (
	errNoHost    = errors.New("ad bulunamadı")
	resends      = []time.Duration{0, 600 * time.Millisecond, 1500 * time.Millisecond, 3 * time.Second, 5 * time.Second}
	backupAfter  = 1200 * time.Millisecond
	lookupLimit  = 9 * time.Second
	secondFamily = 250 * time.Millisecond
)

func newResolver(dial func(netip.Addr) (net.Conn, error), tunnel []netip.Addr, v6 bool) *resolver {
	r := &resolver{dial: dial, tunnel: tunnel, v6: v6, entries: map[string]*entry{}}
	for _, s := range []string{"1.1.1.1", "9.9.9.9"} {
		a := netip.MustParseAddr(s)
		known := false
		for _, t := range tunnel {
			known = known || t == a
		}
		if !known {
			r.backup = append(r.backup, a)
		}
	}
	return r
}

func (r *resolver) lookup(ctx context.Context, host string) ([]netip.Addr, error) {
	if a, err := netip.ParseAddr(host); err == nil {
		return []netip.Addr{a}, nil
	}
	key := strings.ToLower(strings.TrimSuffix(host, "."))
	r.mu.Lock()
	e := r.entries[key]
	if e != nil {
		select {
		case <-e.ready:
			if e.err != nil || time.Now().After(e.expires) {
				e = nil
			}
		default: // aynı ad şu an soruluyor
		}
	}
	if e == nil {
		if len(r.entries) >= maxEntries {
			r.entries = map[string]*entry{}
		}
		e = &entry{ready: make(chan struct{})}
		r.entries[key] = e
		go func(e *entry) {
			a, err := r.ask(key)
			e.addrs, e.err = a.addrs, err
			e.expires = time.Now().Add(min(max(a.ttl, minTTL), maxTTL))
			close(e.ready)
		}(e)
	}
	r.mu.Unlock()
	select {
	case <-e.ready:
		return e.addrs, e.err
	case <-ctx.Done():
		return nil, ctx.Err()
	}
}

// ask: IPv4 adreslerini, tünelde IPv6 varsa onları da sorar; IPv4 yanıtı gelince IPv6 için uzun beklenmez.
func (r *resolver) ask(host string) (answer, error) {
	ctx, cancel := context.WithTimeout(context.Background(), lookupLimit)
	defer cancel()
	v4 := make(chan answer, 1)
	v6 := make(chan answer, 1)
	go func() { v4 <- r.askType(ctx, host, dnsmessage.TypeA) }()
	if r.v6 {
		go func() { v6 <- r.askType(ctx, host, dnsmessage.TypeAAAA) }()
	} else {
		v6 <- answer{}
	}
	a := <-v4
	wait := lookupLimit
	if len(a.addrs) > 0 {
		wait = secondFamily
	}
	select {
	case b := <-v6:
		if len(a.addrs) == 0 || (len(b.addrs) > 0 && b.ttl < a.ttl) {
			a.ttl = b.ttl
		}
		a.addrs = append(a.addrs, b.addrs...)
	case <-time.After(wait):
	}
	if len(a.addrs) == 0 {
		return a, errNoHost
	}
	return a, nil
}

func (r *resolver) askType(ctx context.Context, host string, kind dnsmessage.Type) answer {
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	name, err := dnsmessage.NewName(host + ".")
	if err != nil {
		return answer{}
	}
	id := uint16(rand.Uint32())
	msg := dnsmessage.Message{
		Header:    dnsmessage.Header{ID: id, RecursionDesired: true},
		Questions: []dnsmessage.Question{{Name: name, Type: kind, Class: dnsmessage.ClassINET}},
	}
	packet, err := msg.Pack()
	if err != nil {
		return answer{}
	}
	type reply struct {
		answer
		backup bool
	}
	replies := make(chan reply, 8)
	for _, group := range []struct {
		servers []netip.Addr
		backup  bool
	}{{r.tunnel, false}, {r.backup, true}} {
		for _, server := range group.servers {
			go func(server netip.Addr, backup bool) {
				if backup && !sleep(ctx, backupAfter) {
					return
				}
				if a, ok := r.exchange(ctx, server, packet, id, name, kind); ok {
					select {
					case replies <- reply{a, backup}:
					case <-ctx.Done():
					}
				}
			}(server, group.backup)
		}
	}
	for {
		select {
		case a := <-replies:
			// Yedek sunucu "yok" derse beklenir: ad yalnızca VPN'in kendi ağında tanımlı olabilir.
			if a.found || !a.backup {
				return a.answer
			}
		case <-ctx.Done():
			return answer{}
		}
	}
}

func sleep(ctx context.Context, d time.Duration) bool {
	select {
	case <-time.After(d):
		return true
	case <-ctx.Done():
		return false
	}
}

func (r *resolver) exchange(ctx context.Context, server netip.Addr, packet []byte, id uint16, name dnsmessage.Name, kind dnsmessage.Type) (answer, bool) {
	conn, err := r.dial(server)
	if err != nil {
		return answer{}, false
	}
	defer conn.Close()
	stop := context.AfterFunc(ctx, func() { _ = conn.Close() })
	defer stop()
	go func() {
		last := time.Duration(0)
		for _, at := range resends {
			if !sleep(ctx, at-last) {
				return
			}
			last = at
			_, _ = conn.Write(packet)
		}
	}()
	buf := make([]byte, 4096)
	for {
		n, err := conn.Read(buf)
		if err != nil {
			return answer{}, false
		}
		if a, ok := parseReply(buf[:n], id, name, kind); ok {
			return a, true
		}
	}
}

func parseReply(data []byte, id uint16, name dnsmessage.Name, kind dnsmessage.Type) (answer, bool) {
	var m dnsmessage.Message
	if m.Unpack(data) != nil || m.ID != id || !m.Response || len(m.Questions) != 1 ||
		m.Questions[0].Type != kind || !strings.EqualFold(m.Questions[0].Name.String(), name.String()) {
		return answer{}, false
	}
	if m.RCode != dnsmessage.RCodeSuccess && m.RCode != dnsmessage.RCodeNameError {
		return answer{}, false // sunucu hatası: başka sunucunun yanıtı beklenir
	}
	a := answer{ttl: maxTTL}
	for _, res := range m.Answers {
		var addr netip.Addr
		switch body := res.Body.(type) {
		case *dnsmessage.AResource:
			addr = netip.AddrFrom4(body.A)
		case *dnsmessage.AAAAResource:
			addr = netip.AddrFrom16(body.AAAA)
		default:
			continue
		}
		a.addrs = append(a.addrs, addr)
		a.ttl = min(a.ttl, time.Duration(res.Header.TTL)*time.Second)
	}
	a.found = len(a.addrs) > 0
	return a, true
}
