"use strict";
// G-Tarayıcı yardımcı eklentisi ile uygulama arasındaki köprü.
const DEFAULTS = { backgroundPlay: true, sponsorBlock: true };

// Ayarlar (arka planda oynatma, SponsorBlock, AMP) uygulamadan metin olarak gelir.
const readSettings = () => browser.runtime
  .sendNativeMessage("gtarayici", { type: "settings" })
  .then((reply) => Object.assign({}, DEFAULTS, JSON.parse(reply)))
  .catch(() => DEFAULTS);
browser.runtime.onMessage.addListener((message) => (message && message.type === "settings" ? readSettings() : undefined));

// AMP yerine asıl sayfa (bkz. amp.js). Aynı sekmede aynı adrese kısa süre içinde ikinci kez gidilmez: döngü olmasın.
const ampTried = new Map();
browser.runtime.onMessage.addListener((message, sender) => {
  if (!message || message.type !== "gt-amp" || !sender.tab || sender.frameId !== 0) return undefined;
  const last = ampTried.get(sender.tab.id);
  if (last && last.url === message.url && Date.now() - last.at < 15000) return Promise.resolve(false);
  return readSettings().then((settings) => {
    if (settings.skipAmp !== true) return false;
    ampTried.set(sender.tab.id, { url: message.url, at: Date.now() });
    return true;
  });
});
browser.tabs.onRemoved.addListener((tabId) => ampTried.delete(tabId));

// Sade sayfa (bkz. quiet.js): genel ayar ve sitenin kendi ayarı. Çerçevelerde sekmenin sitesine bakılır.
browser.runtime.onMessage.addListener((message, sender) => {
  if (!message || message.type !== "gt-quiet" || !sender.tab) return undefined;
  return readSettings().then((settings) => {
    let host = "";
    try { host = new URL(sender.tab.url || sender.url).hostname.replace(/^www\./, ""); } catch (e) {}
    if ((settings.quietOff || []).includes(host)) return null;
    return { cookies: settings.quietCookies === true, apps: settings.quietApps === true };
  });
});

// Adres formunda yazılan il (bkz. region.js).
browser.runtime.onMessage.addListener((message) => {
  if (!message || message.type !== "gt-region" || !nativePort) return undefined;
  try { nativePort.postMessage({ type: "region", value: message.value }); } catch (e) {}
  return undefined;
});

// Geçiş anahtarları (bkz. passkeys.js). Köken sayfanın söylediğinden değil, motorun bildirdiği adresten alınır.
const passkeyWaiting = new Map();
browser.runtime.onMessage.addListener((message, sender) => {
  if (!message || !sender.tab || sender.frameId !== 0 || !nativePort) return undefined;
  if (message.type === "gt-passkey-ready") return readSettings().then((settings) => settings.passkeys === true);
  const key = sender.tab.id + ":" + message.id;
  if (message.type === "gt-passkey-cancel") {
    if (passkeyWaiting.has(key)) nativePort.postMessage({ type: "passkey-cancel", id: key });
    return undefined;
  }
  if (message.type !== "gt-passkey") return undefined;
  const url = new URL(sender.url);
  if (url.protocol !== "https:") return undefined;
  return new Promise((resolve) => {
    passkeyWaiting.set(key, resolve);
    nativePort.postMessage({ type: "passkey", id: key, create: message.create === true, origin: url.origin, options: String(message.options) });
  });
});
function answerPasskey(message) {
  const resolve = passkeyWaiting.get(message.id);
  passkeyWaiting.delete(message.id);
  if (resolve) resolve({ json: message.json || null, error: message.error || null });
}

// Uygulamaya kalıcı bağlantı: sayfalardan gelen video konumları buradan iletilir.
let nativePort = null;
function connectNative() {
  try {
    nativePort = browser.runtime.connectNative("gtarayici");
    nativePort.onMessage.addListener((message) => {
      if (message && message.type === "passkey") answerPasskey(message);
      if (message && message.type === "save-data") setSaveData(message.on === true);
      if (message && message.type === "private-proxy") setPrivateProxy(message);
      if (message && message.type === "takeover") setTakeover(message);
      if (message && message.type === "filters") setFilters(message);
      if (message && message.type === "cookie-hosts") sendCookieHosts();
      if (message && message.type === "dns") checkDns();
      if (message && message.type === "smart-cache") setSmartCache(message.on !== false);
    });
    nativePort.onDisconnect.addListener(() => {
      nativePort = null;
      for (const resolve of passkeyWaiting.values()) resolve(null);
      passkeyWaiting.clear();
      setTimeout(connectNative, 2000);
    });
  } catch (e) {
    setTimeout(connectNative, 5000);
  }
}
connectNative();

