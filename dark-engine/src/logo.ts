/*
 * Koyu logolar ve simgeler: açık zemin için çizilmiş saydam logolar sayfa karartılınca görünmez oluyordu. Küçük resimler
 * ve SVG'ler ölçülür; koyu, renksiz ve saydamsa rengi çevrilir (renkli parçaların tonu korunur).
 */
import {getSRGBLightness, parseColorWithCache} from '@dr/utils/color';
import {loadAsBlob} from '@dr/utils/network';

const MARK = 'data-gt-logo';
const MAX_WIDTH = 420;
const MAX_HEIGHT = 170;
const PER_PASS = 80;
const SIDE = 48;

let observer: MutationObserver | null = null;
let timer = 0;
let passes = 0;
let seen = new WeakSet<Element>();
const known = new Map<string, boolean>();

/** Opak piksellerin kaçta kaçı koyu ve renksiz, kaçta kaçı açık; saydam alan var mı. */
export function darkOnTransparent(data: Uint8ClampedArray): boolean {
    let opaque = 0;
    let dark = 0;
    let light = 0;
    const total = data.length / 4;
    for (let i = 0; i < data.length; i += 4) {
        if (data[i + 3] < 100) continue;
        opaque++;
        const max = Math.max(data[i], data[i + 1], data[i + 2]);
        const min = Math.min(data[i], data[i + 1], data[i + 2]);
        const lightness = getSRGBLightness(data[i], data[i + 1], data[i + 2]);
        if (lightness > 0.65) light++;
        else if (max < 60 || (lightness < 0.33 && max - min < 45)) dark++;
    }
    if (opaque < total * 0.01 || total - opaque < total * 0.12) return false;
    return dark / opaque > 0.25 && light / opaque < 0.1;
}

/** Öğenin arkasındaki ilk opak zemin koyu mu? Açık kalmış bir kutunun içindeki logoya dokunulmaz. */
function onDark(element: Element, limit = 0.4): boolean {
    for (let node: Element | null = element; node; node = node.parentElement) {
        const css = getComputedStyle(node);
        if (css.filter !== 'none') return false;
        const color = parseColorWithCache(css.backgroundColor);
        if (color && (color.a ?? 1) > 0.5) return getSRGBLightness(color.r, color.g, color.b) < limit;
        if (node !== element && css.backgroundImage !== 'none') return false;
    }
    return true;
}

function measure(source: CanvasImageSource): boolean {
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = SIDE;
    const context = canvas.getContext('2d', {willReadFrequently: true})!;
    context.drawImage(source, 0, 0, SIDE, SIDE);
    return darkOnTransparent(context.getImageData(0, 0, SIDE, SIDE).data);
}

async function imageIsDark(url: string, image?: HTMLImageElement): Promise<boolean> {
    // Fotoğraf biçiminde saydamlık yoktur.
    if (!url || /\.jpe?g($|\?)/i.test(url)) return false;
    const before = known.get(url);
    if (before !== undefined) return before;
    let result = false;
    try {
        if (!image) throw null;
        result = measure(image);
    } catch {
        // Başka siteden gelen resim doğrudan okunamaz: önbellekteki dosyası açılır.
        try {
            const blob = await loadAsBlob(url, undefined, location.origin);
            if (blob.type.includes('svg')) {
                const copy = new Image();
                const address = URL.createObjectURL(blob);
                copy.src = address;
                await copy.decode();
                result = measure(copy);
                URL.revokeObjectURL(address);
            } else {
                const bitmap = await createImageBitmap(blob);
                result = measure(bitmap);
                bitmap.close();
            }
        } catch {
            result = false;
        }
    }
    known.set(url, result);
    return result;
}

function svgIsDark(svg: SVGElement): boolean {
    let dark = 0;
    let light = 0;
    let count = 0;
    for (const shape of svg.querySelectorAll('path, rect, circle, ellipse, polygon, polyline, line, text, use')) {
        if (++count > 40) break;
        if (shape.closest('defs, clipPath, mask')) continue;
        const css = getComputedStyle(shape);
        if (css.display === 'none' || css.opacity === '0') continue;
        for (const value of [css.fill, css.stroke]) {
            if (value === 'none' || value.startsWith('url')) continue;
            const color = parseColorWithCache(value);
            if (!color || (color.a ?? 1) < 0.2) continue;
            const lightness = getSRGBLightness(color.r, color.g, color.b);
            if (lightness > 0.6) light++;
            else if (lightness < 0.3 && Math.max(color.r, color.g, color.b) - Math.min(color.r, color.g, color.b) < 45) dark++;
        }
    }
    return dark > 0 && light === 0;
}

