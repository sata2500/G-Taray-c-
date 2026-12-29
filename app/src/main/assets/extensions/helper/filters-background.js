"use strict";
/*
 * Kullanıcının kendi filtreleri (Reflex → Filtrelerim). Filtreler uygulamada çözümlenip denetlenir; buraya hazır gelir:
 *   hide: [{ sites, not, selector, unlock, private }]  bölüm gizleme; "sites" boşsa bütün siteler
 *   net:  [{ pattern, allow }]                         istek engelleme
 * Gizleme, sitenin kendi kurallarından üstün "user" stiliyle yapılır. İstekler motorun kendi kural sistemiyle
 * (declarativeNetRequest) engellenir; istekler eklentiye uğramaz, sayfa yavaşlamaz.
 */
let gtFilters = null;
let gtFiltersReady = null;
const gtFiltersKnown = new Promise((resolve) => { gtFiltersReady = resolve; });
/** "sekme:çerçeve" → o belgeye eklenmiş stil. */
const gtFiltersApplied = new Map();
const NET_RULE_BASE = 1000;
let netRuleCount = 0;

const gtOnSite = (host, sites) => sites.some((site) => host === site || host.endsWith("." + site));

/** [host] çerçevesinin stili. Her kural ayrı yazılır: biri geçersizse yalnız o kural çalışmaz. */
function gtFiltersCss(rules, host, incognito) {
  return rules
    .filter((rule) => (!rule.private || incognito) && (rule.sites.length === 0 || gtOnSite(host, rule.sites)) && !gtOnSite(host, rule.not))
    .map((rule) => rule.selector + (rule.unlock ? "{overflow:auto!important}" : "{display:none!important}"))
    .join("\n");
}

async function gtFiltersApply(tab, frameId, url, fresh) {
  const key = tab.id + ":" + frameId;
  if (fresh) gtFiltersApplied.delete(key);
  let host = "";
  try { host = new URL(url).hostname; } catch (e) { return; }
  const css = gtFiltersCss(gtFilters.hide, host, tab.incognito);
  const before = gtFiltersApplied.get(key) || "";
  if (css === before) return;
  gtFiltersApplied.set(key, css);
  const details = (code) => ({ code: code, frameId: frameId, cssOrigin: "user", runAt: "document_start" });
  try {
    if (css) await browser.tabs.insertCSS(tab.id, details(css));
    if (before) await browser.tabs.removeCSS(tab.id, details(before));
  } catch (e) {}
}

function gtFiltersNet(rules) {
  const dnr = browser.declarativeNetRequest;
  if (!dnr || !dnr.updateSessionRules) return;
  const remove = Array.from({ length: netRuleCount }, (_, i) => NET_RULE_BASE + i);
  const add = rules.map((rule, i) => ({
    id: NET_RULE_BASE + i,
    priority: rule.allow ? 3 : 2,
    action: { type: rule.allow ? "allow" : "block" },
    condition: { urlFilter: rule.pattern },
  }));
  netRuleCount = add.length;
  dnr.updateSessionRules({ removeRuleIds: remove, addRules: add }).catch(async () => {
    // Biri bile geçersizse hepsi reddedilir: tek tek denenir.
    await dnr.updateSessionRules({ removeRuleIds: remove }).catch(() => {});
    for (const rule of add) await dnr.updateSessionRules({ removeRuleIds: [rule.id], addRules: [rule] }).catch(() => {});
  });
}

/** Uygulamadan gelen filtreler; açık sayfalara hemen uygulanır. */
function setFilters(message) {
  const net = JSON.stringify(message.net || []);
  const netChanged = net !== JSON.stringify(gtFilters ? gtFilters.net : []);
  gtFilters = { hide: message.hide || [], net: message.net || [] };
  if (netChanged) gtFiltersNet(gtFilters.net);
  gtFiltersReady();
  browser.tabs.query({}).then((tabs) => {
    for (const tab of tabs) browser.tabs.sendMessage(tab.id, { type: "gt-filters-changed" }).catch(() => {});
  }).catch(() => {});
}

browser.runtime.onMessage.addListener((message, sender) => {
  if (!message || message.type !== "gt-filters-apply" || !sender.tab) return undefined;
  // Uygulama yeni açıldıysa ilk sayfa filtreleri bekler.
  return gtFiltersKnown.then(() => gtFiltersApply(sender.tab, sender.frameId, sender.url, message.fresh === true));
});
browser.tabs.onRemoved.addListener((tabId) => {
  for (const key of gtFiltersApplied.keys()) if (key.startsWith(tabId + ":")) gtFiltersApplied.delete(key);
});
