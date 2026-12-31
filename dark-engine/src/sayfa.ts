/*
 * Sayfayı karartır. Renkleri Dark Reader'ın dinamik teması dönüştürür; kendi karanlık teması olan sitelere dokunulmaz.
 * Üstüne eklenenler: koyu zeminde kaybolan koyu logolar açılır (logo.ts), istenirse resimler hafifçe kısılır.
 */
import {DEFAULT_THEME} from '@dr/defaults';
import {createOrUpdateDynamicTheme, removeDynamicTheme} from '@dr/inject/dynamic-theme';
import {runDarkThemeDetector, stopDarkThemeDetector} from '@dr/inject/detector';
import {loadAsDataURL, loadAsText} from '@dr/utils/network';

import {hostOff, type Config} from './ayar';
import {logoStyle, startLogos, stopLogos} from './logo';

declare const browser: any;

const shared = (globalThis as any).__gtKarartma as {ayar: Config; basladi?: boolean};

// Dosyalar sayfanın kendi bağlantısıyla (gizli sekme, Tor ve VPN dahil) alınır; arka plana sorulmaz.
(window as any).DarkReader = {
    Plugins: {
        fetch: ({url, responseType, mimeType, origin}: any) =>
            responseType === 'data-url' ? loadAsDataURL(url, mimeType, origin) : loadAsText(url, mimeType, origin),
    },
};

const top = window === window.top;
let active = false;
let answer: {off: boolean; fixes: any; hints: any} | null = null;

const FALLBACK = `html, body { background-color: BG !important; color: #e8e6e3 !important; }
body :not(iframe):not(img):not(video):not(svg):not(svg *) { background-color: BG !important; border-color: #776e62 !important; color: #e8e6e3 !important; }`;

function style(name: string, css: string | null) {
    let node = document.querySelector<HTMLStyleElement>(`style.${name}`);
    if (css === null) {
        node?.remove();
        return;
    }
    if (!node) {
        node = document.createElement('style');
        // "darkreader" sınıfı: motor bu parçayı sitenin kendi stili sanıp dönüştürmez.
        node.className = `darkreader ${name}`;
        node.media = 'screen';
        (document.head ?? document.documentElement).append(node);
    }
    node.textContent = css;
}

const background = (config: Config) => config.black ? '#000000' : DEFAULT_THEME.darkSchemeBackgroundColor;

const themeOf = (config: Config) => ({
    ...DEFAULT_THEME,
    brightness: config.brightness,
    contrast: config.contrast,
    sepia: config.sepia,
    darkSchemeBackgroundColor: background(config),
});

function stop() {
    if (!active) return;
    active = false;
    stopDarkThemeDetector();
    stopLogos();
    removeDynamicTheme();
    style('darkreader--fallback', null);
    dimImages(shared.ayar);
}

/** Kısma, kendi karanlık teması olan sitelerde de geçerlidir. */
function dimImages(config: Config) {
    style('gt-resim', config.on && config.dimImages && !hostOff(config, location.href) ? 'img, picture, video[poster]:not([src]) { filter: brightness(0.78); } picture img { filter: none; }' : null);
}

async function start(config: Config) {
    dimImages(config);
    if (!config.on || hostOff(config, location.href)) return stop();
    if (!active && top) style('darkreader--fallback', FALLBACK.replaceAll('BG', background(config)));
    const first = !active;
    active = true;
    answer ??= await browser.runtime.sendMessage({type: 'sayfa'}).catch(() => null);
    if (!active) return;
    if (answer?.off) return stop();
    // Renk ayarı değişince motorun önbelleğindeki eski renkler kalmasın.
    if (!first) removeDynamicTheme();
    createOrUpdateDynamicTheme(themeOf(config), answer?.fixes ?? null, !top);
    // Motor yenilenirken bütün eklenen stilleri kaldırır; bizimkiler geri konur.
    dimImages(config);
    if (!first) return logoStyle();
    runDarkThemeDetector((dark) => {
        if (dark) stop();
        else if (active) startLogos();
    }, answer?.hints ?? []);
}

// PDF'lerin kendi görünümü vardır.
// Gömülü video oynatıcıları zaten koyudur; renkleri değişirse düğmeleri kaybolur.
const player = !top && /(^|\.)(youtube(-nocookie)?\.com|vimeo\.com|dailymotion\.com|twitch\.tv)$/.test(location.hostname);

if (!player && !shared.basladi && document.documentElement instanceof HTMLElement && document.contentType !== 'application/pdf') {
    shared.basladi = true;
    start(shared.ayar);
    browser.runtime.onMessage.addListener((message: any) => {
        if (message?.type !== 'ayar') return;
        shared.ayar = message.ayar;
        start(shared.ayar);
    });
}
