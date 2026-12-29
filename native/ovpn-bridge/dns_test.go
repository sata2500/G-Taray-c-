package main

import (
	"context"
	"net"
	"net/netip"
	"sync/atomic"
	"testing"
	"time"

	"golang.org/x/net/dns/dnsmessage"
)

// fakeDNS: gelen her soruyu [reply] ile yanıtlar; nil dönerse paket kaybolmuş sayılır.
func fakeDNS(t *testing.T, reply func(n int32, q dnsmessage.Message) *dnsmessage.Message) (func(netip.Addr) (net.Conn, error), *atomic.Int32) {
	pc, err := net.ListenPacket("udp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { pc.Close() })
	var asked atomic.Int32
	go func() {
		buf := make([]byte, 1500)
		for {
			n, from, err := pc.ReadFrom(buf)
			if err != nil {
				return
			}
			var q dnsmessage.Message
			if q.Unpack(buf[:n]) != nil {
				continue
			}
			if m := reply(asked.Add(1), q); m != nil {
				out, _ := m.Pack()
				_, _ = pc.WriteTo(out, from)
			}
		}
	}()
	return func(netip.Addr) (net.Conn, error) { return net.Dial("udp", pc.LocalAddr().String()) }, &asked
}

func ok(q dnsmessage.Message, ip [4]byte) *dnsmessage.Message {
	q.Response = true
	q.Answers = []dnsmessage.Resource{{
		Header: dnsmessage.ResourceHeader{Name: q.Questions[0].Name, Class: dnsmessage.ClassINET, TTL: 300},
		Body:   &dnsmessage.AResource{A: ip},
	}}
	return &q
}

var server = []netip.Addr{netip.MustParseAddr("1.1.1.1")}

func TestLostPacketIsResentQuicklyAndAnswerIsKept(t *testing.T) {
	dial, asked := fakeDNS(t, func(n int32, q dnsmessage.Message) *dnsmessage.Message {
		if n == 1 {
			return nil
		}
		return ok(q, [4]byte{10, 0, 0, 1})
	})
	r := newResolver(dial, server, false)
	r.backup = nil
	start := time.Now()
	a, err := r.lookup(context.Background(), "Ornek.com")
	if err != nil || len(a) != 1 || a[0].String() != "10.0.0.1" {
		t.Fatal(a, err)
	}
	if d := time.Since(start); d > 2*time.Second {
		t.Fatal("yavaş:", d)
	}
	before := asked.Load()
	if _, err := r.lookup(context.Background(), "ornek.com."); err != nil || asked.Load() != before {
		t.Fatal("yanıt saklanmadı", err)
	}
}

func TestMissingNameFailsAtOnce(t *testing.T) {
	dial, _ := fakeDNS(t, func(_ int32, q dnsmessage.Message) *dnsmessage.Message {
		q.Response, q.RCode = true, dnsmessage.RCodeNameError
		return &q
	})
	r := newResolver(dial, server, false)
	start := time.Now()
	if _, err := r.lookup(context.Background(), "yok.example"); err == nil || time.Since(start) > time.Second {
		t.Fatal(err, time.Since(start))
	}
}

func TestForeignReplyIsIgnored(t *testing.T) {
	name := dnsmessage.MustNewName("a.com.")
	m := ok(dnsmessage.Message{Header: dnsmessage.Header{ID: 7}, Questions: []dnsmessage.Question{{Name: name, Type: dnsmessage.TypeA, Class: dnsmessage.ClassINET}}}, [4]byte{1, 2, 3, 4})
	data, _ := m.Pack()
	if _, good := parseReply(data, 8, name, dnsmessage.TypeA); good {
		t.Fatal("başka sorunun yanıtı kabul edildi")
	}
	if _, good := parseReply(data, 7, dnsmessage.MustNewName("b.com."), dnsmessage.TypeA); good {
		t.Fatal("başka adın yanıtı kabul edildi")
	}
	if a, good := parseReply(data, 7, name, dnsmessage.TypeA); !good || a.ttl != 300*time.Second {
		t.Fatal(a, good)
	}
}