// Motor adları gerçekten güvenli DNS'ten mi çözüyor: bilinen bir ad önbelleğe bakılmadan sorulur.
async function checkDns() {
  let secure = null;
  try {
    const answer = await browser.dns.resolve("example.com", ["bypass_cache"]);
    secure = answer.isTRR === true;
  } catch (e) {}
  try { nativePort.postMessage({ type: "dns", secure: secure }); } catch (e) {}
}

browser.runtime.onConnect.addListener((port) => {
  if (port.name !== "gt-media") return;
  port.onMessage.addListener((message) => {
    if (message && message.type === "page-gestures" && nativePort) {
      try { nativePort.postMessage(message); } catch (e) {}
      return;
    }
    if (message && message.type === "video-rect" && nativePort) {
      try {
        // Hangi sayfadan geldiği: uygulama bilgiyi o sayfanın sekmesine bağlar (başka sekmenin videosu karışmaz).
        const page = port.sender && port.sender.tab && port.sender.tab.url;
        nativePort.postMessage(page ? Object.assign({}, message, { page: page }) : message);
      } catch (e) {}
    }
  });
});

// Veri tasarrufu: sitelere "Save-Data: on" başlığı (Firefox bunu kendisi göndermez). Başlık motorun kendi kural
// sistemiyle (declarativeNetRequest) eklenir; istekler eklentiye uğramaz, sayfa yüklemesi yavaşlamaz.
// (0.10.0'da webRequest ile ekleniyordu; her istek eklentiyi beklediği için sayfalar yavaşlıyordu.)
const SAVE_DATA_RULE = 1;
function setSaveData(on) {
  const dnr = browser.declarativeNetRequest;
  if (!dnr || !dnr.updateSessionRules) return;
  const rule = {
    id: SAVE_DATA_RULE,
    priority: 1,
    action: {
      type: "modifyHeaders",
      requestHeaders: [{ header: "Save-Data", operation: "set", value: "on" }],
    },
    condition: { resourceTypes: ["main_frame", "sub_frame", "stylesheet", "script", "image", "font", "xmlhttprequest", "media"] },
  };
  dnr
    .updateSessionRules({ removeRuleIds: [SAVE_DATA_RULE], addRules: on ? [rule] : [] })
    .catch(() => {});
}

// Gizli sekmelerin yolu: istekleri uygulamanın yerel vekiline (yalnızca gizli sekmelerde VPN ya da Tor) gider. Dinleyici
// yalnızca bu ayarlardan biri açıkken kayıtlıdır; kapalıyken isteklere hiç uğranmaz.
// "strict" (Tor): motorun kendi vekil ayarı ölü bir kapıdır. Normal sekmeler buradan doğrudan bağlantıya (null) ya da
// VPN'e çıkarılır; bu dinleyicinin görmediği istek hiçbir yere gidemez.
const DEAD_PORT = 9;
let route = { port: null, normal: null, strict: false, salt: "" };
const socks = (port, more) => Object.assign({ type: "socks", host: "127.0.0.1", port: port, proxyDNS: true }, more);

// Her site ayrı Tor devresi: kimlik, sayfanın ait olduğu sitedir (gömülü çerçevede en üstteki sayfa).
const SECOND_LEVEL = /^(com|co|org|net|gov|gob|edu|ac|mil|bel|k12|av|dr|gen|web|biz|info|name|tel|tv|pol|or|ne|go)$/;
function siteOf(info) {
  const above = info.frameAncestors && info.frameAncestors.length ? info.frameAncestors[info.frameAncestors.length - 1].url : null;
  const page = info.type === "main_frame" ? info.url : above || info.documentUrl || info.originUrl || info.url;
  let host = "";
  try { host = new URL(page).hostname; } catch (e) {}
  if (!host || /^[\d.]+$|:/.test(host)) return host || "yok";
  const parts = host.split(".");
  const keep = parts.length > 2 && parts[parts.length - 1].length === 2 && SECOND_LEVEL.test(parts[parts.length - 2]) ? 3 : 2;
  return parts.slice(-keep).join(".");
}

