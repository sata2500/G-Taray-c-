/*
 * Reflex'in adres listelerinin göremediği reklamlar. Bazı siteler reklamı kendi sunucusundan verir: afiş sitenin kendi
 * resmi, oynatıcıdaki reklam sitenin kendi videosudur; engellenecek bir reklam adresi yoktur. Bu parça adrese değil
 * sayfadaki işaretlere bakar:
 *
 *  1. Başka siteye götüren, içinde yazı değil resim/video olan ve "reklam" diye etiketlenmiş ya da bahis sitesine giden
 *     afişler gizlenir; boş kalan kutusu kapanır.
 *  2. Oynatıcıda video reklamı oynarken (üstünde "Reklam" yazısı ya da "Reklamı geç" düğmesi varken) düğmeye basılır;
 *     düğme yoksa reklamın sonuna gidilir. Filmin kendisine dokunulmaz.
 *
 * Reflex bu sitede kapatıldıysa hiçbir şey yapılmaz. Sürekli dinleyici yoktur: sayfa açılırken birkaç kez ve bir video
 * oynamaya başlayınca bakılır.
 */
"use strict";
(( ) => {
    if ( /^https?:$/.test(location.protocol) === false ) { return; }

    const LABEL = /^(reklam|sponsorlu( bağlantı| içerik)?|advertisement|advertising|sponsored)(\s*([:–—·|-]|\d).*)?$/;
    const ALT = /(^|[^a-zçğıöşü])(reklam|advertisement|sponsorlu|sponsored)([^a-zçğıöşü]|$)/;
    const GAMBLE = /bahis|casino|kumarhane|freebet|deneme[ _-]?bonus|hoş ?geldin[ _-]?bonus|hosgeldin[ _-]?bonus|canl[ıi][ _-]?bahis|jackpot|slot[ _-]?oyun/;
    // "sohbet", "rekabet", "diyabet" gibi sözcükler bahis sitesi sayılmaz.
    const BET_HOST = /(^|[.-])(?!alphabet|alfabet|sohbet|muhabbet|muhabet|rekabet|diyabet|gurbet|kitabet|hitabet|tibet|ebet)[a-z0-9]*bet(s|ting|giris|tv|tr|[0-9]{1,5})?\./;
    const SKIP = /^(reklam[ıi]? ?(geç|atla|kapat)|skip( the)? ?(ads?|advertisement)?)( ?[→›»>|⏭]+)?$/;

    const low = text => (text || '').replace(/\s+/g, ' ').trim().toLocaleLowerCase('tr').replace(/i̇/g, 'i');
    const siteOf = host => host.replace(/^www\./, '').split('.').slice(-2).join('.');
    const here = siteOf(location.hostname);
    if ( GAMBLE.test(location.hostname) || BET_HOST.test(location.hostname + '.') ) { return; }
    if ( /(^|\.)(youtube|youtube-nocookie|google|facebook|instagram)\.com$/.test(location.hostname) ) { return; }

    // Motor bu sayfada kapalıysa (site izinli) engelleme parçalarını kaldırır; biz de dururuz.
    const active = ( ) => {
        try { return self.vAPI instanceof Object && vAPI.bootstrap === undefined && Boolean(vAPI.domFilterer); } catch { return false; }
    };

    /* ---- 1. Afişler ---- */

    const hidden = new WeakSet();
    const hide = node => {
        node.style.setProperty('display', 'none', 'important');
        hidden.add(node);
    };
    const seen = node => {
        const box = node.getBoundingClientRect();
        return box.width > 1 && box.height > 1;
    };

    // Yalnızca reklamı taşıyan kutu da kapanır: içinde görünen başka bir şey kalmadıysa. En çok dört kat yukarı çıkılır.
    const collapse = node => {
        for ( let box = node.parentElement, i = 0; box && i < 4; box = box.parentElement, i++ ) {
            if ( /^(BODY|HTML|MAIN|ARTICLE|FORM|TABLE|HEADER|NAV)$/.test(box.tagName) ) { return; }
            const text = low(box.innerText);
            if ( text !== '' && LABEL.test(text) === false ) { return; }
            const rest = box.querySelectorAll('img, video, iframe, canvas, svg, input, button, object');
            for ( const one of rest ) { if ( seen(one) ) { return; } }
            hide(box);
        }
    };

    const offsite = link => {
        try {
            const url = new URL(link.href);
            return /^https?:$/.test(url.protocol) && siteOf(url.hostname) !== here ? url.hostname : '';
        } catch { return ''; }
    };

    const isAdLink = link => {
        const media = link.querySelectorAll('img, video, iframe, picture, source');
        const own = [ link.getAttribute('aria-label'), link.title ].map(low);
        const labelled = own.some(text => LABEL.test(text));
        // İçinde yazı olan bağlantı (ör. sitenin altındaki "Reklam" iletişim sayfası, haber kartı) afiş değildir.
        if ( low(link.innerText).length > 24 ) { return false; }
        if ( media.length === 0 ) { return labelled && low(link.innerText) === '' && (link.target === '_blank' || offsite(link) !== ''); }
        const out = offsite(link);
        // Aynı sitenin yönlendirme adresi (/git, /out, /reklam) de dışarı götürür.
        const redirect = /\/(git|go|out|reklam|ads?|click|tikla|yonlendir|redirect|banner)([/?.]|$)/i.test(link.pathname || '');
        if ( out === '' && redirect === false ) { return false; }
        const names = own.slice();
        const files = [ link.href ];
        for ( const one of media ) {
            names.push(low(one.getAttribute('alt')), low(one.getAttribute('aria-label')), low(one.title));
            files.push(one.currentSrc || one.src || '');
        }
        if ( names.some(text => ALT.test(text) || GAMBLE.test(text)) ) { return true; }
        if ( out !== '' && BET_HOST.test(out.toLowerCase()) ) { return true; }
        return files.some(file => GAMBLE.test(decode(file)) || /[/_-]reklam(lar)?[/_.-]/i.test(file));
    };
    const decode = text => { try { return low(decodeURIComponent(text)); } catch { return low(text); } };

    const sweep = ( ) => {
        if ( active() === false ) { return; }
        for ( const link of document.querySelectorAll('a[href]') ) {
            if ( hidden.has(link) ) { continue; }
            if ( link.firstElementChild === null && link.hasAttribute('aria-label') === false ) { continue; }
            if ( isAdLink(link) === false ) { continue; }
            hide(link);
            collapse(link);
        }
    };
    let timers = [];
    const sweeps = ( ) => {
        timers.forEach(clearTimeout);
        timers = [ 0, 400, 1200, 2800, 6000, 12000 ].map(delay => setTimeout(sweep, delay));
    };
    sweeps();
    // Tek sayfalık sitelerde adres değişince yeniden bakılır.
    let page = location.href;
    addEventListener('touchend', ( ) => setTimeout(( ) => {
        if ( location.href === page ) { return; }
        page = location.href;
        sweeps();
    }, 700), { capture: true, passive: true });

    /* ---- 2. Oynatıcıdaki video reklamları ---- */

    const watching = new WeakSet();

    // Videonun üstünde duran kısa yazılar: "Reklam" etiketi ve "Reklamı geç" düğmesi.
    const signs = video => {
        const box = video.getBoundingClientRect();
        if ( box.width < 120 || box.height < 70 ) { return null; }
        let root = video;
        for ( let i = 0; i < 6 && root.parentElement && root.parentElement !== document.body; i++ ) {
            const up = root.parentElement.getBoundingClientRect();
            if ( up.height > box.height * 1.6 + 80 ) { break; }
            root = root.parentElement;
        }
        const found = { ad: false, skip: null };
        const nodes = root.querySelectorAll('button, [role="button"], a, span, div, p, strong, b');
        for ( let i = 0; i < nodes.length && i < 600; i++ ) {
            const node = nodes[i];
            if ( node.childElementCount > 4 ) { continue; }
            const text = low(node.innerText);
            const name = low(node.getAttribute('aria-label'));
            if ( text.length > 30 || (text === '' && name === '') ) { continue; }
            const skip = SKIP.test(text) || SKIP.test(name);
            if ( skip === false && LABEL.test(text) === false ) { continue; }
            const at = node.getBoundingClientRect();
            if ( at.width < 2 || at.height < 2 || at.bottom < box.top || at.top > box.bottom || at.right < box.left || at.left > box.right ) { continue; }
            const look = getComputedStyle(node);
            if ( look.visibility === 'hidden' || Number(look.opacity) < 0.1 ) { continue; }
            found.ad = true;
            if ( skip && node.disabled !== true && node.getAttribute('aria-disabled') !== 'true' && look.pointerEvents !== 'none' ) { found.skip = node; }
        }
        // Yalnız "skip" yazan düğme ("girişi atla" gibi) reklam kanıtı değildir; kısa bir video olmalı.
        if ( found.skip && /reklam|ad/.test(low(found.skip.innerText) + low(found.skip.getAttribute('aria-label'))) === false && video.duration > 120 ) { return null; }
        return found.ad ? found : null;
    };

    const watch = video => {
        if ( watching.has(video) || active() === false ) { return; }
        watching.add(video);
        let muted = null, rate = 1, rounds = 0, quiet = 0, jumped = '';
        const restore = ( ) => {
            if ( muted === null ) { return; }
            video.muted = muted;
            video.playbackRate = rate;
            muted = null;
        };
        const timer = setInterval(( ) => {
            rounds += 1;
            const now = video.isConnected ? signs(video) : null;
            if ( now === null ) {
                restore();
                quiet += 1;
                // Reklam olmadan geçen on saniye: asıl video oynuyor.
                if ( quiet > 25 || video.isConnected === false ) { clearInterval(timer); watching.delete(video); }
                return;
            }
            quiet = 0;
            if ( rounds > 300 ) { restore(); clearInterval(timer); watching.delete(video); return; }
            if ( muted === null ) { muted = video.muted; rate = video.playbackRate || 1; video.muted = true; }
            if ( now.skip ) { now.skip.click(); return; }
            // Uzun video reklam değildir; etiketi yanlış okuduysak filmi atlamayalım.
            if ( Number.isFinite(video.duration) === false || video.duration > 120 ) { restore(); return; }
            if ( jumped !== video.currentSrc ) {
                jumped = video.currentSrc;
                video.currentTime = Math.max(0, video.duration - 0.1);
            } else if ( video.duration - video.currentTime > 0.5 ) {
                // Site ileri sarmayı geri aldı: reklam hızlandırılır.
                try { video.playbackRate = 16; } catch { video.playbackRate = 4; }
            }
        }, 400);
    };
    document.addEventListener('playing', ev => { if ( ev.target instanceof HTMLVideoElement ) { watch(ev.target); } }, true);
    for ( const video of document.querySelectorAll('video') ) { if ( video.paused === false ) { watch(video); } }
})();
