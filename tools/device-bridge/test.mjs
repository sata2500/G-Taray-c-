// Köprünün uçtan uca denetimi: gerçek Worker (wrangler dev), gerçek adb (varsa) ve bu dosyadaki sahte telefon.
//   WRANGLER=.../wrangler ADB=.../adb node test.mjs
import http from "node:http";
import zlib from "node:zlib";
import { fakeZip } from "./sahte-zip.mjs";
import { find, makePatch, parseTree } from "./telefon.mjs";
import assert from "node:assert/strict";
import crypto from "node:crypto";
import fs from "node:fs";
import net from "node:net";
import os from "node:os";
import path from "node:path";
import { execFile, spawn } from "node:child_process";
import { Bridge, Tunnel, packet } from "./kopru.mjs";
import { Sender, T, WINDOW, deriveKeys, message, newKeys, open, parse, parseLink, publicKey, roomOf, seal, shortCode, u32 } from "./kanal.mjs";

const here = import.meta.dirname;
const port = 18787, adbPort = 15599, adbServer = 15037;
const server = `http://127.0.0.1:${port}`;
const ADB = process.env.ADB ?? "adb";
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const until = async (fn, what, ms = 15000) => { const end = Date.now() + ms; while (!(await fn())) { if (Date.now() > end) throw new Error(`zaman aşımı: ${what}`); await sleep(50); } };

