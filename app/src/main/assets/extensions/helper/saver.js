"use strict";
/*
 * Sayfayı olduğu gibi saklama (yalnızca kullanıcı isteyince eklenir; her çerçevede bir kez çalışır).
 *
 * Ekranda görünen belge, tek ve kendi kendine yeten bir HTML metnine çevrilir: stiller, resimler, yazı tipleri ve simgeler
 * metnin içine konur. Dosyalar önce önbellekten alınır, yani çoğunlukla hiç veri harcanmaz. Betikler, form gizli alanları
 * ve parolalar saklanmaz; saklanan sayfa hiçbir yere bağlanamaz (sıkı güvenlik kuralı).
 *
 * Sonuç: { frame, html }. Çerçevelerin yerine konan işaretleri arka plan betiği doldurur.
 */
(async function () {
  const VOID = new Set(["area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr"]);
  const DROP = new Set(["script", "noscript", "base", "template", "object", "embed", "applet", "source", "track", "param", "portal"]);
  const MAX_FILE = 6 * 1024 * 1024;
  const MAX_TOTAL = 45 * 1024 * 1024;
  const deadline = Date.now() + 40000;
  const loaded = new Set(performance.getEntriesByType("resource").map((e) => e.name));
  let total = 0;

  const abs = (url, base) => {
    try { return new URL(url, base || document.baseURI).href; } catch (e) { return null; }
  };
  const attr = (text) => String(text).replace(/&/g, "&amp;").replace(/"/g, "&quot;").replace(/</g, "&lt;").replace(/\u00a0/g, "&nbsp;");
  const text = (value) => value.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/\u00a0/g, "&nbsp;");

  // --- Dosyalar --------------------------------------------------------------------------------
  let running = 0;
  const waiting = [];
  async function slot(work) {
    if (running >= 8) await new Promise((resolve) => waiting.push(resolve));
    running++;
    try { return await work(); } finally {
      running--;
      const next = waiting.shift();
      if (next) next();
    }
  }
  /** Eklentinin kendi isteği. Motor bunu sayfanınkinden ayrı bir önbellek bölmesinde tutar; yalnızca yedek yoldur. */
  async function fetchOwn(url) {
    const stop = new AbortController();
    const timer = setTimeout(() => stop.abort(), Math.min(12000, Math.max(1, deadline - Date.now())));
    try {
      const reply = await fetch(url, { cache: "force-cache", credentials: "include", signal: stop.signal });
      return reply.ok ? await reply.blob() : null;
    } catch (e) {
      return null;
    } finally {
      clearTimeout(timer);
    }
  }

  /**
   * Dosyayı sayfanın kendi önbelleğinden okur: aynı türden bir öğe sayfanın adına ister, arka plan betiği yanıtın akışını
   * dinler. Adresin sonundaki işaret, motorun bellekteki hazır kopyayı kullanıp isteği atlamasını önler.
   */
  async function throughPage(url, kind) {
    const el = document.createElement(kind === "css" ? "link" : "img");
    const done = new Promise((resolve) => {
      el.addEventListener("load", () => resolve(true));
      el.addEventListener("error", () => resolve(false));
      setTimeout(() => resolve(false), Math.min(12000, Math.max(1, deadline - Date.now())));
    });
    const mark = url.split("#")[0] + "#gt-sakla";
    if (kind === "css") {
      el.rel = "stylesheet";
      el.media = "not all";
      el.href = mark;
      document.head.append(el);
    } else {
      el.src = mark;
    }
    const ok = await done;
    if (kind === "css") el.remove();
    else el.removeAttribute("src");
    const part = await browser.runtime.sendMessage({ type: "gt-grab", url: url.split("#")[0] }).catch(() => null);
    if (part) return new Blob([part.data], { type: part.mime });
    return ok || kind === "css" ? fetchOwn(url) : null;
  }

  async function load(url, kind) {
    if (Date.now() > deadline || total > MAX_TOTAL) return null;
    return kind && /^https?:/.test(url) ? throughPage(url, kind) : fetchOwn(url);
  }
  const files = new Map();
  /** Dosyanın "data:" hali; alınamazsa null. */
  function data(url, kind = "img") {
    if (!url) return Promise.resolve(null);
    if (url.startsWith("data:")) return Promise.resolve(url);
    if (!/^(https?|blob):/.test(url)) return Promise.resolve(null);
    const key = url.split("#")[0];
    if (!files.has(key)) {
      files.set(key, slot(async () => {
        const blob = await load(key, kind);
        if (!blob || !blob.size || blob.size > MAX_FILE || total + blob.size > MAX_TOTAL || /^text\/html/.test(blob.type)) return null;
        total += blob.size;
        return new Promise((resolve) => {
          const reader = new FileReader();
          reader.onload = () => resolve(String(reader.result));
          reader.onerror = () => resolve(null);
          reader.readAsDataURL(blob);
        });
      }));
    }
    return files.get(key);
  }

  // --- Stiller ---------------------------------------------------------------------------------
  const plain = (name) => name.trim().replace(/^["']|["']$/g, "").toLowerCase();
  const fonts = new Set();
  try { document.fonts.forEach((font) => { if (font.status === "loaded") fonts.add(plain(font.family)); }); } catch (e) {}
  const URL_RE = /url\(\s*(?:"([^"]*)"|'([^']*)'|([^)"'\s]*))\s*\)/gi;
  const COMMENT = /\/\*[\s\S]*?\*\//g;

  async function replaceAsync(source, regex, make) {
    const jobs = [];
    source.replace(regex, (...args) => { jobs.push(make(...args)); return ""; });
    const done = await Promise.all(jobs);
    let i = 0;
    return source.replace(regex, () => done[i++]);
  }

  /** Bir @font-face bloğu: kullanılmayan yazı tipi atılır, kullanılanın tek dosyası içine konur. */
  async function fontFace(block, base) {
    const family = /font-family\s*:\s*([^;}]+)/i.exec(block);
    if (!family || !fonts.has(plain(family[1]))) return "";
    const sources = [];
    for (const m of block.matchAll(URL_RE)) {
      const url = abs(m[1] || m[2] || m[3], base);
      if (url) sources.push(url);
    }
    const url = sources.find((u) => u.startsWith("data:")) || sources.find((u) => loaded.has(u.split("#")[0]) || loaded.has(u));
    if (!url) return "";
    const content = await data(url, null);
    if (!content) return "";
    return block.replace(/(^|[;{])\s*src\s*:(?:[^;}"']|"[^"]*"|'[^']*')*;?/gi, "$1").replace(/}\s*$/, `;src:url("${content}")}`);
  }

  async function css(source, base, depth) {
    let out = source.replace(COMMENT, "");
    out = await replaceAsync(out, /@import\s+(?:url\(\s*)?["']?([^"')\s;]+)["']?\s*\)?([^;]*);/gi, async (all, url, media) => {
      const target = abs(url, base);
      if (!target || depth > 4) return "";
      const reply = await slot(() => load(target, "css"));
      const body = reply ? await reply.text().catch(() => "") : "";
      if (!body) return "";
      const inner = await css(body, target, depth + 1);
      const query = media.replace(/layer\([^)]*\)|\blayer\b|supports\([^)]*\)/gi, "").trim();
      return query ? `@media ${query}{${inner}}` : inner;
    });
    const blocks = [];
    out = await replaceAsync(out, /@font-face\s*\{(?:[^}"']|"[^"]*"|'[^']*')*\}/gi, async (block) => {
      blocks.push(await fontFace(block, base));
      return `/*GTF${blocks.length - 1}*/`;
    });
    out = await replaceAsync(out, URL_RE, async (all, a, b, c) => {
      const raw = a || b || c || "";
      if (!raw || raw.startsWith("#") || raw.startsWith("data:")) return all;
      const url = abs(raw, base);
      // Yalnızca sayfanın gerçekten yüklediği dosyalar: stil dosyalarında hiç kullanılmayan yüzlerce resim olabilir.
      if (!url || !(loaded.has(url) || loaded.has(url.split("#")[0]))) return 'url("data:,")';
      const content = await data(url);
      return content ? `url("${content}")` : 'url("data:,")';
    });
    out = out.replace(/\/\*GTF(\d+)\*\//g, (all, i) => blocks[+i]);
    // Betikler çalışmayacağı için tanımsız kalan özel öğeler gizlenmesin.
    return out.replace(/:not\(\s*:defined\s*\)/gi, ":not(*)").replace(/:defined\b/gi, ":not(gt-yok)").replace(/<\/(style)/gi, "<\\/$1");
  }

  const rulesOf = (sheet) => {
    try { return Array.from(sheet.cssRules, (rule) => rule.cssText).join("\n"); } catch (e) { return null; }
  };
  const styleTag = (content, media) => `<style${media && media !== "all" ? ` media="${attr(media)}"` : ""}>${content}</style>`;

  async function linkedStyle(link) {
    const url = abs(link.getAttribute("href"));
    if (!url || link.disabled) return "";
    const reply = await slot(() => load(url, "css"));
    let body = reply ? await reply.text().catch(() => null) : null;
    if (body === null && link.sheet) body = rulesOf(link.sheet);
    return body ? styleTag(await css(body, url, 0), link.media) : "";
  }
  async function inlineStyle(style) {
    if (style.sheet && style.sheet.disabled) return "";
    const rules = style.sheet ? rulesOf(style.sheet) : null;
    // @import kuralları yalnızca metinde tam durur; betikle eklenen kurallar yalnızca kural listesinde.
    const body = /@import/i.test(style.textContent) || rules === null ? style.textContent : rules;
    return styleTag(await css(body, document.baseURI, 0), style.media);
  }
  async function adopted(root) {
    let sheets = [];
    try { sheets = Array.from(root.adoptedStyleSheets || []); } catch (e) {}
    const parts = await Promise.all(sheets.filter((s) => !s.disabled).map(async (s) => styleTag(await css(rulesOf(s) || "", document.baseURI, 0), s.media && s.media.mediaText)));
    return parts.join("");
  }

  // --- Öğeler ----------------------------------------------------------------------------------
  const sprites = new Map();
  async function sprite(url) {
    const [file, id] = url.split("#");
    if (!id) return null;
    if (!sprites.has(file)) {
      sprites.set(file, slot(async () => {
        const reply = await load(file, null);
        const body = reply ? await reply.text().catch(() => "") : "";
        return body ? new DOMParser().parseFromString(body, "image/svg+xml") : null;
      }));
    }
    const doc = await sprites.get(file);
    const found = doc && doc.getElementById(id);
    if (!found) return null;
    found.querySelectorAll("script,foreignObject").forEach((el) => el.remove());
    const body = new XMLSerializer().serializeToString(found).replace(/\son\w+="[^"]*"/gi, "");
    const name = "gt" + Array.from(sprites.keys()).indexOf(file) + "-" + id;
    spriteBody.set(name, body.replace(/\sid="[^"]*"/, ` id="${attr(name)}"`));
    return name;
  }
  const spriteBody = new Map();

  /** Resmin asıl adresi: henüz yüklenmemiş (kaydırınca gelen) resimlerde sayfanın sakladığı adres. */
  function imageUrl(img) {
    const small = img.naturalWidth <= 2 || /^data:image\/(gif|svg)/.test(img.currentSrc);
    if (small) {
      for (const name of ["data-src", "data-original", "data-lazy-src", "data-lazy", "data-url", "data-image"]) {
        const value = img.getAttribute(name);
        const url = value && !/\s/.test(value.trim()) && abs(value.trim());
        if (url && /^https?:/.test(url)) return url;
      }
    }
    return img.currentSrc || abs(img.getAttribute("src"));
  }

  const KEEP_HIDDEN = new Set(["html", "head", "body", "title", "meta", "link", "style", "svg", "dialog"]);
  function hidden(el, name) {
    if (KEEP_HIDDEN.has(name) || el.namespaceURI !== "http://www.w3.org/1999/xhtml" || el.closest("head")) return false;
    const style = getComputedStyle(el);
    return !!style && style.display === "none";
  }

  async function attributes(el, name, skip, more) {
    const out = [];
    for (const { name: key, value } of Array.from(el.attributes)) {
      const low = key.toLowerCase();
      if (skip.has(low) || low.startsWith("on") || low === "nonce" || low === "integrity" || /[\s"'<>/=]/.test(key)) continue;
      if (more && low in more) continue;
      if (low === "style") out.push(` style="${attr(await css(value, document.baseURI, 9))}"`);
      else out.push(` ${key}="${attr(value)}"`);
    }
    for (const key in more || {}) if (more[key] !== null) out.push(` ${key}="${attr(more[key])}"`);
    return out.join("");
  }
  const none = new Set();
  const IMAGE_SKIP = new Set(["srcset", "sizes", "loading", "crossorigin", "decoding", "fetchpriority"]);

  async function children(node) {
    return (await Promise.all(Array.from(node.childNodes, one))).join("");
  }

  async function one(node) {
    if (node.nodeType === Node.TEXT_NODE) return text(node.data);
    if (node.nodeType !== Node.ELEMENT_NODE) return "";
    const el = node;
    const html = el.namespaceURI === "http://www.w3.org/1999/xhtml";
    const name = html ? el.localName : el.nodeName;
    const low = name.toLowerCase();
    if (DROP.has(low) || !/^[a-z][\w:.\-]*$/i.test(name)) return "";
    if (html && hidden(el, low)) {
      // Yeri korunur (":nth-child" gibi seçiciler şaşmasın), içi ve kaynakları saklanmaz.
      return VOID.has(low) ? "" : `<${name}${await attributes(el, low, new Set(["src", "srcset", "srcdoc", "href", "style", "value", "action"]), { style: "display:none!important" })}></${name}>`;
    }
    if (low === "meta") {
      return el.httpEquiv || el.getAttribute("charset") !== null ? "" : `<meta${await attributes(el, low, none)}>`;
    }
    if (low === "link") {
      const rel = (el.rel || "").toLowerCase();
      if (/\bstylesheet\b/.test(rel)) return /\balternate\b/.test(rel) ? "" : linkedStyle(el);
      if (/\bicon\b/.test(rel) && !/mask|apple/.test(rel)) {
        const icon = await data(abs(el.getAttribute("href")));
        return icon ? `<link rel="icon" href="${icon}">` : "";
      }
      return "";
    }
    if (low === "style") return html ? inlineStyle(el) : `<style>${await css(el.textContent, document.baseURI, 0)}</style>`;
    if (low === "img") {
      const src = await data(imageUrl(el));
      return `<img${await attributes(el, low, IMAGE_SKIP, { src: src || "data:," })}>`;
    }
    if (low === "canvas") {
      let src = null;
      try { src = el.toDataURL(); } catch (e) {}
      if (!src || src.length < 40) return `<canvas${await attributes(el, low, none)}></canvas>`;
      const box = getComputedStyle(el);
      return `<img${await attributes(el, low, none, { src: src, style: `${el.getAttribute("style") || ""};width:${box.width};height:${box.height}` })}>`;
    }
    if (low === "video" || low === "audio") {
      const poster = low === "video" ? await data(abs(el.getAttribute("poster") || "")) : null;
      return `<${name}${await attributes(el, low, new Set(["src", "autoplay", "preload"]), { poster: el.getAttribute("poster") ? poster : null })}></${name}>`;
    }
    if (low === "iframe" || low === "frame") {
      const box = el.getBoundingClientRect();
      let id = -1;
      try { id = browser.runtime.getFrameId(el); } catch (e) {}
      const known = id >= 0 && box.width > 20 && box.height > 20;
      return `<iframe${await attributes(el, low, new Set(["src", "srcdoc", "sandbox", "allow", "loading", "csp"]))} sandbox=""${known ? ` srcdoc="@@GTCERCEVE${id}@@"` : ""}></iframe>`;
    }
    const more = {};
    const skip = new Set();
    if (low === "a" || low === "area") {
      const raw = html ? el.getAttribute("href") : null;
      if (raw !== null) {
        const url = abs(raw);
        const here = url && url.includes("#") && url.split("#")[0] === location.href.split("#")[0];
        more.href = here ? "#" + url.split("#").slice(1).join("#") : url && /^(https?|mailto|tel):/i.test(url) ? url : null;
        if (more.href === null) skip.add("href");
      }
      skip.add("ping");
    }
    if (low === "form") { skip.add("action"); }
    if (low === "input") {
      const type = (el.type || "").toLowerCase();
      if (type === "password" || type === "hidden" || type === "file") skip.add("value");
      else if (type === "checkbox" || type === "radio") { skip.add("checked"); if (el.checked) more.checked = ""; }
      else if (type === "image") more.src = (await data(el.src)) || "data:,";
      else more.value = el.value;
    }
    if (low === "option") { skip.add("selected"); if (el.selected) more.selected = ""; }
    if (low === "body" && el.getAttribute("background")) more.background = (await data(abs(el.getAttribute("background")))) || "data:,";
    if (!html && (low === "image" || low === "use" || low === "feimage")) {
      const raw = el.getAttribute("href") || el.getAttribute("xlink:href") || "";
      if (raw && !raw.startsWith("#")) {
        skip.add("href"); skip.add("xlink:href");
        if (low === "use") {
          const url = abs(raw);
          const id = url && (url.split("#")[0] === location.href.split("#")[0] ? url.split("#")[1] : await sprite(url));
          if (id) more.href = "#" + id;
        } else {
          more.href = (await data(abs(raw))) || "data:,";
        }
      }
    }
    const open = `<${name}${await attributes(el, low, skip, more)}>`;
    if (html && VOID.has(low)) return open;
    if (low === "textarea") return `${open}\n${text(el.value)}</${name}>`;
    let shadow = "";
    let root = null;
    try { root = el.openOrClosedShadowRoot || el.shadowRoot; } catch (e) {}
    if (html && root && !["details", "input", "select", "marquee"].includes(low)) {
      shadow = `<template shadowrootmode="open">${await adopted(root)}${await children(root)}</template>`;
    }
    return `${open}${low === "pre" ? "\n" : ""}${shadow}${await children(el)}</${name}>`;
  }

  const root = document.documentElement;
  if (!root || root.localName !== "html") return { frame: browser.runtime.getFrameId(window), html: null };
  const [head, extra, body] = await Promise.all([document.head ? children(document.head) : "", adopted(document), document.body ? one(document.body) : ""]);
  const svg = spriteBody.size ? `<svg xmlns="http://www.w3.org/2000/svg" style="display:none">${Array.from(spriteBody.values()).join("")}</svg>` : "";
  const rule = "default-src 'none'; img-src data:; media-src data:; font-src data:; style-src 'unsafe-inline' data:; form-action 'none'; base-uri 'none'";
  return {
    frame: browser.runtime.getFrameId(window),
    title: document.title,
    html:
      `${document.compatMode === "BackCompat" ? "" : "<!DOCTYPE html>"}<html${await attributes(root, "html", new Set(["manifest"]))}>` +
      `<head><meta charset="utf-8"><meta http-equiv="Content-Security-Policy" content="${rule}"><meta name="referrer" content="no-referrer">${head}${extra}</head>` +
      (body ? body.replace(/<\/body>$/, "") + svg + "</body>" : "<body></body>") + "</html>",
  };
})();
