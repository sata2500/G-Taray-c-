// Motorun içinde yalnızca birkaç ad geçer; çeviri dosyaları yüklenmez. Kullanıcıya görünen metinler uygulamadadır.
const NAMES = {
    '1pPageName': 'Kendi kurallarım',
    logBehindTheScene: 'Arka plan',
    errorCantConnectTo: 'Ağ hatası: {{msg}}',
};

export const i18n = {
    patchUnicodeFlags: text => text,
    getUILanguage: () => browser.i18n.getUILanguage(),
};
export const i18n$ = key => NAMES[key] ?? key;