/** BridgeProtocol.kt'nin yaptığını yapan sahte telefon; adbd yerine bu bilgisayarın kabuğunu kullanır. */
class FakePhone {
  constructor(allow = () => true) {
    this.secret = crypto.randomBytes(32).toString("base64url"); this.room = roomOf(this.secret);
    this.ecdh = newKeys(); this.key = publicKey(this.ecdh);
    this.link = `${server}/k#${this.secret}.${this.key}`;
    this.token = crypto.randomBytes(24).toString("hex");
    this.asked = new Promise((r) => (this.onAsk = r));
    this.received = 0; this.sent = 0; this.unacked = []; this.streams = new Map(); this.next = 2; this.allow = allow; this.reconnects = -1; this.epoch = 0;
  }
  connect() {
    return new Promise((resolve, reject) => {
      const ws = new WebSocket(`${server.replace("http", "ws")}/r/${this.room}/phone?epoch=${this.epoch}&have=${this.received}${this.reconnects < 0 ? "&new=1" : ""}`, { headers: { "x-token": this.token } });
      ws.binaryType = "arraybuffer";
      this.ws = ws; this.reconnects++;
      ws.onerror = () => reject(new Error("katılamadı"));
      ws.onopen = () => resolve(this);
      ws.onmessage = ({ data }) => {
        if (this.ws !== ws) return;
        if (typeof data === "string") {
          const { have, host, epoch } = JSON.parse(data);
          if (epoch > this.epoch) {
            Object.assign(this, { epoch, received: 0, sent: 0, unacked: [] });
            for (const s of this.streams.values()) s.kill();
            this.streams.clear();
            this.keys = this.host && deriveKeys(this.ecdh, this.host, this.secret, this.host, this.key, epoch);
          }
          if (host && !this.host) { this.host = host; this.keys = deriveKeys(this.ecdh, host, this.secret, host, this.key, this.epoch); this.onAsk(shortCode(host)); }
          if (have === undefined) return;
          this.unacked = this.unacked.filter((f) => f.seq > have);
          if (!ws.synced) { ws.synced = true; for (const f of this.unacked) ws.send(f.data); }
          return;
        }
        const f = Buffer.from(data);
        if (Number(f.readBigUInt64BE(0)) <= this.received) return;
        const m = parse(open(this.keys.toPhone, this.received + 1, f));
        ws.send(JSON.stringify({ ack: ++this.received }));
        this.handle(m);
      };
      ws.onclose = () => { if (this.ws === ws) this.closed = true; };
    });
  }
  send(type, stream, payload) {
    const f = { seq: ++this.sent, data: null };
    f.data = seal(this.keys.toHost, f.seq, message(type, stream, payload));
    this.unacked.push(f);
    if (this.ws?.synced && this.ws.readyState === 1) this.ws.send(f.data);
  }
  hello() { this.send(T.HELLO, 0, JSON.stringify({ model: "Sahte", release: "17", product: "sahte", device: "sahte", scope: "deneme" })); }
  handle({ type, stream, payload }) {
    const s = this.streams.get(stream);
    if (type === T.OPEN) return this.service(stream, payload.toString());
    if (type === T.DATA) { s?.input(payload); if (s) this.send(T.CREDIT, stream, u32(payload.length)); return; }
    if (type === T.CREDIT) return s?.sender.grant(payload.readUInt32BE(0));
    if (type === T.CLOSE) { s?.kill(); this.streams.delete(stream); return; }
    if (type === T.OKAY) return s?.opened();
    if (type === T.LISTEN && payload.length) {
      this.listener = net.createServer((c) => {
        const id = this.next; this.next += 2;
        const sender = new Sender((d) => this.send(T.DATA, id, d));
        this.streams.set(id, { sender, opened: () => c.on("data", (d) => sender.write(d)), input: (d) => c.write(d), kill: () => c.end() });
        c.on("close", () => { if (this.streams.delete(id)) this.send(T.CLOSE, id); });
        this.send(T.OPEN, id, String(payload));
      }).listen(Number(payload), "127.0.0.1", () => this.send(T.LISTENING, stream, ""));
    }
  }
  service(id, service) {
    if (this.own && service.startsWith("gt:")) {
      const answer = this.own(service);
      if (typeof answer === "string") return this.send(T.CLOSE, id, answer);
      this.send(T.OKAY, id);
      return new Sender((d) => this.send(T.DATA, id, d)).write(answer, () => this.send(T.CLOSE, id));
    }
    if (!this.allow(service)) return this.send(T.CLOSE, id, `izin yok: ${service}`);
    const v2 = /^shell,v2[^:]*:/.exec(service), raw = /^(exec|shell):/.exec(service);
    const child = spawn("/bin/sh", ["-c", service.slice((v2 ?? raw)[0].length)], { env: { ...process.env, ...this.env } });
    const sender = new Sender((d) => this.send(T.DATA, id, d));
    const pack = (kind, d) => { const h = Buffer.alloc(5); h[0] = kind; h.writeUInt32LE(d.length, 1); return Buffer.concat([h, d]); };
    const out = (kind) => (d) => { child.stdout.pause(); sender.write(v2 ? pack(kind, d) : d, () => child.stdout.resume()); };
    child.stdout.on("data", out(1));
    child.stderr.on("data", out(2));
    let pending = Buffer.alloc(0);
    this.streams.set(id, {
      sender, kill: () => child.kill(),
      input: (d) => {
        if (!v2) return child.stdin.write(d);
        pending = Buffer.concat([pending, d]);
        while (pending.length >= 5 && pending.length >= 5 + pending.readUInt32LE(1)) {
          const n = pending.readUInt32LE(1);
          if (pending[0] === 0) child.stdin.write(pending.subarray(5, 5 + n)); else if (pending[0] === 4) child.stdin.end();
          pending = pending.subarray(5 + n);
        }
      },
    });
    this.send(T.OKAY, id);
    child.on("close", (code) => sender.write(v2 ? pack(3, Buffer.from([code ?? 1])) : Buffer.alloc(0), () => { if (this.streams.delete(id)) this.send(T.CLOSE, id); }));
  }
}

const adb = (...args) => new Promise((resolve) => execFile(ADB, ["-P", String(adbServer), ...args], { encoding: "buffer", maxBuffer: 64e6, timeout: 60000 }, (e, out, err) => resolve({ code: e ? (e.code ?? 1) : 0, out, err: String(err) })));
const only = process.env.YALNIZ;
const TREE = `<?xml version='1.0'?><hierarchy rotation="0"><node text="" class="android.widget.FrameLayout" bounds="[0,0][1080,2400]"><node text="Giriş &amp;yap" class="android.widget.TextView" bounds="[0,100][200,200]" /><node text="" clickable="true" class="android.view.View" bounds="[0,20][100,60]"><node text="Kaydet" resource-id="a:id/kaydet" clickable="true" class="android.widget.Button" bounds="[0,20][100,60]" /></node></node></hierarchy>`;
const tests = [];
const test = (name, fn) => (!only || new RegExp(only).test(name)) && tests.push({ name, fn });

