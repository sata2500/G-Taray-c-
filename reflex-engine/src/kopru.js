/*
 * Reflex motoru ile uygulama arasındaki köprü.
 *
 * Çekirdek uBlock Origin'indir (GPL-3.0-or-later); bu dosya onu uygulamanın bir parçası gibi yönetir: hangi listeler
 * açık, hangi sitelerde engelleme kapalı, listeler şimdi güncellensin mi. Motor geriye yalnızca hazır olduğunu, kaç
 * isteğin engellendiğini ve listelerin tarihini bildirir; hangi sitede ne engellendiği uygulamaya gönderilmez.
 */
import './start.js';

import { filteringBehaviorChanged, onBroadcast } from './broadcast.js';
import io from './assets.js';
import µb from './background.js';

const NATIVE_APP = 'gtreflex';

// Hazır durum dosyası (selfie) listeler değişince 53 sn sonra yazılıyordu; uygulama o arada kapanırsa sonraki açılışta
// bütün listeler baştan yükleniyordu.
µb.hiddenSettingsDefault.selfieDelayInSeconds = 12;
µb.hiddenSettings.selfieDelayInSeconds = 12;

// Listeler yenilendikten sonra derlemenin geçici belleği (200 MB'ı aşabilir) her zaman hemen toplanmıyordu: motor buna
// ayrılan bellek arttıkça karar verir, iş bitince ise yeni ayırma olmaz. Hiç dokunulmadığı için gerçekte yer tutmayan
// kısa ömürlü ayırmalar, toplamanın zamanının geldiğini fark ettirir.
µb.onSettled = async ( ) => {
    for ( let i = 0; i < 8; i++ ) {
        await new Promise(resolve => { setTimeout(resolve, 300); });
        try {
            if ( new ArrayBuffer(48 << 20).byteLength === 0 ) { return; }
        } catch {
            return;
        }
    }
};

/** Uygulamadaki anahtarların karşılığı olan listeler. */
const GROUPS = {
    annoyances: ['ublock-annoyances', 'adguard-popup-overlays', 'easylist-newsletters', 'easylist-notifications', 'easylist-chat'],
    social: ['fanboy-social'],
    cookies: ['fanboy-cookiemonster', 'ublock-cookies-easylist'],
    links: ['adguard-spyware-url'],
};

let port = null;
const post = message => {
    try {
        port?.postMessage(message);
    } catch {
        // Uygulama kapanıyor.
    }
};

// Sayaçlar -------------------------------------------------------------------------------------------------------

let blocked = 0;
let countTimer = null;

µb.incrementRequestStats = count => {
    if ( count === 0 ) { return; }
    blocked += count;
    if ( countTimer !== null ) { return; }
    countTimer = setTimeout(( ) => {
        countTimer = null;
        post({ type: 'blocked', count: blocked });
        blocked = 0;
    }, 3000);
};

// Durum ve listeler ----------------------------------------------------------------------------------------------

async function sendState() {
    if ( port === null || µb.readyToFilter !== true ) { return; }
    const cache = await io.metadata();
    const lists = [];
    let updated = 0;
    for ( const key of µb.selectedFilterLists ) {
        const list = µb.availableFilterLists[key];
        if ( list === undefined || key === µb.userFiltersPath ) { continue; }
        const time = cache[key]?.writeTime ?? 0;
        if ( time > updated ) { updated = time; }
        lists.push({ key, title: list.title || key, rules: list.entryUsedCount ?? 0, updated: time });
    }
    post({
        type: 'state',
        core: CORE_VERSION,
        ready: µb.supportStats.allReadyAfter ?? '',
        updating: io.isUpdating() === true,
        updated,
        lists,
    });
}

let stateTimer = null;
const sendStateSoon = ( ) => {
    if ( stateTimer !== null ) { return; }
    stateTimer = setTimeout(( ) => {
        stateTimer = null;
        sendState();
    }, 800);
};

onBroadcast(message => {
    switch ( message.what ) {
    case 'assetUpdated':
    case 'staticFilteringDataChanged':
        sendStateSoon();
        break;
    case 'assetsUpdated':
        post({ type: 'updated', count: (message.assetKeys ?? []).length });
        sendStateSoon();
        break;
    }
});

// Uygulamadan gelen ayarlar --------------------------------------------------------------------------------------

function applyTrusted(hosts) {
    const wanted = [ ...µb.defaultTrustedSiteDirectives, ...hosts ];
    const before = JSON.stringify(µb.trustedSites.toLines());
    µb.trustedSites.fromText(wanted.join('\n'));
    if ( JSON.stringify(µb.trustedSites.toLines()) === before ) { return; }
    µb.saveWhitelist();
    filteringBehaviorChanged();
}

async function applyGroups(groups) {
    const selected = new Set(µb.selectedFilterLists);
    let changed = false;
    for ( const [ name, keys ] of Object.entries(GROUPS) ) {
        const on = groups[name] === true;
        for ( const key of keys ) {
            if ( selected.has(key) === on ) { continue; }
            if ( on ) { selected.add(key); } else { selected.delete(key); }
            changed = true;
        }
    }
    if ( changed === false ) { return; }
    await µb.saveSelectedFilterLists([ ...selected ]);
    await µb.loadFilterLists();
}

// Ayarlar arka arkaya gelirse sırayla uygulanır.
let applying = µb.isReadyPromise;
const apply = config => {
    applying = applying.then(async ( ) => {
        applyTrusted(config.trusted ?? []);
        await applyGroups(config.groups ?? {});
        await sendState();
    }).catch(reason => {
        console.error('Reflex ayarları uygulanamadı', reason);
    });
};

async function updateNow() {
    await µb.isReadyPromise;
    for ( const key of µb.selectedFilterLists ) {
        if ( key !== µb.userFiltersPath ) { io.purge(key); }
    }
    µb.scheduleAssetUpdater({ now: true, fetchDelay: 100, auto: true });
    sendStateSoon();
}

function connect() {
    port = browser.runtime.connectNative(NATIVE_APP);
    port.onMessage.addListener(message => {
        const data = typeof message === 'string' ? JSON.parse(message) : message;
        if ( data.type === 'config' ) { apply(data); }
        else if ( data.type === 'update' ) { updateNow(); }
    });
    port.onDisconnect.addListener(( ) => { port = null; });
}

connect();
µb.isReadyPromise.then(sendState);
