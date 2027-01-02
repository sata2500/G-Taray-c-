"use strict";
/*
 * Sayfanın dikey hareketi kendisinin mi kullandığını uygulamaya bildirir (yalnızca ana çerçeve; sayfaya karışılmaz).
 *
 * - pull: aşağı çekerek yenileme olabilir mi. Sayfa bunu `overscroll-behavior` ile ya da kökte `overflow-y: hidden`
 *   ile kapatabilir (Chrome da ikisine uyar). Motor bunu yalnızca kayabilen sayfalarda bildiriyor.
 * - feed: ekranı kaplayan kısa video akışı mı (YouTube Shorts, Instagram ve Facebook Reels, TikTok...). Bu sayfaların
 *   kökü kaymaz, videoyu sayfa kendisi değiştirir; bu yüzden motor "sayfa kaydı" demez.
 * - bottom: akışta sitenin altta sabit duran düğmelerinin yüksekliği; bizim tutamağımız onları örtmez.
 * - kind: sayfanın türü (yazı, tarif, ürün, video, dosya, tartışma); menü buna göre araç önerir. Yalnızca sayfanın kendi
 *   işaretlerine (og:type, schema.org) ve indirilebilir bağlantı sayısına bakılır, adres başına bir kez.
 */
(function () {
  if (window.top !== window) return;
  let port = null;
  let last = "";

  const closed = (style) => style.overflowY === "hidden" || style.overflowY === "clip";

  function measure() {
    const root = document.documentElement;
    const body = document.body;
    if (!root || !body) return null;
    const rootStyle = getComputedStyle(root);
    const bodyStyle = getComputedStyle(body);
    // Görünüm alanının taşma ayarı kökten, kök ayarsızsa gövdeden gelir.
    const locked = closed(rootStyle) || (rootStyle.overflowY === "visible" && closed(bodyStyle));
    const still = locked || (document.scrollingElement || root).scrollHeight - window.innerHeight <= 8;
    let feed = false;
    if (still) {
      feed = /(^|\.)youtube\.com$/.test(location.hostname) && /^\/shorts(\/|$)/.test(location.pathname);
      if (!feed && window.innerHeight > window.innerWidth) {
        for (const video of document.querySelectorAll("video")) {
          const r = video.getBoundingClientRect();
          if (r.width >= window.innerWidth * 0.8 && r.height >= window.innerHeight * 0.7 &&
              r.bottom > 0 && r.top < window.innerHeight) { feed = true; break; }
        }
      }
    }
    const refused = [rootStyle, bodyStyle].some((s) => s.overscrollBehaviorY && s.overscrollBehaviorY !== "auto");
    return { feed: feed, pull: !feed && !locked && !refused, bottom: feed ? bottomBar() : 0 };
  }

  // Sitenin ekranın altında sabit duran düğme çubuğu (ör. YouTube'un alt menüsü): yüksekliği, yoksa 0.
  function bottomBar() {
    for (let e of document.elementsFromPoint(window.innerWidth / 2, window.innerHeight - 6)) {
      for (; e && e !== document.body; e = e.parentElement) {
        const position = getComputedStyle(e).position;
        if (position !== "fixed" && position !== "sticky") continue;
        const r = e.getBoundingClientRect();
        if (r.width >= window.innerWidth * 0.8 && r.height > 20 && r.height <= 120) return Math.round(window.innerHeight - r.top);
      }
    }
    return 0;
  }

  const TYPES = [
    ["recipe", /^Recipe$/],
    ["product", /^(Product|ProductGroup|IndividualProduct|Car|Vehicle)$/],
    ["discussion", /^(QAPage|DiscussionForumPosting)$/],
    ["video", /^(Movie|TVEpisode|VideoObject|Episode)$/],
    ["article", /^(Article|NewsArticle|BlogPosting|TechArticle|ScholarlyArticle|Report|LiveBlogPosting|ReportageNewsArticle|AnalysisNewsArticle|OpinionNewsArticle)$/],
  ];
  const FILE = /\.(pdf|zip|rar|7z|apk|xapk|exe|msi|dmg|iso|docx?|xlsx?|pptx?|epub|mp3|flac|tar|gz|torrent)(\?|#|$)/i;
  let kindFor = null;
  let kindValue = "";

  function collect(node, types, depth) {
    if (!node || typeof node !== "object" || depth > 3 || types.size > 40) return;
    if (Array.isArray(node)) { node.slice(0, 20).forEach((n) => collect(n, types, depth + 1)); return; }
    [].concat(node["@type"] || []).forEach((t) => types.add(String(t).replace(/^.*[/:#]/, "")));
    collect(node["@graph"], types, depth + 1);
    collect(node.mainEntity, types, depth + 1);
  }

  // Ana sayfa (kök adres) bir yazı ya da ürün değildir; site geneline konan işaretler yanıltmasın.
  function kind() {
    const page = location.href.split("#")[0];
    const done = document.readyState === "complete";
    if (kindFor === page + done) return kindValue;
    kindFor = page + done;
    kindValue = "";
    if (location.pathname.length > 1) {
      const types = new Set();
      for (const script of Array.from(document.querySelectorAll('script[type="application/ld+json"]')).slice(0, 8)) {
        if (script.textContent.length > 200000) continue;
        try { collect(JSON.parse(script.textContent), types, 0); } catch (e) {}
      }
      for (const e of Array.from(document.querySelectorAll("[itemscope][itemtype]")).slice(0, 12)) types.add(e.getAttribute("itemtype").replace(/^.*\//, ""));
      const all = Array.from(types);
      const match = TYPES.find((entry) => all.some((t) => entry[1].test(t)));
      const meta = document.querySelector('meta[property="og:type"]');
      const og = meta ? String(meta.content).toLowerCase() : "";
      if (match) kindValue = match[0];
      else if (/^(og:)?product/.test(og)) kindValue = "product";
      else if (/^video/.test(og)) kindValue = "video";
      else if (og === "article" && document.querySelector('article, meta[property="article:published_time"]')) kindValue = "article";
    }
    if (!kindValue) {
      let files = 0;
      const links = document.links;
      for (let i = 0; i < links.length && i < 800 && files < 3; i++) if (FILE.test(links[i].pathname)) files++;
      if (files >= 3) kindValue = "files";
    }
    return kindValue;
  }

  function report() {
    const state = document.hidden ? null : measure();
    if (!state) return;
    const type = kind();
    const key = location.href + type + state.feed + state.pull + state.bottom;
    if (key === last) return;
    try {
      if (!port) {
        port = browser.runtime.connect({ name: "gt-media" });
        port.onDisconnect.addListener(() => { port = null; last = ""; });
      }
      port.postMessage({ type: "page-gestures", page: location.href, feed: state.feed, pull: state.pull, bottom: state.bottom, kind: type });
      last = key;
    } catch (e) {
      port = null;
    }
  }

  // Sürekli denetim yoktur: parmak değince, bir dokunuş sayfayı değiştirdikten sonra ve video başlayınca bakılır.
  let timers = [];
  function soon() {
    timers.forEach(clearTimeout);
    timers = [300, 1200].map((delay) => setTimeout(report, delay));
  }
  window.addEventListener("touchstart", report, { capture: true, passive: true });
  window.addEventListener("touchend", soon, { capture: true, passive: true });
  document.addEventListener("playing", soon, true);
  window.addEventListener("popstate", soon, true);
  window.addEventListener("load", soon, true);
  // Geri/ileri önbelleğinden dönen sayfa yeniden bildirir.
  window.addEventListener("pageshow", () => { last = ""; soon(); }, true);
  report();
})();