function onProxyRequest(info) {
  // Önceden bağlanmanın hangi sekmeden istendiği kesin değildir: tünel kullanılırken hiç yapılmaz.
  if (info.type === "speculative") return socks(DEAD_PORT);
  if (info.incognito) {
    if (route.port === null) return route.strict ? socks(DEAD_PORT) : { type: "direct" };
    if (!route.strict) return socks(route.port);
    const site = siteOf(info).slice(0, 200);
    return socks(route.port, { username: site, password: route.salt || "0", connectionIsolationKey: site + route.salt });
  }
  if (!route.strict) return { type: "direct" };
  if (/^[a-z]+:\/\/[^/]*\.onion(:\d+)?(\/|$)/i.test(info.url)) return socks(DEAD_PORT);
  // Telefonun kendi adresi normal sekmede VPN'e değil, her zamanki gibi doğrudan gider.
  if (/^[a-z]+:\/\/(localhost|[^/]*\.localhost|127\.\d+\.\d+\.\d+|\[::1\])(:\d+)?(\/|$)/i.test(info.url)) return null;
  return route.normal === null ? null : socks(route.normal);
}
function setPrivateProxy(message) {
  const port = (value) => (typeof value === "number" && value > 0 ? value : null);
  route = { port: port(message.port), normal: port(message.normal), strict: message.strict === true, salt: String(message.salt || "") };
  const proxy = browser.proxy;
  if (!proxy || !proxy.onRequest) return;
  const listening = proxy.onRequest.hasListener(onProxyRequest);
  const needed = route.port !== null || route.strict;
  if (needed && !listening) {
    proxy.onRequest.addListener(onProxyRequest, { urls: ["<all_urls>"] });
  } else if (!needed && listening) {
    proxy.onRequest.removeListener(onProxyRequest);
  }
  // Dinleyicinin kaydı ana sürece ulaştıktan sonra uygulamaya bildirilir (ileti aynı kanaldan, sırayla gider).
  try { nativePort.postMessage(Object.assign({ type: "proxy-ready" }, route)); } catch (e) {}
}

// Uygulamanın oynatıcısı (bkz. takeover.js): ayar ve kullanılmayacak siteler uygulamadan gelir. Uygulama yeni açıldıysa
// ilk sayfa ayarı kısa süre bekler.
let takeover = null;
let takeoverReady = null;
const takeoverKnown = new Promise((resolve) => { takeoverReady = resolve; });
function setTakeover(message) {
  takeover = { on: message.on === true, off: message.off || [] };
  takeoverReady();
}
function takeoverAllowed(url) {
  if (!takeover || !takeover.on) return false;
  try {
    const host = new URL(url).hostname;
    return !takeover.off.some((site) => host === site || host.endsWith("." + site));
  } catch (e) {
    return false;
  }
}
browser.runtime.onMessage.addListener((message, sender) => {
  const tab = sender && sender.tab;
  if (!message || !tab) return undefined;
  if (message.type === "gt-takeover-state") {
    return Promise.race([takeoverKnown, new Promise((resolve) => setTimeout(resolve, 5000))]).then(() => ({ on: takeoverAllowed(tab.url) }));
  }
  if (message.type === "gt-takeover-up") {
    browser.tabs.sendMessage(tab.id, { type: "gt-takeover-up", frame: sender.frameId, data: message.data }, { frameId: 0 }).catch(() => {});
  } else if (message.type === "gt-takeover-down") {
    const target = message.all ? undefined : { frameId: message.frame };
    browser.tabs.sendMessage(tab.id, { type: "gt-takeover-msg", data: message.data }, target).catch(() => {});
  }
  return undefined;
});

