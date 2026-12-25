"use strict";
/*
 * G Oynatıcı'nın devralması (yalnızca ayar açıkken).
 *
 * Asıl video oynamaya başladığı anda sayfanın oynatıcısı durdurulur ve uygulamaya haber verilir; video uygulamanın
 * oynatıcısında açılır. Uygulama açamazsa ("release") sayfa kaldığı yerden kendisi oynatır. YouTube'da video sayfasına
 * girilmesi yeterlidir. Bağlantı ana çerçeveden kurulur; gömülü oynatıcılar arka plan betiği üzerinden ona ulaşır.
 *
 * Durumlar: holding (uygulama devraldı, sayfa duruyor), cooling (oynatıcı kapandı, kullanıcı dokunana dek duruyor),
 * released (bu videoyu sayfa oynatır).
 */
(function () {
  const isTop = window.top === window;
  const MIN_SECONDS = 45;
  const ACK_MS = 5000;
  const COOL_MS = 3000;
  const send = (message) => browser.runtime.sendMessage(message).catch(() => undefined);

  let on = false;
  const refresh = () => send({ type: "gt-takeover-state" }).then((state) => {
    on = !!(state && state.on);
    if (on && isTop) connect();
    return on;
  });

  // --- Uygulamayla bağlantı --------------------------------------------------------------------------------
  let port = null;
  let attempts = 0;
  let waiting = [];
  function connect() {
    if (port) return;
    try {
      port = browser.runtime.connectNative("gtPlayer");
    } catch (e) {
      return;
    }
    port.onMessage.addListener((message) => {
      if (!message) return;
      if (message.type === "release-all") send({ type: "gt-takeover-down", all: true, data: message });
      else if (message.frame) send({ type: "gt-takeover-down", frame: message.frame, data: message });
      if (message.type === "release-all" || !message.frame) handle(message);
    });
    port.onDisconnect.addListener(() => {
      port = null;
      // Uygulama dinleyiciyi sekme açıldıktan sonra kaydetmiş olabilir.
      if (++attempts <= 5) setTimeout(connect, 300 * attempts);
    });
    const queued = waiting;
    waiting = [];
    queued.forEach((message) => post(message));
  }
  function post(message) {
    if (!port) connect();
    try {
      port.postMessage(message);
    } catch (e) {
      waiting.push(message);
    }
  }
  function report(data) {
    if (isTop) post(Object.assign({ frame: 0, page: location.href }, data));
    else send({ type: "gt-takeover-up", data: data });
  }
  browser.runtime.onMessage.addListener((message) => {
    if (!message) return;
    if (message.type === "gt-takeover-up" && isTop) post(Object.assign({}, message.data, { frame: message.frame, page: location.href }));
    else if (message.type === "gt-takeover-msg") handle(message.data);
  });

  // --- YouTube ---------------------------------------------------------------------------------------------
  const youtube = /(^|\.)youtube(-nocookie)?\.com$/.test(location.hostname) && location.hostname !== "music.youtube.com";
  const embedded = youtube && location.pathname.startsWith("/embed/");
  function youtubeId() {
    if (!youtube) return null;
    const path = location.pathname.split("/");
    const id = path[1] === "watch" ? new URLSearchParams(location.search).get("v") : path[1] === "live" || path[1] === "embed" ? path[2] : null;
    return id && /^[\w-]{8,16}$/.test(id) ? id : null;
  }
  function moviePlayer() {
    const node = document.getElementById("movie_player");
    return node ? node.wrappedJSObject || node : null;
  }
  /** Adresteki başlangıç anı: "t=90", "t=1m30s", "start=90". */
  function startFromAddress() {
    const params = new URLSearchParams(location.search);
    const text = params.get("t") || params.get("start") || "";
    const parts = /^(?:(\d+)h)?(?:(\d+)m)?(?:(\d+)s?)?$/.exec(text);
    return parts ? (parts[1] || 0) * 3600 + (parts[2] || 0) * 60 + (parts[3] || 0) * 1 : 0;
  }

  // --- Devralma --------------------------------------------------------------------------------------------
  let current = null;
  let freeUntil = 0;
  let touchedAt = 0;
  for (const name of ["pointerup", "touchend", "keydown", "click"]) {
    window.addEventListener(name, (event) => { if (event.isTrusted) touchedAt = Date.now(); }, true);
  }

  const names = new WeakMap();
  let nextName = 1;
  function keyOf(video) {
    const id = youtubeId();
    if (id) return "yt:" + id;
    if (!names.has(video)) names.set(video, nextName++);
    return names.get(video) + ":" + video.currentSrc;
  }

  /** Asıl video mu: önizleme, reklam, sessiz arka plan videosu, görüşme ve kopya korumalı yayın devralınmaz. */
  function eligible(video) {
    if (youtube) return !!youtubeId() && (!embedded || !video.muted);
    if (video.muted || video.volume === 0 || video.srcObject || video.mediaKeys) return false;
    if (video.readyState < 1 || !(video.duration >= MIN_SECONDS)) return false;
    if (video.videoWidth === 0 || video.videoHeight < 144) return false;
    const box = video.getBoundingClientRect();
    return box.width >= 120 && box.height >= 68;
  }

  function hold(video) {
    if (!current) return;
    if (video !== current.video && !current.video) current.video = video;
    current.stopped = true;
    // Israrla oynatmaya çalışan sayfayla yarışılmaz: sesi kapatılır.
    if (++current.stops > 25) {
      if (!video.muted) current.silenced = video;
      video.muted = true;
    } else {
      video.pause();
    }
  }

  function take(video, why, initial) {
    const id = youtubeId();
    current = {
      id: Date.now().toString(36) + Math.random().toString(36).slice(2, 8),
      key: id ? "yt:" + id : keyOf(video),
      video: video,
      mode: "holding",
      stops: 0,
      stopped: false,
    };
    if (video) hold(video);
    const ad = !!document.querySelector(".html5-video-player.ad-showing");
    const played = video && !ad && isFinite(video.currentTime) ? video.currentTime : 0;
    const taken = current;
    current.timer = setTimeout(() => { if (current === taken) release(); }, ACK_MS);
    report({
      type: "takeover",
      id: current.id,
      why: why,
      initial: !!initial,
      youtube: id || "",
      list: !!id && new URLSearchParams(location.search).has("list"),
      time: played > 1 ? played : id ? startFromAddress() : played,
    });
  }

  /** Israrlı sayfada kapatılan ses geri açılır, sayaç sıfırlanır. */
  function unsilence(state) {
    if (state.silenced) state.silenced.muted = false;
    state.silenced = null;
    state.stops = 0;
  }

  function release() {
    const state = current;
    if (!state) return;
    clearTimeout(state.timer);
    state.mode = "released";
    unsilence(state);
    if (state.stopped && state.video) state.video.play().catch(() => {});
  }

  function handle(message) {
    if (message.type === "release-all") {
      freeUntil = Date.now() + 5000;
      if (current) current.mode = "released";
      return;
    }
    if (!current || message.id !== current.id) return;
    clearTimeout(current.timer);
    if (message.type === "release") {
      if (message.cool) {
        current.mode = "cooling";
        current.closedAt = Date.now();
        current.coolUntil = Infinity;
      } else {
        release();
      }
    } else if (message.type === "closed") {
      const video = current.video || (youtube ? document.querySelector("video") : null);
      if (video && message.time > 0 && video.readyState > 0) {
        try { video.currentTime = message.time; } catch (e) {}
      }
      if (video) video.pause();
      unsilence(current);
      current.closedAt = Date.now();
      current.coolUntil = current.closedAt + COOL_MS;
      current.mode = message.play ? "released" : "cooling";
      if (message.play && video) video.play().catch(() => {});
    } else if (message.type === "next" || message.type === "previous") {
      // Yeni video, adres değişince uygulamaya bildirilir (bkz. aşağıdaki izleyici).
      followUntil = Date.now() + 10000;
      const player = moviePlayer();
      try {
        if (message.type === "next") player.nextVideo();
        else player.previousVideo();
      } catch (e) {}
    }
  }

  function consider(video) {
    if (!on || video.paused) return;
    const key = keyOf(video);
    if (current && current.mode === "holding") {
      if (current.key === key || eligible(video)) hold(video);
      return;
    }
    if (current && current.key === key) {
      if (current.mode === "released") return;
      // Oynatıcı kapanınca sayfa kendi kendine sürdürmesin; kullanıcı oynatırsa yine oynatıcıda açılır.
      if (touchedAt < current.closedAt && Date.now() < current.coolUntil) {
        hold(video);
        return;
      }
    }
    if (!eligible(video)) return;
    if (Date.now() < freeUntil) {
      current = { key: key, mode: "released", video: video, stops: 0 };
      return;
    }
    take(video, "play");
  }

  for (const name of ["play", "playing", "loadedmetadata", "durationchange", "volumechange"]) {
    document.addEventListener(name, (event) => {
      const video = event.target;
      if (!(video instanceof HTMLVideoElement)) return;
      // Ayar sayfa açıldıktan sonra değişmiş olabilir.
      if (on) consider(video);
      else if (name === "play") refresh().then((now) => { if (now) consider(video); });
    }, true);
  }

  // YouTube'da video sayfasına girilince, oynatmanın başlaması beklenmeden açılır. Geri/ileri ile dönülen ve yeniden
  // yüklenen sayfada açılmaz; orada oynat düğmesine dokunmak gerekir.
  let followUntil = 0;
  if (youtube && isTop) {
    let lastId = youtubeId();
    let poppedAt = 0;
    window.addEventListener("popstate", () => { poppedAt = Date.now(); }, true);
    const entry = performance.getEntriesByType("navigation")[0];
    refresh().then(() => {
      if (on && lastId && lastId === youtubeId() && !current && (!entry || entry.type === "navigate")) take(null, "open", true);
    });
    setInterval(() => {
      const id = youtubeId();
      if (id === lastId) return;
      lastId = id;
      const follow = Date.now() < followUntil;
      if (!on || !id) {
        if (current && current.mode !== "holding") current = null;
        return;
      }
      if (current && current.key === "yt:" + id) return;
      if (current) clearTimeout(current.timer);
      if (follow) {
        followUntil = 0;
        take(null, "follow");
      } else if (Date.now() - poppedAt > 1500) {
        take(null, "open");
      }
    }, 250);
  } else {
    refresh();
  }
})();