test("anahtarlar iki tarafta aynı, bozulan çerçeve açılmıyor", () => {
  const a = newKeys(), b = newKeys(), ka = publicKey(a), kb = publicKey(b), secret = "A".repeat(43);
  const x = deriveKeys(a, kb, secret, ka, kb), y = deriveKeys(b, ka, secret, ka, kb);
  assert.deepEqual(x, y);
  assert.notDeepEqual(x.toPhone, x.toHost);
  const f = seal(x.toPhone, 7, Buffer.from("merhaba"));
  assert.equal(String(open(y.toPhone, 7, f)), "merhaba");
  assert.throws(() => open(y.toPhone, 8, f));
  assert.throws(() => open(y.toHost, 7, f));
  f[10] ^= 1;
  assert.throws(() => open(y.toPhone, 7, f));
});
test("telefon tarafıyla ortak örnek (BridgeProtocolTest.kt ile aynı)", () => {
  const host = crypto.createECDH("prime256v1"), phone = crypto.createECDH("prime256v1");
  host.setPrivateKey(Buffer.alloc(32, 1)); phone.setPrivateKey(Buffer.alloc(32, 2));
  const h = publicKey(host), p = publicKey(phone), secret = Buffer.alloc(32, 3).toString("base64url");
  const k = deriveKeys(host, p, secret, h, p);
  const v = { h, p, secret, oda: roomOf(secret), toPhone: k.toPhone.toString("hex"), toHost: k.toHost.toString("hex"), kod: shortCode(h), cerceve: seal(k.toPhone, 1, message(T.OPEN, 1, "shell:id")).toString("hex") };
  assert.deepEqual(v, JSON.parse(fs.readFileSync(path.join(here, "ornek.json"), "utf8")));
});
test("gönderici yer açılmadan fazlasını yollamaz", () => {
  let sent = 0, done = 0;
  const s = new Sender((d) => (sent += d.length));
  s.write(Buffer.alloc(WINDOW + 10), () => done++);
  assert.equal(sent, WINDOW); assert.equal(done, 0);
  s.grant(10);
  assert.equal(sent, WINDOW + 10); assert.equal(done, 1);
});
test("sunucu: yanlış belirteç, olmayan oda ve ikinci telefon reddediliyor", async () => {
  const first = await new FakePhone().connect();
  const t = await new Tunnel(first.link, { onMessage() {} }).start();
  assert.equal(await first.asked, t.code);
  assert.equal((await fetch(`${server}/r/${t.room}/down`, { headers: { "x-token": "f".repeat(48), "x-key": t.key } })).status, 403);
  assert.equal((await fetch(`${server}/r/${"a".repeat(32)}/down`, { headers: { "x-token": "f".repeat(48) } })).status, 404);
  assert.equal((await fetch(`${server}/r/${t.room}/down`)).status, 401);
  await assert.rejects(new Tunnel(first.link, { onMessage() {} }).start(), /daha önce kullanılmış/);
  const other = new FakePhone(); other.room = first.room;
  await assert.rejects(other.connect());
  assert.throws(() => parseLink(`${server}/k#eksik`));
  first.ws.close();
  await t.close();
  assert.equal((await fetch(`${server}/r/${t.room}/down`, { headers: { "x-token": t.token } })).status, 410);
});
test("bağlantı sayfası ve program sunucudan iniyor", async () => {
  assert.match(await (await fetch(`${server}/k`)).text(), /node kopru\.mjs/);
  for (const f of ["kopru.mjs", "kanal.mjs"]) assert.equal(await (await fetch(`${server}/${f}`)).text(), fs.readFileSync(path.join(here, f), "utf8"));
});