/** Stil dosyasından gelen logo ve simge olabilecek öğeler (boş kutular, adı logo ya da simge olanlar). */
const PAINTED = 'i, a:empty, span:empty, div:empty, button:empty, [class*="logo" i], [class*="icon" i], [id*="logo" i], [id*="logo" i] a';

function backgroundUrl(element: Element, pseudo?: string): string | null {
    const image = getComputedStyle(element, pseudo).backgroundImage;
    return /^url\("([^"]+)"\)$/.exec(image)?.[1] ?? null;
}

/** Menü düğmesinin çizgileri: açık sayfada koyu ya da renkli başlıkta beyazdı; ikisi de zemine karışır. */
function isLostBar(element: Element, box: DOMRect): boolean {
    if (box.height > 5 || box.width > 45 || element.childElementCount || element.textContent) return false;
    const color = parseColorWithCache(getComputedStyle(element).backgroundColor);
    if (!color || (color.a ?? 1) < 0.7) return false;
    const neutral = Math.max(color.r, color.g, color.b) - Math.min(color.r, color.g, color.b) < 30;
    return neutral && getSRGBLightness(color.r, color.g, color.b) < 0.3 && element.parentElement !== null && onDark(element.parentElement, 0.5);
}

async function paintedIsDark(element: Element, box: DOMRect): Promise<boolean> {
    if (isLostBar(element, box)) return true;
    // İçinde yazı olan kutunun rengi çevrilirse açık yazı koyulaşır; logolarda yazı resmin arkasında gizlidir.
    const text = element.textContent?.trim();
    if (text && !(/logo/i.test(element.className + element.id + (element.parentElement?.id ?? '')) && text.length < 40)) return false;
    if (element.querySelector('img, svg, video')) return false;
    const url = backgroundUrl(element) ?? backgroundUrl(element, '::before') ?? backgroundUrl(element, '::after');
    return url !== null && onDark(element) && await imageIsDark(url);
}

async function pass() {
    passes++;
    let checked = 0;
    for (const element of document.querySelectorAll(`img, svg, ${PAINTED}`)) {
        if (checked >= PER_PASS) {
            schedule(700);
            break;
        }
        if (seen.has(element)) continue;
        const image = element instanceof HTMLImageElement;
        const svg = element instanceof SVGElement;
        const box = element.getBoundingClientRect();
        if (box.width < 8 || box.height < 1 || box.width > MAX_WIDTH || box.height > MAX_HEIGHT) continue;
        if (image && !element.complete) continue;
        if (svg && (element.localName !== 'svg' || element.parentElement?.closest('svg'))) continue;
        seen.add(element);
        checked++;
        let dark: boolean;
        if (image) dark = onDark(element) && await imageIsDark(element.currentSrc || element.src, element);
        else if (svg) dark = onDark(element) && svgIsDark(element);
        else dark = await paintedIsDark(element, box);
        // Üst öğe çevrildiyse içindeki yeniden çevrilmez.
        if (observer && dark && !element.closest(`[${MARK}]`)) element.setAttribute(MARK, '');
    }
}

function schedule(delay: number) {
    if (timer || !observer || passes > 40) return;
    timer = window.setTimeout(() => {
        timer = 0;
        if (document.visibilityState === 'visible') requestIdleCallback(() => pass(), {timeout: 1500});
    }, delay);
}

export function logoStyle() {
    if (document.querySelector('style.gt-logo')) return;
    const sheet = document.createElement('style');
    sheet.className = 'darkreader gt-logo';
    sheet.textContent = `[${MARK}] { filter: invert(1) hue-rotate(180deg) !important; }`;
    (document.head ?? document.documentElement).append(sheet);
}

export function startLogos() {
    if (observer) return;
    logoStyle();
    observer = new MutationObserver(() => schedule(1500));
    observer.observe(document.documentElement, {childList: true, subtree: true});
    addEventListener('load', () => schedule(200), {once: true});
    schedule(500);
}

export function stopLogos() {
    observer?.disconnect();
    observer = null;
    clearTimeout(timer);
    timer = 0;
    passes = 0;
    seen = new WeakSet();
    document.querySelector('style.gt-logo')?.remove();
    document.querySelectorAll(`[${MARK}]`).forEach((element) => element.removeAttribute(MARK));
}
