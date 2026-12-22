"use strict";
/*
 * Oynarken video algılama (IDM'nin yaptığı gibi): sayfanın oynatıcısının yüklediği yanıtlara bakılır.
 *
 * Birçok site videoyu ".mp4" ya da ".m3u8" yazmayan bir adresten verir; adrese bakmak yetmez. Sunucunun bildirdiği
 * içerik türü ise doğrudur. Dinleyici istekleri bekletmez ve değiştirmez; yalnızca medya ve betik istekleri izlenir.
 *
 * Oynatıcının isteğinde kullandığı başlıklar (Referer, çerez, yetki…) da saklanır: birçok sunucu dosyayı yalnızca
 * bunlarla verir. Bilgiler yalnızca bellekte durur, sayfa değişince ya da sekme kapanınca silinir.
 */
const GtSniffer = (() => {
  const MAX_ITEMS = 60;
  const MAX_CANDIDATES = 12;
  const MB = 1024 * 1024;
  const STREAM_TYPE = /mpegurl/i;
  const DASH_TYPE = /dash\+xml/i;
  const STREAM_URL = /\.m3u8(?:$|[?#\/])|[?&=\/]m3u8(?:$|[&#\/])/i;
  const DASH_URL = /\.mpd(?:$|[?#\/])|[?&]format=mpd\b/i;
  // Akışın küçük parçaları: tek başına indirilecek video değildir.
  const PIECE_URL = /\.(ts|m4s|m4f|cmfv|cmfa|aac|init)(?:$|[?#])/i;
  const PIECE_TYPE = /mp2t|iso\.segment/i;
  const FILE_URL = /\.(mp4|m4v|webm|mkv|mov|avi|3gp|flv|ogv|mp3|m4a|ogg|opus|wav|flac)(?:$|[?#])/i;
  const AUDIO_URL = /\.(mp3|m4a|ogg|opus|wav|flac)(?:$|[?#])/i;
  // Akış listesi olamayacak dosyalar (derin taramada boşuna istenmesin).
  const STATIC_URL = /\.(js|mjs|css|json|html?|vtt|srt|jpe?g|png|gif|webp|svg|woff2?|ico)(?:$|[?#])/i;
  // YouTube'un kendi indiricisi var; parçaları burada listelenmez.
  const OWN_SITES = /(^|\.)(youtube\.com|googlevideo\.com|youtube-nocookie\.com)$/i;
  // İndirmede kullanılmayacak başlıklar: bağlantıya ait olanlar ve motorun kendisinin koyduğu denetim başlıkları.
  const SKIP_HEADER = /^(host|connection|content-length|content-type|accept-encoding|range|if-.*|te|sec-.*|upgrade-insecure-requests|dnt|priority|cache-control|pragma|cookie|access-control-.*)$/i;

  function host(url) {
    try { return new URL(url).host; } catch (e) { return ""; }
  }

  function header(headers, name) {
    const found = (headers || []).find((h) => h.name.toLowerCase() === name);
    return found ? found.value || "" : "";
  }

  /** Dosyanın tam boyutu; parça yanıtında (206) Content-Range'in sonundaki sayı. Bilinmiyorsa 0. */
  function sizeOf(headers) {
    const range = /\/(\d+)\s*$/.exec(header(headers, "content-range"));
    return range ? Number(range[1]) : Number(header(headers, "content-length")) || 0;
  }

  /** "stream" (HLS), "dash", "video", "audio", "maybe" (türü belirsiz, akış listesi olabilir) ya da null. */
  function classify(url, mime, size) {
    if (!/^https?:/i.test(url) || OWN_SITES.test(host(url).replace(/:\d+$/, ""))) return null;
    const type = (mime || "").split(";")[0].trim().toLowerCase();
    if (STREAM_TYPE.test(type)) return "stream";
    if (DASH_TYPE.test(type)) return "dash";
    const page = type === "text/html";
    if (!page && !type.startsWith("image/") && STREAM_URL.test(url)) return "stream";
    if (!page && !type.startsWith("image/") && DASH_URL.test(url)) return "dash";
    if (PIECE_TYPE.test(type) || PIECE_URL.test(url)) return null;
    const media = type.startsWith("video/") || type.startsWith("audio/");
    const generic = type === "" || type === "application/octet-stream" || type === "binary/octet-stream";
    if (media || (generic && FILE_URL.test(url))) {
      // Bildirim sesleri, önizlemeler ve akış parçaları elenir.
      if (size > 0 && size < (type.startsWith("audio/") ? 200 * 1024 : 300 * 1024)) return null;
      return type.startsWith("audio/") || (generic && AUDIO_URL.test(url)) ? "audio" : "video";
    }
    if ((generic || type === "text/plain" || type.endsWith("/xml")) && size < 2 * MB && !STATIC_URL.test(url)) return "maybe";
    return null;
  }

  const tabs = new Map(); // sekme → { items, maybe, cookies }
  const requests = new Map(); // istek → { headers, cookie }

  function tab(id) {
    let state = tabs.get(id);
    if (!state) tabs.set(id, (state = { items: new Map(), maybe: new Map(), cookies: {} }));
    return state;
  }

  function trim(map, max) {
    while (map.size > max) map.delete(map.keys().next().value);
  }

  function onSend(details) {
    const headers = {};
    let cookie = "";
    for (const h of details.requestHeaders || []) {
      if (/^cookie$/i.test(h.name)) cookie = h.value || "";
      else if (!SKIP_HEADER.test(h.name) && h.value) headers[h.name] = h.value;
    }
    // Yönlendirmede istek kimliği aynı kalır; ilk adres saklanır (son adres çoğu zaman süresi dolan imzalı adrestir).
    const before = requests.get(details.requestId);
    requests.set(details.requestId, { headers, cookie, first: before ? before.first : details.url });
    trim(requests, 300);
  }

  function onResponse(details, notify) {
    if (details.statusCode >= 300 && details.statusCode < 400) return; // yönlendirme sürüyor
    const request = requests.get(details.requestId) || { headers: {}, cookie: "" };
    requests.delete(details.requestId);
    if (details.tabId < 0 || details.method !== "GET" || details.statusCode < 200 || details.statusCode >= 300) return;
    const mime = header(details.responseHeaders, "content-type");
    const size = sizeOf(details.responseHeaders);
    const kind = classify(details.url, mime, size);
    const state = tab(details.tabId);
    // Akışın parçaları başka sunucudan gelebilir; o sunucunun çerezi de gerekir. Yalnızca kendi sunucusuna gönderilir.
    if (request.cookie && (kind || PIECE_URL.test(details.url) || PIECE_TYPE.test(mime))) {
      state.cookies[host(details.url)] = request.cookie;
      const hosts = Object.keys(state.cookies);
      if (hosts.length > 20) delete state.cookies[hosts[0]];
    }
    if (!kind) return;
    const item = {
      url: request.first && /^https?:/i.test(request.first) ? request.first : details.url,
      final: details.url,
      type: kind,
      mime: mime,
      size: kind === "stream" || kind === "dash" ? 0 : size,
      ref: request.headers.Referer || details.documentUrl || details.originUrl || "",
      headers: request.headers,
    };
    if (kind === "maybe") {
      state.maybe.set(item.url, item);
      trim(state.maybe, MAX_CANDIDATES);
      return;
    }
    const known = state.items.has(item.url);
    state.items.set(item.url, item);
    trim(state.items, MAX_ITEMS);
    if (!known) notify(details.tabId);
  }

  /** Türü belirsiz yanıtların ilk baytlarına bakar: adı ve türü gizlenmiş akış listeleri böyle bulunur. */
  async function deepen(state) {
    const candidates = Array.from(state.maybe.values());
    state.maybe.clear();
    await Promise.all(candidates.map(async (item) => {
      const abort = new AbortController();
      const timer = setTimeout(() => abort.abort(), 1500);
      try {
        const response = await fetch(item.url, { credentials: "include", cache: "force-cache", signal: abort.signal });
        const reader = response.body.getReader();
        const first = await reader.read();
        abort.abort();
        const text = new TextDecoder().decode((first.value || new Uint8Array(0)).subarray(0, 600)).trimStart();
        if (text.startsWith("#EXTM3U")) state.items.set(item.url, Object.assign(item, { type: "stream", size: 0 }));
        else if (/<MPD[\s>]/.test(text)) state.items.set(item.url, Object.assign(item, { type: "dash", size: 0 }));
      } catch (e) {
      } finally {
        clearTimeout(timer);
      }
    }));
  }

  async function list(tabId, deep) {
    const state = tabs.get(tabId);
    if (!state) return { items: [], cookies: {} };
    const hasStream = () => Array.from(state.items.values()).some((i) => i.type === "stream" || i.type === "dash");
    if (deep && !hasStream()) await deepen(state);
    // Akış varsa küçük video yanıtları çoğu zaman onun parçalarıdır.
    const stream = hasStream();
    const items = Array.from(state.items.values()).filter((i) => !stream || i.type === "stream" || i.type === "dash" || i.size === 0 || i.size > 3 * MB);
    return { items, cookies: state.cookies };
  }

  function start() {
    const api = browser.webRequest;
    if (!api) return;
    const filter = { urls: ["http://*/*", "https://*/*"], types: ["media", "xmlhttprequest", "object", "other"] };
    const notify = (tabId) => {
      list(tabId, false).then((found) => {
        browser.tabs.sendMessage(tabId, { type: "gt-media-found", count: found.items.length }, { frameId: 0 }).catch(() => {});
      });
    };
    api.onSendHeaders.addListener(onSend, filter, ["requestHeaders"]);
    api.onHeadersReceived.addListener((details) => { onResponse(details, notify); }, filter, ["responseHeaders"]);
    api.onErrorOccurred.addListener((details) => { requests.delete(details.requestId); }, filter);
    // Yeni sayfa: önceki sayfanın bulguları geçersiz.
    browser.webNavigation.onCommitted.addListener((details) => { if (details.frameId === 0) tabs.delete(details.tabId); });
    browser.tabs.onRemoved.addListener((tabId) => { tabs.delete(tabId); });
    browser.runtime.onMessage.addListener((message, sender) => {
      if (message && message.type === "gt-media-list" && sender.tab) return list(sender.tab.id, !!message.deep);
    });
  }

  return { start, classify, sizeOf, onSend, onResponse, list };
})();

if (typeof browser !== "undefined") GtSniffer.start();
if (typeof module !== "undefined") module.exports = GtSniffer;
