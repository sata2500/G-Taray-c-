#!/usr/bin/env node
// Araç tarafı: G-Tarayıcı'nın ürettiği bağlantıyla telefonu bu bilgisayarda gerçek bir adb cihazı gibi gösterir.
//   node kopru.mjs 'https://SUNUCU/k#...' [yerel bağlantı noktası=5599]
// Kodu yazar; telefonda izin verilince `adb connect 127.0.0.1:5599` çalışır.
import crypto from "node:crypto";
import net from "node:net";
import { execFile } from "node:child_process";
import { pathToFileURL } from "node:url";
import { CHUNK, Sender, T, deriveKeys, message, newKeys, open, parse, parseLink, publicKey, seal, shortCode, u32 } from "./kanal.mjs";

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** Buluşma noktası üzerinden sıralı, kayıpsız, şifreli ileti kanalı (düz HTTPS). */
export class Tunnel {
  constructor(link, { onMessage, onPhone, onEnd, onReset, log = () => {} }) {
    const { server, secret, phoneKey, room } = parseLink(link);
    Object.assign(this, { server, room, onMessage, onPhone, onEnd, onReset, log });
    this.token = crypto.randomBytes(24).toString("hex");
    const ecdh = newKeys();
    this.key = publicKey(ecdh);
    this.code = shortCode(this.key);
    this.epoch = 0;
    this.derive = () => deriveKeys(ecdh, phoneKey, secret, this.key, phoneKey, this.epoch);
    this.keys = this.derive();
    this.received = 0;
    this.sent = 0;
    this.out = [];
    this.outBytes = 0;
    this.phone = false;
  }

  request(path, init = {}) {
    return fetch(`${this.server}/r/${this.room}/${path}`, {
      ...init, headers: { "x-token": this.token, "x-key": this.key, "x-epoch": String(this.epoch) }, signal: AbortSignal.timeout(60_000),
    });
  }

  async start() {
    const first = await this.request("down?wait=0");
    if (!first.ok) {
      const why = { 403: "bağlantı daha önce kullanılmış", 404: "telefon bu bağlantıyı açık tutmuyor", 410: "bağlantının süresi dolmuş" }[first.status];
      throw new Error(why ?? `buluşma noktası ${first.status} döndürdü`);
    }
    await first.arrayBuffer();
    void this.receive();
    return this;
  }

  /** Sunucu yeniden başlamış: yalnızca ileri giden dönem kabul edilir (aynı anahtar ve sıra bir daha kullanılmasın). */
  async renew(res) {
    const { epoch } = await res.json().catch(() => ({}));
    if (!Number.isSafeInteger(epoch) || epoch <= this.epoch) return false;
    this.epoch = epoch;
    this.keys = this.derive();
    this.sent = this.received = 0;
    this.out = [];
    this.outBytes = 0;
    this.phone = false;
    this.log("sunucu yeniden başladı; oturum sürüyor, yarım kalan komutlar yinelenmeli");
    this.onReset?.();
    return true;
  }

  end(reason) {
    if (this.ended) return;
    this.ended = reason;
    this.onEnd?.(reason);
  }

  async close() {
    if (this.ended) return;
    this.send(T.BYE, 0, "bitti");
    for (let i = 0; i < 20 && (this.out.length || this.posting); i++) await sleep(50);
    await this.request("close", { method: "POST" }).catch(() => {});
    this.end("kapatıldı");
  }

  async receive() {
    let failures = 0;
    while (!this.ended) {
      try {
        const { epoch } = this;
        const res = await this.request(`down?after=${this.received}&wait=25&phone=${this.phone ? 1 : 0}`);
        if (res.status === 410 || res.status === 404) return this.end((await res.json().catch(() => ({}))).error ?? "oda kapandı");
        if (res.status === 409) { await this.renew(res); continue; }
        if (epoch !== this.epoch) { await res.arrayBuffer(); continue; }
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        const body = Buffer.from(await res.arrayBuffer());
        failures = 0;
        for (let at = 0; at < body.length;) {
          const size = body.readUInt32BE(at);
          const frame = body.subarray(at + 4, at + 4 + size);
          at += 4 + size;
          if (Number(frame.readBigUInt64BE(0)) <= this.received) continue;
          const plain = open(this.keys.toHost, this.received + 1, frame);
          this.received++;
          this.onMessage(parse(plain));
        }
        const phone = res.headers.get("x-phone") === "1";
        if (phone !== this.phone) { this.phone = phone; this.onPhone?.(phone); }
      } catch (e) {
        if (/sıra bozuk|authenticate/.test(e.message)) return this.end(`kanal bozuldu: ${e.message}`);
        if (++failures > 40) return this.end(`bağlantı kurulamıyor: ${e.message}`);
        this.log(`yeniden deneniyor: ${e.message}`);
        await sleep(Math.min(500 * failures, 5000));
      }
    }
  }

