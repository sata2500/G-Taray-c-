#!/usr/bin/env node
/*
 * Reflex motorunu üretir: app/src/main/assets/extensions/reflex/
 *
 *   cd reflex-engine && npm install && node build.mjs [--listeler]
 *
 * Çekirdek, uBlock Origin'in (GPL-3.0-or-later, Raymond Hill ve katkıda bulunanlar) aşağıdaki sürümünün değiştirilmemiş
 * kaynağıdır; buradaki src/ klasörü onun yerine geçen ya da ona eklenen parçaları içerir. Panel, günlük, bulut, geliştirici
 * araçları ve öğe seçici alınmaz: bunların yerini uygulamanın Reflex ekranı tutar. Arka plan dosyasından yalnızca boşluklar çıkarılır.
 *
 * --listeler: pakete giren filtre listelerini yeniden indirir (yoksa eldekiler kalır). Telefonda listeleri motor kendisi
 * günceller; paketteki kopyalar ilk açılış ve internetsiz kullanım içindir.
 */
import { build } from "esbuild";
import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { cpSync, existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import { basename, dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const UPSTREAM = "1.78.0";
const here = dirname(fileURLToPath(import.meta.url));
const cache = join(here, ".upstream");
const root = join(cache, `uBlock-${UPSTREAM}`);
const out = resolve(here, "../app/src/main/assets/extensions/reflex");
const work = join(cache, "work");

if (!existsSync(root)) {
  mkdirSync(cache, { recursive: true });
  const tar = join(cache, "ublock.tar.gz");
  execFileSync("curl", ["-fsSL", "-o", tar, `https://codeload.github.com/gorhill/uBlock/tar.gz/refs/tags/${UPSTREAM}`]);
  execFileSync("tar", ["xzf", tar, "-C", cache]);
}

// --- Kaynak ağacı: uBlock'un kendi paketleme düzeni (tools/copy-common-files.sh, make-firefox.sh) -----------------
rmSync(work, { recursive: true, force: true });
mkdirSync(join(work, "js"), { recursive: true });
cpSync(join(root, "src/js"), join(work, "js"), { recursive: true });
cpSync(join(root, "src/lib"), join(work, "lib"), { recursive: true });
for (const dir of ["platform/common", "platform/firefox"]) {
  for (const file of readdirSync(join(root, dir))) {
    if (file.endsWith(".js")) cpSync(join(root, dir, file), join(work, "js", file));
  }
}
// Yerine geçenler ve eklenenler.
for (const file of readdirSync(join(here, "src/yerine"))) cpSync(join(here, "src/yerine", file), join(work, "js", file));
cpSync(join(here, "src/kopru.js"), join(work, "js/kopru.js"));

/** Küçük, yeri belli değişiklikler; uBlock güncellenip satır değişirse derleme durur, sessizce atlanmaz. */
function patch(file, from, to) {
  const path = join(work, file);
  const text = readFileSync(path, "utf8");
  if (text.split(from).length !== 2) throw new Error(`Yama yeri bulunamadı: ${file}: ${from.slice(0, 60)}`);
  writeFileSync(path, text.replace(from, () => to));
}
// Önceden bağlanmayı uygulama yönetir (bkz. tor/ProxyRouter.kt). uBlock kapatınca her yeni sunucuya bağlantı geç kuruluyordu;
// engellenen sunuculara önceden bağlanma isteği de ağ süzgecinden geçer ve durdurulur.
patch("js/background.js", "    prefetchingDisabled: true,\n", "    prefetchingDisabled: false,\n");
// İlk kurulumda listeler derlenirken (birkaç saniye) sayfalar bekletilmez.
patch("js/start.js", "    if ( thisVersionInt === lastVersionInt ) { return; }\n",
  "    if ( lastVersionInt === 0 ) { vAPI.net.unsuspend({ discard: true, clear: false }); µb.openGate(false); }\n" +
  "    if ( thisVersionInt === lastVersionInt ) { return; }\n");
patch("js/start.js", "        fetched.suspendUntilListsAreLoaded === false\n    ) {\n", "        fetched.suspendUntilListsAreLoaded === false\n    ) {\n        µb.openGate(false);\n");
patch("js/start.js", "        fetched.suspendUntilListsAreLoaded\n    ) {", "        fetched.suspendUntilListsAreLoaded && lastVersionInt !== 0\n    ) {");
// Sekme simgesi ve sayaç rozeti yok: her istekte arayüze ileti gitmez.
patch("js/tab.js", "        if ( this.readyToFilter === false ) { return; }\n        if ( typeof tabId", "        if ( vAPI.noToolbar ) { return; }\n        if ( this.readyToFilter === false ) { return; }\n        if ( typeof tabId");
// Gizli sekmelerin istekleri yerel vekile (Tor, VPN) gidebilir: adları ayrıca DNS'e sorulmaz.
patch("js/vapi-background-ext.js", "        if ( skipDNS(details.proxyInfo) ) { return; }\n", "        if ( vAPI.noDns || details.incognito || skipDNS(details.proxyInfo) ) { return; }\n");

// İlk sayfa: Gecko, parça uyanana kadar kayıtlı "blocking" dinleyicilere uyan istekleri bekletir. Sayfanın kendi isteği
// bekletilmez; yola hemen çıkar, yanıtı motor hazır olunca açılır. Böylece ağın gecikmesiyle motorun hazırlığı aynı anda
// geçer. Denetim (kötü adres, yönlendirme, başlık ve içerik süzgeçleri) yanıt aşamasında eksiksiz yapılır.
patch("js/vapi-network.js", `    start() {
        browser.webRequest.onBeforeRequest.addListener(
            details => {`, `    start() {
        const urls = [ 'http://*/*', 'https://*/*' ];
        const others = Object.values(browser.webRequest.ResourceType).filter(a => a !== 'main_frame');
        this.#listen({ urls: [ ...urls, 'ws://*/*', 'wss://*/*', \`\${this.warOrigin}/*\` ], types: others });
        // Yanıtı ağdan değil kendi deposundan (service worker) veren YouTube ile adresinde izleme kodu taşıyan sayfalar
        // yola çıkmadan denetlenmelidir: bunlar motoru bekler.
        this.#listen({ urls: vAPI.Net.heldPages, types: [ 'main_frame' ] });
        // Geri kalan sayfalar: açılış bittikten sonra eklenir ki Gecko bir sonraki açılış için kaydedip bekletmesin.
        this.startPages = ( ) => {
            setTimeout(( ) => { this.#listen({ urls, types: [ 'main_frame' ] }); }, 1000);
        };
    }

    #listen(filters) {
        browser.webRequest.onBeforeRequest.addListener(
            details => {
                if ( details.type === 'main_frame' ) {
                    if ( vAPI.firstCheck(details) === false ) { return; }
                }`);
patch("js/vapi-network.js", `            this.denormalizeFilters({ urls: [
                'http://*/*',
                'https://*/*',
                \`\${this.warOrigin}/*\`,
            ] }),
`, "            filters,\n");
patch("js/vapi-network.js", "    static warOrigin =", `    static heldPages = [
        '*://*.youtube.com/*',
        ...[ 'utm_', 'fbclid=', 'gclid=', 'gbraid=', 'wbraid=', 'msclkid=', 'yclid=', 'igshid=', 'igsh=', 'ttclid=', 'twclid=', 'mc_eid=', '_openstat=' ]
            .map(a => \`*://*/*\${a}*\`),
    ];

    static warOrigin =`);
patch("js/vapi-network.js", "vAPI.Net = class {", `// Yönlendirilen sayfa aynı istek numarasını taşır: her adres ayrı denetlenir.
const checkedPages = new Set();
vAPI.firstCheck = ({ requestId, url }) => {
    const key = \`\${requestId} \${url}\`;
    if ( checkedPages.has(key) ) { return false; }
    if ( checkedPages.size > 200 ) { checkedPages.clear(); }
    checkedPages.add(key);
    return true;
};

vAPI.Net = class {`);
patch("js/traffic.js", "    const isRootDoc = fctxt.itype === fctxt.MAIN_FRAME;\n", `    const isRootDoc = fctxt.itype === fctxt.MAIN_FRAME;
    if ( isRootDoc && vAPI.firstCheck(details) ) {
        frameManager.addFrame(details);
        const r = onBeforeRootFrameRequest(fctxt);
        if ( r ) { return r; }
    }
`);
patch("js/traffic.js", "const webRequest = {\n    onBeforeRequest,\n", `// İlk sayfanın yanıtı motor hazır olana kadar burada bekler; sonrasında bu dinleyici hiçbir şey yapmaz.
let opened = false;
const gate = Promise.withResolvers();
browser.webRequest.onHeadersReceived.addListener(details => {
    if ( opened ) { return; }
    return gate.promise.then(ready => {
        if ( ready !== true ) { return; }
        vAPI.net.normalizeDetails(details);
        return onHeadersReceived(details);
    }).catch(( ) => { });
}, {
    types: [ 'main_frame' ],
    urls: [ 'http://*/*', 'https://*/*' ],
}, [ 'blocking', 'responseHeaders' ]);

µb.openGate = ready => {
    gate.resolve(ready);
};

const webRequest = {
    onBeforeRequest,
`);
patch("js/traffic.js", "        onResponseStarted.start();\n        requestHeadersManager.start();\n", `        onResponseStarted.start();
        requestHeadersManager.start();
        opened = true;
        µb.openGate(true);
        vAPI.net.startPages();
`);
// Motor hazır olmadan açılmış sayfa kaldıysa betikleri geç de olsa eklenir.
patch("js/vapi-scripting.js", `    for ( const { url } of frameManager.tabDict.values() ) {
        const entry = prepareContentScript(url);
`, `    for ( const tabId of frameManager.tabDict.keys() ) {
        const url = frameManager.getTopURL(tabId);
        const entry = prepareContentScript(url);
        manuallyInject(tabId, 0, entry);
`);

// Liste yenileme: telefonu ve açık sayfayı yormasın. Sayfa yüklenmeyen sakin bir an beklenir (en çok 10 dakika).
patch("js/vapi-network.js", "const checkedPages = new Set();\n", `let lastRequest = Date.now();
vAPI.quiet = async ( ) => {
    const limit = Date.now() + 600000;
    while ( Date.now() - lastRequest < 8000 && Date.now() < limit ) {
        await new Promise(resolve => { setTimeout(resolve, 2000); });
    }
};

const checkedPages = new Set();
`);
patch("js/vapi-network.js", "                if ( details.type === 'main_frame' ) {\n", "                lastRequest = Date.now();\n                if ( details.type === 'main_frame' ) {\n");
patch("js/storage.js", "        next = 0;\n        io.updateStart({ fetchDelay, auto: true });\n", "        next = 0;\n        vAPI.quiet().then(( ) => { io.updateStart({ fetchDelay, auto: true }); });\n");
patch("js/storage.js", "            next = 0;\n            io.updateStart(details);\n", "            next = 0;\n            µb.updateAsked = true;\n            io.updateStart(details);\n");
patch("js/storage.js", "            }\n            this.loadFilterLists();\n        }\n        this.scheduleAssetUpdater();\n", `            }
            (this.updateAsked ? Promise.resolve() : vAPI.quiet()).then(( ) => { this.loadFilterLists(); });
        }
        this.updateAsked = false;
        this.scheduleAssetUpdater();
`);
// Listeler yeniden yüklenirken gizleme kuralları ve sayfa betikleri saniyelerce boş kalıyordu; o anda açılan sayfa eksik
// korunuyordu. Ağ kuralları gibi onlar da en sonda, araya istek giremeyen tek adımda yenilenir. Listeler teker teker
// okunur ki derlemeleri aynı anda belleğe yığılmasın.
patch("js/storage.js", "    staticExtFilteringEngine.reset();\n    µb.selfieManager.destroy({ suspend: true });\n", "    µb.selfieManager.destroy({ suspend: true });\n");
patch("js/storage.js", "    const loadedListKeys = [];\n    const applyCompiledFilters = (assetKey, compiled) => {", `    const loadedListKeys = [];
    const pending = [];
    const applyNetFilters = (assetKey, compiled) => {
        const before = [ snfeNew.acceptedCount, snfeNew.discardedCount ];
        let reader;
        if ( compiled !== '' ) {
            reader = new CompiledListReader(compiled);
            snfeNew.fromCompiled(reader);
        }
        pending.push({
            assetKey,
            reader,
            accepted: snfeNew.acceptedCount - before[0],
            discarded: snfeNew.discardedCount - before[1],
        });
    };
    const applyExtFilters = ({ assetKey, reader, accepted, discarded }) => {`);
patch("js/storage.js", `        const acceptedCount = snfeNew.acceptedCount + sxfe.acceptedCount;
        const discardedCount = snfeNew.discardedCount + sxfe.discardedCount;
        µb.applyCompiledFilters(snfeNew, compiled, assetKey === µb.userFiltersPath);
`, `        const acceptedCount = sxfe.acceptedCount;
        const discardedCount = sxfe.discardedCount;
        if ( reader !== undefined ) {
            sxfe.fromCompiledContent(reader, {
                skipGenericCosmetic: µb.userSettings.ignoreGenericCosmeticFilters,
                skipCosmetic: assetKey !== µb.userFiltersPath && !µb.userSettings.parseAllABPHideFilters
            });
        }
`);
patch("js/storage.js", `            entry.entryCount = snfeNew.acceptedCount + sxfe.acceptedCount -
                acceptedCount;
            entry.entryUsedCount = entry.entryCount -
                (snfeNew.discardedCount + sxfe.discardedCount - discardedCount);
`, `            entry.entryCount = accepted + sxfe.acceptedCount - acceptedCount;
            entry.entryUsedCount = entry.entryCount -
                (discarded + sxfe.discardedCount - discardedCount);
`);
patch("js/storage.js", `        toLoad.push(
            µb.getCompiledFilterList(assetKey).then(details => {
                applyCompiledFilters(details.assetKey, details.content);
            })
        );
`, `        const details = await µb.getCompiledFilterList(assetKey);
        applyNetFilters(details.assetKey, details.content);
        await new Promise(resolve => { setTimeout(resolve, 0); });
`);
patch("js/storage.js", `            toLoad.push(
                µb.applyCompiledFilters(snfeNew, µb.inMemoryFiltersCompiled, true)
            );
`, "            applyNetFilters(µb.userFiltersPath, µb.inMemoryFiltersCompiled);\n");
patch("js/storage.js", `    await Promise.all(toLoad);
`, "");
patch("js/storage.js", `    // Build a complete list of assets to pull first
    const toLoad = [];
`, "");
patch("js/storage.js", "    snfeNew.freeze();\n    µb.staticNetFilteringEngine = snfeNew;\n", `    snfeNew.freeze();
    staticExtFilteringEngine.reset();
    while ( pending.length !== 0 ) { applyExtFilters(pending.shift()); }
    µb.staticNetFilteringEngine = snfeNew;
    µb.onSettled?.();
`);
// Hazır durum dosyası, yenisi yazılana kadar silinmez: uygulama o arada kapanırsa sonraki açılış eskisiyle hemen
// başlar, listeler arkadan yenilenir. (Önceden bütün listeler baştan yüklenir, ilk sayfa saniyelerce beklerdi.)
patch("js/storage.js", `            io.remove(/^selfie\\/static/, options);
`, `            if ( options.janitor || options.purge ) {
                io.remove(/^selfie\\/static/, options);
            } else {
                io.toCache('selfie/dirty', '1');
            }
`);
patch("js/storage.js", "        ubolog('Filtering engine selfie not available');\n        destroy();\n", "        ubolog('Filtering engine selfie not available');\n        destroy({ purge: true });\n");
patch("js/storage.js", "            return r.every(v => v);\n", `            if ( r.every(v => v) === false ) { return false; }
            if ( await io.fromCache('selfie/dirty') === '1' ) {
                µb.isReadyPromise.then(( ) => vAPI.quiet()).then(( ) => {
                    if ( µb.selfieIsInvalid === false ) { µb.loadFilterLists(); }
                });
            }
            return true;
`);
patch("js/storage.js", "        µb.selfieIsInvalid = false;\n        ubolog('Filtering engine selfie created');\n", `        await io.remove('selfie/dirty');
        µb.selfieIsInvalid = false;
        ubolog('Filtering engine selfie created');
        µb.onSettled?.();
`);

// Hazır durum dosyası ve derlenmiş listeler iki ayrı veritabanına yazılıyordu. İkisi de kaynak listelerden yeniden
// üretilebilir; yalnızca hızlı olana yazılır (yarı yarıya az disk yazımı ve bellek). Eskiden yazılan kopyalar silinir.
patch("js/cachestorage.js", `                await Promise.all([
                    cacheAPIs[fastCache].set(rawbin, serializedbin),
                    extensionStorage.set(serializedbin),
                ]);
`, `                const single = keys.filter(key => /^cache\\/(?:selfie\\/static|compiled\\/)/.test(key));
                await cacheAPIs[fastCache].set(rawbin, serializedbin);
                for ( const key of single ) { delete serializedbin[key]; }
                if ( single.length !== 0 ) { await extensionStorage.remove(single); }
                if ( single.length !== keys.length ) { await extensionStorage.set(serializedbin); }
`);

// Uygulamanın kendi kuralları (src/kurallar.txt) motora gömülüdür: liste kataloğu uzaktan yenilendiği için oraya eklenen
// bir liste silinirdi. Kurallar bir güncellemeyle değişirse hazır durum dosyası yine kullanılır, listeler arkadan yenilenir.
{
  const rules = readFileSync(join(here, "src/kurallar.txt"), "utf8").split("\n").filter((l) => l && !l.startsWith("!")).join("\n");
  const id = createHash("sha256").update(rules).digest("hex").slice(0, 12);
  writeFileSync(join(work, "js/own-filters.js"), `export const OWN_FILTERS = ${JSON.stringify(rules)};\nexport const OWN_FILTERS_ID = "${id}";\n`);
}
patch("js/storage.js", "import io from './assets.js';\n", "import { OWN_FILTERS, OWN_FILTERS_ID } from './own-filters.js';\nimport io from './assets.js';\n");
patch("js/storage.js", "    snfeNew.freeze();\n    staticExtFilteringEngine.reset();\n", `    applyNetFilters(µb.userFiltersPath, µb.compileFilters(OWN_FILTERS, { assetKey: 'own-filters' }));

    snfeNew.freeze();
    staticExtFilteringEngine.reset();
`);
patch("js/storage.js", "                magic: µb.systemSettings.selfieMagic,\n", "                magic: µb.systemSettings.selfieMagic,\n                own: OWN_FILTERS_ID,\n");
patch("js/storage.js", "        if ( selfie.magic !== µb.systemSettings.selfieMagic ) { return false; }\n", "        if ( selfie.magic !== µb.systemSettings.selfieMagic ) { return false; }\n        ownFiltersChanged = selfie.own !== OWN_FILTERS_ID;\n");
patch("js/storage.js", "    const loadMain = async function() {\n", "    let ownFiltersChanged = false;\n    const loadMain = async function() {\n");
patch("js/storage.js", "            if ( await io.fromCache('selfie/dirty') === '1' ) {\n", "            if ( ownFiltersChanged || await io.fromCache('selfie/dirty') === '1' ) {\n");

// Sayfa betiğinin kabuğu da kaynak metninden kurulur; paketleyici boşlukları değiştirdiği için yer tutucular esnek aranır.
patch("js/vapi-scripting.js", "/\\(function isolatedCode\\(\\)\\{\\}\\)\\(\\);/", "/\\(function isolatedCode\\(\\)\\s*\\{\\s*\\}\\)\\(\\);/");
patch("js/vapi-scripting.js", "/\\(function earlyBailoutCode\\(\\)\\{\\}\\)\\(\\);/", "/\\(function earlyBailoutCode\\(\\)\\s*\\{\\s*\\}\\)\\(\\);/");

// Uygulamada karşılığı olmayan ileti kanalları (panel, günlük, bulut, öğe seçici, geliştirici araçları) çıkarılır.
{
  const path = join(work, "js/messaging.js");
  let text = readFileSync(path, "utf8");
  for (const channel of ["popupPanel", "elementPicker", "cloudWidget", "dashboard", "loggerUI", "domInspectorContent", "devTools"]) {
    const start = text.search(new RegExp(`// Channel:\\n//      ${channel}\\n`));
    const end = text.indexOf("// <<<<< end of local scope\n}\n", start);
    if (start < 0 || end < 0) throw new Error(`İleti kanalı bulunamadı: ${channel}`);
    text = text.slice(0, start) + text.slice(end + "// <<<<< end of local scope\n}\n".length);
  }
  writeFileSync(path, text);
}

// --- Arka plan: tek dosya --------------------------------------------------------------------------------------
rmSync(out, { recursive: true, force: true });
mkdirSync(join(out, "js"), { recursive: true });
await build({
  entryPoints: [join(work, "js/kopru.js")],
  outfile: join(out, "js/reflex.js"),
  bundle: true,
  format: "esm",
  target: "firefox140",
  charset: "utf8",
  // Boşluk ve açıklamalar çıkarılır (adlar değişmez): dosya her açılışta okunup çözümlenir. Okunabilir kaynak bu klasördedir.
  minifyWhitespace: true,
  // Sayfalara verilen küçük betikler toString() ile kaynak metinleri olarak kullanılır: motora birleştirilmez.
  plugins: [{
    name: "betikler",
    setup: (b) => b.onResolve({ filter: /\/resources\/scriptlets\.js$/ }, () => ({ path: "/js/resources/scriptlets.js", external: true })),
  }],
  define: { CORE_VERSION: JSON.stringify(UPSTREAM) },
  legalComments: "inline",
  logLevel: "warning",
});
// Sayfalara verilen betikler ayrı durur ama tek dosyadır: 30 küçük dosyanın sırayla istenmesi her açılışta motoru
// geciktiriyordu. Paketleyici kullanılmaz: sınıf ve işlevlerin kaynak metinleri sayfaya adlarıyla yazılır, değişmemelidir.
{
  const parts = [];
  const seen = new Set();
  const add = (path) => {
    if (seen.has(path)) return;
    seen.add(path);
    const text = readFileSync(path, "utf8")
      .replace(/^import\s+(?:\{[^}]*\}\s+from\s+)?['"]([^'"]+)['"];?[ \t]*$/gm, (_, from) => (add(join(dirname(path), from)), ""))
      // Kendi adıyla yeniden dışa aktarılanlar (shared.js) zaten aynı dosyadadır.
      .replace(/^export const (\w+) = __\1__;$/gm, "")
      .replace(/^export (?=(?:async )?function|class|const|let)/gm, "");
    if (/^(?:import|export)\b/m.test(text)) throw new Error(`Beklenmeyen içe/dışa aktarma: ${path}`);
    parts.push(text);
  };
  add(join(work, "js/resources/scriptlets.js"));
  mkdirSync(join(out, "js/resources"), { recursive: true });
  const file = join(out, "js/resources/scriptlets.js");
  writeFileSync(file, parts.join("\n") + "\nexport { builtinScriptlets };\n");
  // Aynı ad iki dosyada varsa burada durur.
  execFileSync(process.execPath, ["--check", "--input-type=module"], { input: readFileSync(file) });
}
const content = ["vapi.js", "vapi-client.js", "contentscript.js"].map((file) => readFileSync(join(work, "js", file), "utf8"));
writeFileSync(join(out, "js/sayfa.js"), content.join("\n;\n"));
// Liste kurallarının yetişemediği reklamlar: sitenin kendi sunucusundan gelen afişler, oynatıcı içi reklam videoları, boş kutular.
cpSync(join(here, "src/reklam.js"), join(out, "js/reklam.js"));
for (const file of ["vapi.js", "contentscript-extra.js", "diff-updater.js", "scriptlet-begin.template.js", "scriptlet.template.js", "scriptlet-end.template.js"]) {
  if (existsSync(join(work, "js", file))) cpSync(join(work, "js", file), join(out, "js", file));
}
mkdirSync(join(out, "js/scriptlets"));
for (const file of ["cosmetic-off.js", "cosmetic-on.js", "cosmetic-report.js", "load-3p-css.js", "load-large-media-all.js", "load-large-media-interactive.js", "noscript-spoof.js", "should-inject-contentscript.js"]) {
  cpSync(join(work, "js/scriptlets", file), join(out, "js/scriptlets", file));
}
cpSync(join(work, "lib/diff"), join(out, "lib/diff"), { recursive: true });
cpSync(join(work, "lib/lz4"), join(out, "lib/lz4"), { recursive: true });
cpSync(join(root, "src/web_accessible_resources"), join(out, "web_accessible_resources"), { recursive: true });
for (const file of ["dom-inspector.html", "epicker-ui.html"]) rmSync(join(out, "web_accessible_resources", file));
cpSync(join(root, "LICENSE.txt"), join(out, "LICENSE.txt"));
for (const file of ["background.html", "uyan.js", "document-blocked.html", "document-blocked.js"]) cpSync(join(here, "src", file), join(out, file));

// --- Filtre listeleri ------------------------------------------------------------------------------------------
const lists = join(here, "listeler");
const CDN = "https://ublockorigin.github.io/uAssetsCDN/";
const LISTS = {
  "ublock/filters.min.txt": CDN + "filters/filters.min.txt",
  "ublock/badware.min.txt": CDN + "filters/badware.min.txt",
  "ublock/privacy.min.txt": CDN + "filters/privacy.min.txt",
  "ublock/unbreak.min.txt": CDN + "filters/unbreak.min.txt",
  "ublock/quick-fixes.min.txt": CDN + "filters/quick-fixes.min.txt",
  "ublock/badlists.txt": "https://ublockorigin.github.io/uAssets/filters/badlists.txt",
  "thirdparties/easylist/easylist.txt": CDN + "thirdparties/easylist.txt",
  "thirdparties/easylist/easyprivacy.txt": CDN + "thirdparties/easyprivacy.txt",
  "thirdparties/pgl.yoyo.org/as/serverlist": "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=1&mimetype=plaintext",
  "thirdparties/urlhaus-filter/urlhaus-filter-online.txt": "https://malware-filter.gitlab.io/urlhaus-filter/urlhaus-filter-agh-online.txt",
  "thirdparties/turkce/adguard-turkce.txt": "https://filters.adtidy.org/extension/ublock/filters/13.txt",
};
const assets = join(out, "assets");
mkdirSync(assets);
for (const [file, url] of Object.entries(LISTS)) {
  const path = join(lists, file);
  if (process.argv.includes("--listeler") || !existsSync(path)) {
    mkdirSync(dirname(path), { recursive: true });
    try {
      execFileSync("curl", ["-fsSL", "--max-time", "60", "-o", path, url]);
      if (readFileSync(path).length < 500) throw new Error("dosya çok küçük");
    } catch (error) {
      rmSync(path, { force: true });
      throw new Error(`${file} indirilemedi: ${error.message}`);
    }
  }
  mkdirSync(dirname(join(assets, file)), { recursive: true });
  cpSync(path, join(assets, file));
}
const catalog = JSON.parse(readFileSync(join(root, "assets/assets.json"), "utf8"));
// Türkçe liste her kurulumda açık ve pakette hazır.
delete catalog["TUR-0"].off;
catalog["TUR-0"].contentURL = [catalog["TUR-0"].contentURL].flat().concat("assets/thirdparties/turkce/adguard-turkce.txt");
// Etki alanı listesi motorun kendisinden gelir (browser.publicSuffix).
writeFileSync(join(assets, "assets.json"), JSON.stringify(catalog, null, "\t"));
// Yerleşik parça yalnızca sürümü değişince yeniden yüklenir: sürüm içerikten türetilir.
const manifest = JSON.parse(readFileSync(join(here, "src/manifest.json"), "utf8"));
const hash = createHash("sha256");
for (const file of ["js/reflex.js", "js/sayfa.js", "js/reklam.js", "js/resources/scriptlets.js", "assets/assets.json", "background.html", "uyan.js", "document-blocked.js"]) hash.update(readFileSync(join(out, file)));
for (const file of Object.keys(LISTS)) hash.update(readFileSync(join(assets, file)));
manifest.version = `1.0.${hash.digest().readUInt32BE(0) % 1_000_000_000}`;
writeFileSync(join(out, "manifest.json"), JSON.stringify(manifest, null, 2) + "\n");
console.log(`Reflex motoru hazır: ${basename(out)} (uBlock Origin ${UPSTREAM})`);
