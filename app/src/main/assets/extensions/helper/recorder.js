"use strict";
/*
 * Oynatıcıdan kayıt (tüm siteler, tüm çerçeveler, sayfa yüklenirken).
 *
 * Birçok site (YouTube dahil) videoyu tek bir dosya olarak değil, oynatıcının parça parça çözüp kendine aktardığı
 * akış olarak verir (Media Source Extensions). Adresleri dışarıdan çözmek sık bozulur; oynatıcının zaten aldığı
 * parçalar ise her zaman doğrudur. Kayıt açıkken oynatıcıya aktarılan her parçanın bir kopyası uygulamaya gönderilir;
 * uygulama görüntü ve ses izlerini birleştirip dosyaya yazar.
 *
 * Kayıt kapalıyken hiçbir veri kopyalanmaz ve gönderilmez; yalnızca aktarma işlevinin önüne ince bir sarmalayıcı
 * eklenmiş olur. Telif korumalı (DRM) videolar kaydedilmez.
 */
(function () {
  const page = window.wrappedJSObject;
  if (!page || !page.MediaSource || !page.SourceBuffer || typeof exportFunction !== "function") return;

  const ARM_KEY = "gtRecorderArm";
  let armed = false;
  try {
    armed = sessionStorage.getItem(ARM_KEY) === "1";
    if (armed) sessionStorage.removeItem(ARM_KEY);
  } catch (e) {}

  let recording = armed;
  let port = null;
  let nextTrack = 1;
  let nextSource = 1;
  // Sayfa nesneleri betiğe farklı sarmalayıcılarla gelebilir (addSourceBuffer'ın döndürdüğü ile appendBuffer'daki
  // "this" aynı nesnenin ayrı sarmalayıcılarıdır); bu yüzden WeakMap anahtarı tutmaz. Kimlik, sayfa nesnesinin
  // kendisine yazılır ve oradan okunur.
  const TRACK_KEY = "__gtRecTrack";
  const SOURCE_KEY = "__gtRecSource";
  function raw(o) { try { return o.wrappedJSObject || o; } catch (e) { return o; } }
  const tracks = new Map(); // iz kimliği → { id, source, mime, pending: [], size }
  const allTracks = [];
  const CHUNK = 512 * 1024;

  function connect() {
    if (port) return port;
    try {
      port = browser.runtime.connectNative("gtRecorder");
      port.onMessage.addListener(onCommand);
      port.onDisconnect.addListener(() => { port = null; });
      port.postMessage({ type: "rec-hello", armed: armed, frame: location.hostname });
    } catch (e) {
      port = null;
    }
    return port;
  }

  function send(message) {
    const p = connect();
    if (!p) return;
    try { p.postMessage(message); } catch (e) {}
  }

  // Kayıt yalnızca H.264/AAC (MP4) biçiminde istenir: telefonda yeniden kodlamadan birleştirilebilen biçim budur.
  if (armed) {
    const origSupported = page.MediaSource.isTypeSupported;
    exportFunction(function (type) {
      const t = String(type).toLowerCase();
      if (/vp0?9|vp8|av01|opus|vorbis|webm/.test(t)) return false;
      return origSupported.call(page.MediaSource, type);
    }, page.MediaSource, { defineAs: "isTypeSupported" });
  }

  const msProto = page.MediaSource.prototype;
  const origAdd = msProto.addSourceBuffer;
  exportFunction(function (mime) {
    const buffer = origAdd.call(this, mime);
    try {
      const source = raw(this);
      if (!source[SOURCE_KEY]) source[SOURCE_KEY] = nextSource++;
      const track = { id: nextTrack++, source: source[SOURCE_KEY], mime: String(mime), pending: [], size: 0 };
      raw(buffer)[TRACK_KEY] = track.id;
      tracks.set(track.id, track);
      allTracks.push(track);
      // Bu çerçevede parça parça akış var: uygulamayla bağlantı kurulur (kayıt isteği gelebilsin diye).
      connect();
    } catch (e) {}
    return buffer;
  }, msProto, { defineAs: "addSourceBuffer" });

  const sbProto = page.SourceBuffer.prototype;
  const origAppend = sbProto.appendBuffer;
  exportFunction(function (data) {
    if (recording) {
      try { capture(this, data); } catch (e) {}
    }
    return origAppend.call(this, data);
  }, sbProto, { defineAs: "appendBuffer" });

  function capture(buffer, data) {
    const track = tracks.get(raw(buffer)[TRACK_KEY]);
    if (!track) return;
    let bytes;
    // ArrayBuffer ya da bir görünüm (Uint8Array…): kopyası alınır, oynatıcının verisine dokunulmaz.
    if (typeof data.byteOffset === "number") {
      bytes = new Uint8Array(new Uint8Array(data.buffer, data.byteOffset, data.byteLength));
    } else {
      bytes = new Uint8Array(new Uint8Array(data));
    }
    track.pending.push(bytes);
    track.size += bytes.length;
    if (track.size >= CHUNK) flush(track);
  }

  function base64(bytes) {
    let out = "";
    const step = 0x8000;
    for (let i = 0; i < bytes.length; i += step) {
      out += String.fromCharCode.apply(null, bytes.subarray(i, i + step));
    }
    return btoa(out);
  }

  function flush(track) {
    if (!track.size) return;
    const joined = new Uint8Array(track.size);
    let at = 0;
    for (const part of track.pending) { joined.set(part, at); at += part.length; }
    track.pending = [];
    track.size = 0;
    send({ type: "rec-data", track: track.id, source: track.source, mime: track.mime, data: base64(joined) });
  }

  function flushAll() { allTracks.forEach(flush); }

  function mainVideo() {
    let best = null;
    let area = 0;
    for (const v of document.querySelectorAll("video")) {
      const r = v.getBoundingClientRect();
      const a = Math.max(r.width * r.height, 1);
      if ((v.currentSrc || "").startsWith("blob:") && a >= area) { best = v; area = a; }
    }
    return best;
  }

  let finished = false;
  function finish(reason) {
    if (finished) return;
    finished = true;
    recording = false;
    flushAll();
    send({ type: "rec-end", reason: reason, title: document.title });
  }

  // Kayıt sırasında video baştan, sesi kapalı ve hızlandırılmış oynatılır; bitince kayıt kapanır.
  function drive() {
    const video = mainVideo();
    if (!video) return;
    if (video.mediaKeys) {
      recording = false;
      send({ type: "rec-error", reason: "drm" });
      return true;
    }
    if (!video.__gtDriven) {
      video.__gtDriven = true;
      try { video.muted = true; } catch (e) {}
      for (const rate of [16, 8, 4, 2]) {
        try { video.playbackRate = rate; break; } catch (e) {}
      }
      try { if (video.currentTime > 1) video.currentTime = 0; } catch (e) {}
      try { video.play(); } catch (e) {}
      video.addEventListener("ended", () => finish("ended"));
      // YouTube: kalite sabitlenir (kalite değişirse parçalar birleştirilemez).
      try {
        const player = page.document.getElementById("movie_player");
        if (player && player.setPlaybackQualityRange) player.setPlaybackQualityRange("hd1080", "hd1080");
      } catch (e) {}
    }
    // Oynatıcı hızı geri alırsa (bazı siteler) yeniden hızlandırılır.
    try { if (video.playbackRate < 2) video.playbackRate = 8; } catch (e) {}
    if (video.paused && !video.ended) { try { video.play(); } catch (e) {} }
    const duration = isFinite(video.duration) ? video.duration : 0;
    send({ type: "rec-progress", t: video.currentTime, d: duration });
    if (duration > 0 && video.currentTime >= duration - 0.3) finish("ended");
    return false;
  }

  if (armed) {
    const timer = setInterval(() => {
      if (finished) { clearInterval(timer); return; }
      try { if (drive()) clearInterval(timer); } catch (e) {}
    }, 1000);
  }

  function onCommand(message) {
    if (!message) return;
    if (message.type === "rec-arm") {
      // Kayıt başından itibaren olsun diye çerçeve yeniden yüklenir; yüklenince kayıt kendiliğinden başlar.
      try { sessionStorage.setItem(ARM_KEY, "1"); } catch (e) {}
      location.reload();
    } else if (message.type === "rec-stop") {
      finish("stopped");
    }
  }
})();
