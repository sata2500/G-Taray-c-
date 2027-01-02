import io from './assets.js';
import µb from './background.js';

// "Bu kural hangi listeden geliyor?" uBlock'ta ayrı bir işçi süreciyle aranır ve derlenmiş listeler bellekte tutulur.
// Burada yalnızca engelleme sayfası sorar: etkin listelerin metni sırayla okunup aranır, bellekte bir şey kalmaz.
const listsOf = async raw => {
    const found = [];
    const host = /^\|\|([^\/^*$|]+)\^$/.exec(raw)?.[1];
    const escaped = text => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    // Alan adı kuralı listelerde "0.0.0.0 ad" ya da yalnız "ad" biçiminde de durur; seçenekli yazımı da aynı kuraldır.
    const re = host === undefined
        ? new RegExp(`^${escaped(raw)}$`, 'm')
        : new RegExp(`^(?:(?:0\\.0\\.0\\.0|127\\.0\\.0\\.1)[ \\t]+)?(?:\\|\\|)?${escaped(host)}(?:\\^(?:\\$(?:document|doc|all|important)[^\\n]*)?)?[ \\t]*\\r?$`, 'm');
    for ( const assetKey of µb.selectedFilterLists ) {
        const list = µb.availableFilterLists[assetKey];
        if ( list === undefined || list.off === true ) { continue; }
        const { content } = await io.get(assetKey, { dontCache: true });
        if ( typeof content === 'string' && re.test(content) ) {
            found.push({ assetKey, title: list.title || assetKey });
        }
    }
    return found;
};

export const staticFilteringReverseLookup = {
    async fromNetFilter(raw) {
        if ( typeof raw !== 'string' || raw === '' || raw.length > 1000 ) { return; }
        return { [raw]: await listsOf(raw) };
    },
    fromExtendedFilter() {},
    resetLists() {},
    shutdown() {},
};
