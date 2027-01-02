#!/usr/bin/env node
// Telefondaki uygulamayı uzaktan dener: G-Tarayıcı'nın cihaz köprüsü bağlantısıyla çalışır, adb gerekmez (Node.js 22+).
//   node telefon.mjs connect 'https://SUNUCU/k#...'   sonra   node telefon.mjs help
// Bağlantı arka planda bir işlemde açık kalır; diğer komutlar onunla konuşur, böylece her komut ayrı ayrı verilebilir.
import crypto from "node:crypto";
import fs from "node:fs";
import http from "node:http";
import os from "node:os";
import path from "node:path";
import zlib from "node:zlib";
import { execFile, spawn } from "node:child_process";
import { fileURLToPath, pathToFileURL } from "node:url";

const HELP = `Telefondaki uygulamayı uzaktan dener. Önce connect; bağlantı arka planda açık kalır, sonraki komutlar onu kullanır.

BAĞLANMA
  connect '<bağlantı>'         tek tırnak şart (# içerir). Dört haneli kodu yazar; telefonun sahibi aynı kodu görüp izin
                               verince döner. İzin gecikirse de bağlantı kurulmuştur: "status" ile bakın.
  status                       cihaz, kapsam, ayrı ekran var mı
  stop                         işiniz bitince: köprüyü kapatır

UYGULAMA
  install app.apk [-g]         kurar ya da günceller; kurulu sürüm varsa yalnızca değişen kısmı yollar. -g: izinleri verir
  uninstall PAKET
  open PAKET [ADRES]           uygulamayı açar (ADRES verilirse o bağlantıyla)
  close PAKET                  zorla kapatır          clear PAKET   verilerini siler

EKRAN
  tree [--all]                 ekrandaki öğeler: yazı, tür, durum, dokunma noktası. Ekrana bakmanın en hızlı yolu
  shot [dosya.png]             ekran görüntüsü
  tap "yazı" | tap X Y         yazısı (ya da açıklaması, kimliği) uyan öğeye dokunur; en çok 6 sn bekler. --long: basılı tut
  type "yazı"                  odaktaki alana yazar (Türkçe ve emoji dâhil)
  key back|enter|home|tab|...  tuş
  swipe up|down|left|right     kaydırır; ya da: swipe X1 Y1 X2 Y2 [ms]
  wait "yazı" [sn]             yazı görünene dek bekler (--gone: kaybolana dek)

TELEFONUN SAHİBİ
  bildir "metin"               telefonuna bildirim yollar (ör. iş bitince)
  sor "soru" [seçenek…]        sorar, yanıtı yazar. En çok üç seçenek; yanıt elle de yazılabilir. --wait SN: beklenecek süre
                               (varsayılan 600). Yalnızca gerçekten gerektiğinde sorun

HATA AYIKLAMA
  log PAKET [satır]            uygulamanın günlüğü      crash [PAKET]   son çökmeler ve donmalar
  shell 'komut'                telefonda kabuk komutu (çıkış kodu korunur)
  push DOSYA /telefon/yolu     pull /telefon/yolu DOSYA
  reverse 8080 [yerel]         bu bilgisayardaki sunucuyu telefonun http://127.0.0.1:8080 adresinde açar
  adb                          adb kuruluysa cihazı 127.0.0.1 üzerinden ona da tanıtır

RAPOR
  rapor [dosya.html]           bu oturumda yapılanlar: komutlar, sonuçları ve ekran görüntüleri tek dosyada. Yazılan metinler
                               ve bağlantı yazılmaz; dosya bu bilgisayarda kalır

Aynı anda tek komut verin. Telefonun bağlantısı kopup ayrı ekran yenilenirse son açılan uygulama kendiliğinden yeniden açılır. "Yazı" büyük/küçük harfe bakmaz; /.../ arasına yazılırsa düzenli ifadedir.
Ayrı ekran açıksa her şey orada olur, telefonun sahibi telefonunu kullanabilir. Kişisel verilere dokunmayın.`;

const HOME = process.env.TELEFON_HOME ?? path.join(os.homedir(), ".telefon-koprusu");
const SOCKET = path.join(HOME, "kapi");
const LOG = path.join(HOME, "gunluk.txt");
const DIARY = path.join(HOME, "oturum.jsonl"), SHOTS = path.join(HOME, "kareler"), LAST = path.join(HOME, "son.json");
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
class Problem extends Error {}
const OLD = "telefondaki G-Tarayıcı bunu bilmiyor; 0.54.0 ya da yenisine güncellenmeli";
const quote = (w) => (/^[\w./:=,%@+-]+$/.test(w) ? w : `'${w.replaceAll("'", "'\\''")}'`);

// --- arka plandaki işlem: bağlantıyı tutar ---

