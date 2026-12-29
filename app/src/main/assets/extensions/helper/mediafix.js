"use strict";
/*
 * Gecko 162 kusurunun onarımı: medya, süresi belli olmadan (dosya hâlâ açılırken) oynatılırsa motor onu "denetlenemez"
 * sayar ve bir daha bakmaz. Uygulama videoyu görmez: bildirimdeki düğmeler, arka planda oynatma ve küçük pencere
 * çalışmaz. Motor kararını yalnızca öğe belgeden çıkınca unuttuğu için böyle başlayan medya, oynamaya başladığı anda bir
 * kez yerinden alınıp geri konur ve sürdürülür; ara olaylar sayfaya gösterilmez.
 *
 * Yalnızca bu durumdaki sesli dosyalara dokunulur. Akışlar (YouTube gibi, blob:) süresi baştan sonsuz olduğu için etkilenmez.
 */
(function () {
  const MIN_SECONDS = 3; // media.mediacontrol.eligible.media.duration.s
  const early = new WeakSet();
  const repairing = new WeakMap(); // öğe -> sayfaya gösterilmeyecek olaylar

  const isMedia = (node) => node instanceof HTMLMediaElement;
  const isFile = (media) => !media.srcObject && /^https?:/.test(media.currentSrc);

  /** Dosya açılmaya başlamış mı? Başlamadıysa (ör. preload="none") motor zaten doğru davranır. */
  const opening = (media) => media.networkState === HTMLMediaElement.NETWORK_LOADING ||
    (media.networkState === HTMLMediaElement.NETWORK_IDLE && media.preload !== "none");

  function ready(media) {
    return early.has(media) && !media.paused && !media.ended && !media.muted && media.volume > 0 && media.readyState >= 2 &&
      media.duration >= MIN_SECONDS && isFile(media) && !!media.parentNode &&
      !(document.fullscreenElement && document.fullscreenElement.contains(media));
  }

  function repair(media) {
    early.delete(media);
    const hidden = new Set(["pause", "play", "playing"]);
    repairing.set(media, hidden);
    const focused = document.activeElement === media;
    const place = document.createComment("");
    media.replaceWith(place);
    // Zamanlayıcı değil ileti: öğe, sıradaki "pause" olayı dağıtılmadan yerine dönmüş olur.
    const channel = new MessageChannel();
    channel.port1.onmessage = () => {
      channel.port1.close();
      if (place.parentNode) place.replaceWith(media);
      if (focused) media.focus({ preventScroll: true });
      media.play().catch(() => {
        // Sürdürülemedi: sayfa duraklamayı bilmeli.
        repairing.delete(media);
        media.dispatchEvent(new Event("pause"));
      });
      setTimeout(() => repairing.delete(media), 2000);
    };
    channel.port2.postMessage(0);
  }

  function onEvent(event) {
    const media = event.target;
    if (!event.isTrusted || !isMedia(media)) return;
    const hidden = repairing.get(media);
    if (hidden && hidden.delete(event.type)) {
      event.stopImmediatePropagation();
      if (event.type === "playing") repairing.delete(media);
      return;
    }
    if (event.type === "play") {
      if (media.readyState === 0 && opening(media)) early.add(media);
    } else if (event.type === "emptied") {
      early.delete(media);
    } else if (event.type !== "pause" && ready(media)) {
      repair(media);
    }
  }
  for (const type of ["play", "playing", "pause", "emptied", "volumechange"]) window.addEventListener(type, onEvent, true);
})();
