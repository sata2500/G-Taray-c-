"use strict";
/*
 * Adres formunda yazılan il. Motor, İngilizce klavyeyle yazılan "Istanbul"u il saymadığı için kaydedilecek adreste bu alanı
 * boş veriyor; değer, yalnızca kullanıcı "Adresi kaydet" derse kullanılmak üzere uygulamanın belleğinde tutulur.
 */
(function () {
  if (browser.extension.inIncognitoContext) return;
  const NAME = /(^|[^a-zıüöçşğ])(il|sehir|şehir|province|state|region)([^a-zıüöçşğ]|$)|address-level1/i;
  const about = (e) => [e.autocomplete, e.name, e.id, e.getAttribute("aria-label"), e.placeholder].join(" ").replace(/([a-z])([A-Z])/g, "$1 $2");
  document.addEventListener("change", (event) => {
    const e = event.target;
    if (!event.isTrusted || !e || (e.localName !== "input" && e.localName !== "select") || e.type === "password") return;
    if (!NAME.test(about(e))) return;
    const option = e.localName === "select" && e.selectedOptions[0];
    const value = String(option ? option.textContent : e.value).trim();
    if (!value || value.length > 40) return;
    browser.runtime.sendMessage({ type: "gt-region", value: value }).catch(() => {});
  }, { capture: true, passive: true });
})();