async function serve(link) {
  const { Bridge } = await import("./kopru.mjs");
  const log = (m) => fs.appendFileSync(LOG, `${new Date().toISOString().slice(11, 19)} ${m}\n`);
  const bridge = new Bridge(link, { log });
  const state = { ended: null };
  bridge.onEnd = (why) => { state.ended = why; setTimeout(() => process.exit(0), 5000); };
  try { await bridge.start(0); } catch (e) { log(`bağlanılamadı: ${e.message}`); state.ended = `bağlanılamadı: ${e.message}`; setTimeout(() => process.exit(1), 5000); }
  const server = http.createServer((req, res) => {
    const url = new URL(req.url, "http://k");
    const answer = (o) => { res.setHeader("content-type", "application/json"); res.end(JSON.stringify(o)); };
    if (url.pathname === "/status") return answer({ code: bridge.tunnel.code, info: bridge.info, phone: bridge.tunnel.phone, ended: state.ended, port: bridge.port });
    if (state.ended) { res.statusCode = 410; return res.end(state.ended); }
    if (url.pathname === "/stop") return void bridge.close().then(() => answer({}));
    if (!bridge.info) { res.statusCode = 425; return res.end("telefonda henüz izin verilmedi"); }
    if (url.pathname === "/reverse") return void bridge.listen(Number(url.searchParams.get("port")), Number(url.searchParams.get("target"))).then((error) => answer({ error }));
    // Bir akış: gövde telefona, yanıt buraya. Kapanış nedeni (ret, kopma) son satırdadır.
    let stream, over = false, sent = false;
    res.setHeader("trailer", "x-neden");
    res.flushHeaders(); // gövde boşsa da neden gidebilsin
    const body = () => {
      req.on("data", (d) => { if (over) return; req.pause(); stream.write(d, () => req.resume()); });
      req.on("end", () => { sent = true; });
    };
    stream = bridge.open(Buffer.from(url.searchParams.get("service"), "base64url").toString("utf8"), {
      open: body,
      data: (d) => res.write(d),
      close: (why) => { over = true; res.addTrailers({ "x-neden": Buffer.from(why ?? "").toString("base64url") }); res.end(); if (!sent) req.resume(); },
    });
    res.on("close", () => { if (!over) stream.close(); });
  });
  fs.rmSync(SOCKET, { force: true });
  server.listen(SOCKET);
  for (const sig of ["SIGINT", "SIGTERM"]) process.on(sig, () => void bridge.close());
}

// --- komutların arka plandaki işlemle konuşması ---

function call(where, { body, onData } = {}) {
  return new Promise((resolve, reject) => {
    const req = http.request({ socketPath: SOCKET, path: where, method: body ? "POST" : "GET" }, (res) => {
      const parts = [];
      res.on("data", (d) => (onData && res.statusCode === 200 ? onData(d) : parts.push(d)));
      res.on("end", () => {
        const data = Buffer.concat(parts);
        if (res.statusCode !== 200) return reject(new Problem(res.statusCode === 410 ? `köprü kapandı: ${data}` : String(data)));
        resolve({ data, why: Buffer.from(res.trailers["x-neden"] ?? "", "base64url").toString("utf8").trim() });
      });
      res.on("error", reject);
    });
    req.on("error", (e) => reject(["ENOENT", "ECONNREFUSED"].includes(e.code) ? new Problem("bağlantı yok; önce: node telefon.mjs connect '<bağlantı>'") : e));
    if (body) body.pipe ? body.pipe(req) : req.end(body); else req.end();
  });
}
const status = async () => JSON.parse((await call("/status")).data);
const raw = (service, options) => call(`/open?service=${Buffer.from(service).toString("base64url")}`, options);

/** Kabuk komutu: çıktı, hata ve çıkış kodu ayrı gelir. */
async function shell(command, { onOut } = {}) {
  let rest = Buffer.alloc(0), code = null;
  const out = [], err = [];
  const { why } = await raw(`shell,v2,raw:${command}`, { body: Buffer.from([4, 0, 0, 0, 0]) /* girdi yok */, onData: (d) => {
    rest = Buffer.concat([rest, d]);
    while (rest.length >= 5 && rest.length >= 5 + rest.readUInt32LE(1)) {
      const n = rest.readUInt32LE(1), part = Buffer.from(rest.subarray(5, 5 + n));
      if (rest[0] === 1) onOut ? onOut(part) : out.push(part);
      else if (rest[0] === 2) err.push(part);
      else if (rest[0] === 3) code = part[0];
      rest = rest.subarray(5 + n);
    }
  } });
  if (code === null) throw new Problem(why || "komut yarıda kesildi; yineleyin");
  return { out: Buffer.concat(out), err: Buffer.concat(err).toString("utf8"), code };
}
async function run(...words) {
  const r = await shell(words.map(quote).join(" "));
  if (r.code !== 0) throw new Problem((r.err || r.out.toString("utf8")).trim() || `çıkış kodu ${r.code}`);
  return r.out.toString("utf8").trim();
}
const own = async (name) => ((await status()).info?.own ?? "").split(",").includes(name);

