// Tarayıcının köprü kodunu (Kotlin) bilgisayarda çalıştırıp gerçek adb, gerçek Worker ve sahte adbd ile sınar.
//   ADB=.../adb WRANGLER=.../wrangler GRADLE="./gradlew" node test-telefon.mjs
import assert from "node:assert/strict";
import crypto from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { execFile, spawn } from "node:child_process";
import zlib from "node:zlib";
import { Bridge } from "./kopru.mjs";
import { fakeZip } from "./sahte-zip.mjs";
import { makePatch } from "./telefon.mjs";
import { FakeAdbd } from "./sahte-adbd.mjs";

const here = import.meta.dirname, port = 18788, adbPort = 15598, adbServer = 15038, server = `http://127.0.0.1:${port}`;
const ADB = process.env.ADB ?? "adb", scope = process.env.KAPSAM ?? "DEBUG_APP";
const dir = fs.mkdtempSync(path.join(os.tmpdir(), "telefon-"));
const app = "com.gtarayici.browser.debug";
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const until = async (fn, what, ms = 60000) => { const end = Date.now() + ms; for (;;) { const v = await fn(); if (v) return v; if (Date.now() > end) throw new Error(`zaman aşımı: ${what}`); await sleep(100); } };
const file = (name) => until(() => fs.existsSync(`${dir}/${name}`) && fs.statSync(`${dir}/${name}`).size > 0 && fs.readFileSync(`${dir}/${name}`), name, 110000);
const adb = (...args) => new Promise((resolve) => execFile(ADB, ["-P", String(adbServer), ...args], { encoding: "buffer", maxBuffer: 64e6, timeout: 20000, env: { ...process.env, HOME: dir } }, (e, out, err) => resolve({ code: e ? (e.code ?? 1) : 0, out: args[0] === "exec-out" ? out : String(out), err: String(err) })));
const key = (der) => crypto.createPublicKey({ key: der, format: "der", type: "spki" });

