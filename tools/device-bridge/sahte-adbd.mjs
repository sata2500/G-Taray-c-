// Denetimler için telefonun hata ayıklama hizmetinin (adbd) yerine geçer: TLS'li bağlantı, eski imzalı kimlik denetimi
// ve eşleştirme. Komutları bu bilgisayarda, PATH'in başına konan sahte telefon komutlarıyla çalıştırır.
import crypto from "node:crypto";
import fs from "node:fs";
import net from "node:net";
import os from "node:os";
import path from "node:path";
import tls from "node:tls";
import { spawn, execFileSync } from "node:child_process";

const A = { CNXN: 0x4e584e43, OPEN: 0x4e45504f, OKAY: 0x59414b4f, WRTE: 0x45545257, CLSE: 0x45534c43, STLS: 0x534c5453, AUTH: 0x48545541 };

export class FakeAdbd {
  constructor({ dir = fs.mkdtempSync(path.join(os.tmpdir(), "adbd-")), auth = "tls" } = {}) {
    this.dir = dir; this.auth = auth; this.allowed = null; this.log = [];
    this.front = "com.gtarayici.browser.debug/.MainActivity"; this.focus = null;
    execFileSync("openssl", ["req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", `${dir}/k.pem`, "-out", `${dir}/c.pem`, "-days", "2", "-subj", "/CN=adbd"], { stdio: "ignore" });
    this.tls = { key: fs.readFileSync(`${dir}/k.pem`), cert: fs.readFileSync(`${dir}/c.pem`), minVersion: "TLSv1.3", requestCert: true, rejectUnauthorized: false, isServer: true };
    fs.mkdirSync(`${dir}/bin`);
    const bin = (name, body) => fs.writeFileSync(`${dir}/bin/${name}`, `#!/bin/sh\n${body}\n`, { mode: 0o755 });
    bin("dumpsys", `case "$1" in activity) printf '    topResumedActivity=ActivityRecord{1 u0 %s t1}\\n' "$(cat ${dir}/front)";; window) printf '  mCurrentFocus=Window{2 u0 %s}\\n' "$(cat ${dir}/focus)";; *) echo "dump $*";; esac`);
    bin("pidof", `[ "$1" = com.gtarayici.browser.debug ] && echo 4321`);
    bin("logcat", `echo "logcat $*"`);
    bin("input", `echo "input $*"`);
    bin("am", `echo "am $*"`);
    bin("getprop", `echo "prop $*"`);
    bin("screencap", `printf PNG`);
    bin("cmd", `shift; shift; while [ $# -gt 0 ]; do [ "$1" = -S ] && size=$2; shift; done; head -c "$size" > ${dir}/kurulan.apk; echo Success`);
    this.show(this.front);
  }
  show(front, focus = front) { fs.writeFileSync(`${this.dir}/front`, front); fs.writeFileSync(`${this.dir}/focus`, focus); }

  listen(port) { return new Promise((r) => { this.server = net.createServer((s) => this.connection(s)).listen(port, "127.0.0.1", () => r(this.server.address().port)); }); }

  /** Eşleştirme: TLS'i burada bitirir, dışa aktarılan anahtarı ve düz veriyi [back] bağlantı noktasındaki asıl koda verir. */
  static pairing(options, back) {
    return new Promise((r) => {
      const server = tls.createServer(options, (s) => {
        const c = net.connect(back, "127.0.0.1");
        c.write(s.exportKeyingMaterial(64, "adb-label\0"));
        s.pipe(c).pipe(s);
        s.on("error", () => c.destroy()); c.on("error", () => s.destroy());
      }).listen(0, "127.0.0.1", () => r(server));
    });
  }