let bridge, phone;
test("adb: izin gelince cihaz görünüyor", async () => {
  phone = await new FakePhone((s) => !s.includes("yasak")).connect();
  bridge = await new Bridge(phone.link, { log: (m) => process.env.AYRINTI && console.log("  ", m) }).start(adbPort);
  assert.equal(await phone.asked, bridge.tunnel.code);
  phone.hello();
  assert.equal((await bridge.ready()).model, "Sahte");
  assert.match(String((await adb("connect", `127.0.0.1:${adbPort}`)).out), /connected/);
  assert.match(String((await adb("devices", "-l")).out), /device product:sahte model:Sahte/);
});
test("adb: komut, çıkış kodu ve hata çıktısı", async () => {
  const r = await adb("shell", "echo selam; echo hata >&2; exit 3");
  assert.equal(String(r.out), "selam\n"); assert.equal(r.err, "hata\n"); assert.equal(r.code, 3);
});
test("adb: 20 MB indirme bozulmadan geliyor", async () => {
  const { out } = await adb("exec-out", "head -c 20000000 /dev/zero | tr '\\0' 'k'");
  assert.equal(out.length, 20000000); assert.ok(out.every((b) => b === 107));
});
test("adb: 20 MB gönderme bozulmadan gidiyor", async () => {
  const src = crypto.randomBytes(20e6), dir = fs.mkdtempSync(path.join(os.tmpdir(), "kopru-"));
  fs.writeFileSync(`${dir}/a`, src);
  const r = await new Promise((resolve) => { const c = spawn(ADB, ["-P", String(adbServer), "shell", "-T", "sha256sum"]); let o = ""; c.stdout.on("data", (d) => (o += d)); c.on("close", () => resolve(o)); fs.createReadStream(`${dir}/a`).pipe(c.stdin); });
  fs.rmSync(dir, { recursive: true });
  assert.equal(r.split(" ")[0], crypto.createHash("sha256").update(src).digest("hex"));
});
test("adb: aynı anda 8 komut", async () => {
  const all = await Promise.all([...Array(8).keys()].map((i) => adb("shell", `sleep 0.2; echo ${i}`)));
  assert.deepEqual(all.map((r) => String(r.out).trim()), [..."01234567"]);
});
test("adb: izin verilmeyen komut çalışmıyor", async () => {
  assert.notEqual((await adb("shell", "echo yasak")).code, 0);
  assert.equal(String((await adb("shell", "echo tamam")).out), "tamam\n");
});
test("adb: telefonun bağlantısı aktarma sırasında kopunca veri kaybolmuyor", async () => {
  const job = adb("exec-out", "for i in 1 2 3 4 5 6 7 8; do head -c 1000000 /dev/zero | tr '\\0' \"$i\"; sleep 0.2; done");
  for (let i = 0; i < 3; i++) { await sleep(350); const old = phone.ws; phone.ws = null; old.close(); await sleep(150); await phone.connect(); }
  const { out } = await job;
  assert.equal(out.length, 8e6);
  for (let i = 0; i < 8; i++) assert.ok(out.subarray(i * 1e6, (i + 1) * 1e6).every((b) => b === 49 + i));
  assert.equal(phone.reconnects, 3);
});
test("adb reverse: telefon bu bilgisayardaki siteyi açabiliyor", async () => {
  const site = net.createServer((c) => { c.once("data", (d) => c.end(`yanıt:${d}`)); c.on("error", () => {}); }).listen(18099, "127.0.0.1");
  const r = await adb("reverse", "tcp:18100", "tcp:18099");
  assert.equal(r.code, 0, r.err);
  assert.match(String((await adb("reverse", "--list")).out), /tcp:18100 tcp:18099/);
  const got = await new Promise((resolve, reject) => { let o = ""; const c = net.connect(18100, "127.0.0.1", () => c.write("selam")); c.on("data", (d) => (o += d)); c.on("end", () => resolve(o)); c.on("error", reject); });
  assert.equal(got, "yanıt:selam");
  phone.listener.close(); site.close();
});
test("sunucu yeniden başlayınca oturum sürüyor", async () => {
  const half = adb("shell", "sleep 30");
  await sleep(300);
  stopWrangler();
  await until(() => phone.closed, "bağlantı kopmadı");
  startWrangler();
  await until(() => fetch(server).then((r) => r.ok, () => false), "sunucu dönmedi", 30000);
  phone.closed = false;
  await phone.connect();
  assert.notEqual((await half).code, 0);
  assert.equal(String((await adb("shell", "echo yine")).out), "yine\n");
  assert.equal(phone.epoch, 1);
});
test("telefon kapatınca köprü ve adb kapanıyor", async () => {
  const ended = new Promise((r) => (bridge.onEnd = r));
  phone.send(T.BYE, 0, "Durdur");
  assert.match(await ended, /Durdur/);
  await until(async () => !/\tdevice/.test(String((await adb("devices")).out)), "adb cihazı bırakmadı");
});

