"use strict";
// AMP (Google'ın hızlı kopyası) yerine sitenin kendi sayfası açılır. Kopya, asıl adresi <link rel="canonical"> ile söyler.
// Site aynı adresten yeniden AMP'ye yönlendiriyorsa ikinci kez denenmez (karar arka planda verilir).
(function () {
  const isAmp = () => {
    const root = document.documentElement;
    return !!root && (root.hasAttribute("amp") || root.hasAttribute("\u26a1"));
  };
  const plain = (url) => url.href.split("#")[0];

  let asked = false;
  function check() {
    if (asked || !isAmp()) return asked;
    const link = document.querySelector('link[rel="canonical"][href]');
    if (!link) return false;
    asked = true;
    let target;
    try { target = new URL(link.href); } catch (e) { return true; }
    // Asıl sayfası da AMP olan siteler kendini gösterir: yapılacak bir şey yok.
    if (!/^https?:$/.test(target.protocol) || plain(target) === plain(new URL(location.href))) return true;
    browser.runtime.sendMessage({ type: "gt-amp", url: target.href }).then((go) => { if (go === true) location.replace(target.href); }).catch(() => {});
    return true;
  }

  if (check()) return;
  // Sayfaların çoğu AMP değildir: kök öğe görülünce beklemek bırakılır.
  const watch = new MutationObserver(() => { if (check() || (document.head && !isAmp())) watch.disconnect(); });
  watch.observe(document, { childList: true, subtree: true });
  document.addEventListener("DOMContentLoaded", () => { check(); watch.disconnect(); }, { once: true });
})();
