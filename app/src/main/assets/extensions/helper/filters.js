"use strict";
// Kullanıcının filtreleri: bu çerçevede hangi bölümlerin gizleneceği arka plandan istenir (bkz. filters-background.js).
// Sayfa çizilmeden (document_start) istenir; gizlenen bölüm bir an bile görünmesin.
(function () {
  if (!/^https?:$/.test(location.protocol)) return;
  const ask = (fresh) => browser.runtime.sendMessage({ type: "gt-filters-apply", fresh: fresh }).catch(() => {});
  ask(true);
  browser.runtime.onMessage.addListener((message) => {
    if (message && message.type === "gt-filters-changed") ask(false);
  });
})();
