"use strict";
// G-Tarayıcı yardımcı eklentisi ile uygulama arasındaki köprü.
const DEFAULTS = { backgroundPlay: true, sponsorBlock: true };

// Ayarlar (arka planda oynatma, SponsorBlock) uygulamadan okunur.
browser.runtime.onMessage.addListener((message) => {
  if (message && message.type === "settings") {
    return browser.runtime
      .sendNativeMessage("gtarayici", { type: "settings" })
      .then((reply) => Object.assign({}, DEFAULTS, reply || {}))
      .catch(() => DEFAULTS);
  }
  return undefined;
});

// Uygulamaya kalıcı bağlantı: sayfalardan gelen video konumları buradan iletilir.
let nativePort = null;
function connectNative() {
  try {
    nativePort = browser.runtime.connectNative("gtarayici");
    nativePort.onMessage.addListener((message) => {
      if (message && message.type === "save-data") setSaveData(message.on === true);
      if (message && message.type === "private-proxy") setPrivateProxy(message.port);
      if (message && message.type === "takeover") setTakeover(message);
      if (message && message.type === "filters") setFilters(message);
    });
    nativePort.onDisconnect.addListener(() => {
      nativePort = null;
      setTimeout(connectNative, 2000);
    });
  } catch (e) {
    setTimeout(connectNative, 5000);
  }
}
connectNative();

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

// Yalnızca gizli sekmelerde VPN: gizli sekmelerin istekleri uygulamanın yerel VPN vekiline (SOCKS5) gider, normal
// sekmeler doğrudan bağlanır. Dinleyici yalnızca bu ayar açıkken kayıtlıdır; kapalıyken isteklere hiç uğranmaz.
let privateProxyPort = null;
function onProxyRequest(info) {
  if (!info.incognito || privateProxyPort === null) return { type: "direct" };
  return { type: "socks", host: "127.0.0.1", port: privateProxyPort, proxyDNS: true };
}
function setPrivateProxy(port) {
  privateProxyPort = typeof port === "number" && port > 0 ? port : null;
  const proxy = browser.proxy;
  if (!proxy || !proxy.onRequest) return;
  const listening = proxy.onRequest.hasListener(onProxyRequest);
  if (privateProxyPort !== null && !listening) {
    proxy.onRequest.addListener(onProxyRequest, { urls: ["<all_urls>"] });
  } else if (privateProxyPort === null && listening) {
    proxy.onRequest.removeListener(onProxyRequest);
  }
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
