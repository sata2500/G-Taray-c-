"use strict";
/*
 * G-Tarayıcı YouTube yardımcısı
 * 1) Arka planda oynatma: sayfaya her zaman "görünür" olduğunu söyler; böylece uygulama arka plana
 *    alındığında veya ekran kapandığında YouTube videoyu durdurmaz.
 * 2) SponsorBlock: topluluk tarafından işaretlenmiş sponsor bölümlerini otomatik atlar.
 * 3) Reklam yedeği: uBlock Origin'in kaçırdığı video reklamlarını atlar, reklam kutularını gizler.
 *    Gizlilik için video kimliğinin yalnızca SHA-256 önekinin ilk 4 karakteri sunucuya gönderilir.
 */
(function () {
  let backgroundPlay = true;
  let sponsorBlock = true;

  // --- 1) Görünürlük API'sini sayfa bağlamında geçersiz kıl ---------------------------------
  try {
    const pageDocument = document.wrappedJSObject;
    const define = (name, value) => {
      const realGetter = () => (name === "hidden" || name === "webkitHidden" ? document.hidden : document.visibilityState);
      Object.defineProperty(pageDocument, name, {
        configurable: true,
        get: exportFunction(function () {
          return backgroundPlay ? value : realGetter();
        }, window),
      });
    };
    define("hidden", false);
    define("webkitHidden", false);
    define("visibilityState", "visible");
    define("webkitVisibilityState", "visible");

    const swallow = (event) => {
      if (backgroundPlay) event.stopImmediatePropagation();
    };
    document.addEventListener("visibilitychange", swallow, true);
    document.addEventListener("webkitvisibilitychange", swallow, true);
    // Yalnızca pencerenin kendi odak kaybı yutulur; form alanlarının olayları etkilenmez.
    window.addEventListener("blur", (event) => { if (event.target === window) swallow(event); }, true);
  } catch (e) {
    // Sayfa erişilemiyorsa sessizce devam et.
  }

  browser.runtime
    .sendMessage({ type: "settings" })
    .then((s) => {
      if (!s) return;
      backgroundPlay = s.backgroundPlay !== false;
      sponsorBlock = s.sponsorBlock !== false;
    })
    .catch(() => {});

  // "Video duraklatıldı. İzlemeye devam edilsin mi?" penceresini otomatik geçer.
  setInterval(() => {
    if (!backgroundPlay) return;
    const button = document.querySelector(
      "yt-confirm-dialog-renderer #confirm-button, ytm-confirm-dialog-renderer button, .ytp-pause-overlay-container button"
    );
    if (button && /devam|continue|yes|evet/i.test(button.textContent || "")) button.click();
  }, 3000);

  // --- Reklam yedeği ----------------------------------------------------------------------
  // uBlock Origin, YouTube reklam yöntemini değiştirdiğinde filtre güncellemesi gelene kadar birkaç gün geride
  // kalabiliyor. O arada reklam oynarsa (oynatıcıda "ad-showing") video sessize alınıp sonuna atlanır, "Reklamı atla"
  // düğmesine basılır; sayfadaki reklam kutuları gizlenir. uBlock reklamı zaten engellediğinde bu hiç devreye girmez.
  const AD_BOXES = [
    "ytm-promoted-sparkles-web-renderer",
    "ytm-promoted-sparkles-text-search-renderer",
    "ytm-promoted-video-renderer",
    "ytm-companion-ad-renderer",
    "ytm-companion-slot",
    "ad-slot-renderer",
    "ytd-ad-slot-renderer",
    "ytd-in-feed-ad-layout-renderer",
    "ytd-promoted-sparkles-web-renderer",
    "ytd-display-ad-renderer",
    "ytd-banner-promo-renderer",
    "ytd-statement-banner-renderer",
    "#player-ads",
    "#masthead-ad",
    ".ytp-ad-overlay-container",
    ".ytp-featured-product",
  ];
  function hideAdBoxes() {
    try {
      const style = document.createElement("style");
      style.textContent = AD_BOXES.join(",") + "{display:none!important}";
      (document.head || document.documentElement).appendChild(style);
    } catch (e) {}
  }
  if (document.documentElement) hideAdBoxes();
  else document.addEventListener("DOMContentLoaded", hideAdBoxes, { once: true });

  let mutedByUs = false;
  setInterval(() => {
    const playerNode = document.querySelector(".html5-video-player");
    const video = playerNode && playerNode.querySelector("video");
    if (!playerNode || !video) return;
    if (!playerNode.classList.contains("ad-showing")) {
      // Reklam bitti: yalnızca bizim kapattığımız ses geri açılır.
      if (mutedByUs) {
        video.muted = false;
        mutedByUs = false;
      }
      return;
    }
    const skip = playerNode.querySelector(
      ".ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, button[class*='skip-button']"
    );
    if (skip) skip.click();
    if (!video.muted) {
      video.muted = true;
      mutedByUs = true;
    }
    if (isFinite(video.duration) && video.duration > 0 && video.currentTime < video.duration - 0.2) {
      video.currentTime = video.duration - 0.1;
    }
  }, 500);

  // --- 2) SponsorBlock ---------------------------------------------------------------------
  if (window.top !== window) return; // Yalnızca ana çerçevede.

  // --- 3) Medya kontrolleri ve oynatma listesinde otomatik geçiş --------------------------
  // YouTube mobil sitesi "önceki/sonraki" işleyicilerini kaydetmez; oynatıcının kendi
  // işlevlerine bağlarız. Böylece bildirimde, kilit ekranında ve resim içinde resimde görünürler.
  function player() {
    const node = document.getElementById("movie_player");
    return node ? node.wrappedJSObject : null;
  }
  function inPlaylist() {
    try {
      return new URL(location.href).searchParams.has("list");
    } catch (e) {
      return false;
    }
  }
  function next() {
    const p = player();
    if (p && typeof p.nextVideo === "function") p.nextVideo();
  }
  function previous() {
    const p = player();
    const video = document.querySelector("video");
    if (video && video.currentTime > 5) {
      video.currentTime = 0;
    } else if (p && typeof p.previousVideo === "function") {
      p.previousVideo();
    }
  }
  function registerHandlers() {
    try {
      const session = navigator.wrappedJSObject.mediaSession;
      if (!session) return;
      session.setActionHandler("nexttrack", exportFunction(next, window));
      session.setActionHandler("previoustrack", exportFunction(previous, window));
    } catch (e) {}
  }
  // YouTube işleyicileri sıfırlayabildiği için düzenli olarak yeniden kaydedilir.
  setInterval(() => {
    const video = document.querySelector("video");
    if (video && !video.paused) registerHandlers();
  }, 2000);

  // Ekran kapalıyken YouTube'un kendi geçişi gecikebilir; oynatma listesinde video bitince sıradakine geçilir.
  // Ayrıca (listede olsun olmasın) bir video bittikten sonra açılan yeni video kendiliğinden başlamazsa
  // birkaç kez "oynat" denenir. Yalnızca bir video bittikten sonraki ilk 30 saniyede; kullanıcının kendi
  // duraklatmasına karışılmaz.
  let endedAt = 0;
  document.addEventListener(
    "ended",
    (event) => {
      if (!(event.target instanceof HTMLVideoElement) || !backgroundPlay) return;
      endedAt = Date.now();
      if (!inPlaylist()) return;
      const endedUrl = location.href;
      setTimeout(() => {
        if (location.href === endedUrl) next();
      }, 1500);
    },
    true
  );
  let lastUrl = location.href;
  setInterval(() => {
    if (location.href === lastUrl) return;
    lastUrl = location.href;
    if (!backgroundPlay || Date.now() - endedAt > 30000) return;
    let tries = 0;
    const kick = setInterval(() => {
      const video = document.querySelector("video");
      if (++tries > 8 || (video && !video.paused && video.currentTime > 0)) {
        clearInterval(kick);
        return;
      }
      const p = player();
      try {
        if (p && typeof p.playVideo === "function") p.playVideo();
        else if (video) video.play().catch(() => {});
      } catch (e) {}
    }, 1500);
  }, 1000);

  const CATEGORIES = ["sponsor", "selfpromo", "interaction"];
  let currentVideoId = null;
  let segments = [];
  let attachedVideo = null;

  function videoIdFrom(href) {
    try {
      const url = new URL(href);
      if (url.pathname.startsWith("/shorts/")) return url.pathname.split("/")[2] || null;
      if (url.pathname.startsWith("/embed/")) return url.pathname.split("/")[2] || null;
      return url.searchParams.get("v");
    } catch (e) {
      return null;
    }
  }

  async function sha256Hex(text) {
    const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
    return Array.from(new Uint8Array(digest)).map((b) => b.toString(16).padStart(2, "0")).join("");
  }

  async function loadSegments(videoId) {
    try {
      const prefix = (await sha256Hex(videoId)).slice(0, 4);
      const query = encodeURIComponent(JSON.stringify(CATEGORIES));
      const response = await fetch(`https://sponsor.ajay.app/api/skipSegments/${prefix}?categories=${query}`);
      if (!response.ok) return [];
      const list = await response.json();
      const entry = list.find((item) => item.videoID === videoId);
      if (!entry) return [];
      return entry.segments
        .filter((s) => !s.actionType || s.actionType === "skip")
        .map((s) => s.segment)
        .filter((seg) => seg[1] - seg[0] > 1);
    } catch (e) {
      return [];
    }
  }

  function toast(text) {
    const node = document.createElement("div");
    node.textContent = text;
    node.style.cssText =
      "position:fixed;left:50%;bottom:96px;transform:translateX(-50%);z-index:2147483647;" +
      "background:rgba(32,33,36,.92);color:#fff;padding:10px 16px;border-radius:18px;" +
      "font:500 14px system-ui,sans-serif;pointer-events:none;transition:opacity .4s";
    (document.body || document.documentElement).appendChild(node);
    setTimeout(() => (node.style.opacity = "0"), 1800);
    setTimeout(() => node.remove(), 2400);
  }

  function onTimeUpdate(event) {
    if (!sponsorBlock || segments.length === 0) return;
    const video = event.target;
    const t = video.currentTime;
    for (const [start, end] of segments) {
      if (t >= start && t < end - 0.5) {
        video.currentTime = end;
        toast("Sponsor bölümü atlandı");
        break;
      }
    }
  }

  function check() {
    const id = videoIdFrom(location.href);
    if (id !== currentVideoId) {
      currentVideoId = id;
      segments = [];
      // Yanıt gelene kadar başka videoya geçildiyse eski videonun bölümleri yeni videoya uygulanmaz.
      if (id) loadSegments(id).then((list) => { if (id === currentVideoId) segments = list; });
    }
    const video = document.querySelector("video");
    if (video && video !== attachedVideo) {
      if (attachedVideo) attachedVideo.removeEventListener("timeupdate", onTimeUpdate);
      video.addEventListener("timeupdate", onTimeUpdate);
      attachedVideo = video;
    }
  }

  setInterval(check, 1000);
})();
