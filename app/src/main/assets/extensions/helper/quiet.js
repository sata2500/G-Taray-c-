"use strict";
/*
 * Sade sayfa: çerez kutuları kullanıcı adına reddedilir, "Uygulamayı aç" bantları ve pencereleri kaldırılır,
 * sitenin kendi "bildirim ister misiniz?" kutusu geri çevrilir.
 *
 * Sayfanın tamamı taranmaz: ekranın birkaç noktasında üstte ne durduğuna bakılır, yalnızca sabit duran kutular
 * incelenir. Bakışlar seyrek ve sayılıdır; sayfa boyunca süren bir dinleyici yoktur.
 *
 * Asla yapılmayanlar: çerezleri kabul etmek, bilgi istenen (e-posta, şifre) bir kutuya dokunmak, "kabul et ya da abone
 * ol" diyen kutuyu kaldırmak, başka sayfaya götüren bir bağlantıya basmak.
 */
(function () {
  if (!/^https?:$/.test(location.protocol)) return;
  const top = window.top === window;
  // Onay kutusu bazen ayrı bir çerçevededir; öteki çerçevelere hiç bakılmaz.
  if (!top && !/consent|cmp|privacy|trustarc|cookie|sourcepoint/i.test(location.href)) return;

  const COOKIE = /çerez|cookie|kvkk|rıza|\bconsent\b|einwilligung|datenschutz/;
  const PAY = /abone ol|abonelik|üye ol|subscri|abonnieren|abonnement|\bpur\b|reklamsız|ad-free|werbefrei|ücretli/;
  const REJECT = new RegExp("^(" + [
    "(tümünü|hepsini|tamamını|hiçbirini|tüm çerezleri|çerezleri|isteğe bağlı çerezleri|opsiyonel çerezleri|zorunlu olmayan(lar[ıi]| çerezleri))? ?(reddet|reddediyorum|kabul etme|kabul etmiyorum|onaylamıyorum|izin verme)( ve (kapat|devam et))?",
    "(yalnızca|sadece) ?(gerekli|zorunlu|temel)( olan)?( çerezler(e|i)?| olanlar[ıi]?|ler[ie]?|lar[ıi]?)?( (kabul et|izin ver|kullan|ile devam et))?",
    "(gerekli|zorunlu) (çerezlerle|olanlarla) devam et",
    "(i )?(reject|decline|deny|refuse|disagree|do not accept|don't accept)( all| optional| non-?essential| additional| unnecessary)?( cookies| tracking)?( and close)?",
    "(use |allow |accept )?(only )?(strictly )?(necessary|essential|required)( cookies)?( only)?",
    "continue without (accepting|consent|agreeing)( →)?",
    "no,? (thanks|thank you)", "hayır,? (teşekkürler|teşekkür ederim|istemiyorum)", "nein,? danke", "non,? merci",
    "(alle )?ablehnen|alles ablehnen|nur (notwendige|erforderliche)( cookies)?.*|(tout |tous )?refuser.*|continuer sans accepter.*|rechazar.*|rifiuta.*|(alles )?weigeren|odrzuć.*|recusar.*",
  ].join("|") + ")$");
  const ACCEPT = /kabul|onayl|izin ver|tamam|anladım|okudum|accept|understood|agree|allow|got it|\bok\b|akzeptieren|zustimmen|accepter|aceptar|accetta/;
  const APP = /uygulama(yı|da|sı|sında|sını|sına|mızı|mızda|ya)? ?(aç|indir|yükle|git|geç|devam|kullan|keşfet)|uygulamayla (aç|devam)|[a-zçğıöşü]+['’](u|ü|ı|i|yu|yü|yı|yi) aç(?![a-zçğıöşü])|(open|view|continue|watch|see|read|better) (it )?(in|on) (the |our )?[\w ]{0,14}app\b|(open|get|use|try|download|install) (the |our )?[\w ]{0,14}app\b/;
  const APP_BUTTON = /^(uygulamay[ıi] (aç|indir|yükle|kullan)|uygulamada (aç|izle|devam et)|uygulamaya (git|geç)|(open|view) (in )?(the )?app|(get|use|download) (the )?app|open app|[a-zçğıöşü]+['’](u|ü|ı|i|yu|yü|yı|yi) aç)( ?[→›>])?$/;
  const STAY = /^([x×✕✖]|kapat|close|dismiss|tarayıcıda (kal|devam et|aç)|(mobil )?(web|site|tarayıcı)(['’]?[a-zıi]*)? (ile |sitesinde |sürümüyle )?devam et|(web|site|tarayıcı)(['’]?[a-zıi]*)? kullanmaya devam et|devam et|şimdi değil|daha sonra|belki daha sonra|sonra|hayır,? ?(teşekkürler|istemiyorum)?|not now|maybe later|no,? thanks|continue|(continue|stay|keep) (in|on|to|with|using) (the )?(mobile )?(browser|web|site|website|chrome|firefox).*)$/;
  // Sitenin kendi bildirim sorusu (telefonun izin penceresinden önce gösterilen kutu).
  const NOTIFY = /(bildirim|haberdar)[^.]{0,60}(ister mi|izin|almak|gönder|göster|aç)|notifications?\b.{0,60}(like|want|allow|send|receive|enable|show)|(like|want|allow|send|receive|enable|show)\b.{0,60}notifications?\b/;
  const NOTIFY_YES = /^(izin ver|evet.*|kabul( et)?|onayla|abone ol|bildirimleri aç|tamam|allow|yes.*|subscribe|enable|ok|sure)$/;
  const NOTIFY_NO = /^(daha sonra|sonra|belki daha sonra|şimdi değil|hayır.*|istemiyorum|izin verme|reddet|engelle|kapat|vazgeç|later|maybe later|not now|no,? ?(thanks|thank you)?|don't allow|block|deny|cancel|dismiss|[x×✕✖])$/;
  const TIMES = [150, 500, 1100, 2000, 3200, 5000, 7500, 11000, 16000];
  const POINTS = [0.02, 0.07, 0.14, 0.22, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.87, 0.93, 0.97, 0.99].map((y) => [0.5, y]).concat([[0.12, 0.5], [0.15, 0.95]]);

  let options = null;
  let userChoosing = false;
  const clicked = new WeakMap();
  const hidden = [];

  const clean = (text) => (text || "").replace(/\s+/g, " ").trim().toLocaleLowerCase("tr").replace(/i̇/g, "i");
  // İngilizce büyük harfler Türkçe küçültmede "ı" olur ("Reject" değil ama "DISMISS" → "dısmıss"); iki yazım da denenir.
  const both = (text) => {
    const plain = (text || "").replace(/\s+/g, " ").trim();
    return [clean(plain), plain.toLowerCase()];
  };
  const says = (pattern, text) => both(text).some((t) => pattern.test(t));
  const shadow = (el) => el.openOrClosedShadowRoot || el.shadowRoot || null;
  const up = (el) => el.parentElement || (el.getRootNode() instanceof ShadowRoot ? el.getRootNode().host : null);

  /** Gölge ağaçların içine de bakan arama. */
  function all(root, selector, out) {
    out = out || [];
    for (const el of root.querySelectorAll("*")) {
      if (el.matches(selector)) out.push(el);
      const inner = shadow(el);
      if (inner) all(inner, selector, out);
      if (out.length > 400) break;
    }
    const own = root.nodeType === 1 && shadow(root);
    if (own) all(own, selector, out);
    return out;
  }
  const words = (el) => {
    let text = el.innerText || "";
    const inner = [el, ...el.querySelectorAll("*")].slice(0, 600).map(shadow).filter(Boolean);
    for (const root of inner) for (const child of root.children) if (!/^(STYLE|SCRIPT)$/.test(child.tagName)) text += " " + words(child);
    return text;
  };
  const seen = (el) => {
    const r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0 && getComputedStyle(el).visibility !== "hidden";
  };
  /** Düğmenin adı: yazısı, yoksa erişilebilirlik adı (simge düğmelerinde ad simgenin üstünde olabilir). */
  const name = (el) => {
    const own = (el.innerText || el.value || "").trim() || el.getAttribute("aria-label") || el.title;
    if (own) return own;
    const icon = el.querySelector("[aria-label],[alt],svg title");
    return icon ? icon.getAttribute("aria-label") || icon.getAttribute("alt") || icon.textContent || "" : "";
  };
  const buttons = (box) => all(box, "button,a,[role=button],input[type=button],input[type=submit],[onclick]").filter(seen);
  const leaves = (el) => el.tagName === "A" && /^https?:/.test(el.href) && el.href.split("#")[0] !== location.href.split("#")[0];
  const asksInfo = (box) => all(box, "input:not([type=checkbox]):not([type=radio]):not([type=button]):not([type=submit]):not([type=hidden]),textarea").some(seen);

  /** Bu noktada üstte duran sabit kutular, içten dışa. */
  function boxesAt(x, y) {
    let el = document.elementFromPoint(x, y);
    for (let inner = el && shadow(el); inner; inner = el && shadow(el)) {
      const next = inner.elementFromPoint(x, y);
      if (!next || next === el) break;
      el = next;
    }
    const boxes = [];
    for (; el && el !== document.body && el !== document.documentElement; el = up(el)) {
      const style = getComputedStyle(el);
      if (style.position === "fixed" || style.position === "sticky" || el.tagName === "DIALOG" ||
          el.getAttribute("role") === "dialog" || el.getAttribute("aria-modal") === "true" ||
          (style.position === "absolute" && Number(style.zIndex) >= 100)) boxes.push(el);
    }
    return boxes;
  }

  function hide(el) {
    el.style.setProperty("display", "none", "important");
    hidden.push(el);
  }
  /** Pencerenin dışında, ekranın köşesinde duran çarpı. */
  function cornerClose() {
    for (const [x, y] of [[0.93, 0.03], [0.93, 0.07], [0.07, 0.03], [0.07, 0.07]]) {
      let el = document.elementFromPoint(innerWidth * x, innerHeight * y);
      for (let i = 0; el && i < 5; i++, el = up(el)) if (says(STAY, name(el)) && !leaves(el)) return el;
    }
    return null;
  }
  /** Kutu kalkınca arkasındaki karartma ve kaydırma kilidi de kalkar. */
  function release() {
    for (const [x, y] of [[0.5, 0.25], [0.5, 0.6]]) {
      const at = document.elementFromPoint(innerWidth * x, innerHeight * y);
      const dims = at && /^rgba\(.*, 0?\.\d+\)$/.test(getComputedStyle(at).backgroundColor);
      for (const el of boxesAt(innerWidth * x, innerHeight * y).concat(dims ? [at] : [])) {
        const r = el.getBoundingClientRect();
        const covers = r.width >= innerWidth * 0.95 && r.height >= innerHeight * 0.9;
        const text = words(el).trim();
        if (!covers || (text !== "" && !says(STAY, text)) || [...el.querySelectorAll("video,img,canvas,iframe,input")].some(seen)) continue;
        // Karartmanın üstünde yalnız bir çarpı kaldıysa önce ona basılır: site kendi kilidini de kaldırır.
        const close = buttons(el).find((b) => says(STAY, name(b)) && !leaves(b));
        if (close) close.click();
        if (close) setTimeout(() => { if (el.isConnected && seen(el)) hide(el); }, 600); else hide(el);
      }
    }
    for (const el of [document.documentElement, document.body]) {
      if (!el) continue;
      const style = getComputedStyle(el);
      if (style.overflowY === "hidden" || style.overflowY === "clip") el.style.setProperty("overflow-y", "auto", "important");
      if (el === document.body && style.position === "fixed") el.style.setProperty("position", "static", "important");
    }
  }
  function press(el, box, after) {
    clicked.set(box, (clicked.get(box) || 0) + 1);
    el.click();
    setTimeout(() => {
      const r = box.getBoundingClientRect();
      if (box.isConnected && seen(box) && r.bottom > 0 && r.top < innerHeight) after(); else release();
    }, 900);
  }

  function cookieBox(box, text) {
    if (text.length > 4000 || !says(COOKIE, text) || says(PAY, text) || asksInfo(box)) return false;
    const list = buttons(box);
    const no = list.find((el) => says(REJECT, name(el)) && !leaves(el)) ||
      // Bazı siteler "Reddet" sözcüğünü düz yazının içine düğme gibi koyar.
      all(box, "span,b,u,strong,em").find((el) => !el.children.length && seen(el) && says(REJECT, el.textContent) && !(el.closest("a") && leaves(el.closest("a"))));
    // Yalnız çarpısı olan bilgi şeridi: çarpıya basmak bazı sitelerde onay sayılır, bu yüzden basılmaz, gizlenir.
    const strip = text.length < 600 && list.length <= 4 &&
      (list.some((el) => says(/^([x×✕✖]|kapat|close|dismiss)$/, name(el))) || !!box.querySelector("[class*=close i],[class*=kapat i]"));
    if (!no && !strip && !list.some((el) => says(ACCEPT, name(el)))) return false;
    const drop = () => { hide(box); release(); };
    if (no && !clicked.get(box)) press(no, box, drop); else drop();
    return true;
  }

  function appBox(box, text) {
    if (text.length > 700 || asksInfo(box) || [...box.querySelectorAll("video")].some(seen)) return false;
    const list = buttons(box);
    if (!says(APP, text) && !list.some((el) => says(APP, name(el)))) return false;
    const offer = list.filter((el) => says(APP_BUTTON, name(el)));
    const r = box.getBoundingClientRect();
    // Sitenin kendi üst çubuğu: yalnızca düğme kaldırılır.
    if (offer.length && r.height < innerHeight * 0.25 && list.length - offer.length > 1) {
      offer.forEach(hide);
      return true;
    }
    const stay = list.find((el) => says(STAY, name(el)) && !leaves(el)) || (offer.length ? cornerClose() : null);
    const drop = () => { hide(box); release(); };
    if (stay && !clicked.get(box)) { press(stay, box, drop); return true; }
    if (!offer.length && !stay) return false;
    drop();
    return true;
  }

  function notifyBox(box, text) {
    if (text.length > 400 || !says(NOTIFY, text) || asksInfo(box) || clicked.get(box)) return false;
    const list = buttons(box);
    if (list.length > 4 || !list.some((el) => says(NOTIFY_YES, name(el)))) return false;
    const no = list.find((el) => says(NOTIFY_NO, name(el)) && !leaves(el));
    if (!no) return false;
    press(no, box, () => { hide(box); release(); });
    return true;
  }

  /** Sayfanın en üstünde, sabit olmayan "uygulamayı indir" bandı. */
  function topBand() {
    if (window.scrollY > 20) return;
    let el = document.elementFromPoint(innerWidth / 2, 12);
    let band = null;
    for (; el && el !== document.body && el !== document.documentElement; el = up(el)) {
      const r = el.getBoundingClientRect();
      if (r.height > 130) break;
      if (r.width >= innerWidth * 0.9) band = el;
    }
    if (band && !band.querySelector("nav,input,h1") && says(APP, words(band)) && buttons(band).length <= 3) hide(band);
  }

  /** Sayfayla birlikte kayan üst çubuktaki "Uygulamayı aç" düğmesi. */
  function topButtons() {
    if (window.scrollY > 20) return;
    for (const el of document.querySelectorAll("a,button,[role=button]")) {
      const r = el.getBoundingClientRect();
      if (r.height > 0 && r.top >= 0 && r.bottom < 130 && says(APP_BUTTON, name(el))) hide(el);
    }
  }

  function look() {
    if (document.hidden || !document.body) return;
    const boxes = new Set();
    for (const [x, y] of POINTS) boxesAt(innerWidth * x, innerHeight * y).forEach((box) => boxes.add(box));
    let quietened = false;
    // Dıştaki kutu önce: içteki bir parça kaldırılıp boş çerçeve kalmasın.
    for (const box of [...boxes].reverse()) {
      if (hidden.some((h) => h.contains(box)) || !box.isConnected || !seen(box)) continue;
      const text = words(box);
      if (options.cookies && !userChoosing && cookieBox(box, text)) { quietened = true; continue; }
      if (options.apps && top && (notifyBox(box, text) || appBox(box, text))) quietened = true;
    }
    if (options.apps && top) { topBand(); topButtons(); }
    return quietened;
  }

  /** Çerçevedeki onay kutusu: kutu çerçevenin kendisidir, gizlenmez; yalnızca reddedilir. */
  function lookInFrame() {
    if (!options.cookies || !document.body) return;
    const text = document.body.innerText || "";
    if (text.length > 6000 || !says(COOKIE, text) || says(PAY, text) || clicked.get(document.body)) return;
    const no = buttons(document.body).find((el) => says(REJECT, name(el)) && !leaves(el));
    if (no) { clicked.set(document.body, 1); no.click(); }
  }

  let timers = [];
  function schedule() {
    timers.forEach(clearTimeout);
    timers = TIMES.map((ms) => setTimeout(() => { try { top ? look() : lookInFrame(); } catch (e) {} }, ms));
  }

  function start() {
    // Sayfa değiştirmeden gezinen siteler: adres değişince yeniden bakılır.
    let address = location.pathname;
    const moved = () => {
      if (location.pathname === address) return;
      address = location.pathname;
      schedule();
    };
    document.addEventListener("click", (event) => {
      if (!event.isTrusted) return;
      // Kullanıcı çerez ayarlarını kendisi açtıysa karışılmaz.
      if (says(COOKIE, name(event.target).slice(0, 80))) userChoosing = true;
      if (top) setTimeout(moved, 700);
    }, true);
    schedule();
    if (!top) return;
    addEventListener("popstate", () => setTimeout(moved, 300));
    document.addEventListener("visibilitychange", () => { if (!document.hidden) schedule(); });
  }

  browser.runtime.sendMessage({ type: "gt-quiet" }).then((reply) => {
    if (!reply || (!reply.cookies && !reply.apps)) return;
    options = reply;
    if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", start, { once: true }); else start();
  }).catch(() => {});
})();