  connection(raw) {
    let sock = raw, buf = Buffer.alloc(0), next = 1;
    const streams = new Map();
    const send = (cmd, a0, a1, data = Buffer.alloc(0)) => {
      const h = Buffer.alloc(24);
      [cmd, a0, a1, data.length, 0, (cmd ^ 0xffffffff) >>> 0].forEach((v, i) => h.writeUInt32LE(v >>> 0, i * 4));
      sock.write(Buffer.concat([h, data]));
    };
    const hello = () => send(A.CNXN, 0x01000001, 1048576, Buffer.from("device::ro.product.name=sahte;ro.product.model=Sahte;ro.product.device=sahte;features=shell_v2,cmd"));
    const token = crypto.randomBytes(20);
    const onData = (d) => {
      buf = Buffer.concat([buf, d]);
      while (buf.length >= 24 && buf.length >= 24 + buf.readUInt32LE(12)) {
        const n = buf.readUInt32LE(12), p = { cmd: buf.readUInt32LE(0), a0: buf.readUInt32LE(4), a1: buf.readUInt32LE(8), data: Buffer.from(buf.subarray(24, 24 + n)) };
        buf = buf.subarray(24 + n);
        handle(p);
      }
    };
    const handle = ({ cmd, a0, a1, data }) => {
      if (cmd === A.CNXN) return this.auth === "tls" ? send(A.STLS, 0x01000000, 0) : send(A.AUTH, 1, 0, token);
      if (cmd === A.AUTH) {
        // Tanınmayan anahtarı kullanıcı telefondaki pencereden kabul etmiş gibi davranır; anahtarın biçimi denetlenir.
        if (a0 === 3) return data.at(-1) === 0 && Buffer.from(data.toString().split(" ")[0], "base64").length === 524 ? hello() : raw.destroy();
        let ok = false;
        try { ok = crypto.publicDecrypt(this.allowed, data).subarray(-20).equals(token); } catch { /* yabancı anahtar */ }
        return ok ? hello() : send(A.AUTH, 1, 0, token);
      }
      if (cmd === A.STLS) {
        raw.off("data", onData);
        sock = new tls.TLSSocket(raw, this.tls);
        sock.on("error", () => {});
        sock.on("secure", () => {
          const cert = sock.getPeerCertificate();
          const same = cert.raw && this.allowed && new crypto.X509Certificate(cert.raw).publicKey.equals(this.allowed);
          if (!same) return sock.destroy();
          sock.on("data", onData);
          hello();
        });
        return;
      }
      if (cmd === A.OPEN) return open(a0, data.toString().replace(/\0+$/, ""));
      const s = streams.get(a1);
      if (!s) return;
      if (cmd === A.OKAY) { s.busy = false; s.pump(); }
      if (cmd === A.WRTE) s.input(data, () => send(A.OKAY, a1, a0));
      if (cmd === A.CLSE) { streams.delete(a1); s.child.kill(); }
    };
    const open = (remote, service) => {
      this.log.push(service);
      const m = /^(shell|exec)(,v2[^:]*)?:([\s\S]*)$/.exec(service);
      if (!m) return send(A.CLSE, 0, remote);
      const id = next++, v2 = !!m[2];
      const child = spawn("/bin/sh", ["-c", m[3]], { env: { ...process.env, PATH: `${this.dir}/bin:${process.env.PATH}` } });
      const pack = (kind, d) => { if (!v2) return d; const h = Buffer.alloc(5); h[0] = kind; h.writeUInt32LE(d.length, 1); return Buffer.concat([h, d]); };
      const s = { child, queue: [], busy: false, over: false, pending: Buffer.alloc(0),
        pump() {
          if (s.busy) return;
          if (s.queue.length) { s.busy = true; send(A.WRTE, id, remote, s.queue.shift()); if (s.queue.length < 8) child.stdout.resume(); }
          else if (s.over) { streams.delete(id); send(A.CLSE, id, remote); }
        },
        input(d, ok) {
          if (!v2) return child.stdin.write(d, () => ok());
          s.pending = Buffer.concat([s.pending, d]);
          while (s.pending.length >= 5 && s.pending.length >= 5 + s.pending.readUInt32LE(1)) {
            const n = s.pending.readUInt32LE(1), part = s.pending.subarray(5, 5 + n);
            if (s.pending[0] === 0) child.stdin.write(part); else if (s.pending[0] === 4) child.stdin.end();
            s.pending = s.pending.subarray(5 + n);
          }
          ok();
        } };
      child.stdin.on("error", () => {});
      streams.set(id, s);
      send(A.OKAY, id, remote);
      const out = (kind) => (d) => { s.queue.push(pack(kind, d)); if (s.queue.length > 16) child.stdout.pause(); s.pump(); };
      child.stdout.on("data", out(1));
      child.stderr.on("data", out(2));
      child.on("close", (code) => { if (v2) s.queue.push(pack(3, Buffer.from([code ?? 1]))); s.over = true; s.pump(); });
    };
    raw.on("data", onData);
    raw.on("error", () => {});
  }
}
