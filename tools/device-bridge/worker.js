// Cihaz köprüsünün buluşma noktası (Cloudflare Worker + Durable Object). Telefondaki G-Tarayıcı (WebSocket) bir oda açar,
// bağlantıyı alan araç (ana taraf, düz HTTPS) o odaya katılır. İçerik iki uç arasında şifrelidir; burada okunamaz,
// diske yazılmaz ve günlüğe geçmez. Oda yalnızca bellekte yaşar.
import { DurableObject } from "cloudflare:workers";
import kanal from "./kanal.mjs.txt";
import kopru from "./kopru.mjs.txt";

const MAX_BODY = 2 * 1024 * 1024;       // tek istekte ana taraftan gelebilecek en çok veri
const MAX_QUEUE = 16 * 1024 * 1024;     // bir yönde bekleyebilecek en çok veri
const MAX_BATCH = 1024 * 1024;          // tek yanıtta ana tarafa verilen veri
const HOST_SILENT_MS = 15 * 60 * 1000;  // ana taraf bu kadar susarsa oda kapanır
const DAY_MS = 24 * 60 * 60 * 1000;
const PHONE_GONE_MS = 10 * 60 * 1000;   // telefon bu kadar dönmezse oda kapanır

const KEY = /^[A-Za-z0-9_-]{80,100}$/;

const json = (status, body) => Response.json(body, { status, headers: { "cache-control": "no-store" } });

/** Sıra numaralı çerçeveler: karşı taraf aldığını bildirene kadar tutulur, kopan bağlantıda veri kaybolmaz. */
export class Queue {
  constructor() { this.frames = []; this.bytes = 0; this.last = 0; }
  /** Sırası gelen çerçeveyi ekler; yinelenen sessizce atlanır, atlama varsa false. */
  push(seq, data) {
    if (seq <= this.last) return true;
    if (seq !== this.last + 1) return false;
    this.frames.push({ seq, data });
    this.bytes += data.byteLength;
    this.last = seq;
    return true;
  }
  ack(seq) {
    while (this.frames.length && this.frames[0].seq <= seq) this.bytes -= this.frames.shift().data.byteLength;
  }
}

const seqOf = (frame) => Number(new DataView(frame.buffer, frame.byteOffset, 8).getBigUint64(0));

export function splitBatch(body) {
  const view = new DataView(body.buffer, body.byteOffset, body.byteLength);
  const out = [];
  let at = 0;
  while (at < body.byteLength) {
    if (at + 4 > body.byteLength) return null;
    const size = view.getUint32(at);
    if (size < 24 || at + 4 + size > body.byteLength) return null;
    out.push(body.slice(at + 4, at + 4 + size));
    at += 4 + size;
  }
  return out;
}

export function joinBatch(frames) {
  const out = new Uint8Array(frames.reduce((n, f) => n + 4 + f.byteLength, 0));
  const view = new DataView(out.buffer);
  let at = 0;
  for (const f of frames) {
    view.setUint32(at, f.byteLength);
    out.set(f, at + 4);
    at += 4 + f.byteLength;
  }
  return out;
}

