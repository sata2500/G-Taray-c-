// Reflex'in tamamen engellediği sayfa: ne olduğunu söyler, istenirse açar.
const TEXT = {
    tr: {
        title: 'Reflex bu sayfayı engelledi',
        text: 'Adres; reklam, izleme ya da zararlı site listelerinden birinde. Buraya bilerek gelmediyseniz geri dönmeniz yeterli.',
        back: 'Geri dön',
        proceed: 'Bu seferlik aç',
        always: 'Bu siteyi hep aç',
        rule: 'Kural: ',
    },
    en: {
        title: 'Reflex blocked this page',
        text: 'The address is on an ad, tracking or malicious site list. If you did not mean to come here, just go back.',
        back: 'Go back',
        proceed: 'Open this time',
        always: 'Always open this site',
        rule: 'Rule: ',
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
