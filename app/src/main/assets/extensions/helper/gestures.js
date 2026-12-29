"use strict";
/*
 * Sayfanın dikey hareketi kendisinin mi kullandığını uygulamaya bildirir (yalnızca ana çerçeve; sayfaya karışılmaz).
 *
 * - pull: aşağı çekerek yenileme olabilir mi. Sayfa bunu `overscroll-behavior` ile ya da kökte `overflow-y: hidden`
 *   ile kapatabilir (Chrome da ikisine uyar). Motor bunu yalnızca kayabilen sayfalarda bildiriyor.
 * - feed: ekranı kaplayan kısa video akışı mı (YouTube Shorts, Instagram ve Facebook Reels, TikTok...). Bu sayfaların
 *   kökü kaymaz, videoyu sayfa kendisi değiştirir; bu yüzden motor "sayfa kaydı" demez.
 * - bottom: akışta sitenin altta sabit duran düğmelerinin yüksekliği; bizim tutamağımız onları örtmez.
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

  function report() {
    const state = document.hidden ? null : measure();
    if (!state) return;
    const key = location.href + state.feed + state.pull + state.bottom;
    if (key === last) return;
    try {
      if (!port) {
        port = browser.runtime.connect({ name: "gt-media" });
        port.onDisconnect.addListener(() => { port = null; last = ""; });
      }
      port.postMessage({ type: "page-gestures", page: location.href, feed: state.feed, pull: state.pull, bottom: state.bottom });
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
