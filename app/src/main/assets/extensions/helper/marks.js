"use strict";
/*
 * Sayfadaki vurgular: uygulamanın sakladığı alıntılar metnin içinde aranıp boyanır, seçili yazı yeni vurgu olur.
 * Sayfanın yapısına dokunulmaz (CSS Custom Highlight); motor desteklemiyorsa alıntı <gt-mark> içine alınır.
 * Uygulamayla konuşmayı resources.js'nin bağlantısı taşır (bkz. gtMarks). Vurgu yoksa sayfada hiçbir iş yapılmaz.
 */
const gtMarks = (function () {
  const COLORS = ["yellow", "green", "blue", "pink"];
  const SKIP = "script,style,noscript,textarea,select,template,gt-mark-skip";
  const BLOCK = "p,div,li,td,th,h1,h2,h3,h4,h5,h6,blockquote,pre,article,section,header,footer,aside,figcaption,dt,dd,tr,ul,ol,table,main,nav,body";
  const MAX = 2000000;
  const CONTEXT = 40;

  /** Sayfanın görünen metni, boşlukları teke indirilmiş; her harfin hangi metin düğümünde ve nerede olduğu. */
  function index() {
    const nodes = [];
    const where = [];
    const offsets = [];
    const out = [];
    let length = 0;
    let space = true;
    let block = null;
    const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    for (let node = walker.nextNode(); node && length < MAX; node = walker.nextNode()) {
      const parent = node.parentElement;
      if (!parent || parent.closest(SKIP)) continue;
      const value = node.data;
      const own = parent.closest(BLOCK);
      const at = nodes.push(node) - 1;
      if (own !== block && !space) {
        out.push(" "); where.push(at); offsets.push(0); length++; space = true;
      }
      block = own;
      for (let i = 0; i < value.length; i++) {
        const c = value[i];
        const blank = /\s/.test(c);
        if (blank && space) continue;
        out.push(blank ? " " : c); where.push(at); offsets.push(i); length++;
        space = blank;
      }
    }
    return { text: out.join(""), nodes, where, offsets };
  }

  const tail = (a, b) => { let n = 0; while (n < a.length && n < b.length && a[a.length - 1 - n] === b[b.length - 1 - n]) n++; return n; };
  const head = (a, b) => { let n = 0; while (n < a.length && n < b.length && a[n] === b[n]) n++; return n; };

  /** Alıntının yeri; sayfada birden çok kez geçiyorsa öncesi ve sonrası en çok benzeyen. */
  function locate(page, item) {
    let best = -1;
    let score = -1;
    for (let at = page.text.indexOf(item.quote); at >= 0; at = page.text.indexOf(item.quote, at + 1)) {
      const before = page.text.slice(Math.max(0, at - CONTEXT), at);
      const after = page.text.slice(at + item.quote.length, at + item.quote.length + CONTEXT);
      const value = tail(before, item.before || "") + head(after, item.after || "");
      if (value > score) { score = value; best = at; }
    }
    return best;
  }

  function rangeOf(page, start, end) {
    const range = document.createRange();
    range.setStart(page.nodes[page.where[start]], page.offsets[start]);
    range.setEnd(page.nodes[page.where[end - 1]], page.offsets[end - 1] + 1);
    return range;
  }

  // --- Boyama ------------------------------------------------------------------------------------------------
  /** Motorun vurgu listesi: eklentinin kendi dünyasında yoksa sayfanınki. */
  function registry() {
    for (const view of [window, window.wrappedJSObject]) {
      try { if (view && view.CSS.highlights && view.Highlight) return { list: view.CSS.highlights, Highlight: view.Highlight }; } catch (e) {}
    }
    return null;
  }

  const shown = new Map();
  let wrapped = [];

  function wrap(range, item) {
    const walker = document.createTreeWalker(range.commonAncestorContainer.nodeType === 3 ? range.commonAncestorContainer.parentNode : range.commonAncestorContainer, NodeFilter.SHOW_TEXT);
    const parts = [];
    for (let node = walker.nextNode(); node; node = walker.nextNode()) {
      if (!range.intersectsNode(node)) continue;
      const from = node === range.startContainer ? range.startOffset : 0;
      const to = node === range.endContainer ? range.endOffset : node.data.length;
      if (to > from && node.data.slice(from, to).trim()) parts.push([node, from, to]);
    }
    const first = wrapped.length;
    for (const [node, from, to] of parts) {
      const part = document.createRange();
      part.setStart(node, from);
      part.setEnd(node, to);
      const mark = document.createElement("gt-mark");
      mark.dataset.color = item.color;
      if (item.note) mark.dataset.note = "1";
      part.surroundContents(mark);
      wrapped.push(mark);
    }
    if (wrapped.length > first) {
      range.setStartBefore(wrapped[first]);
      range.setEndAfter(wrapped[wrapped.length - 1]);
    }
  }

  function unwrap() {
    for (const mark of wrapped) {
      const parent = mark.parentNode;
      if (!parent) continue;
      while (mark.firstChild) parent.insertBefore(mark.firstChild, mark);
      parent.removeChild(mark);
      parent.normalize();
    }
    wrapped = [];
  }

  function paint() {
    const reg = registry();
    if (!reg) {
      for (const { range, item } of shown.values()) { try { wrap(range, item); } catch (e) {} }
      return;
    }
    for (const color of COLORS) reg.list.delete("gt-mark-" + color);
    reg.list.delete("gt-mark-note");
    const groups = {};
    for (const { range, item } of shown.values()) {
      (groups[item.color] = groups[item.color] || []).push(range);
      if (item.note) (groups.note = groups.note || []).push(range);
    }
    for (const name in groups) {
      const highlight = new reg.Highlight();
      groups[name].forEach((range) => highlight.add(range));
      reg.list.set("gt-mark-" + name, highlight);
    }
  }

  // --- Durum -------------------------------------------------------------------------------------------------
  let items = [];
  let post = null;
  let retries = 0;
  let timer = 0;
  let wanted = null;

  /** Bulunamayan alıntılar sayfa sonradan dolduğu içindir; birkaç kez daha aranır. */
  const DELAYS = [700, 2000, 5000];

  function apply() {
    clearTimeout(timer);
    unwrap();
    const missing = [];
    if (items.length && document.body) {
      const page = index();
      for (const item of items) {
        const at = locate(page, item);
        if (at < 0) { missing.push(item.id); shown.delete(item.id); continue; }
        shown.set(item.id, { item, range: rangeOf(page, at, at + item.quote.length) });
      }
    }
    for (const id of Array.from(shown.keys())) if (!items.some((item) => item.id === id)) shown.delete(id);
    paint();
    if (wanted && shown.has(wanted)) scrollTo(wanted);
    if (missing.length && retries < DELAYS.length) timer = setTimeout(apply, DELAYS[retries++]);
    else if (post) post({ state: "done", missing: missing });
  }

  function set(list) {
    items = list || [];
    retries = 0;
    listen(items.length > 0);
    apply();
  }

  function scrollTo(id) {
    const entry = shown.get(id);
    if (!entry) { wanted = id; return; }
    wanted = null;
    const r = entry.range.getBoundingClientRect();
    window.scrollBy({ top: r.top - innerHeight / 3, behavior: "smooth" });
  }

  /** Seçili yazıyı alıntı, öncesi ve sonrası olarak anlatır. */
  function selected() {
    const selection = getSelection();
    if (!selection || !selection.rangeCount || selection.isCollapsed) return null;
    const range = selection.getRangeAt(0);
    const page = index();
    let start = -1;
    let end = -1;
    for (let i = 0; i < page.where.length; i++) {
      const node = page.nodes[page.where[i]];
      const offset = page.offsets[i];
      let inside = false;
      try { inside = range.comparePoint(node, offset) >= 0 && range.comparePoint(node, offset + 1) <= 0; } catch (e) {}
      if (inside && page.text[i] !== " ") { if (start < 0) start = i; end = i + 1; } else if (start >= 0 && !inside && range.comparePoint(node, offset) > 0) break;
    }
    if (start < 0) return null;
    return {
      quote: page.text.slice(start, end),
      before: page.text.slice(Math.max(0, start - CONTEXT), start),
      after: page.text.slice(end, end + CONTEXT),
      rest: () => selection.removeAllRanges(),
    };
  }

  // --- Dokunma -----------------------------------------------------------------------------------------------
  function onClick(event) {
    if (!event.isTrusted || (event.target && event.target.closest && event.target.closest("a,button,input,textarea,select,[role=button]"))) return;
    if (getSelection() && !getSelection().isCollapsed) return;
    for (const [id, { range }] of shown) {
      for (const r of range.getClientRects()) {
        if (event.clientX >= r.left && event.clientX <= r.right && event.clientY >= r.top - 2 && event.clientY <= r.bottom + 2) {
          if (post) post({ state: "tap", id: id });
          return;
        }
      }
    }
  }

  let listening = false;
  function listen(on) {
    if (on === listening) return;
    listening = on;
    if (on) addEventListener("click", onClick, true); else removeEventListener("click", onClick, true);
  }

  return {
    command(message, reply) {
      post = reply;
      if (message.cmd === "set") set(message.items);
      else if (message.cmd === "scroll") scrollTo(message.id);
      else if (message.cmd === "select") {
        const found = selected();
        if (found) found.rest();
        reply({ state: "selected", quote: found ? found.quote : "", before: found ? found.before : "", after: found ? found.after : "" });
      }
    },
  };
})();