  send(type, stream, payload) {
    if (this.ended) return;
    const m = message(type, stream, payload);
    this.out.push(m);
    this.outBytes += m.length;
    void this.flush();
  }

  /** Tek seferde bir istek: beklerken biriken iletiler sonraki istekte birlikte gider. */
  async flush() {
    if (this.posting) return;
    this.posting = true;
    let failures = 0;
    while (this.out.length && !this.ended) {
      const { epoch } = this;
      const parts = [];
      let size = 0;
      while (this.out.length && size < 1024 * 1024) {
        const m = this.out.shift();
        this.outBytes -= m.length;
        const frame = seal(this.keys.toPhone, ++this.sent, m);
        parts.push(u32(frame.length), frame);
        size += frame.length;
      }
      const body = Buffer.concat(parts);
      for (;;) { // aynı sıra numaralarıyla yinelenir; sunucu gelmiş olanı atlar
        try {
          const res = await this.request("up", { method: "POST", body });
          if (res.status === 409 && (epoch !== this.epoch || await this.renew(res.clone()))) break;
          await res.arrayBuffer();
          if (res.status === 410 || res.status === 404) { this.end("oda kapandı"); break; }
          if (res.status === 409 || res.status === 400) { this.end(`sunucu reddetti: ${res.status}`); break; }
          if (!res.ok) throw new Error(`HTTP ${res.status}`);
          failures = 0;
          break;
        } catch (e) {
          if (this.ended) break;
          if (++failures > 40) { this.end(`gönderilemiyor: ${e.message}`); break; }
          await sleep(Math.min(250 * failures, 5000));
        }
      }
    }
    this.posting = false;
  }
}

const A = { CNXN: 0x4e584e43, OPEN: 0x4e45504f, OKAY: 0x59414b4f, WRTE: 0x45545257, CLSE: 0x45534c43 };
const MAX_DATA = 1024 * 1024;

export function packet(cmd, a0, a1, data = Buffer.alloc(0)) {
  const h = Buffer.alloc(24);
  let sum = 0;
  for (const b of data) sum = (sum + b) >>> 0;
  [cmd, a0, a1, data.length, sum, (cmd ^ 0xffffffff) >>> 0].forEach((v, i) => h.writeUInt32LE(v >>> 0, i * 4));
  return Buffer.concat([h, data]);
}

/** adb sunucusunun gördüğü "telefon": ADB iletilerini tünel akışlarına çevirir. */
export class Bridge {
  constructor(link, { log = console.log } = {}) {
    this.log = log;
    this.streams = new Map();
    this.next = 1;
    this.info = null;
    this.reverse = new Map(); // telefondaki bağlantı noktası -> bu bilgisayardaki hedef
    this.listening = new Map();
    this.tunnel = new Tunnel(link, {
      log,
      onMessage: (m) => this.message(m),
      onReset: () => this.dropAll(true),
      onPhone: (on) => log(on ? "telefon bağlandı" : "telefonun bağlantısı koptu, bekleniyor"),
      onEnd: (why) => { log(`köprü kapandı: ${why}`); this.adb?.destroy(); this.server?.close(); this.onEnd?.(why); },
    });
  }

  async start(port = 5599) {
    await this.tunnel.start();
    this.server = net.createServer((socket) => this.accept(socket));
    await new Promise((resolve, reject) => this.server.once("error", reject).listen(port, "127.0.0.1", resolve));
    this.port = this.server.address().port;
    return this;
  }

  /** Telefon izin verip cihaz bilgisini gönderince çözülür. */
  ready() { return this.info ? Promise.resolve(this.info) : new Promise((r) => (this.onReady = r)); }

  accept(socket) {
    if (!this.info) return socket.destroy();
    this.adb?.destroy();
    this.dropAll();
    this.adb = socket;
    socket.setNoDelay(true);
    let buf = Buffer.alloc(0);
    socket.on("data", (d) => {
      buf = buf.length ? Buffer.concat([buf, d]) : d;
      while (buf.length >= 24) {
        const size = buf.readUInt32LE(12);
        if (size > MAX_DATA) return socket.destroy();
        if (buf.length < 24 + size) break;
        const p = { cmd: buf.readUInt32LE(0), a0: buf.readUInt32LE(4), a1: buf.readUInt32LE(8), data: Buffer.from(buf.subarray(24, 24 + size)) };
        buf = buf.subarray(24 + size);
        this.fromAdb(p);
      }
    });
    socket.on("error", () => {});
    socket.on("close", () => { if (this.adb === socket) { this.adb = null; this.dropAll(); } });
  }