export class Room extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.hostToken = null;
    this.phoneToken = null;
    this.hostKey = null;
    this.phone = null;
    this.toPhone = new Queue();
    this.toHost = new Queue();
    this.waiting = null;
    this.hostSeen = 0;
    this.phoneSeen = Date.now();
    this.closed = null;
    this.epoch = 0;
    // Cloudflare nesneyi yeniden başlatabilir; kuyruklar yalnızca bellektedir ve kaybolur. Kimlikler saklanır, iki uç
    // yeni dönemle (yeni anahtar, sıfırdan sıra) sürdürür; yarım kalan komutlar kopmuş görünür, oturum yaşar.
    ctx.blockConcurrencyWhile(async () => {
      const saved = await ctx.storage.get("oda");
      if (!saved) return;
      Object.assign(this, saved);
      this.epoch++;
      this.hostSeen = Date.now();
      this.save();
      this.watch();
    });
  }

  save() { void this.ctx.storage.put("oda", { hostToken: this.hostToken, phoneToken: this.phoneToken, hostKey: this.hostKey, epoch: this.epoch }); }

  /** Kimse dönmediyse saklananları temizler. */
  async alarm() { if (!this.phone) this.end("süre doldu"); else await this.ctx.storage.setAlarm(Date.now() + DAY_MS); }

  async fetch(request) {
    const url = new URL(request.url);
    const action = url.pathname.split("/")[3];
    const token = request.headers.get("x-token") ?? "";
    if (!/^[0-9a-f]{32,64}$/.test(token)) return json(401, { error: "token" });
    if (this.closed) return json(410, { error: this.closed });
    if (action === "phone") return this.join(request, url, token);
    if (this.phoneToken === null) return json(404, { error: "oda yok" });
    if (this.hostToken === null) {
      // Bağlantıyı ilk kullanan ana taraf olur; ikinci bir kullanıcı giremez.
      const key = request.headers.get("x-key") ?? "";
      if (!KEY.test(key)) return json(400, { error: "anahtar" });
      this.hostToken = token;
      this.hostKey = key;
      this.save();
      this.greet();
    }
    if (token !== this.hostToken) return json(403, { error: "dolu" });
    this.hostSeen = Date.now();
    if (Number(request.headers.get("x-epoch") ?? 0) !== this.epoch) return json(409, { epoch: this.epoch });
    if (action === "down") return this.down(url);
    if (action === "up") return this.up(request);
    if (action === "close") { this.end("bitti"); return json(200, {}); }
    return json(404, { error: "yol" });
  }

  watch() {
    this.timer = setInterval(() => {
      if (this.hostToken !== null && Date.now() - this.hostSeen > HOST_SILENT_MS) this.end("karşı taraf sustu");
      else if (!this.phone && Date.now() - this.phoneSeen > PHONE_GONE_MS) this.end("telefon dönmedi");
    }, 60_000);
  }

  greet() { if (this.hostKey) this.send(JSON.stringify({ host: this.hostKey, epoch: this.epoch })); }

  end(reason) {
    this.closed = reason;
    void this.ctx.storage.deleteAlarm();
    void this.ctx.storage.deleteAll();
    clearInterval(this.timer);
    try { this.phone?.close(4000, reason); } catch { /* zaten kapalı */ }
    this.phone = null;
    this.toPhone = new Queue();
    this.toHost = new Queue();
    this.wake();
  }

  wake() { const w = this.waiting; this.waiting = null; w?.(); }

  async down(url) {
    const after = Number(url.searchParams.get("after") ?? 0);
    const wait = Math.min(Math.max(Number(url.searchParams.get("wait") ?? 0), 0), 25);
    this.toHost.ack(after);
    const known = url.searchParams.get("phone") === "1";
    if (!this.toHost.frames.length && wait && known === !!this.phone) {
      this.wake(); // aynı anda tek bekleyen
      await new Promise((resolve) => {
        const timer = setTimeout(resolve, wait * 1000);
        this.waiting = () => { clearTimeout(timer); resolve(); };
      });
    }
    if (this.closed) return json(410, { error: this.closed });
    const batch = [];
    let size = 0;
    for (const f of this.toHost.frames) {
      if (batch.length && size + f.data.byteLength > MAX_BATCH) break;
      batch.push(f.data);
      size += f.data.byteLength;
    }
    return new Response(joinBatch(batch), {
      headers: {
        "content-type": "application/octet-stream", "cache-control": "no-store",
        "x-phone": this.phone ? "1" : "0",
      },
    });
  }

  async up(request) {
    if (Number(request.headers.get("content-length") ?? 0) > MAX_BODY) return json(413, { error: "büyük" });
    const body = new Uint8Array(await request.arrayBuffer());
    if (body.byteLength > MAX_BODY) return json(413, { error: "büyük" });
    if (this.toPhone.bytes + body.byteLength > MAX_QUEUE) return json(429, { error: "dolu" });
    const frames = splitBatch(body);
    if (!frames) return json(400, { error: "biçim" });
    for (const f of frames) {
      const seq = seqOf(f);
      const fresh = seq > this.toPhone.last;
      if (!this.toPhone.push(seq, f)) return json(409, { error: "sıra", last: this.toPhone.last });
      if (fresh) this.send(f);
    }
    return json(200, { phone: !!this.phone, last: this.toPhone.last });
  }

  send(data) { try { this.phone?.send(data); } catch { /* kopan soket yeniden bağlanınca tamamlanır */ } }

  join(request, url, token) {
    if (request.headers.get("upgrade")?.toLowerCase() !== "websocket") return json(426, { error: "websocket" });
    // Odayı açan telefon sahibidir; sonraki bağlantılar yalnızca aynı belirteçle (yeniden bağlanma) girer.
    if (this.phoneToken === null) {
      if (url.searchParams.get("new") !== "1") return json(410, { error: "oda kapandı" });
      this.phoneToken = token;
      this.save();
      void this.ctx.storage.setAlarm(Date.now() + DAY_MS);
      this.watch();
    }
    if (token !== this.phoneToken) return json(403, { error: "dolu" });
    try { this.phone?.close(4001, "yenilendi"); } catch { /* zaten kapalı */ }
    const [client, server] = Object.values(new WebSocketPair());
    server.accept();
    server.binaryType = "arraybuffer";
    this.phone = server;
    server.addEventListener("message", ({ data }) => this.fromPhone(server, data));
    const gone = () => { if (this.phone === server) { this.phone = null; this.phoneSeen = Date.now(); this.wake(); } };
    server.addEventListener("close", gone);
    server.addEventListener("error", gone);
    if (Number(url.searchParams.get("epoch") ?? 0) === this.epoch) this.toPhone.ack(Number(url.searchParams.get("have") ?? 0));
    server.send(JSON.stringify({ have: this.toHost.last, epoch: this.epoch }));
    this.greet();
    for (const f of this.toPhone.frames) this.send(f.data);
    this.wake();
    return new Response(null, { status: 101, webSocket: client });
  }

  fromPhone(socket, data) {
    if (socket !== this.phone) return;
    if (typeof data === "string") {
      let msg;
      try { msg = JSON.parse(data); } catch { return; }
      if (Number.isSafeInteger(msg?.ack)) this.toPhone.ack(msg.ack);
      if (msg?.bye) this.end("telefon kapattı");
      return;
    }
    const frame = new Uint8Array(data);
    if (frame.byteLength < 24) return;
    if (this.toHost.bytes + frame.byteLength > MAX_QUEUE) return this.end("kuyruk doldu");
    if (!this.toHost.push(seqOf(frame), frame)) return this.end("sıra bozuldu");
    this.send(JSON.stringify({ have: this.toHost.last }));
    this.wake();
  }
}