test("telefon.mjs: fark, paket adı ve öğe arama", () => {
  const same = crypto.randomBytes(300000), a = fakeZip({ "lib.so": same, "x.dex": Buffer.alloc(2000, 1), "k.bin": same.subarray(0, 900) }), b = fakeZip({ "yeni.txt": Buffer.from("n".repeat(500)), "lib.so": same, "x.dex": Buffer.alloc(2100, 2), "k.bin": same.subarray(0, 900) });
  const line = (z, name, d) => `${zlib.crc32(d)} ${d.length} ${d.length} 0 ${z.indexOf(name) + name.length}`;
  const patch = makePatch(b, [line(a, "lib.so", same), line(a, "k.bin", same.subarray(0, 900))].join("\n"));
  assert.ok(patch.length < 6000, `${patch.length}`);
  const out = [];
  for (let at = 0; at < patch.length;) {
    const n = Number(patch.readBigInt64BE(at + 1));
    if (patch[at] === 67) { out.push(a.subarray(n, n + Number(patch.readBigInt64BE(at + 9)))); at += 17; } else { out.push(patch.subarray(at + 9, at + 9 + n)); at += 9 + n; }
  }
  assert.ok(Buffer.concat(out).equals(b));
  const nodes = parseTree(TREE);
  assert.equal(find(nodes, "GIRIŞ &YAP").text, "Giriş &yap");
  assert.equal(find(nodes, "KAYDET").x, 50);
  assert.equal(find(nodes, "/^kay.*t$/").text, "Kaydet");
  assert.equal(find(nodes, "yok"), null);
});
for (const modern of [true, false]) test(`telefon.mjs: adb olmadan baştan sona (${modern ? "yeni" : "eski"} tarayıcı)`, async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "telefon-")), bin = `${dir}/bin`;
  fs.mkdirSync(bin);
  const script = (name, body) => fs.writeFileSync(`${bin}/${name}`, `#!/bin/sh\n${body}\n`, { mode: 0o755 });
  script("input", `echo "$@" >> ${dir}/girdi`);
  script("uiautomator", `cat ${dir}/agac`);
  script("screencap", `cat ${dir}/png`);
  script("cmd", `if [ "$2" = install ]; then head -c "$4" > ${dir}/kurulan; echo Success; else echo priority=0; echo com.ornek/.Ana; fi`);
  script("am", `echo "Status: ok"; echo "$@" >> ${dir}/am`);
  fs.writeFileSync(`${dir}/agac`, TREE);
  const png = Buffer.concat([Buffer.from("\x89PNG\r\n\x1a\n", "latin1"), Buffer.from([0, 0, 0, 13]), Buffer.from("IHDR"), Buffer.from([0, 0, 4, 56, 0, 0, 9, 96])]);
  fs.writeFileSync(`${dir}/png`, png);
  const target = await new FakePhone().connect();
  target.env = { PATH: `${bin}:${process.env.PATH}` };
  const asked = [];
  if (modern) target.own = (s) => { asked.push(s); return s === "gt:tree" ? Buffer.from(TREE) : s === "gt:text:Çığ 🎈" ? Buffer.alloc(0) : "odakta yazı alanı yok"; };
  const tool = (...args) => new Promise((resolve) => execFile(process.execPath, [path.join(here, "telefon.mjs"), ...args], { timeout: 60000, cwd: dir, env: { ...process.env, TELEFON_HOME: `${dir}/ev`, NO_PROXY: "127.0.0.1" } }, (e, out, err) => resolve({ code: e ? (e.code ?? 1) : 0, out: String(out), err: String(err) })));
  const ok = async (...args) => { const r = await tool(...args); assert.equal(r.code, 0, `${args[0]}: ${r.out}${r.err}`); return r.out; };
  assert.match((await tool("tree")).err, /bağlantı yok/);
  const connecting = ok("connect", target.link);
  const code = await target.asked;
  assert.match((await tool("tree")).err, /izin verilmedi/);
  target.send(T.HELLO, 0, JSON.stringify({ model: "Sahte", release: "17", product: "s", device: "s", scope: "WHOLE_PHONE", screen: "1080x2400", own: modern ? "tree,text" : undefined }));
  assert.match(await connecting, new RegExp(`kod: ${code}[^]*bağlandı: Sahte`));
  assert.equal(fs.statSync(`${dir}/ev`).mode & 0o77, 0);
  assert.match(await ok("tree"), /50,40 +Button "Kaydet" #kaydet \(clickable\)/);
  await ok("tap", "kaydet"); await ok("tap", "7", "9"); await ok("key", "back"); await ok("swipe", "up");
  assert.equal(fs.readFileSync(`${dir}/girdi`, "utf8"), "tap 50 40\ntap 7 9\nkeyevent KEYCODE_BACK\nswipe 540 1848 540 552 300\n");
  assert.match((await tool("tap", "olmayan", "--wait", "1")).err, /görünmedi.*Kaydet/);
  if (modern) { await ok("type", "Çığ 🎈"); assert.ok(asked.includes("gt:text:Çığ 🎈")); } else assert.match((await tool("type", "ığ")).err, /güncelleyin/);
  await ok("type", "a b"); assert.match(fs.readFileSync(`${dir}/girdi`, "utf8"), /text a%sb\n$/);
  await ok("shot", "e.png"); assert.ok(fs.readFileSync(`${dir}/e.png`).equals(png));
  assert.match(await ok("open", "com.ornek", "https://a.b/?x=1&y=2"), /Status: ok/);
  assert.match(fs.readFileSync(`${dir}/am`, "utf8"), /-d https:\/\/a\.b\/\?x=1&y=2 -p com\.ornek/);
  const r = await tool("shell", "echo selam; echo hata >&2; cat; exit 3");
  assert.deepEqual([r.code, r.out, r.err], [3, "selam\n", "hata\n"]);
  const big = crypto.randomBytes(5e6);
  fs.writeFileSync(`${dir}/b.bin`, big);
  await ok("push", "b.bin", `${dir}/uzak dosya`); await ok("pull", `${dir}/uzak dosya`, "geri.bin");
  assert.ok(fs.readFileSync(`${dir}/geri.bin`).equals(big));
  const apk = fakeZip({ "lib.so": big });
  fs.writeFileSync(`${dir}/a.apk`, apk);
  assert.match(await ok("install", "a.apk"), /kuruldu/);
  assert.ok(fs.readFileSync(`${dir}/kurulan`).equals(apk));
  const site = http.createServer((q, s) => s.end(`site ${q.url}`)).listen(18097, "127.0.0.1");
  await ok("reverse", "18102", "18097");
  assert.equal(await (await fetch("http://127.0.0.1:18102/s")).text(), "site /s");
  target.listener.close(); site.close(); site.closeAllConnections();
  await ok("stop");
  assert.notEqual((await tool("status")).code, 0);
  fs.rmSync(dir, { recursive: true, force: true });
});

