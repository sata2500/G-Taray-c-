"use strict";
/*
 * Akıllı önbellek. Kurallar cache-rules.json dosyasındadır; motorun kendi kural sistemi uygular, istekler eklentiyi
 * beklemez. Kurallar yalnızca sayfanın durağan parçalarına (stil, betik, resim, yazı tipi) dokunur:
 *  - adresinde içerik özeti olan dosya (app.3f9a1c2b.js) hiç değişmez: yeniden sorulmaz;
 *  - ötekiler önbellekten hemen gelir, tazelenmesi arkada yapılır (stale-while-revalidate).
 * Sayfanın kendisi ve veri istekleri her zaman ağdan gelir. Sitenin "saklama / her seferinde sor" isteği geçerli kalır.
 *
 * Sayaç: yalnızca adet ve bayt; adres tutulmaz, gizli sekmeler sayılmaz.
 */
const CACHE_RULESET = "akilli-onbellek";
function setSmartCache(on) {
  const dnr = browser.declarativeNetRequest;
  if (!dnr || !dnr.updateEnabledRulesets) return;
  dnr.updateEnabledRulesets(on ? { enableRulesetIds: [CACHE_RULESET] } : { disableRulesetIds: [CACHE_RULESET] }).catch(() => {});
}

const cacheCount = { hit: 0, all: 0, bytes: 0 };
let cacheTimer = null;
/** Biriken sayılar uygulamaya topluca gider; bağlantı yoksa sonraki tura kalır. */
function sendCacheCount() {
  cacheTimer = null;
  if (!nativePort || !cacheCount.all) return;
  try {
    nativePort.postMessage(Object.assign({ type: "cache-count" }, cacheCount));
    cacheCount.hit = cacheCount.all = cacheCount.bytes = 0;
  } catch (e) {}
}
if (browser.webRequest) {
  browser.webRequest.onCompleted.addListener(
    (info) => {
      if (info.incognito || info.statusCode >= 400) return;
      cacheCount.all++;
      if (info.fromCache) {
        cacheCount.hit++;
        const length = (info.responseHeaders || []).find((h) => h.name.toLowerCase() === "content-length");
        cacheCount.bytes += (length && parseInt(length.value, 10)) || 0;
      }
      if (cacheTimer === null) cacheTimer = setTimeout(sendCacheCount, 4000);
    },
    { urls: ["http://*/*", "https://*/*"], types: ["stylesheet", "script", "image", "font"] },
    ["responseHeaders"],
  );
}

// Temizlik düğmesi: korunan siteler varken ötekiler tek tek silinir; bunun için çerezi olan sitelerin adları gerekir.
// Yalnızca uygulama silme sırasında istediğinde okunur, saklanmaz.
async function sendCookieHosts() {
  let hosts = [];
  try {
    const stores = await browser.cookies.getAllCookieStores();
    const ids = new Set(stores.map((store) => store.id).concat("firefox-default"));
    const lists = await Promise.all(
      [...ids].map((storeId) => browser.cookies.getAll({ storeId, firstPartyDomain: null, partitionKey: {} }).catch(() => [])),
    );
    hosts = [...new Set(lists.flat().map((cookie) => cookie.domain.replace(/^\./, "")))];
  } catch (e) {
    // Liste alınamazsa geçmişteki ve açık sekmelerdeki siteler yine silinir.
  }
  if (nativePort) nativePort.postMessage({ type: "cookie-hosts", hosts });
}