// Bağlantının kendisi: anahtar # sonrasında olduğu için sunucuya gelmez. Sayfa insana ve yapay zekâ araçlarına ne yapılacağını anlatır.
const page = (origin) => `Cihaz köprüsü bağlantısı

Bu bağlantı, bir telefonun hata ayıklama sistemine tek kullanımlık erişim ister. Telefonun sahibi G-Tarayıcı'da izin
vermeden hiçbir şey çalışmaz.

One-time link to an Android phone's debug bridge (adb), opened by its owner in G-Tarayıcı. The owner must accept the
connection on the phone first, and decides which apps are in scope. To connect (only Node.js 22+ required):

  curl -fsSL --remote-name-all https://raw.githubusercontent.com/sata2500/G-Taray-c-/main/tools/device-bridge/{telefon,kopru,kanal}.mjs
  node telefon.mjs connect '<the full link, including everything after #>'
  node telefon.mjs help

Quote the link: it contains a secret. If you prefer plain adb, or GitHub is not reachable:

  curl -sSO ${origin}/kopru.mjs && curl -sSO ${origin}/kanal.mjs
  node kopru.mjs '<link>'      (keep it running, then: adb connect 127.0.0.1:5599)
`;

const text = (body, type = "text/plain") => new Response(body, { headers: { "content-type": `${type}; charset=utf-8`, "cache-control": "no-store", "referrer-policy": "no-referrer" } });

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/") return json(200, { ok: true, service: "gtarayici-kopru" });
    if (url.pathname === "/k") return text(page(url.origin));
    if (url.pathname === "/kopru.mjs") return text(kopru, "text/javascript");
    if (url.pathname === "/kanal.mjs") return text(kanal, "text/javascript");
    const room = /^\/r\/([0-9a-f]{32})\/(down|up|close|phone)$/.exec(url.pathname)?.[1];
    if (!room) return json(404, { error: "yol" });
    return env.ROOM.getByName(room).fetch(request);
  },
};
