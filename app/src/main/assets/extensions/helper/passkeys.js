"use strict";
/*
 * Geçiş anahtarları (passkey): sitenin "anahtar oluştur" ve "anahtarla gir" isteklerini önce uygulama karşılar. Böylece
 * telefonda hiçbir ayar açmadan çalışır. Uygulama karşılamazsa (kullanıcı başka yeri seçti, sitenin anahtarı başka yerde…)
 * istek olduğu gibi motora gider. Köken buradan değil, motorun bildirdiği adresten okunur (bkz. background.js).
 */
(function () {
  const page = window.wrappedJSObject;
  if (!page || typeof exportFunction !== "function") return;
  // Yalnızca istek gelince kurulur: sayfanın açılışında tek iş iki işlevin önüne geçmektir.
  let proto;
  try { proto = page.CredentialsContainer && page.PublicKeyCredential && page.CredentialsContainer.prototype; } catch (e) {}
  if (!proto) return;
  const originalCreate = proto.create;
  const originalGet = proto.get;

  const raw = (o) => { try { return (o && o.wrappedJSObject) || o; } catch (e) { return o; } };
  const isArray = (o) => { try { return page.Array.isArray(o); } catch (e) { return false; } };

  /** ArrayBuffer ya da bir görünümünün içeriği, base64url olarak. */
  function encode(data) {
    const value = raw(data);
    const view = typeof value.byteOffset === "number" ? new Uint8Array(value.buffer, value.byteOffset, value.byteLength) : new Uint8Array(value);
    let text = "";
    for (let i = 0; i < view.length; i++) text += String.fromCharCode(view[i]);
    return btoa(text).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  }
  function decode(text) {
    const plain = atob(text.replace(/-/g, "+").replace(/_/g, "/"));
    const buffer = new page.ArrayBuffer(plain.length);
    const view = new page.Uint8Array(buffer);
    for (let i = 0; i < plain.length; i++) view[i] = plain.charCodeAt(i);
    return buffer;
  }
  const text = (value) => (value === undefined || value === null ? "" : String(value).slice(0, 500));
  function descriptors(list) {
    const out = [];
    if (!isArray(list)) return out;
    for (let i = 0; i < Math.min(list.length, 200); i++) out.push({ type: "public-key", id: encode(list[i].id) });
    return out;
  }

  function creation(options) {
    const pick = options.authenticatorSelection;
    if (pick && pick.authenticatorAttachment === "cross-platform") return null;
    const params = [];
    if (isArray(options.pubKeyCredParams)) for (let i = 0; i < Math.min(options.pubKeyCredParams.length, 50); i++) params.push({ type: "public-key", alg: Number(options.pubKeyCredParams[i].alg) });
    return {
      challenge: encode(options.challenge),
      rp: { id: text(options.rp.id) || location.hostname, name: text(options.rp.name) },
      user: { id: encode(options.user.id), name: text(options.user.name), displayName: text(options.user.displayName) },
      pubKeyCredParams: params,
      excludeCredentials: descriptors(options.excludeCredentials),
    };
  }
  function request(options) {
    return { challenge: encode(options.challenge), rpId: text(options.rpId) || location.hostname, allowCredentials: descriptors(options.allowCredentials) };
  }

  const putRaw = (target, name, value) => {
    const descriptor = new page.Object();
    descriptor.value = value;
    descriptor.enumerable = true;
    descriptor.configurable = true;
    page.Object.defineProperty(target, name, descriptor);
  };
  const method = (target, name, work) => putRaw(target, name, exportFunction(work, page));

  /** Sitenin beklediği PublicKeyCredential nesnesi. */
  function credential(json, created) {
    const answer = json.response;
    const response = page.Object.create((created ? page.AuthenticatorAttestationResponse : page.AuthenticatorAssertionResponse).prototype);
    putRaw(response, "clientDataJSON", decode(answer.clientDataJSON));
    if (created) {
      putRaw(response, "attestationObject", decode(answer.attestationObject));
      method(response, "getAuthenticatorData", () => decode(answer.authenticatorData));
      method(response, "getPublicKey", () => decode(answer.publicKey));
      method(response, "getPublicKeyAlgorithm", () => answer.publicKeyAlgorithm);
      method(response, "getTransports", () => cloneInto(answer.transports, page));
    } else {
      putRaw(response, "authenticatorData", decode(answer.authenticatorData));
      putRaw(response, "signature", decode(answer.signature));
      putRaw(response, "userHandle", answer.userHandle ? decode(answer.userHandle) : null);
    }
    const result = page.Object.create(page.PublicKeyCredential.prototype);
    putRaw(result, "id", json.id);
    putRaw(result, "rawId", decode(json.id));
    putRaw(result, "type", "public-key");
    putRaw(result, "authenticatorAttachment", "platform");
    putRaw(result, "response", response);
    method(result, "getClientExtensionResults", () => cloneInto(json.clientExtensionResults, page));
    method(result, "toJSON", () => cloneInto(json, page));
    return result;
  }

  let counter = 0;
  function handle(container, options, original, created) {
    const pass = () => original.call(container, options);
    let asked = null;
    let signal = null;
    try {
      const plain = raw(options);
      const key = plain && plain.publicKey;
      // "conditional": kullanıcı bir şeye dokunmadan, kutudaki öneri olarak istenir; motor karşılar.
      if (key && plain.mediation !== "conditional" && document.visibilityState === "visible") asked = created ? creation(key) : request(key);
      signal = plain && plain.signal;
      if (signal && signal.aborted) asked = null;
    } catch (e) {}
    if (!asked) return pass();
    const id = Date.now() + "-" + ++counter;
    return new page.Promise(exportFunction((resolve, reject) => {
      let over = false;
      const finish = (work) => { if (!over) { over = true; try { work(); } catch (e) { reject(new page.DOMException("", "UnknownError")); } } };
      if (signal) {
        try {
          signal.addEventListener("abort", exportFunction(() => {
            browser.runtime.sendMessage({ type: "gt-passkey-cancel", id: id }).catch(() => {});
            finish(() => reject(signal.reason || new page.DOMException("", "AbortError")));
          }, page), cloneInto({ once: true }, page));
        } catch (e) {}
      }
      browser.runtime.sendMessage({ type: "gt-passkey", id: id, create: created, options: JSON.stringify(asked) }).catch(() => null).then((reply) => {
        if (reply && reply.json) finish(() => resolve(credential(JSON.parse(reply.json), created)));
        else if (reply && reply.error) finish(() => reject(new page.DOMException("", reply.error)));
        // Motorun kendi işlevi bir söz döndürür; sonucu siteye olduğu gibi geçer.
        else finish(() => resolve(pass()));
      });
    }, page));
  }

  exportFunction(function create(options) { return handle(this, options, originalCreate, true); }, proto, { defineAs: "create" });
  exportFunction(function get(options) { return handle(this, options, originalGet, false); }, proto, { defineAs: "get" });

  // Birçok site düğmeyi ancak bu soruya "evet" gelirse gösterir.
  const owner = page.PublicKeyCredential;
  const originalAvailable = owner.isUserVerifyingPlatformAuthenticatorAvailable;
  exportFunction(function isUserVerifyingPlatformAuthenticatorAvailable() {
    return new page.Promise(exportFunction((resolve) => {
      browser.runtime.sendMessage({ type: "gt-passkey-ready" }).catch(() => false).then((ready) => resolve(ready === true ? true : originalAvailable.call(owner)));
    }, page));
  }, owner, { defineAs: "isUserVerifyingPlatformAuthenticatorAvailable" });
})();
