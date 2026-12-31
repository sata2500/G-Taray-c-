/*
 * Karartma motorunun arka planı: ayarları uygulamadan alır, sayfa betiğini ayarlarla birlikte kaydeder (sayfa hiç
 * beklemeden karanlık başlar) ve siteye özel düzeltmeleri dağıtır. Motor yalnızca ayar açıkken çalışır.
 */
import {getDynamicThemeFixesFor} from '@dr/generators/dynamic-theme';
import {getDetectorHintsFor} from '@dr/generators/detector-hints';
import {indexSitesFixesConfig} from '@dr/generators/utils/parse';

import fixesText from '@dr/config/dynamic-theme-fixes.config';
import hintsText from '@dr/config/detector-hints.config';

import {hostOff, type Config} from './ayar';

declare const browser: any;

const MATCHES = ['http://*/*', 'https://*/*'];
const fixes = indexSitesFixesConfig(fixesText);
const hints = indexSitesFixesConfig(hintsText);

let config: Config | null = null;
let registered: {unregister(): void} | null = null;
let applying: Promise<unknown> = Promise.resolve();

const code = (value: Config) => `globalThis.__gtKarartma = globalThis.__gtKarartma ?? {}; globalThis.__gtKarartma.ayar = ${JSON.stringify(value)};`;

async function apply(next: Config) {
    const first = config === null;
    if (!first && JSON.stringify(config) === JSON.stringify(next)) return;
    config = next;
    registered?.unregister();
    registered = next.on ? await browser.contentScripts.register({
        matches: MATCHES,
        js: [{code: code(next)}, {file: 'sayfa.js'}],
        runAt: 'document_start',
        allFrames: true,
        matchAboutBlank: true,
    }) : null;
    // Açık sayfalar da hemen değişsin; bellekten boşaltılmış sekmeler uyandırılmaz.
    for (const tab of await browser.tabs.query({discarded: false})) {
        if (!/^https?:/.test(tab.url ?? '')) continue;
        if (first && next.on) {
            const where = {allFrames: true, matchAboutBlank: true, runAt: 'document_start'};
            browser.tabs.executeScript(tab.id, {code: code(next), ...where})
                .then(() => browser.tabs.executeScript(tab.id, {file: 'sayfa.js', ...where}))
                .catch(() => {});
        } else {
            browser.tabs.sendMessage(tab.id, {type: 'ayar', ayar: next}).catch(() => {});
        }
    }
}

const queue = (next: Config) => {
    applying = applying.then(() => apply(next)).catch((e) => console.error('Karartma ayarı uygulanamadı', e));
};

browser.runtime.onMessage.addListener((message: any, sender: any) => {
    if (message?.type !== 'sayfa' || !sender.url) return;
    const frame = sender.frameId !== 0;
    return Promise.resolve({
        off: frame && config !== null && hostOff(config, sender.tab?.url ?? ''),
        fixes: getDynamicThemeFixesFor(sender.url, fixesText, fixes, false),
        hints: getDetectorHintsFor(sender.url, hintsText, hints),
    });
});

// Son ayarlar saklanır: uygulama açılır açılmaz yüklenen ilk sayfa da karanlık başlar.
browser.storage.local.get('ayar').then(({ayar}: any) => {
    if (ayar && config === null) queue(ayar);
});

const port = browser.runtime.connectNative('gtkarartma');
port.onMessage.addListener((message: any) => {
    const next: Config = typeof message === 'string' ? JSON.parse(message) : message;
    browser.storage.local.set({ayar: next});
    queue(next);
});
