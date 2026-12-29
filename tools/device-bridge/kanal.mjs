// Uçtan uca şifreli kanal ve akış çoğullama. Aynı biçimi telefonda BridgeProtocol.kt uygular; biri değişirse ikisi değişmeli.
import crypto from "node:crypto";

export const T = { OPEN: 1, OKAY: 2, DATA: 3, CLOSE: 4, CREDIT: 5, HELLO: 6, LISTEN: 7, LISTENING: 8, BYE: 9 };
export const WINDOW = 1024 * 1024;  // bir akışta onay beklemeden gönderilebilecek veri
export const CHUNK = 128 * 1024;    // bir çerçevedeki en çok veri

const b64 = (buf) => Buffer.from(buf).toString("base64url");
export const newKeys = () => { const e = crypto.createECDH("prime256v1"); e.generateKeys(); return e; };
export const publicKey = (ecdh) => b64(ecdh.getPublicKey());

/** Bağlantı: https://SUNUCU/k#GİZLİ.TELEFON_ANAHTARI — oda numarası gizliden türer, sunucu gizliyi göremez. */
export function parseLink(link) {
  const m = /^(https?:\/\/[^/?#]+)\/k#([A-Za-z0-9_-]{43})\.([A-Za-z0-9_-]{80,100})$/.exec(link.trim());
  if (!m) throw new Error("bağlantı geçersiz ya da eksik");
  return { server: m[1], secret: m[2], phoneKey: m[3], room: roomOf(m[2]) };
}
export const roomOf = (secret) => crypto.createHash("sha256").update(`gt-kopru-oda ${secret}`).digest("hex").slice(0, 32);

/**
 * İki yönün AES-256-GCM anahtarları: ECDH (P-256) + bağlantıdaki gizli, HKDF-SHA256 ile. Gizli sayesinde araya giren
 * sunucu kendini araç gibi gösteremez.
 */
export function deriveKeys(ecdh, peer, secret, hostKey, phoneKey, epoch = 0) {
  const shared = ecdh.computeSecret(Buffer.from(peer, "base64url"));
  const make = (dir) => Buffer.from(crypto.hkdfSync("sha256", shared, Buffer.from(secret, "base64url"), `gt-kopru-1 ${dir} ${hostKey} ${phoneKey}${epoch ? ` ${epoch}` : ""}`, 32));
  return { toPhone: make("ana>telefon"), toHost: make("telefon>ana") };
}

/** Araçta ve telefondaki izin penceresinde görünen kod: ana tarafın anahtarının özetinden. */
export const shortCode = (hostKey) => String(crypto.createHash("sha256").update(hostKey).digest().readUInt32BE(0) % 10000).padStart(4, "0");

const nonce = (seq) => { const n = Buffer.alloc(12); n.writeBigUInt64BE(BigInt(seq), 4); return n; };

/** Çerçeve: 8 bayt sıra + şifreli veri + 16 bayt etiket. Sıra hem tek kullanımlık sayı hem doğrulanan ek veridir. */
export function seal(key, seq, plain) {
  const n = nonce(seq), head = n.subarray(4);
  const c = crypto.createCipheriv("aes-256-gcm", key, n);
  c.setAAD(head);
  return Buffer.concat([head, c.update(plain), c.final(), c.getAuthTag()]);
}

export function open(key, seq, frame) {
  if (frame.length < 24 || frame.readBigUInt64BE(0) !== BigInt(seq)) throw new Error("sıra bozuk");
  const d = crypto.createDecipheriv("aes-256-gcm", key, nonce(seq));
  d.setAAD(frame.subarray(0, 8));
  d.setAuthTag(frame.subarray(frame.length - 16));
  return Buffer.concat([d.update(frame.subarray(8, frame.length - 16)), d.final()]);
}

/** İleti: 1 bayt tür + 4 bayt akış numarası + yük. Ana tarafın açtığı akışlar tek, telefonunkiler çift sayıdır. */
export function message(type, stream, payload = Buffer.alloc(0)) {
  const head = Buffer.alloc(5);
  head[0] = type;
  head.writeUInt32BE(stream, 1);
  return Buffer.concat([head, Buffer.isBuffer(payload) ? payload : Buffer.from(payload)]);
}
export const parse = (buf) => ({ type: buf[0], stream: buf.readUInt32BE(1), payload: buf.subarray(5) });
export const u32 = (n) => { const b = Buffer.alloc(4); b.writeUInt32BE(n); return b; };

/** Bir akışın gönderme tarafı: karşı taraf yer açtıkça yollar. */
export class Sender {
  constructor(emit) { this.emit = emit; this.credit = WINDOW; this.queue = []; }
  /** `done` verinin tamamı yola çıkınca çağrılır (kaynağı yavaşlatmak için). */
  write(data, done) { this.queue.push({ data, done }); this.pump(); }
  grant(n) { this.credit += n; this.pump(); }
  pump() {
    while (this.queue.length && this.credit > 0) {
      const head = this.queue[0];
      const n = Math.min(this.credit, CHUNK, head.data.length);
      if (n) this.emit(head.data.subarray(0, n));
      this.credit -= n;
      head.data = head.data.subarray(n);
      if (!head.data.length) { this.queue.shift(); head.done?.(); }
    }
  }
}