  dropAll(lost = false) {
    for (const [id, s] of this.streams) {
      if (s.local) { // adb'den bağımsızdır; yalnızca kanal yenilenince düşer
        if (lost) { this.streams.delete(id); s.local.close?.("bağlantı yenilendi; komutu yineleyin"); }
        continue;
      }
      if (!lost) this.tunnel.send(T.CLOSE, id);
      else this.toAdb(A.CLSE, s.opened ? id : 0, s.adbId);
      this.streams.delete(id);
    }
  }

  /** adb olmadan bir akış açar (bkz. telefon.mjs). `on`: open(), data(parça), close(neden). */
  open(service, on) {
    const id = this.next;
    this.next += 2;
    this.streams.set(id, { local: on, sender: new Sender((d) => this.tunnel.send(T.DATA, id, d)) });
    this.tunnel.send(T.OPEN, id, service);
    return {
      write: (data, done) => this.streams.get(id)?.sender.write(data, done),
      close: () => { if (this.streams.delete(id)) this.tunnel.send(T.CLOSE, id); },
    };
  }

  /** Telefonun `port` numarasını bu bilgisayardaki `target` numarasına açar; hata varsa metnini döndürür. */
  async listen(port, target = port) {
    const id = this.next;
    this.next += 2;
    this.reverse.set(port, `tcp:${target}`);
    return new Promise((resolve) => { this.listening.set(id, resolve); this.tunnel.send(T.LISTEN, id, String(port)); });
  }

  /** Telefondan gelen ters bağlantı doğrudan bu bilgisayardaki sunucuya gider. */
  connectBack(stream, port) {
    const socket = net.connect(port, "127.0.0.1");
    const end = () => { if (this.streams.delete(stream)) this.tunnel.send(T.CLOSE, stream); };
    const sender = new Sender((d) => this.tunnel.send(T.DATA, stream, d));
    this.streams.set(stream, {
      sender,
      local: { data: (d) => socket.write(d), close: () => socket.end() },
    });
    socket.once("connect", () => this.tunnel.send(T.OKAY, stream));
    socket.on("data", (d) => { socket.pause(); sender.write(d, () => socket.resume()); });
    socket.on("end", () => sender.write(Buffer.alloc(0), end));
    socket.on("error", end);
    socket.on("close", () => sender.write(Buffer.alloc(0), end));
  }

  toAdb(cmd, a0, a1, data) { this.adb?.write(packet(cmd, a0, a1, data)); }

  fromAdb({ cmd, a0, a1, data }) {
    if (cmd === A.CNXN) {
      const i = this.info;
      const clean = (v) => String(v ?? "").replace(/[^\w.-]/g, "_");
      const features = i.features ?? "shell_v2,cmd,stat_v2,ls_v2,fixed_push_mkdir,abb,abb_exec";
      return this.toAdb(A.CNXN, 0x01000001, MAX_DATA,
        Buffer.from(`device::ro.product.name=${clean(i.product)};ro.product.model=${clean(i.model)};ro.product.device=${clean(i.device)};features=${features}`));
    }
    if (cmd === A.OPEN) {
      const service = data.toString("utf8").replace(/\0+$/, "");
      if (service.startsWith("reverse:")) return this.reverseService(a0, service.slice(8));
      const id = this.next;
      this.next += 2;
      this.streams.set(id, { adbId: a0, sender: new Sender((d) => this.tunnel.send(T.DATA, id, d)), inbox: [] });
      return this.tunnel.send(T.OPEN, id, service);
    }
    const s = this.streams.get(a1);
    if (!s) { if (cmd === A.WRTE) this.toAdb(A.CLSE, a1, a0); return; }
    if (cmd === A.WRTE) return s.sender.write(data, () => this.toAdb(A.OKAY, a1, a0));
    if (cmd === A.OKAY) {
      s.busy = false;
      return this.drain(a1, s);
    }
    if (cmd === A.CLSE) { this.streams.delete(a1); this.tunnel.send(T.CLOSE, a1); }
  }

  /** ADB her akışta tek WRTE'ye izin verir: sonraki, OKAY gelince gider. */
  drain(id, s) {
    if (s.busy) return;
    if (!s.inbox.length) {
      if (s.closing) { this.toAdb(A.CLSE, id, s.adbId); this.streams.delete(id); }
      return;
    }
    const data = s.inbox.shift();
    s.busy = true;
    this.toAdb(A.WRTE, id, s.adbId, data);
    this.tunnel.send(T.CREDIT, id, u32(data.length));
  }