const state = fs.mkdtempSync(path.join(os.tmpdir(), "kopru-durum-"));
let wrangler;
const stopWrangler = () => { try { process.kill(-wrangler.pid, "SIGKILL"); } catch { /* kapanmış */ } };
const startWrangler = () => { wrangler = spawn(process.env.WRANGLER ?? "wrangler", ["dev", "--persist-to", state, "--port", String(port), "--ip", "127.0.0.1", "--log-level", "error"], { cwd: here, stdio: ["ignore", "inherit", "inherit"], detached: true, env: { ...process.env, CI: "1", WRANGLER_SEND_METRICS: "false" } }); };
startWrangler();
let failed = 0;
try {
  await until(() => fetch(server).then((r) => r.ok, () => false), "wrangler dev açılmadı", 60000);
  for (const { name, fn } of tests) {
    const at = Date.now();
    try { await Promise.race([fn(), sleep(Number(process.env.SURE ?? 30000)).then(() => { throw new Error("zaman aşımı"); })]); console.log(`TAMAM ${name} (${Date.now() - at} ms)`); }
    catch (e) { failed++; console.error(`BAŞARISIZ ${name}: ${e.stack ?? e}`); }
  }
} finally {
  await adb("kill-server");
  stopWrangler();
  fs.rmSync(state, { recursive: true, force: true });
}
console.log(failed ? `${failed} denetim başarısız` : `${tests.length} denetim geçti`);
process.exit(failed ? 1 : 0);