// --- ekrandaki öğeler ---

const unescape = (s) => s.replace(/&(#x?[0-9a-f]+|\w+);/gi, (_, e) => (e[0] === "#" ? String.fromCodePoint(e[1] === "x" ? parseInt(e.slice(2), 16) : Number(e.slice(1))) : { amp: "&", lt: "<", gt: ">", quot: '"', apos: "'" }[e] ?? ""));

export function parseTree(xml) {
  const nodes = [], stack = [];
  for (const m of xml.matchAll(/<node((?:\s+[\w-]+="[^"]*")*)\s*(\/?)>|<\/node>/g)) {
    if (m[0] === "</node>") { stack.pop(); continue; }
    const a = Object.fromEntries([...m[1].matchAll(/([\w-]+)="([^"]*)"/g)].map(([, k, v]) => [k, unescape(v)]));
    const [x1, y1, x2, y2] = (a.bounds?.match(/-?\d+/g) ?? [0, 0, 0, 0]).map(Number);
    const n = { text: a.text ?? "", desc: a["content-desc"] ?? "", id: a["resource-id"] ?? "", type: (a.class ?? "").split(".").pop(), pkg: a.package, box: [x1, y1, x2, y2],
      x: (x1 + x2) >> 1, y: (y1 + y2) >> 1, depth: stack.length, parent: stack.at(-1) ?? null, flags: ["clickable", "checked", "checkable", "focused", "selected", "scrollable", "password"].filter((f) => a[f] === "true") };
    if (a.enabled === "false") n.flags.push("disabled");
    nodes.push(n);
    if (!m[2]) stack.push(n);
  }
  return nodes;
}
async function tree() {
  if (await own("tree")) {
    for (let i = 0; ; i++) {
      const { data, why } = await raw("gt:tree");
      if (data.length) return parseTree(data.toString("utf8"));
      if (i === 2) throw new Problem(why || "ekran okunamadı");
      await sleep(700);
    }
  }
  const r = await shell("uiautomator dump /dev/tty"); // eski tarayıcı
  if (r.code) throw new Problem(r.err.trim());
  return parseTree(r.out.toString("utf8"));
}
const shown = (n) => n.box[2] > n.box[0] && n.box[3] > n.box[1];
export function find(nodes, wanted) {
  const re = /^\/(.+)\/$/.exec(wanted);
  const low = (s) => s.toLocaleLowerCase("tr").replaceAll("ı", "i").trim(), w = low(wanted);
  const labels = (n) => [n.text, n.desc, n.id, n.id.split("/").pop()].filter(Boolean);
  const tests = re ? [(s) => new RegExp(re[1], "i").test(s)] : [(s) => low(s) === w, (s) => low(s).startsWith(w), (s) => low(s).includes(w)];
  for (const t of tests) {
    const hits = nodes.filter((n) => shown(n) && labels(n).some(t));
    // Aynı yazı hem düğmede hem içindeki metindeyse en içteki, birden çoksa dokunulabilen öncelikli.
    const inner = hits.filter((n) => !hits.some((o) => o.parent === n));
    const touch = (n) => { for (let p = n; p; p = p.parent) if (p.flags.includes("clickable")) return true; return false; };
    if (inner.length) return inner.find(touch) ?? inner[0];
  }
  return null;
}
async function waitFor(wanted, seconds, gone = false) {
  const end = Date.now() + seconds * 1000;
  for (let nodes; ;) {
    nodes = await tree();
    const n = find(nodes, wanted);
    if (gone ? !n : n) return n ?? true;
    if (Date.now() > end) {
      const seen = [...new Set(nodes.map((x) => x.text || x.desc).filter(Boolean))].slice(0, 40).join(" | ");
      throw new Problem(`"${wanted}" ${gone ? "kaybolmadı" : "görünmedi"} (${seconds} sn). Ekranda: ${seen || "yazı yok"}`);
    }
    await sleep(400);
  }
}

// --- kurulum: yalnızca değişen kısım ---

function* entries(apk) {
  let end = apk.length - 22;
  while (end >= 0 && apk.readUInt32LE(end) !== 0x06054b50) end--;
  if (end < 0) throw new Problem("APK değil");
  let at = apk.readUInt32LE(end + 16);
  for (let i = apk.readUInt16LE(end + 10); i > 0; i--) {
    const header = apk.readUInt32LE(at + 42);
    yield { method: apk.readUInt16LE(at + 10), crc: apk.readUInt32LE(at + 16), packed: apk.readUInt32LE(at + 20), size: apk.readUInt32LE(at + 24),
      start: header + 30 + apk.readUInt16LE(header + 26) + apk.readUInt16LE(header + 28), name: apk.toString("utf8", at + 46, at + 46 + apk.readUInt16LE(at + 28)) };
    at += 46 + apk.readUInt16LE(at + 28) + apk.readUInt16LE(at + 30) + apk.readUInt16LE(at + 32);
  }
}
/** Telefondaki APK'nın içindekiler listesine göre fark (biçimi: ApkPatch.kt). */
export function makePatch(apk, index) {
  const key = (e) => `${e.crc} ${e.size} ${e.packed} ${e.method}`;
  const old = new Map(index.trim().split("\n").map((l) => { const i = l.lastIndexOf(" "); return [l.slice(0, i), Number(l.slice(i + 1))]; }));
  const parts = [];
  let done = 0, copy = null;
  const flush = () => { if (!copy) return; const b = Buffer.alloc(17); b[0] = 67; b.writeBigInt64BE(BigInt(copy.from), 1); b.writeBigInt64BE(BigInt(copy.size), 9); parts.push(b); copy = null; };
  const literal = (a, b) => { if (b <= a) return; flush(); const h = Buffer.alloc(9); h[0] = 76; h.writeBigInt64BE(BigInt(b - a), 1); parts.push(h, apk.subarray(a, b)); };
  for (const e of [...entries(apk)].sort((a, b) => a.start - b.start)) {
    const from = e.packed > 64 ? old.get(key(e)) : undefined;
    if (from === undefined || e.start < done) continue;
    literal(done, e.start);
    if (copy && copy.from + copy.size === from) copy.size += e.packed; else { flush(); copy = { from, size: e.packed }; }
    done = e.start + e.packed;
  }
  literal(done, apk.length);
  flush();
  return Buffer.concat(parts);
}
/** APK'nın paket adı: ikili AndroidManifest'in yazı havuzunda, "package" özniteliğinin değeri. */
export function packageOf(apk) {
  const e = [...entries(apk)].find((x) => x.name === "AndroidManifest.xml");
  if (!e) return null;
  const data = apk.subarray(e.start, e.start + e.packed), xml = e.method ? zlib.inflateRawSync(data) : data;
  const count = xml.readUInt32LE(16), utf8 = (xml.readUInt32LE(24) & 0x100) !== 0, base = 8 + xml.readUInt32LE(28);
  const text = (i) => {
    if (i < 0 || i >= count) return null;
    let at = base + xml.readUInt32LE(36 + i * 4);
    if (utf8) { at += xml[at] & 0x80 ? 2 : 1; const n = xml[at] & 0x80 ? ((xml[at++] & 0x7f) << 8) | xml[at++] : xml[at++]; return xml.toString("utf8", at, at + n); }
    let n = xml.readUInt16LE(at); at += 2;
    if (n & 0x8000) { n = ((n & 0x7fff) << 16) | xml.readUInt16LE(at); at += 2; }
    return xml.toString("utf16le", at, at + n * 2);
  };
  for (let at = 8; at + 8 <= xml.length; at += xml.readUInt32LE(at + 4)) {
    if (xml.readUInt16LE(at) !== 0x0102 || text(xml.readInt32LE(at + 20)) !== "manifest") continue;
    const first = at + 16 + xml.readUInt16LE(at + 24), size = xml.readUInt16LE(at + 26);
    for (let i = 0; i < xml.readUInt16LE(at + 28); i++) if (text(xml.readInt32LE(first + i * size + 4)) === "package") return text(xml.readInt32LE(first + i * size + 8));
  }
  return null;
}

const mb = (n) => `${(n / 1048576).toFixed(1)} MB`;
async function install(file, options) {
  const apk = fs.readFileSync(file), name = packageOf(apk), began = Date.now();
  const seconds = () => `${Math.round((Date.now() - began) / 1000)} sn`;
  const send = async (service, data) => {
    const { data: out, why } = await raw(service, { body: data });
    return (out.toString("utf8") || why).trim();
  };
  if (name && (await own("patch"))) {
    // Paket telefonda yoksa kardeşi temel alınır (…browser.benchmark → …browser): dosyaların çoğu aynıdır.
    let base = name, { data } = await raw(`gt:index:${base}`);
    for (const up of [name.replace(/\.[^.]+$/, "")]) if (!data.length && up.includes(".")) ({ data } = await raw(`gt:index:${(base = up)}`));
    const patch = data.length ? makePatch(apk, zlib.gunzipSync(data).toString("utf8")) : null;
    if (patch && patch.length < apk.length * 0.8) {
      console.log(`${name}: ${mb(apk.length)} yerine değişen ${mb(patch.length)} yollanıyor`);
      const r = await send(`gt:patch:${base}:-S ${patch.length} ${options.join(" ")}`, patch);
      if (/^Success/m.test(r)) return console.log(`${name} kuruldu (${seconds()})`);
      if (/INSTALL_FAILED_(UPDATE_INCOMPATIBLE|VERSION_DOWNGRADE|OLDER_SDK|INSUFFICIENT_STORAGE|USER_RESTRICTED)/.test(r)) throw new Problem(r);
      console.log(`farkla kurulamadı (${r.split("\n")[0]}); tamamı yollanıyor`);
    }
  }
  console.log(`${name ?? path.basename(file)}: ${mb(apk.length)} yollanıyor`);
  const r = await send(`exec:cmd package install -S ${apk.length} ${options.join(" ")}`, apk);
  if (!/^Success/m.test(r)) throw new Problem(r || "kurulum yanıt vermedi");
  console.log(`${name ?? "uygulama"} kuruldu (${seconds()})`);
}

// --- oturum raporu ve kopunca yeniden açma ---

let shotName = null;
const MAX_SHOTS = 40;
function keepShot(data) {
  fs.mkdirSync(SHOTS, { recursive: true, mode: 0o700 });
  shotName = `${Date.now()}.png`;
  fs.writeFileSync(path.join(SHOTS, shotName), data);
  // En yeni 40 görüntü yeter; rapor dosyası büyümesin.
  for (const old of fs.readdirSync(SHOTS).sort().slice(0, -MAX_SHOTS)) fs.rmSync(path.join(SHOTS, old));
}
/** Komutun rapora girecek hâli: yazılan metin, soru ve bağlantı girmez. */
export function diaryWords(name, words) {
  if (name === "type") return [`(${words.join(" ").length} karakter)`];
  if (name === "connect") return [];
  return words.map((w) => (w.length > 300 ? `${w.slice(0, 300)}…` : w));
}
function note(name, words, began, error) {
  if (["help", "status", "rapor", "stop"].includes(name) || !fs.existsSync(HOME)) return;
  fs.appendFileSync(DIARY, `${JSON.stringify({ at: began, ms: Date.now() - began, name, words: diaryWords(name, words), error, shot: shotName ?? undefined })}\n`, { mode: 0o600 });
}
export function report(lines, image) {
  const safe = (t) => String(t).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
  const time = (t) => new Date(t).toLocaleTimeString("tr-TR");
  const picture = (l) => { try { return l.shot ? `<img loading="lazy" alt="Ekran görüntüsü" src="data:image/png;base64,${image(l.shot).toString("base64")}">` : ""; } catch { return ""; } };
  const failed = lines.filter((l) => l.error).length, span = lines.length ? Math.round((lines.at(-1).at + lines.at(-1).ms - lines[0].at) / 60000) : 0;
  return `<!doctype html><html lang="tr"><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>Oturum raporu</title>
<style>:root{color-scheme:light dark}body{font:16px/1.5 system-ui,sans-serif;max-width:760px;margin:auto;padding:20px}li{padding:8px 0;border-bottom:1px solid #8884}ol{list-style:none;padding:0}time{opacity:.7;margin-right:10px;font-variant-numeric:tabular-nums}code{word-break:break-word}.hata{color:#c62828}@media(prefers-color-scheme:dark){.hata{color:#ff8a80}}img{display:block;max-width:min(260px,100%);margin-top:8px;border-radius:12px;border:1px solid #8886}</style>
<h1>Oturum raporu</h1><p>${lines.length} adım, ${span} dakika, ${failed} hata.</p><ol>
${lines.map((l) => `<li><time>${time(l.at)}</time><code>${safe([l.name, ...l.words].join(" "))}</code> <small>${(l.ms / 1000).toFixed(1).replace(".", ",")} sn</small>${l.error ? `<div class="hata">${safe(l.error)}</div>` : ""}${picture(l)}</li>`).join("\n")}
</ol></html>`;
}
/** Bağlantı kopup ayrı ekran yenilendiyse (numarası değişir) denenen uygulama orada yeniden açılır. */
async function reopen() {
  let last;
  try { last = JSON.parse(fs.readFileSync(LAST, "utf8")); } catch { return; }
  const info = (await status()).info;
  const display = info?.display;
  if (display === undefined || display === last.display) return;
  // Kullanıcı köprü açıkken ekranı değiştirdiyse uygulama da taşınmıştır; yeniden açılmaz, kaldığı yerden sürer.
  if (info.switched) {
    console.log(display ? `kullanıcı ayrı ekrana geçti (no ${display}); uygulama oraya taşındı` : "kullanıcı telefonun kendi ekranına geçti; uygulama oraya taşındı");
    fs.writeFileSync(LAST, JSON.stringify({ ...last, display }));
    return;
  }
  console.log(`ekran değişmiş; ${last.pkg} yeniden açılıyor`);
  await commands.open([last.pkg, last.url].filter(Boolean));
  await sleep(1500);
}
const NEEDS_APP = new Set(["tree", "shot", "tap", "type", "key", "swipe", "wait"]);

// --- komutlar ---

const KEYS = { back: "KEYCODE_BACK", home: "KEYCODE_HOME", enter: "KEYCODE_ENTER", tab: "KEYCODE_TAB", del: "KEYCODE_DEL", escape: "KEYCODE_ESCAPE", recents: "KEYCODE_APP_SWITCH", up: "KEYCODE_DPAD_UP", down: "KEYCODE_DPAD_DOWN", left: "KEYCODE_DPAD_LEFT", right: "KEYCODE_DPAD_RIGHT", play: "KEYCODE_MEDIA_PLAY_PAUSE" };
const describe = (i) => `${i.model}, Android ${i.release}, ekran ${i.screen ?? "?"}, kapsam ${i.scope}${i.apps ? ` (${i.apps})` : ""}, ${i.ownScreen ? `ayrı ekran no ${i.display}: her şey orada olur` : "ana ekranda çalışılıyor"}`;
const number = (v) => { const n = Number(v); if (!Number.isFinite(n)) throw new Problem(`sayı olmalı: ${v}`); return n; };
const need = (v, what) => { if (v === undefined || v === "") throw new Problem(`eksik: ${what} (node telefon.mjs help)`); return v; };

const commands = {
  async connect([link], flags) {
    need(link, "bağlantı");
    const now = await status().catch(() => null);
    if (now && !now.ended && now.phone) throw new Problem("zaten bağlı bir telefon var; ayrılmak için: node telefon.mjs stop");
    fs.mkdirSync(HOME, { recursive: true, mode: 0o700 });
    fs.rmSync(SOCKET, { force: true });
    fs.writeFileSync(LOG, "");
    for (const f of [DIARY, SHOTS, LAST]) fs.rmSync(f, { recursive: true, force: true });
    // Vekil sunucu kullanan ortamlarda (ör. bulut oturumları) Node'un bunu bilmesi gerekir. Bağlantı gizlidir, işlem listesinde görünmesin.
    const env = { ...process.env, NODE_USE_ENV_PROXY: "1", NODE_NO_WARNINGS: "1", TELEFON_BAGLANTI: link };
    spawn(process.execPath, [fileURLToPath(import.meta.url), "_serve"], { detached: true, stdio: ["ignore", "ignore", fs.openSync(LOG, "a")], env }).unref();
    const end = Date.now() + number(flags.wait ?? 100) * 1000;
    let told = false;
    for (;;) {
      await sleep(400);
      const s = await status().catch(() => null);
      if (s?.ended) throw new Problem(s.ended);
      if (s && !told) { told = true; console.log(`kod: ${s.code} — telefonun sahibine söyleyin: aynı kodu görünce "İzin ver"e dokunsun`); }
      if (s?.info) return console.log(`bağlandı: ${describe(s.info)}\n${s.info.note ?? ""}`);
      if (Date.now() > end) {
        if (!s) throw new Problem(`başlatılamadı: ${fs.readFileSync(LOG, "utf8").trim().split("\n").pop()}`);
        return console.log("izin bekleniyor; bağlantı açık kalıyor. İzin verilince: node telefon.mjs status");
      }
    }
  },
  async status() {
    const s = await status();
    if (s.ended) throw new Problem(`köprü kapandı: ${s.ended}`);
    console.log(s.info ? `${s.phone ? "bağlı" : "telefonun interneti koptu, bekleniyor"}: ${describe(s.info)}\n${s.info.note ?? ""}` : `kod: ${s.code} — telefonda izin bekleniyor`);
  },
  async stop() { await call("/stop").catch((e) => { if (!/kapandı/.test(e.message)) throw e; }); console.log("köprü kapatıldı"); },
  async install([file], flags) { await install(need(file, "APK dosyası"), ["-r", "-t", ...(flags.g ? ["-g"] : [])]); },
  async uninstall([pkg]) { console.log(await run("pm", "uninstall", need(pkg, "paket"))); },
  async open([pkg, url]) {
    need(pkg, "paket");
    const main = (await run("cmd", "package", "resolve-activity", "--brief", "-c", "android.intent.category.LAUNCHER", pkg)).split("\n").pop();
    if (!main.includes("/") && !url) throw new Problem(`${pkg} kurulu değil ya da açılış ekranı yok`);
    const out = await run("am", "start", "-W", ...(url ? ["-a", "android.intent.action.VIEW", "-d", url, "-p", pkg] : ["-n", main]));
    if (/Error/.test(out)) throw new Problem(out);
    fs.writeFileSync(LAST, JSON.stringify({ pkg, url, display: (await status()).info?.display }));
    console.log(out.split("\n").filter((l) => /Status|LaunchState|Activity:|TotalTime/.test(l)).join("  ") || "açıldı");
  },
  async close([pkg]) { await run("am", "force-stop", need(pkg, "paket")); console.log("kapatıldı"); },
  async clear([pkg]) { console.log(await run("pm", "clear", need(pkg, "paket"))); },
  async tree(_, flags) {
    const nodes = (await tree()).filter((n) => shown(n) && (flags.all || n.text || n.desc || n.flags.some((f) => f !== "disabled")));
    // Yazısı olmayan düğmenin adı içindeki metindedir; ikisi tek satırda görünsün.
    console.log(nodes.map((n) => `${String(n.x).padStart(5)},${String(n.y).padEnd(5)} ${n.type}${n.text ? ` "${n.text}"` : ""}${n.desc && n.desc !== n.text ? ` [${n.desc}]` : ""}${n.id ? ` #${n.id.split("/").pop()}` : ""}${n.flags.length ? ` (${n.flags.join(" ")})` : ""}`).join("\n") || "ekranda öğe yok (uygulama kapanmış olabilir: open PAKET)");
  },
  async shot([file = "ekran.png"]) {
    let data, why;
    for (let i = 0; i < 4; i++) { ({ data, why } = await raw("exec:screencap -p")); if (data.subarray(1, 4).toString() === "PNG") break; await sleep(700); }
    if (data.subarray(1, 4).toString() !== "PNG") throw new Problem(data.toString("utf8").trim() || why || "görüntü alınamadı");
    fs.writeFileSync(file, data);
    keepShot(data);
    console.log(`${path.resolve(file)} (${data.readUInt32BE(16)}x${data.readUInt32BE(20)}; dokunma noktaları bu ölçüyledir)`);
  },
  async tap(words, flags) {
    let [x, y] = words, name = "";
    if (words.length !== 2 || !words.every((w) => /^\d+$/.test(w))) {
      const n = await waitFor(need(words.join(" "), "yazı ya da X Y"), number(flags.wait ?? 6));
      if (n.flags.includes("disabled")) console.log("uyarı: öğe devre dışı görünüyor");
      [x, y, name] = [n.x, n.y, ` "${n.text || n.desc || n.id}"`];
    }
    if (flags.long) await run("input", "swipe", x, y, x, y, "700"); else await run("input", "tap", x, y);
    console.log(`dokunuldu:${name} ${x},${y}`);
  },
  async type(words) {
    const text = need(words.join(" "), "yazı");
    if (await own("text")) {
      const { why } = await raw(`gt:text:${text}`);
      if (!why) return console.log("yazıldı");
      if (!/^[\x20-\x7e]+$/.test(text)) throw new Problem(why);
    } else if (!/^[\x20-\x7e]+$/.test(text)) throw new Problem("bu tarayıcı sürümü yalnızca İngilizce harf yazabilir; G-Tarayıcı'yı güncelleyin");
    await run("input", "text", text.replaceAll(" ", "%s"));
    console.log("yazıldı");
  },
  async key([name]) { await run("input", "keyevent", KEYS[need(name, "tuş").toLowerCase()] ?? name.toUpperCase()); console.log("tamam"); },
  async swipe(w) {
    let p = w;
    if (/^(up|down|left|right)$/.test(w[0])) {
      const { info } = await status(), nodes = await tree().catch(() => []);
      const [W, H] = nodes[0] ? nodes[0].box.slice(2) : (info.screen ?? "1080x2400").split(/[x@]/).map(Number);
      const c = [W >> 1, H >> 1], far = 0.27;
      const d = { up: [0, -H * far], down: [0, H * far], left: [-W * far, 0], right: [W * far, 0] }[w[0]];
      p = [c[0] - d[0], c[1] - d[1], c[0] + d[0], c[1] + d[1], 300].map(Math.round);
    }
    if (p.length < 4) throw new Problem("swipe up|down|left|right ya da X1 Y1 X2 Y2 [ms]");
    await run("input", "swipe", ...p.map((v) => String(number(v))));
    console.log("kaydırıldı");
  },
  async wait([text, seconds = "20"], flags) { const n = await waitFor(need(text, "yazı"), number(seconds), flags.gone); console.log(n === true ? "kayboldu" : `göründü: "${n.text || n.desc}" ${n.x},${n.y}`); },
  async bildir(words) {
    const text = need(words.join(" "), "metin");
    if (!(await own("notify"))) throw new Problem(OLD);
    const { why } = await raw(`gt:notify:${text}`);
    if (why) throw new Problem(why);
    console.log("bildirildi");
  },
  async sor([question, ...options], flags) {
    need(question, "soru");
    if (!(await own("ask"))) throw new Problem(OLD);
    const seconds = number(flags.wait ?? 600);
    const late = setTimeout(() => { console.error(`HATA: ${seconds} saniyede yanıt gelmedi; soru geri çekildi`); process.exit(3); }, seconds * 1000);
    const { data, why } = await raw(`gt:ask:${[question, ...options].map((w) => w.replaceAll("\t", " ")).join("\t")}`);
    clearTimeout(late);
    if (!data.length) throw new Problem(why || "yanıt gelmedi");
    console.log(data.toString("utf8"));
  },
  async log([pkg, lines = "200"]) {
    need(pkg, "paket");
    const { info } = await status();
    if (info.scope !== "WHOLE_PHONE") return console.log(await run("logcat", "-d", "-t", lines));
    const pid = (await shell(`pidof ${quote(pkg)}`)).out.toString().trim().split(" ")[0];
    if (!pid) throw new Problem(`${pkg} çalışmıyor; çöktüyse: node telefon.mjs crash ${pkg}`);
    console.log(await run("logcat", "-d", `--pid=${pid}`, "-t", lines));
  },
  async crash([pkg]) {
    const { info } = await status();
    if (info.scope !== "WHOLE_PHONE") throw new Problem("çökme kaydı “Tüm telefon” izni ister; dar izinde uygulama açıkken: log PAKET");
    const text = await run("logcat", "-b", "crash", "-d", "-t", "600");
    const blocks = text.split(/(?=^.*(?:FATAL EXCEPTION|\*\*\* \*\*\*))/m).filter((b) => !pkg || b.includes(pkg));
    console.log(blocks.slice(-3).join("\n").trim() || "çökme kaydı yok");
    if (pkg) console.log((await run("dumpsys", "activity", "exit-info", pkg)).split("\n").filter((l) => /timestamp|reason|description/.test(l)).slice(0, 12).join("\n"));
  },
  async shell(words) {
    const r = await shell(need(words.join(" "), "komut"), { onOut: (d) => process.stdout.write(d) });
    if (r.err) process.stderr.write(r.err);
    process.exitCode = r.code;
  },
  async push([from, to]) {
    const data = fs.readFileSync(need(from, "dosya"));
    const target = quote(need(to, "telefondaki yol"));
    const { data: out, why } = await raw(`exec:head -c ${data.length} > ${target} && sha256sum < ${target}`, { body: data });
    if (out.toString().split(" ")[0] !== crypto.createHash("sha256").update(data).digest("hex")) throw new Problem(out.toString().trim() || why || "dosya yazılamadı");
    console.log(`${mb(data.length)} yollandı`);
  },
  async pull([from, to]) {
    const r = await shell(`cat ${quote(need(from, "telefondaki yol"))}`);
    if (r.code) throw new Problem(r.err.trim());
    fs.writeFileSync(to ?? path.basename(from), r.out);
    console.log(`${path.resolve(to ?? path.basename(from))} (${mb(r.out.length)})`);
  },
  async reverse([port, target = port]) {
    const { error } = JSON.parse((await call(`/reverse?port=${number(need(port, "bağlantı noktası"))}&target=${number(target)}`)).data);
    if (error) throw new Problem(error);
    console.log(`telefonda http://127.0.0.1:${port} → bu bilgisayarda ${target}`);
  },
  async rapor([file = "rapor.html"]) {
    if (!fs.existsSync(DIARY)) throw new Problem("bu oturumda kayıt yok");
    const lines = fs.readFileSync(DIARY, "utf8").trim().split("\n").map((l) => JSON.parse(l));
    fs.writeFileSync(file, report(lines, (name) => fs.readFileSync(path.join(SHOTS, name))));
    console.log(`${path.resolve(file)} (${lines.length} adım, ${lines.filter((l) => l.error).length} hata, ${lines.filter((l) => l.shot).length} görüntü)`);
  },
  async adb() {
    const { port, info } = await status();
    if (!info) throw new Problem("telefonda henüz izin verilmedi");
    const [error, out] = await new Promise((r) => execFile("adb", ["connect", `127.0.0.1:${port}`], (e, o) => r([e, o])));
    if (error) throw new Problem("adb kurulu değil; diğer komutlar onsuz çalışır");
    console.log(`${out.trim()}  (adb -s 127.0.0.1:${port} …)`);
  },
  async help() { console.log(HELP); },
};

if (process.argv[1] && import.meta.url === pathToFileURL(fs.realpathSync(process.argv[1])).href) {
  const [name = "help", ...rest] = process.argv.slice(2);
  if (Number(process.versions.node.split(".")[0]) < 22) { console.error("Node.js 22 ya da yenisi gerekir"); process.exit(2); }
  if (name === "_serve") {
    const link = process.env.TELEFON_BAGLANTI;
    delete process.env.TELEFON_BAGLANTI;
    await serve(link);
  } else {
    // Kabuk komutu olduğu gibi geçer; ötekilerde --seçenek ve -g ayrılır.
    const flags = {}, words = [];
    for (let i = 0; i < rest.length; i++) {
      const m = name === "shell" || name === "type" ? null : /^(?:--(all|long|gone|wait)|-(g))(?:=(.*))?$/.exec(rest[i]);
      if (!m) words.push(rest[i]); else flags[m[1] ?? m[2]] = m[3] ?? (m[1] === "wait" ? rest[++i] : true);
    }
    const command = Object.hasOwn(commands, name) ? commands[name] : null;
    if (!command) { console.error(`bilinmeyen komut: ${name}\n\n${HELP}`); process.exit(2); }
    const began = Date.now();
    let error;
    try { if (NEEDS_APP.has(name)) await reopen(); await command(words, flags); } catch (e) { error = String(e.message ?? e).slice(0, 400); console.error(e instanceof Problem || e.code === "ENOENT" ? `HATA: ${e.message}` : e); process.exitCode = 1; }
    try { note(name, words, began, error); } catch { /* rapor yazılamasa da komut çalışmıştır */ }
  }
}
