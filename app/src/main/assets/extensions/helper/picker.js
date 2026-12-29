"use strict";
/*
 * Bölüm gizleme seçicisi: kullanıcı sayfada bir bölüme dokunur, bölüm çerçevelenir, uygulamadaki çubuktan genişletilir,
 * daraltılır, önizlenir ve kaydedilir. Uygulamayla konuşmayı resources.js'nin bağlantısı taşır (bkz. gtPicker).
 * Dokunuşlar sayfaya değil, en üstteki saydam katmana gider; seçim sırasında bağlantı açılmaz, sayfa yine kaydırılır.
 */
(function () {
  // --- Seçici üretme -----------------------------------------------------------------------------------------
  const STATE = /^(is-|has-|js-)?(active|open|opened|hover|focus|focused|selected|show|shown|visible|hidden|loading|loaded|disabled|collapsed|expanded|current|first|last|odd|even|sticky|fixed)$/i;

  /** Adın sitede yarın da aynı kalacağı düşünülebilir mi? Derleme araçlarının ürettiği rastgele adlar elenir. */
  function stable(name) {
    if (!name || name.length < 2 || name.length > 60 || STATE.test(name)) return false;
    if (/\d{3,}/.test(name) || /[a-z]\d+[a-z]/i.test(name)) return false;
    if (/^(css|sc|jsx|jss|emotion|svelte|chakra)-/i.test(name)) return false;
    // Parçalardan biri rastgeleyse (sonunda karma değer) ya da hiç ünlü yoksa ad da rastgeledir.
    return name.split(/[-_]+/).every((part) => {
      const letters = part.replace(/[^a-z]/gi, "");
      return letters.length < 5 || /[aeiouy]/i.test(letters);
    });
  }

  const count = (selector) => {
    try { return Array.from(document.querySelectorAll(selector)).filter((el) => el !== host).length; } catch (e) { return 0; }
  };
  const quoted = (value) => '"' + value.replace(/\\/g, "\\\\").replace(/"/g, '\\"') + '"';

  /** Öğeyi kendi adlarıyla anlatan seçiciler, en kararlıdan başlayarak. */
  function ownSelectors(el) {
    const tag = CSS.escape(el.localName);
    const list = [];
    if (stable(el.id)) list.push("#" + CSS.escape(el.id));
    for (const name of ["data-testid", "data-test-id", "data-component", "name"]) {
      const value = el.getAttribute(name);
      if (stable(value)) list.push(tag + "[" + name + "=" + quoted(value) + "]");
    }
    const classes = Array.from(el.classList).filter(stable).slice(0, 5).map((c) => "." + CSS.escape(c));
    for (const c of classes) list.push(tag + c);
    if (classes.length > 1) list.push(tag + classes.join(""));
    return list;
  }

  /** Yalnız bu öğeyi gösteren seçici. Adı yetmiyorsa adı olan en yakın üst öğeden başlayan yol. */
  function exactSelector(el) {
    const own = ownSelectors(el).find((s) => count(s) === 1);
    if (own) return own;
    let path = "";
    for (let node = el; node && node !== document.documentElement; node = node.parentElement) {
      const anchor = node === document.body ? "body" : node === el ? null : ownSelectors(node).find((s) => count(s) === 1);
      if (anchor) return anchor + " > " + path;
      const parent = node.parentElement;
      const twins = parent ? Array.from(parent.children).filter((c) => c.localName === node.localName) : [];
      const step = CSS.escape(node.localName) + (twins.length > 1 ? ":nth-of-type(" + (twins.indexOf(node) + 1) + ")" : "");
      path = path ? step + " > " + path : step;
    }
    return path;
  }

  /** Aynı türden bölümleri (ör. listedeki bütün tanıtımlar) birlikte gösteren seçici; yoksa null. */
  function similarSelector(el) {
    return ownSelectors(el).reverse().find((s) => !s.startsWith("#") && count(s) > 1) || null;
  }

  // --- Seçim ekranı ------------------------------------------------------------------------------------------
  let post = null;
  let host = null;
  let catcher = null;
  let box = null;
  let picked = null;
  /** Genişletirken geçilen öğeler: daraltınca aynı yoldan dönülür. */
  let inner = [];
  let similar = false;
  let hidden = [];
  let unlock = false;
  let frame = 0;

  const style = (el, values) => { for (const name in values) el.style.setProperty(name, values[name], "important"); };
  const rectOf = (el) => el.getBoundingClientRect();
  const pickable = (el) => !!el && el !== document.documentElement && el !== document.body && el !== host && el.nodeType === 1;

  /** Biraz daha büyük bir üst öğe; boyutu aynı olan sarmalayıcılar atlanır. */
  function outer(el) {
    const from = rectOf(el);
    for (let node = el.parentElement; pickable(node); node = node.parentElement) {
      const r = rectOf(node);
      if (r.width - from.width > 4 || r.height - from.height > 4) return node;
    }
    return null;
  }

  function currentSelector() {
    return (similar && similarSelector(picked)) || exactSelector(picked);
  }

  /** Bölüm ekranı kaplayan bir pencereyse ve site bu yüzden kaydırmayı kapattıysa, kaydırma da açılmalı. */
  function locksScroll() {
    const covers = (el) => {
      const position = getComputedStyle(el).position;
      const r = rectOf(el);
      return (position === "fixed" || position === "absolute") && r.width * r.height > innerWidth * innerHeight * 0.25;
    };
    if (![document.documentElement, document.body].some((el) => el && /hidden|clip/.test(getComputedStyle(el).overflowY))) return false;
    for (let node = picked; pickable(node); node = node.parentElement) if (covers(node)) return true;
    return false;
  }

  function report() {
    if (!post) return;
    if (!picked) return post({ state: "waiting" });
    const others = similarSelector(picked);
    // Önizlemede bölüm gizli olduğundan ölçülemez; önceki sonuç kullanılır.
    if (hidden.length === 0) unlock = locksScroll();
    const text = (el) => (el.textContent || "").length;
    post({
      state: "picked",
      selector: currentSelector(),
      count: count(currentSelector()),
      similar: others ? count(others) : 0,
      similarOn: similar && !!others,
      canGrow: !!outer(picked),
      canShrink: inner.length > 0,
      big: text(picked) > 400 && text(picked) > text(document.body) * 0.6,
      unlock: unlock,
      preview: hidden.length > 0,
    });
  }

  function showAll() {
    for (const [el, value, priority] of hidden) {
      if (value) el.style.setProperty("display", value, priority); else el.style.removeProperty("display");
    }
    hidden = [];
  }

  function preview(on) {
    showAll();
    if (!on || !picked) return;
    for (const el of document.querySelectorAll(currentSelector())) {
      if (el === host) continue;
      hidden.push([el, el.style.getPropertyValue("display"), el.style.getPropertyPriority("display")]);
      el.style.setProperty("display", "none", "important");
    }
  }

  function follow() {
    if (!host) return;
    const r = picked && picked.isConnected && hidden.length === 0 ? rectOf(picked) : null;
    style(box, r
      ? { display: "block", left: r.left + "px", top: r.top + "px", width: r.width + "px", height: r.height + "px" }
      : { display: "none" });
    frame = requestAnimationFrame(follow);
  }

  function elementAt(x, y) {
    style(host, { "pointer-events": "none" });
    style(catcher, { "pointer-events": "none" });
    const el = document.elementFromPoint(x, y);
    style(host, { "pointer-events": "auto" });
    style(catcher, { "pointer-events": "auto" });
    return el;
  }

  function onTap(event) {
    event.preventDefault();
    event.stopPropagation();
    if (!event.isTrusted) return;
    showAll();
    const el = elementAt(event.clientX, event.clientY);
    picked = pickable(el) ? el : null;
    inner = [];
    similar = false;
    report();
  }

  function start(send) {
    stop();
    post = send;
    host = document.createElement("div");
    style(host, {
      all: "initial", position: "fixed", inset: "0", width: "100%", height: "100%", margin: "0", padding: "0", border: "0",
      "max-width": "none", "max-height": "none", background: "transparent", "z-index": "2147483647", display: "block", overflow: "hidden",
    });
    const root = host.attachShadow({ mode: "closed" });
    catcher = document.createElement("div");
    style(catcher, { position: "fixed", inset: "0", "touch-action": "pan-x pan-y pinch-zoom" });
    box = document.createElement("div");
    style(box, {
      position: "fixed", display: "none", "box-sizing": "border-box", "pointer-events": "none", "border-radius": "6px",
      border: "3px solid #2f8a52", background: "rgba(47, 138, 82, .25)", "box-shadow": "0 0 0 100vmax rgba(0, 0, 0, .35)",
    });
    root.append(catcher, box);
    catcher.addEventListener("click", onTap);
    for (const type of ["pointerdown", "pointerup", "mousedown", "mouseup", "touchstart", "touchend", "dblclick"]) {
      catcher.addEventListener(type, (event) => event.stopPropagation(), { passive: true });
    }
    catcher.addEventListener("contextmenu", (event) => { event.preventDefault(); event.stopPropagation(); });
    // Sitenin açık penceresi (dialog) varsa katman onun içinde durmalı; dışındakiler dokunuş almaz.
    let parent = document.documentElement;
    try { parent = Array.from(document.querySelectorAll("dialog:modal")).pop() || parent; } catch (e) {}
    parent.append(host);
    // En üst katman: sitenin z-index'i ne olursa olsun altta kalmaz.
    try { host.popover = "manual"; host.showPopover(); } catch (e) { host.removeAttribute("popover"); }
    follow();
    report();
  }

  function stop() {
    showAll();
    cancelAnimationFrame(frame);
    if (host) host.remove();
    host = catcher = box = picked = post = null;
    inner = [];
    similar = false;
  }

  function command(message, send) {
    switch (message.cmd) {
      case "start": return start(send);
      case "stop": return stop();
      default:
    }
    if (!host || !picked) return;
    if (message.cmd === "grow") {
      showAll();
      const next = outer(picked);
      if (next) { inner.push(picked); picked = next; similar = false; }
    } else if (message.cmd === "shrink") {
      showAll();
      if (inner.length) { picked = inner.pop(); similar = false; }
    } else if (message.cmd === "similar") {
      const wasHidden = hidden.length > 0;
      showAll();
      similar = message.on === true;
      preview(wasHidden);
    } else if (message.cmd === "preview") {
      preview(message.on === true);
    }
    report();
  }

  globalThis.gtPicker = { command: command, stop: stop, stable: stable, exactSelector: exactSelector, similarSelector: similarSelector };
})();