  message({ type, stream, payload }) {
    if (type === T.HELLO) {
      this.info = JSON.parse(payload.toString("utf8"));
      this.log(`izin verildi: ${this.info.model}, Android ${this.info.release}, kapsam: ${this.info.scope}`);
      if (this.info.note) this.log(this.info.note);
      return this.onReady?.(this.info);
    }
    if (type === T.BYE) { this.log(`telefon: ${payload}`); return this.tunnel.end(payload.toString("utf8")); }
    if (type === T.LISTENING) { this.listening.get(stream)?.(payload.toString("utf8")); return this.listening.delete(stream); }
    if (type === T.OPEN) { // `adb reverse`: telefondaki bir bağlantı bu bilgisayara geliyor
      const target = this.reverse.get(Number(payload.toString("utf8")));
      if (!target) return this.tunnel.send(T.CLOSE, stream);
      return this.connectBack(stream, Number(target.slice(4)));
    }
    const s = this.streams.get(stream);
    if (!s) { if (type === T.DATA) this.tunnel.send(T.CLOSE, stream); return; }
    if (s.local) {
      if (type === T.OKAY) s.local.open?.();
      else if (type === T.CREDIT) s.sender.grant(payload.readUInt32BE(0));
      else if (type === T.DATA) { s.local.data?.(payload); this.tunnel.send(T.CREDIT, stream, u32(payload.length)); }
      else if (type === T.CLOSE) { this.streams.delete(stream); s.local.close?.(payload.toString("utf8")); }
      return;
    }
    if (type === T.OKAY) { s.opened = true; return this.toAdb(A.OKAY, stream, s.adbId); }
    if (type === T.CREDIT) return s.sender.grant(payload.readUInt32BE(0));
    if (type === T.DATA) {
      for (let at = 0; at < payload.length; at += CHUNK) s.inbox.push(Buffer.from(payload.subarray(at, at + CHUNK)));
      return this.drain(stream, s);
    }
    if (type === T.CLOSE) {
      if (payload.length) this.log(`reddedildi: ${payload}`);
      if (!s.opened) { this.streams.delete(stream); return this.toAdb(A.CLSE, 0, s.adbId); } // hiç açılamadı
      s.closing = true;
      this.drain(stream, s);
    }
  }

  /** reverse:forward:tcp:8099;tcp:8099 — telefonda 127.0.0.1'i dinletir. Yanıt biçimi: OKAY[OKAY][dört haneli uzunluk + metin]. */
  async reverseService(adbId, command) {
    const id = this.next;
    this.next += 2;
    this.streams.set(id, { adbId, sender: { write() {}, grant() {} }, inbox: [], closing: true });
    this.toAdb(A.OKAY, id, adbId);
    const say = (text) => { const s = this.streams.get(id); if (s) { s.inbox.push(Buffer.from(text)); this.drainLocal(id, s); } };
    const fail = (why) => say(`FAIL${Buffer.byteLength(why).toString(16).padStart(4, "0")}${why}`);
    const m = /^forward:(?:norebind:)?tcp:(\d+);tcp:(\d+)$/.exec(command);
    if (m) {
      const answer = await this.listen(Number(m[1]), Number(m[2]));
      return answer ? fail(answer) : say("OKAYOKAY");
    }
    if (command === "killforward-all") { this.reverse.clear(); this.tunnel.send(T.LISTEN, 0, ""); return say("OKAYOKAY"); }
    if (command === "list-forward") {
      const list = [...this.reverse].map(([p, t]) => `kopru tcp:${p} ${t}\n`).join("");
      return say(`${Buffer.byteLength(list).toString(16).padStart(4, "0")}${list}`);
    }
    fail("desteklenmiyor");
  }

  drainLocal(id, s) { s.busy = true; this.toAdb(A.WRTE, id, s.adbId, s.inbox.shift()); }

  close() { return this.tunnel.close(); }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const [link, port = "5599"] = process.argv.slice(2);
  if (!link) { console.error("kullanım: node kopru.mjs 'https://SUNUCU/k#...' [bağlantı noktası]"); process.exit(2); }
  const log = (m) => console.log(`${new Date().toISOString().slice(11, 19)} ${m}`);
  let bridge;
  try { bridge = await new Bridge(link, { log }).start(Number(port)); } catch (e) { console.error(`bağlanılamadı: ${e.message}`); process.exit(1); }
  bridge.onEnd = () => process.exit(0);
  log(`kod: ${bridge.tunnel.code} (telefondaki izin penceresinde aynı kod görünmeli)`);
  for (const sig of ["SIGINT", "SIGTERM"]) process.on(sig, () => void bridge.close());
  await bridge.ready();
  execFile("adb", ["connect", `127.0.0.1:${bridge.port}`], (e, out) => log(e ? `adb: ${e.message}` : out.trim()));
}