// Sayfayı olduğu gibi saklama (bkz. saver.js): bütün çerçeveler ayrı ayrı metne çevrilir, burada iç içe birleştirilir.
const FRAME_MARK = /@@GTCERCEVE(\d+)@@/g;
function joinFrames(id, frames, depth) {
  const own = frames.get(id);
  if (!own || depth > 5) return "";
  return own.replace(FRAME_MARK, (all, child) => joinFrames(Number(child), frames, depth + 1).replace(/&/g, "&amp;").replace(/"/g, "&quot;"));
}
/** Kaydedilen sekmenin dosyalarının akışını dinler (bkz. saver.js, throughPage). Yalnızca kayıt sürerken vardır. */
const grabs = new Map();
function startGrab(tabId) {
  const parts = new Map();
  const plainUrl = (info) => info.url.split("#")[0];
  const onStart = (info) => {
    let filter;
    try { filter = browser.webRequest.filterResponseData(info.requestId); } catch (e) { return; }
    const chunks = [];
    filter.ondata = (event) => { chunks.push(new Blob([event.data])); filter.write(event.data); };
    filter.onstop = () => {
      filter.close();
      const part = parts.get(plainUrl(info)) || {};
      parts.set(plainUrl(info), { mime: part.mime || "", data: new Blob(chunks), ok: part.ok !== false });
    };
  };
  const onHeaders = (info) => {
    const type = (info.responseHeaders || []).find((h) => h.name.toLowerCase() === "content-type");
    // Önbellekten gelen dosyanın verisi başlık haberinden önce bitmiş olabilir: üstüne yazılmaz.
    parts.set(plainUrl(info), Object.assign({}, parts.get(plainUrl(info)), { mime: type ? type.value : "", ok: info.statusCode < 400 }));
  };
  const filter = { urls: ["http://*/*", "https://*/*"], types: ["image", "stylesheet"], tabId: tabId };
  browser.webRequest.onBeforeRequest.addListener(onStart, filter, ["blocking"]);
  browser.webRequest.onHeadersReceived.addListener(onHeaders, filter, ["responseHeaders"]);
  grabs.set(tabId, {
    take: async (url) => {
      for (let i = 0; i < 50; i++) {
        const part = parts.get(url);
        if (part && !part.ok) return null;
        if (part && part.data) {
          return part.data.size ? { mime: part.mime, data: await part.data.arrayBuffer() } : null;
        }
        if (!part && i > 1) return null;
        await new Promise((resolve) => setTimeout(resolve, 60));
      }
      return null;
    },
    stop: () => {
      browser.webRequest.onBeforeRequest.removeListener(onStart);
      browser.webRequest.onHeadersReceived.removeListener(onHeaders);
      grabs.delete(tabId);
    },
  });
}
browser.runtime.onMessage.addListener((message, sender) => {
  if (!message || message.type !== "gt-grab" || !sender.tab) return undefined;
  const grab = grabs.get(sender.tab.id);
  return grab ? grab.take(message.url) : Promise.resolve(null);
});

browser.runtime.onMessage.addListener((message, sender) => {
  if (!message || message.type !== "gt-save-page" || !sender.tab || grabs.has(sender.tab.id)) return undefined;
  startGrab(sender.tab.id);
  const run = (frame) => browser.tabs.executeScript(sender.tab.id, Object.assign({ file: "saver.js", matchAboutBlank: true, runAt: "document_idle" }, frame)).catch(() => []);
  // Üst sayfa beklenir; takılan bir reklam çerçevesi kaydı bekletmez.
  const all = browser.webNavigation.getAllFrames({ tabId: sender.tab.id }).then((list) => (list || []).map((f) => f.frameId).filter((id) => id !== 0).slice(0, 30)).catch(() => []);
  return all.then((ids) => {
    const late = new Promise((resolve) => setTimeout(() => resolve([]), 45000));
    return Promise.all([run({ frameId: 0 }), ...ids.map((id) => Promise.race([run({ frameId: id }), late]))]);
  }).then((results) => {
    const frames = new Map();
    for (const [result] of results.filter((r) => r && r.length)) if (result && result.html) frames.set(result.frame, result.html);
    return frames.has(0) ? { html: joinFrames(0, frames, 0) } : null;
  }).finally(() => { const grab = grabs.get(sender.tab.id); if (grab) grab.stop(); });
});
