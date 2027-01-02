// Reflex motorunu (assets/extensions/reflex) sahte bir uzantı arayüzüyle Chromium'da başlatır; hazır oluşunu, liste
// yüklenmesini, örnek isteklerin engellenmesini, site istisnasını ve öğe gizlemeyi sınar.
//   node scripts/reflex-motor-testi.cjs
const { chromium } = require("playwright");
const { readFileSync, existsSync } = require("fs");
const { join, extname } = require("path");
const ROOT = join(__dirname, "../app/src/main/assets/extensions/reflex");
const TYPES = { ".js": "text/javascript", ".html": "text/html", ".json": "application/json", ".wasm": "application/wasm", ".txt": "text/plain" };

function stub(manifest) {
  const events = {};
  const event = (name) => ({ addListener: (f, filter) => (events[name] ??= []).push({ f, filter }), removeListener() {}, hasListener: () => false });
  const area = (name) => {
    const data = (window.__saved ?? {})[name] ?? {}; (window.__areas ??= {})[name] = data;
    return {
      async get(keys) {
        if (keys == null) return { ...data };
        const out = {};
        const list = typeof keys === "string" ? [keys] : Array.isArray(keys) ? keys : Object.keys(keys);
        for (const k of list) if (k in data) out[k] = data[k]; else if (!Array.isArray(keys) && typeof keys === "object") out[k] = keys[k];
        return out;
      },
      async set(o) { Object.assign(data, structuredClone(o)); }, async remove(k) { [].concat(k).forEach((x) => delete data[x]); },
      async clear() {}, async getBytesInUse() { return 0; }, onChanged: event("storage"),
    };
  };
  window.__events = events; window.__out = []; window.__errors = [];
  addEventListener("unhandledrejection", (e) => __errors.push(String(e.reason?.stack || e.reason)));
  addEventListener("error", (e) => __errors.push(e.message + " " + e.filename + ":" + e.lineno));
  const real = {
    runtime: {
      id: "reflex@gtarayici.app", getManifest: () => manifest, getURL: (p) => location.origin + "/" + String(p).replace(/^\//, ""), reload() {},
      onMessage: event("message"), onConnect: event("connect"), onUpdateAvailable: event("update"), onInstalled: event("installed"),
      connectNative: () => ({ postMessage: (m) => __out.push(m), onMessage: { addListener: (f) => { window.__native = f; } }, onDisconnect: event("nd"), disconnect() {} }),
      getBrowserInfo: async () => ({ name: "Firefox", vendor: "Mozilla", version: "162.0" }), getPlatformInfo: async () => ({ os: "android" }),
    },
    i18n: { getUILanguage: () => "tr-TR", getMessage: () => "" },
    storage: { local: area("local"), session: area("session"), managed: { get: async () => ({}) }, onChanged: event("sc") },
    tabs: { TAB_ID_NONE: -1, query: async () => [], get: async () => null, create: async () => ({}), executeScript: async () => [], insertCSS: async (_, o) => { (window.__css ??= []).push(o.code); }, sendMessage: async () => {},
      onActivated: event("ta"), onCreated: event("tc"), onRemoved: event("tr"), onUpdated: event("tu"), update: async () => {}, remove: async () => {}, reload: async () => {} },
    windows: { WINDOW_ID_NONE: -1 },
    alarms: { create() {}, clear: async () => true, get: async () => null, onAlarm: event("alarm") },
    webNavigation: { onBeforeNavigate: event("wbn"), onCommitted: event("wc"), onCreatedNavigationTarget: event("wct"), getFrame: async () => null, getAllFrames: async () => [] },
    webRequest: { MAX_HANDLER_BEHAVIOR_CHANGED_CALLS_PER_10_MINUTES: 20, handlerBehaviorChanged: async () => {}, filterResponseData: () => ({}),
      ResourceType: { MAIN_FRAME: "main_frame", SUB_FRAME: "sub_frame", STYLESHEET: "stylesheet", SCRIPT: "script", IMAGE: "image", FONT: "font", OBJECT: "object", XMLHTTPREQUEST: "xmlhttprequest", PING: "ping", BEACON: "beacon", MEDIA: "media", WEBSOCKET: "websocket", OTHER: "other", IMAGESET: "imageset", CSP_REPORT: "csp_report" } },
    contentScripts: { register: async (o) => { (window.__codes ??= []).push(...o.js.map((j) => j.code)); return { unregister() {} }; } },
    privacy: { network: {}, websites: {} }, dns: { resolve: async () => ({ addresses: [] }) },
  };
  for (const n of ["onBeforeRequest", "onBeforeSendHeaders", "onSendHeaders", "onHeadersReceived", "onResponseStarted", "onBeforeRedirect", "onCompleted", "onErrorOccurred"]) real.webRequest[n] = event(n);
  window.browser = real; delete window.chrome; window.chrome = real;
}

(async () => {
  let failed = 0;
  const check = (name, ok, more = "") => { if (!ok) failed++; console.log(`${ok ? "geçti " : "KALDI "} ${name}${more ? "  " + more : ""}`); };
  const browser = await chromium.launch();
  const page = await browser.newPage();
  page.on("console", (m) => { if (m.type() === "error") console.log("  konsol:", m.text().slice(0, 300)); });
  await page.route("**/*", (route) => {
    const url = new URL(route.request().url());
    const file = join(ROOT, decodeURIComponent(url.pathname));
    if (url.hostname !== "motor.test" || !existsSync(file)) return route.abort();
    // Öğe gizleme doğrudan sorulabilsin diye motorun o parçası görünür kılınır.
    const extra = url.pathname === "/js/reflex.js" ? ";globalThis.__gizle=cosmetic_filtering_default;" : "";
    return route.fulfill({ body: extra ? readFileSync(file, "utf8") + extra : readFileSync(file), contentType: TYPES[extname(file)] || "application/octet-stream" });
  });
  await page.addInitScript(stub, JSON.parse(readFileSync(join(ROOT, "manifest.json"), "utf8")));
  await page.goto("https://motor.test/background.html");
  await page.waitForFunction(() => window.__native, null, { timeout: 8000 }).catch(() => {});
  await page.evaluate(() => window.__native?.({ type: "config", trusted: ["guvenilen.com"], groups: { links: true } }));
  const ready = await page.waitForFunction(() => window.__out.find((m) => m.type === "state"), null, { timeout: 25000 }).then((h) => h.jsonValue()).catch(() => null);
  check("motor hazır", ready !== null, ready ? `${ready.ready}, ${ready.lists.length} liste, ${ready.lists.reduce((a, l) => a + (l.rules || 0), 0)} kural` : "");
  if (ready) {
    // Sonraki açılışlar: motor hazırken gelen, isteği görülmemiş sayfa da denetlenir.
    const late = await page.evaluate(async () => {
      const ask = async (url, id) => { for (const l of __events.onHeadersReceived) { const r = await l.f({ requestId: id, url, type: "main_frame", tabId: 950, frameId: 0, parentFrameId: -1, method: "GET", timeStamp: Date.now(), incognito: false, statusCode: 200, responseHeaders: [{ name: "content-type", value: "text/html" }] }); if (r) return JSON.stringify(r).slice(0, 80); } return "geçti"; };
      return [await ask("https://www.haber.com/", "x1"), await ask("https://securepubads.g.doubleclick.net/", "x2"), await ask("https://securepubads.g.doubleclick.net/", "x1")];
    });
    check("yanıt aşamasında sayfa denetimi", late[0] === "geçti" && late[1].includes("cancel") && late[2].includes("cancel"), late.join(" | "));
    // Engelleme sayfası: kuralın hangi listeden geldiği söylenir.
    const found = await page.evaluate(async () => {
      const ask = async (rawFilter) => {
        for (const l of __events.message) {
          const r = await new Promise((done) => { const now = l.f({ channel: "default", msg: { what: "listsFromNetFilter", rawFilter } }, { id: "reflex@gtarayici.app", url: location.href, frameId: 0 }, done); if (now?.then) now.then(done); setTimeout(done, 3000); });
          if (r) return (r[rawFilter] ?? []).map((x) => x.assetKey).join(",");
        }
        return "yanıt yok";
      };
      return [await ask("||propellerads.com^"), await ask("||boyle-bir-site-yok.example^")];
    });
    check("kuralın listesi", found[0].includes("easylist") && found[1] === "", JSON.stringify(found));
    console.log("  listeler:", ready.lists.map((l) => `${l.key}:${l.rules}`).join(" "));
    const ask = (url, type, origin) => page.evaluate(async ([url, type, origin]) => {
      const tabId = (window.__tab = (window.__tab || 7) + 1);
      browser.tabs.get = async () => ({ id: tabId, url: origin, title: "", windowId: 1, active: true });
      const details = { requestId: String(Math.random()), url, type, tabId, frameId: 0, parentFrameId: -1, method: "GET", documentUrl: origin, originUrl: origin, timeStamp: Date.now(), incognito: false };
      const main = { ...details, url: origin, type: "main_frame", documentUrl: undefined };
      for (const l of __events.onBeforeRequest) await l.f(main);
      for (const l of __events.wc) await l.f({ tabId, frameId: 0, parentFrameId: -1, url: origin, timeStamp: Date.now(), transitionType: "typed", transitionQualifiers: [] });
      await new Promise((r) => setTimeout(r, 300));
      for (const l of __events.onBeforeRequest) { const r = await l.f(details); if (r && (r.cancel || r.redirectUrl)) return r.cancel ? "engellendi" : "zararsız kopya"; }
      return "geçti";
    }, [url, type, origin]);
    for (const [name, url, type, origin, want] of [
      ["reklam betiği", "https://securepubads.g.doubleclick.net/tag/js/gpt.js", "script", "https://www.haber.com/", /engel|zararsız/],
      ["ölçüm isteği", "https://www.google-analytics.com/g/collect?v=2", "xmlhttprequest", "https://www.haber.com/", /engel|zararsız/],
      ["sitenin kendi betiği", "https://www.haber.com/app.js", "script", "https://www.haber.com/", /geçti/],
      ["kapatılan sitede reklam", "https://securepubads.g.doubleclick.net/tag/js/gpt.js", "script", "https://www.guvenilen.com/", /geçti/],
    ]) { const got = await ask(url, type, origin); check(name, want.test(got), got); }
    // Kendi kurallarımız (reflex-engine/src/kurallar.txt): boş reklam kutuları gizlenir, içerik taşıyanlara dokunulmaz.
    const css = (host, domain) => page.evaluate(([hostname, domain]) => {
      window.__css = [];
      __gizle.retrieveSpecificSelectors({ hostname, domain, url: `https://${hostname}/`, tabId: 5, frameId: 0 }, {});
      return window.__css.join("\n");
    }, [host, domain]);
    const sample = await browser.newPage();
    const hidden = async (host, domain, html) => {
      await sample.setContent(`<style>${await css(host, domain)}</style>${html}`);
      return sample.evaluate(() => [...document.querySelectorAll("[t]")].map((e) => (e.offsetHeight ? "+" : "-")).join(""));
    };
    const slot = '<div data-bik-reklam="true" style="height:250px"></div>';
    const ntv = await hidden("www.ntv.com.tr", "ntv.com.tr", `<div t class="w-full h-[250px]" style="height:250px">${slot}</div><div t class="w-full h-[600px]" style="height:600px"><h2>Haber</h2>${slot}</div><div t class="w-full" style="height:50px">yazı</div>`);
    check("boş reklam kutusu gizlenir, haber kalır", ntv === "-++", ntv);
    const other = await hidden("www.haber.com", "haber.com", `<div t class="w-full h-[250px]" style="height:250px">${slot}</div><p t style="height:20px">yazı</p><div t data-bik-reklam="true" style="height:9px"></div>`);
    check("öteki sitelerde yalnızca reklam alanı", other === "++-", other);
    await sample.close();
    // Sayfaya yazılan betikler: üretilmiş, sözdizimi doğru ve başvurduğu adlar içinde tanımlı olmalı.
    await ask("https://www.youtube.com/app.js", "script", "https://www.youtube.com/");
    const codes = await page.evaluate(() => window.__codes || []);
    const youtube = codes.filter((c) => c && c.includes("youtube.com")).join("\n");
    let syntax = "";
    for (const code of codes) try { new Function(code); } catch (e) { syntax = e.message; }
    check("sayfa betikleri", youtube.length > 170000 && !syntax, `${codes.length} betik, YouTube ${youtube.length} bayt ${syntax}`);
    const defined = new Set([...youtube.matchAll(/(?:function|class)\s+([A-Za-z_$][\w$]*)/g)].map((m) => m[1]));
    const missing = [...new Set([...youtube.matchAll(/\b(safeSelf|proxyApplyFn|matchObjectPropertiesFn|JSONPath|ArglistParser|\w+Fn)\(/g)].map((m) => m[1]))].filter((n) => !defined.has(n));
    check("betik bağımlılıkları", missing.length === 0, missing.join(", "));
    const count = await page.waitForFunction(() => window.__out.filter((m) => m.type === "blocked").reduce((a, m) => a + m.count, 0), null, { timeout: 8000 }).then((h) => h.jsonValue()).catch(() => 0);
    check("sayaç", count >= 2, String(count));
  }
  // İkinci açılış: kayıtlı durumla başlar. Sayfanın isteği bekletilmez, yanıtı motor hazır olunca denetlenip açılır.
  if (ready) {
    await page.waitForTimeout(1500);
    const saved = await page.evaluate(() => JSON.stringify({ local: __areas.local }));
    const second = await browser.newPage();
    await second.route("**/*", (route) => {
      const file = join(ROOT, decodeURIComponent(new URL(route.request().url()).pathname));
      return existsSync(file) ? route.fulfill({ body: readFileSync(file), contentType: TYPES[extname(file)] || "application/octet-stream" }) : route.abort();
    });
    await second.addInitScript((s) => { window.__saved = JSON.parse(s); }, saved);
    await second.addInitScript(stub, JSON.parse(readFileSync(join(ROOT, "manifest.json"), "utf8")));
    await second.addInitScript(() => {
      window.__cold = [];
      const wait = setInterval(() => {
        const gate = __events.onHeadersReceived?.[0]; if (!gate) return; clearInterval(wait);
        window.__held = __events.onBeforeRequest.filter((l) => l.filter.types.includes("main_frame")).flatMap((l) => l.filter.urls);
        [["https://www.haber.com/", "1"], ["https://securepubads.g.doubleclick.net/", "2"]].forEach(([url, id]) => {
          const out = { early: !__out.length }; __cold.push(out);
          Promise.resolve(gate.f({ requestId: id, url, type: "main_frame", tabId: 900 + Number(id), frameId: 0, parentFrameId: -1, method: "GET", timeStamp: Date.now(), incognito: false, statusCode: 200, responseHeaders: [{ name: "content-type", value: "text/html" }] }))
            .then((r) => { out.done = true; out.cancel = r?.cancel === true; });
          out.done = false;
        });
      }, 1);
    });
    await second.goto("https://motor.test/background.html");
    await second.waitForFunction(() => window.__cold?.length === 2 && __cold.every((c) => c.done), null, { timeout: 25000 }).catch(() => {});
    const cold = await second.evaluate(() => ({ held: window.__held || [], cold: __cold }));
    check("ilk sayfanın isteği bekletilmez", cold.held.length > 0 && !cold.held.includes("https://*/*") && cold.held.some((u) => u.includes("youtube")), `${cold.held.length} özel durum`);
    check("ilk sayfanın yanıtı motoru bekler ve denetlenir", cold.cold.length === 2 && cold.cold.every((c) => c.early && c.done) && !cold.cold[0].cancel && cold.cold[1].cancel, JSON.stringify(cold.cold));
    await second.waitForTimeout(1300);
    check("sonraki sayfalar baştan denetlenir", await second.evaluate(() => __events.onBeforeRequest.some((l) => l.filter.types.includes("main_frame") && l.filter.urls.includes("https://*/*"))));
    await second.close();
  }
  const errors = await page.evaluate(() => window.__errors);
  check("hata yok", errors.length === 0, errors.slice(0, 4).join(" || ").slice(0, 900));
  await browser.close();
  console.log(failed ? `${failed} sınama kaldı` : "hepsi geçti");
  process.exit(failed ? 1 : 0);
})();
