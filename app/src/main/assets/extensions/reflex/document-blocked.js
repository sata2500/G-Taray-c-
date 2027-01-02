// Reflex'in tamamen engellediği sayfa: ne olduğunu söyler, istenirse açar.
const TEXT = {
    tr: {
        title: 'Reflex bu sayfayı engelledi',
        text: 'Adres; reklam, izleme ya da zararlı site listelerinden birinde. Buraya bilerek gelmediyseniz geri dönmeniz yeterli.',
        back: 'Geri dön',
        proceed: 'Bu seferlik aç',
        always: 'Bu siteyi hep aç',
        rule: 'Kural: ',
        list: 'Liste: ',
        ads: 'Bu adres bir reklam hizmetine ait. Reklamlar ve kendiliğinden açılan pencereler genellikle böyle adreslere götürür. Buraya bilerek gelmediyseniz geri dönmeniz yeterli.',
        privacy: 'Bu adres, sitelerde ne yaptığınızı izleyen bir hizmete ait. Bazı e-posta ve kampanya bağlantıları asıl sayfaya böyle adreslerden geçerek gider; öyleyse bu seferlik açabilirsiniz.',
        malware: 'Bu adres zararlı ya da aldatıcı siteler listesinde. Açarsanız parola, kart ya da kişisel bilgi girmeyin, dosya indirmeyin.',
    },
    en: {
        title: 'Reflex blocked this page',
        text: 'The address is on an ad, tracking or malicious site list. If you did not mean to come here, just go back.',
        back: 'Go back',
        proceed: 'Open this time',
        always: 'Always open this site',
        rule: 'Rule: ',
        list: 'List: ',
        ads: 'This address belongs to an ad service. Ads and pop-ups often lead here. If you did not mean to come here, just go back.',
        privacy: 'This address belongs to a tracking service. Some e-mail and campaign links pass through such addresses; if so, you can open it this time.',
        malware: 'This address is on a list of malicious or deceptive sites. If you open it, do not enter passwords, cards or personal data and do not download files.',
    },
};
const text = TEXT[navigator.language.startsWith('tr') ? 'tr' : 'en'];
for ( const node of document.querySelectorAll('[data-t]') ) {
    node.textContent = text[node.dataset.t];
}

const details = JSON.parse(new URLSearchParams(location.search).get('details') ?? '{}');
{
    const address = document.getElementById('url');
    try {
        const url = new URL(details.url);
        const at = url.href.indexOf(url.hostname);
        const host = document.createElement('b');
        host.textContent = url.hostname;
        address.append(url.href.slice(0, at), host, url.href.slice(at + url.hostname.length).slice(0, 300));
    } catch {
        address.textContent = details.url ?? '';
    }
    if ( details.fs ) { document.getElementById('rule').textContent = text.rule + String(details.fs).slice(0, 200); }
}

const send = (channel, msg) => browser.runtime.sendMessage({ channel, msg });
// Neden engellendi: kuralın bulunduğu listeye göre reklam, izleme ya da zararlı site.
const kindOf = list => {
    const name = `${list.assetKey ?? ''} ${list.title ?? ''}`.toLowerCase();
    if ( /badware|malware|malicious|urlhaus|phish|scam|risk/.test(name) ) { return 'malware'; }
    if ( /privacy|spyware|tracking protection/.test(name) ) { return 'privacy'; }
    return 'ads';
};
if ( details.fs ) {
    browser.runtime.sendMessage({ channel: 'default', msg: { what: 'listsFromNetFilter', rawFilter: details.fs } }).then(found => {
        const lists = Object.values(found ?? {}).flat().filter(list => list && (list.title || list.assetKey));
        if ( lists.length === 0 ) { return; }
        const kinds = lists.map(kindOf);
        const kind = [ 'malware', 'ads', 'privacy' ].find(one => kinds.includes(one));
        document.querySelector('[data-t="text"]').textContent = text[kind];
        const line = document.createElement('div');
        line.className = 'rule';
        line.textContent = text.list + lists.map(list => list.title || list.assetKey).slice(0, 3).join(', ');
        document.getElementById('rule').after(line);
    }).catch(( ) => {});
}
const open = ( ) => {
    if ( /^https?:/.test(details.url) ) { location.replace(details.url); }
};
document.getElementById('back').addEventListener('click', ( ) => {
    if ( history.length > 1 ) { history.back(); } else { send('documentBlocked', { what: 'closeThisTab' }); }
});
document.getElementById('proceed').addEventListener('click', async ( ) => {
    await send('documentBlocked', { what: 'temporarilyWhitelistDocument', hostname: details.hn });
    open();
});
document.getElementById('always').addEventListener('click', async ( ) => {
    await send('documentBlocked', { what: 'toggleHostnameSwitch', name: 'no-strict-blocking', hostname: details.hn, deep: true, state: true, persist: true });
    open();
});
