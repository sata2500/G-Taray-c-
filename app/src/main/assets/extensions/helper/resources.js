"use strict";
/*
 * Sayfadaki indirilebilir öğelerin taranması (yalnızca uygulama istediğinde; sayfaya dokunulmaz).
 *
 * Bulunanlar: <video>/<audio> kaynakları, indirme bağlantıları (pdf, zip, apk, mp3… veya "download" işaretli),
 * büyük görseller, sayfanın yüklediği video akışları (.m3u8) ve doğrudan oynatılan medya dosyaları.
 * Gömülü oynatıcılar (iframe) da taranır: her çerçeve bulduklarını ana çerçeveye iletir.
 */
(function () {
  const isTop = window.top === window;
  const FILE_EXT = /\.(mp4|m4v|webm|mkv|mov|avi|3gp|flv|mpg|mpeg|wmv|ogv|mp3|m4a|aac|ogg|oga|opus|wav|flac|wma|weba|mid|midi|amr|m3u8|pdf|docx?|xlsx?|pptx?|odt|ods|odp|odg|rtf|csv|tsv|txt|md|json|xml|epub|mobi|azw3|fb2|djvu|cbz|cbr|srt|vtt|ass|ssa|sub|zip|rar|7z|tar|gz|tgz|bz2|xz|zst|lz|lzma|cab|iso|img|bin|apk|apks|xapk|aab|obb|exe|msi|dmg|pkg|deb|rpm|appimage|jar|ipa|torrent|ttf|otf|woff2?|psd|ai|eps|sketch|fig|xcf|raw|dng|cr2|nef|heic|stl|obj|fbx|3mf|gpx|kml|kmz|ics|vcf|sql|db|sqlite|bak|dat|ovpn|conf|mbtiles)(?:$|[?#])/i;
  const MEDIA_EXT = /\.(mp4|m4v|webm|mkv|mov|mp3|m4a|aac|ogg|opus|wav|flac)(?:$|[?#])/i;
  // Akış listesi: adı .m3u8 ile bitmese de (ör. /master.m3u8/index veya ?format=m3u8) adresinde m3u8 geçer.
  const STREAM_EXT = /\.m3u8|[?&=\/]m3u8\b|mpegurl/i;
  const DASH_EXT = /\.mpd(?:$|[?#\/])/i;
  // Uzun oynatmada tarayıcının kaynak kaydı (varsayılan 250 kayıt) dolar ve akış listesi kaydedilmeyebilir.
  try { performance.setResourceTimingBufferSize(2000); } catch (e) {}
  const SUBTITLE_EXT = /\.(vtt|srt)(?:$|[?#])/i;
  const MAX_ITEMS = 300;

  function abs(url) {
    try { return url ? new URL(url, document.baseURI).href : null; } catch (e) { return null; }
  }
  const usable = (url) => !!url && /^https?:/i.test(url);

  /** srcset içindeki en büyük görsel. */
  function largestFromSrcset(img) {
    const set = img.getAttribute("srcset");
    if (!set) return null;
    let best = null;
    let bestW = 0;
    for (const part of set.split(",")) {
      const [u, d] = part.trim().split(/\s+/);
      const w = d && d.endsWith("w") ? parseInt(d, 10) : d && d.endsWith("x") ? parseFloat(d) * 1000 : 1;
      if (w > bestW) { bestW = w; best = u; }
    }
    return abs(best);
  }

  /** Bu çerçevede oynayan (yoksa az önce duraklatılmış) en büyük video: uygulamanın oynatıcısı aynı yerden sürer. */
  function nowPlaying() {
    let best = null;
    let bestScore = 0;
    for (const v of document.querySelectorAll("video")) {
      if (v.readyState < 1 || v.ended) continue;
      const r = v.getBoundingClientRect();
      const score = r.width * r.height * (v.paused ? 0.01 : 1);
      if (score > bestScore) { best = v; bestScore = score; }
    }
    if (!best) return null;
    return {
      src: usable(best.currentSrc) ? best.currentSrc : "",
      time: best.currentTime || 0,
      duration: isFinite(best.duration) ? best.duration : 0,
      live: best.duration === Infinity,
      playing: !best.paused,
      muted: best.muted || best.volume === 0,
      protected: !!best.mediaKeys,
      w: best.videoWidth || 0,
      h: best.videoHeight || 0,
      area: bestScore,
    };
  }

  /** Videonun altyazıları: <track> öğeleri ve oynatıcının yüklediği .vtt/.srt dosyaları. */
  function subtitles() {
    const found = new Map();
    const add = (url, data) => {
      if (usable(url) && !found.has(url) && found.size < 20) found.set(url, Object.assign({ url, ref: location.href }, data));
    };
    for (const t of document.querySelectorAll("video track")) {
      if (/^(subtitles|captions)$/.test(t.kind)) add(abs(t.getAttribute("src")), { label: (t.label || "").slice(0, 60), lang: t.srclang || "" });
    }
    try {
      const files = performance.getEntriesByType("resource").map((entry) => entry.name).filter((url) => SUBTITLE_EXT.test(url));
      // Çok sayıdaysa yayının içindeki altyazının küçük parçalarıdır; oynatıcı onları yayından kendisi okur.
      if (files.length <= 12) files.forEach((url) => add(url, { label: "", lang: "" }));
    } catch (e) {}
    return Array.from(found.values());
  }

  function collect() {
    const items = new Map();
    let blobVideo = false;
    // Her öğe bulunduğu çerçevenin adresini taşır: gömülü oynatıcıların dosyaları çoğu zaman yalnızca oynatıcının
    // kendi adresinden (Referer) istenince verilir.
    const ref = location.href;
    const add = (url, data) => {
      if (!usable(url) || items.size >= MAX_ITEMS) return;
      const before = items.get(url) || {};
      items.set(url, Object.assign({ url, ref }, before, data));
    };

    for (const v of document.querySelectorAll("video")) {
      const sources = [v.currentSrc, v.getAttribute("src"), ...Array.from(v.querySelectorAll("source"), (s) => s.getAttribute("src"))];
      if ((v.currentSrc || "").startsWith("blob:")) blobVideo = true;
      for (const s of sources) {
        add(abs(s), {
          type: "video",
          w: v.videoWidth || 0,
          h: v.videoHeight || 0,
          duration: isFinite(v.duration) ? Math.round(v.duration) : 0,
          poster: abs(v.getAttribute("poster")),
        });
      }
    }
    for (const a of document.querySelectorAll("audio")) {
      for (const s of [a.currentSrc, a.getAttribute("src"), ...Array.from(a.querySelectorAll("source"), (x) => x.getAttribute("src"))]) {
        add(abs(s), { type: "audio", duration: isFinite(a.duration) ? Math.round(a.duration) : 0 });
      }
    }
    for (const a of document.querySelectorAll("a[href]")) {
      const url = abs(a.getAttribute("href"));
      if (!usable(url)) continue;
      if (a.hasAttribute("download") || FILE_EXT.test(url)) {
        const name = a.getAttribute("download") || (a.textContent || a.title || "").trim();
        add(url, { type: "link", text: name.replace(/\s+/g, " ").slice(0, 120) });
      }
    }
    for (const img of document.querySelectorAll("img")) {
      const w = img.naturalWidth;
      const h = img.naturalHeight;
      if (w < 200 || h < 200) continue;
      add(largestFromSrcset(img) || abs(img.currentSrc || img.getAttribute("src")), { type: "image", w, h, text: (img.alt || "").slice(0, 120) });
    }
    // Sayfanın oynatıcısının yüklediği akışlar ve medya dosyaları (ör. HLS listeleri).
    try {
      const entries = performance.getEntriesByType("resource");
      let streamFound = false;
      for (const entry of entries) {
        const url = entry.name;
        if (usable(url) && STREAM_EXT.test(url)) { add(url, { type: "stream" }); streamFound = true; }
        else if (usable(url) && DASH_EXT.test(url)) { add(url, { type: "dash" }); streamFound = true; }
      }
      for (const entry of entries) {
        const url = entry.name;
        if (!usable(url) || STREAM_EXT.test(url) || DASH_EXT.test(url) || !MEDIA_EXT.test(url)) continue;
        const media = entry.initiatorType === "video" || entry.initiatorType === "audio";
        // Oynatıcının kendisinin (fetch/XHR) indirdiği medya dosyaları da alınır; ancak sayfada akış listesi varsa
        // bunlar çoğu zaman listenin küçük parçalarıdır ve tek tek listelenmez.
        const fetched = (entry.initiatorType === "xmlhttprequest" || entry.initiatorType === "fetch" || entry.initiatorType === "other") &&
          !streamFound && (entry.decodedBodySize || entry.transferSize || 0) > 512 * 1024;
        if (media || fetched) add(url, { type: /\.(mp3|m4a|aac|ogg|opus|wav|flac)(?:$|[?#])/i.test(url) ? "audio" : "video" });
      }
    } catch (e) {}
    return { items: Array.from(items.values()), blob: blobVideo, now: nowPlaying(), subs: subtitles() };
  }

  /** Bu çerçevenin ve alt çerçevelerinin bulduklarını toplar. */
  function collectWithFrames(id, timeout) {
    return new Promise((resolve) => {
      const merged = collect();
      const pending = new Set();
      const listener = (event) => {
        const data = event.data;
        if (!data || data.gtResourcesReply !== id) return;
        pending.delete(event.source);
        merged.items.push(...(data.items || []));
        merged.blob = merged.blob || !!data.blob;
        merged.subs.push(...(data.subs || []));
        if (data.now && data.now.area > (merged.now ? merged.now.area : 0)) merged.now = data.now;
        if (pending.size === 0) finish();
      };
      let done = false;
      const finish = () => {
        if (done) return;
        done = true;
        window.removeEventListener("message", listener);
        resolve(merged);
      };
      window.addEventListener("message", listener);
      for (let i = 0; i < window.frames.length; i++) {
        try {
          pending.add(window.frames[i]);
          window.frames[i].postMessage({ gtResourcesCollect: id }, "*");
        } catch (e) {}
      }
      if (pending.size === 0) finish();
      setTimeout(finish, timeout);
    });
  }

  // Alt çerçeve: istek gelince bulduklarını (kendi alt çerçeveleriyle birlikte) üst çerçeveye gönderir.
  window.addEventListener("message", (event) => {
    const id = event.data && event.data.gtResourcesCollect;
    if (!id || isTop) return;
    collectWithFrames(id, 500).then((result) => {
      try { event.source.postMessage({ gtResourcesReply: id, items: result.items, blob: result.blob, now: result.now, subs: result.subs }, "*"); } catch (e) {}
    });
  });

  if (!isTop) return;

  // --- Makale çıkarma ("Sonra oku" ve sesli okuma) ---------------------------------------------------------
  // Sayfadaki asıl metni bulur: <article> varsa o, yoksa en çok paragraf metni içeren kap. Başlıklar, paragraflar,
  // liste öğeleri ve alıntılar sırasıyla alınır; menü, reklam, yorum gibi bölümler atlanır.
  const SKIP = /(^|[\s_-])(nav|navbox|menu|footer|header|comment|comments|share|social|related|sidebar|advert|ad|ads|promo|cookie|newsletter|breadcrumb|infobox|toc|references|reflist|caption|subscribe|recommended)([\s_-]|$)/i;
  function visibleText(el) {
    return (el.innerText || el.textContent || "").replace(/\s+/g, " ").trim();
  }
  function skipped(el) {
    for (let node = el; node && node !== document.body; node = node.parentElement) {
      const tag = node.tagName;
      if (tag === "NAV" || tag === "FOOTER" || tag === "ASIDE" || tag === "FORM" || tag === "BUTTON" ||
          tag === "TABLE" || tag === "FIGURE" || tag === "FIGCAPTION" || tag === "SUP") return true;
      const name = (node.className && node.className.baseVal === undefined ? node.className : "") + " " + (node.id || "");
      if (SKIP.test(name) && node.tagName !== "ARTICLE" && node.tagName !== "MAIN" && !node.querySelector("main")) return true;
      if (node.getAttribute && node.getAttribute("aria-hidden") === "true") return true;
    }
    return false;
  }
  function bestContainer() {
    const article = document.querySelectorAll("article");
    if (article.length === 1 && visibleText(article[0]).length > 500) return article[0];
    const scores = new Map();
    document.querySelectorAll("p").forEach((p) => {
      const len = visibleText(p).length;
      if (len < 40 || skipped(p)) return;
      const parent = p.parentElement;
      if (!parent) return;
      scores.set(parent, (scores.get(parent) || 0) + len);
      const grand = parent.parentElement;
      if (grand) scores.set(grand, (scores.get(grand) || 0) + len / 2);
    });
    let best = null;
    let bestScore = 0;
    scores.forEach((score, el) => { if (score > bestScore) { best = el; bestScore = score; } });
    return bestScore > 300 ? wholeArticle(best) : null;
  }
  // Bazı siteler (ör. mobil Vikipedi) yazıyı iç içe ve kardeş bölümlere ayırır; en uzun bölüm yazının tamamı değildir.
  // İçerik kabına kadar çıkılır; aynı türden kardeşlerinde de paragraf metni olan en üstteki bölümün kabı seçilir.
  function wholeArticle(start) {
    const hasText = (el) => Array.from(el.querySelectorAll("p")).some((p) => !skipped(p) && visibleText(p).length >= 40);
    let whole = start;
    for (let node = start; node.tagName !== "ARTICLE" && node.tagName !== "MAIN"; node = node.parentElement) {
      const parent = node.parentElement;
      if (!parent || parent === document.body) break;
      const alike = (el) => el !== node && el.tagName === node.tagName &&
        (node.tagName === "SECTION" || (node.classList.length > 0 && el.classList.contains(node.classList[0])));
      if (Array.from(parent.children).some((el) => alike(el) && hasText(el))) whole = parent;
    }
    return whole;
  }
  // Metindeki "[12]" gibi kaynak numaraları okunurken anlamsızdır.
  function readableText(el) {
    let text = visibleText(el);
    el.querySelectorAll("sup").forEach((sup) => {
      const mark = visibleText(sup);
      if (/^(\[[^\]]{1,20}\]\s*)+$/.test(mark)) text = text.replace(mark, "");
    });
    return text.replace(/\s+([.,;:])/g, "$1").trim();
  }
  function extractArticle() {
    const root = bestContainer();
    if (!root) return null;
    const blocks = [];
    let total = 0;
    root.querySelectorAll("h1, h2, h3, h4, p, li, blockquote, pre").forEach((el) => {
      if (total > 200000 || skipped(el)) return;
      // İç içe öğeler iki kez alınmasın (ör. li içindeki p).
      if (el.parentElement && el.parentElement.closest("p, li, blockquote, pre") && root.contains(el.parentElement)) return;
      const text = readableText(el);
      if (!text || (el.tagName === "LI" && text.length < 3)) return;
      const kind = /^H[1-4]$/.test(el.tagName) ? "h" : el.tagName === "LI" ? "li" : el.tagName === "BLOCKQUOTE" ? "q" : "p";
      blocks.push({ k: kind, t: text });
      total += text.length;
    });
    if (total < 300) return null;
    const meta = (name) => {
      const el = document.querySelector('meta[property="' + name + '"], meta[name="' + name + '"]');
      return el ? el.getAttribute("content") : "";
    };
    const h1 = document.querySelector("h1");
    return {
      title: meta("og:title") || (h1 ? visibleText(h1) : "") || document.title,
      site: meta("og:site_name") || location.hostname.replace(/^www\./, ""),
      byline: meta("author") || "",
      lang: document.documentElement.lang || "",
      blocks: blocks,
    };
  }

  // Ana çerçeve: uygulamayla bağlantı. Uygulama "collect" ister, sonuç "resources" olarak döner.
  let attempts = 0;
  let port = null;
  // Ağdan algılananlar (bkz. sniffer.js). Tek sayfalık sitelerde adres değişince eski videolar gösterilmesin diye her
  // birinin hangi adreste görüldüğü tutulur.
  const seenAt = new Map();
  const here = () => location.href.split("#")[0];
  async function sniffed(deep) {
    try {
      const found = await browser.runtime.sendMessage({ type: "gt-media-list", deep: deep });
      const items = (found && found.items) || [];
      for (const item of items) if (!seenAt.has(item.url)) seenAt.set(item.url, here());
      const current = items.filter((item) => seenAt.get(item.url) === here());
      return { items: current.length ? current : items, fresh: current.length, cookies: (found && found.cookies) || {} };
    } catch (e) {
      return { items: [], fresh: 0, cookies: {} };
    }
  }
  async function announce() {
    const found = await sniffed(false);
    try { if (port) port.postMessage({ type: "media-found", count: found.fresh, page: location.href }); } catch (e) {}
  }
  browser.runtime.onMessage.addListener((message) => {
    if (message && message.type === "gt-media-found") announce();
  });
  /** Sayfayı olduğu gibi metne çevirtir (bkz. saver.js) ve uygulamaya parça parça yollar. */
  const PART = 512 * 1024;
  async function savePage(id) {
    let html = null;
    try {
      const reply = await browser.runtime.sendMessage({ type: "gt-save-page" });
      html = reply && reply.html;
    } catch (e) {}
    try {
      if (html) {
        for (let at = 0; at < html.length; ) {
          let end = Math.min(html.length, at + PART);
          // İki parçalı karakter (emoji) ortadan bölünmesin.
          if (end < html.length && (html.charCodeAt(end - 1) & 0xfc00) === 0xd800) end--;
          port.postMessage({ type: "page-part", id: id, text: html.slice(at, end) });
          at = end;
        }
      }
      port.postMessage({ type: "page-end", id: id, length: html ? html.length : 0, title: document.title });
    } catch (e) {}
  }
  function connect() {
    try {
      port = browser.runtime.connectNative("gtResources");
    } catch (e) {
      return;
    }
    announce();
    port.onMessage.addListener((message) => {
      if (message && message.type === "article") {
        let article = null;
        try { article = extractArticle(); } catch (e) {}
        try { port.postMessage({ type: "article", id: message.id, article: article }); } catch (e) {}
        return;
      }
      if (message && message.type === "save-page") {
        savePage(message.id);
        return;
      }
      if (message && message.type === "picker") {
        gtPicker.command(message, (state) => {
          try { port.postMessage(Object.assign({ type: "picker", page: location.href }, state)); } catch (e) {}
        });
        return;
      }
      if (message && message.type === "marks") {
        // Çerçevelerde betik yüklü değildir; vurgular yalnızca ana sayfadadır.
        if (typeof gtMarks !== "undefined") gtMarks.command(message, (state) => {
          try { port.postMessage(Object.assign({ type: "marks", page: location.href }, state)); } catch (e) {}
        });
        return;
      }
      if (!message || message.type !== "collect") return;
      Promise.all([collectWithFrames(message.id, 800), sniffed(true)]).then(([result, network]) => {
        // Ağdan gelenler önce: oynatıcının gerçekten kullandığı adres ve başlıklar bunlardır.
        const finals = new Set(network.items.map((item) => item.final));
        const known = new Set(network.items.map((item) => item.url));
        result.items = network.items.concat(result.items.filter((item) => known.has(item.url) || !finals.has(item.url)));
        try {
          port.postMessage({ type: "resources", id: message.id, items: result.items.slice(0, MAX_ITEMS), blob: result.blob, now: result.now, subs: result.subs.slice(0, 20), title: document.title, cookies: network.cookies });
        } catch (e) {}
      });
    });
    port.onDisconnect.addListener(() => {
      gtPicker.stop();
      // Uygulama dinleyiciyi sekme açıldıktan sonra kaydetmiş olabilir: birkaç kez yeniden dene.
      if (++attempts <= 5) setTimeout(connect, 1000 * attempts);
    });
  }
  connect();
})();