const wrangler = spawn(process.env.WRANGLER ?? "wrangler", ["dev", "--port", String(port), "--ip", "127.0.0.1", "--log-level", "error", "--persist-to", `${dir}/durum`], { cwd: here, stdio: "ignore", detached: true, env: { ...process.env, CI: "1", WRANGLER_SEND_METRICS: "false" } });
const [cmd, ...rest] = (process.env.GRADLE ?? "./gradlew").split(" ");
const gradle = spawn(cmd, [...rest, ":app:testDebugUnitTest", "--rerun", "--tests", "*BridgeInteropTest", "-q", ...(process.env.GRADLE_EK ?? "").split(" ").filter(Boolean)], { cwd: path.join(here, "../.."), stdio: ["ignore", "inherit", "inherit"], env: { ...process.env, KOPRU_DIR: dir, KOPRU_SERVER: server } });
const finished = new Promise((r) => gradle.on("close", r));
let failed = 0;
const step = async (name, fn) => { const at = Date.now(); try { await fn(); console.log(`TAMAM ${name} (${Date.now() - at} ms)`); } catch (e) { failed++; console.error(`BAŞARISIZ ${name}: ${e.stack ?? e}`); } };
try {
  const adbd = new FakeAdbd(), old = new FakeAdbd({ auth: "eski" });
  fs.writeFileSync(`${dir}/kapsam`, scope);
  const back = Number(await file("esleme-port"));
  await step("adb pair: gerçek adb ile eşleşme (yanlış ve doğru kod)", async () => {
    const pairing = await FakeAdbd.pairing(adbd.tls, back);
    assert.notEqual((await adb("pair", `127.0.0.1:${pairing.address().port}`, "123456")).code, 0);
    const r = await adb("pair", `127.0.0.1:${pairing.address().port}`, "123456");
    assert.match(r.out, /Successfully paired/, r.out + r.err);
    pairing.close();
  });
  old.allowed = key(await file("acik2.der"));
  fs.writeFileSync(`${dir}/adbd-eski-port`, String(await old.listen(0)));
  adbd.allowed = key(await file("acik.der"));
  await until(() => fetch(server).then((r) => r.ok, () => false), "wrangler");
  fs.writeFileSync(`${dir}/adbd-port`, String(await adbd.listen(0)));
  const link = String(await file("baglanti"));
  let bridge;
  await step("Kotlin telefon bağlanıyor, kod iki tarafta aynı", async () => {
    await until(async () => { try { bridge = await new Bridge(link, { log: (m) => console.log("  ", m) }).start(adbPort); return true; } catch { return false; } }, "oda");
    await bridge.ready();
    assert.equal(String(await file("kod")), bridge.tunnel.code);
    await adb("connect", `127.0.0.1:${adbPort}`);
    assert.match((await adb("devices", "-l")).out, /device product:p model:Kotlin/);
  });
  const ask = (service, body) => new Promise((resolve) => {
    const parts = [], s = bridge.open(service, { open: () => body && s.write(body), data: (d) => parts.push(d), close: (why) => resolve({ data: Buffer.concat(parts), why }) });
  });
  const narrow = scope !== "WHOLE_PHONE";
  await step("komut ve çıkış kodu", async () => assert.deepEqual(await adb("shell", "echo selam"), { code: 0, out: "selam\n", err: "" }));
  if (narrow) {
    await step("izinsiz komut nedeniyle birlikte reddediliyor", async () => { const r = await adb("shell", "ls /"); assert.equal(r.code, 126); assert.match(r.err, /köprü: /); });
    await step("ekran denetimi: başka uygulama öndeyken dokunulmuyor", async () => {
      assert.equal((await adb("shell", "input tap 1 2")).out, "input tap 1 2\n");
      adbd.show("com.whatsapp/.Main");
      assert.equal((await adb("shell", "input tap 1 2")).code, 126);
      adbd.show(`${app}/.MainActivity`, "NotificationShade");
      assert.equal((await adb("shell", "input tap 1 2")).code, 126);
      adbd.show(`${app}/.MainActivity`);
      assert.equal(String((await adb("exec-out", "screencap", "-p")).out), "PNG");
    });
    await step("logcat yalnızca uygulamanın", async () => assert.equal((await adb("logcat", "-d")).out.trim(), "logcat --pid=4321 -d"));
    await step("başka paket kurulamıyor", async () => {
      fs.writeFileSync(`${dir}/b.apk`, "com.baska\n" + "x".repeat(1000));
      const r = await adb("install", `${dir}/b.apk`);
      assert.notEqual(r.code, 0); assert.match(r.out + r.err, /bu izinle kurulamaz/);
    });
    await step("deneme sürümü kuruluyor (15 MB, bozulmadan)", async () => {
      fs.writeFileSync(`${dir}/a.apk`, Buffer.concat([Buffer.from(`${app}\n`), crypto.randomBytes(15e6)]));
      const r = await adb("install", "-r", "-t", `${dir}/a.apk`);
      assert.match(r.out, /Success/, r.out + r.err);
      assert.ok(fs.readFileSync(`${adbd.dir}/kurulan.apk`).equals(fs.readFileSync(`${dir}/a.apk`)));
    });
    await step("yalnızca değişen kısımla kurulum", async () => {
      const lib = crypto.randomBytes(9e6), fresh = fakeZip({ "yeni.dex": crypto.randomBytes(30000), "lib.so": lib }, `${app}\n`);
      fs.writeFileSync(`${dir}/eski.apk`, fakeZip({ "lib.so": lib, "eski.dex": crypto.randomBytes(20000) }));
      const index = await ask(`gt:index:${app}`);
      const patch = makePatch(fresh, zlib.gunzipSync(index.data).toString());
      assert.ok(patch.length < 40000, `${patch.length}`);
      const r = await ask(`gt:patch:${app}:-S ${patch.length} -r -t`, patch);
      assert.match(String(r.data), /^Success/, r.data + r.why);
      assert.ok(fs.readFileSync(`${adbd.dir}/kurulan.apk`).equals(fresh));
      assert.match(String((await ask(`gt:patch:${app}:-S 3 -r`, Buffer.from("bzk"))).data), /fark uygulanamadı/);
      assert.match((await ask("gt:index:com.whatsapp")).why, /.+/);
    });
    await step("öğeler ve yazı köprüden", async () => {
      assert.equal(String((await ask("gt:tree")).data), "<agac/>");
      assert.equal((await ask("gt:text:Çığ: 🎈")).why, "");
      assert.match((await ask("gt:text:olmaz")).why, /yazılamıyor/);
      assert.equal((await ask("gt:notify:bitti 🎈")).why, "");
      assert.match((await ask("gt:notify:olmaz")).why, /bildirim izni/);
      assert.equal(String((await ask("gt:ask:Hangisi?\tMavi\tYeşil")).data), "Yeşil 🎈");
      assert.match((await ask("gt:ask:s\ta\tb\tc\td")).why, /en çok üç/);
      adbd.show("com.whatsapp/.Main");
      assert.equal((await ask("gt:tree")).data.length, 0);
      adbd.show(`${app}/.MainActivity`);
    });
  } else {
    await step("20 MB iki yönde bozulmadan", async () => {
      const { out } = await adb("exec-out", "head -c 20000000 /dev/zero | tr '\\0' 'k'");
      assert.equal(out.length, 20e6); assert.ok(out.every((b) => b === 107));
    });
    await step("aynı anda 8 komut", async () => assert.deepEqual((await Promise.all([...Array(8).keys()].map((i) => adb("shell", `sleep 0.2; echo ${i}`)))).map((r) => r.out.trim()), [..."01234567"]));
  }
  await step("adb reverse", async () => {
    const net = await import("node:net");
    const site = net.createServer((c) => { c.once("data", (d) => c.end(`yanıt:${d}`)); c.on("error", () => {}); }).listen(18098, "127.0.0.1");
    assert.equal((await adb("reverse", "tcp:18101", "tcp:18098")).code, 0);
    const got = await new Promise((resolve, reject) => { let o = ""; const c = net.connect(18101, "127.0.0.1", () => c.write("selam")); c.on("data", (d) => (o += d)); c.on("end", () => resolve(o)); c.on("error", reject); });
    assert.equal(got, "yanıt:selam"); site.close();
  });
  await step("araç ayrılınca oturum bitiyor", async () => { await bridge.close(); assert.equal(String(await file("son")), "TOOL_LEFT"); });
  const code = await finished;
  if (code) { failed++; console.error("Kotlin denetimleri başarısız"); }
} catch (e) { failed++; console.error(e); }
await adb("kill-server");
try { process.kill(-wrangler.pid, "SIGKILL"); } catch { /* kapanmış */ }
gradle.kill();
fs.rmSync(dir, { recursive: true, force: true });
console.log(failed ? `${failed} denetim başarısız` : "hepsi geçti");
process.exit(failed ? 1 : 0);
