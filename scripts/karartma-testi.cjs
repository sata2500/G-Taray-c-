// Karartma motorunu (assets/extensions/dark) Chromium'da, uzantılardaki gibi yalıtılmış dünyada dener; sonuçları yazar.
//   node scripts/karartma-testi.cjs
const {chromium}=require('playwright'); const fs=require('fs');
const O=require('path').join(__dirname,'../app/src/main/assets/extensions/dark/');
const svg=(w,h,ic)=>`data:image/svg+xml,${encodeURIComponent(`<svg xmlns='http://www.w3.org/2000/svg' width='${w}' height='${h}'>${ic}</svg>`)}`;
let kalan=0;
(async()=>{const b=await chromium.launch();
for (const [ad,html] of Object.entries({
 acik:`<!doctype html><html><head><style>body{background:#fff;color:#111}header{background:#fff;border-bottom:1px solid #ddd}.kart{background:#ffffff !important}</style></head><body><header><img id=l width=120 height=40 src="${svg(120,40,"<text y='28' font-size='26'>logo</text><circle cx='100' cy='20' r='9' fill='green'/>")}"><svg id=s width=24 height=24><path d="M2 2h20v20z"/></svg><img id=w width=60 height=30 src="${svg(60,30,"<circle cx='15' cy='15' r='12' fill='orange'/>")}"><a id=bg class="logo" style="display:block;width:80px;height:20px;background-image:url(&quot;https://ornek.test/logo.svg&quot;)"></a><div id=kirmizi style="background:#e00;padding:9px"><div id=cizgi style="width:24px;height:3px;background:#fff"></div></div><span id=yazi class="icon">yazı</span></header><p>Merhaba dünya</p></body></html>`,
 koyu:`<!doctype html><html><head><style>body{background:#101010;color:#eee}</style></head><body><div style="height:900px">Zaten koyu</div></body></html>`})) {
 const p=await b.newPage({viewport:{width:400,height:300}}); const c=await p.context().newCDPSession(p);
 await p.route('**/*',r=>r.request().url().endsWith('.svg')?r.fulfill({contentType:'image/svg+xml',body:"<svg xmlns='http://www.w3.org/2000/svg' width='80' height='20'><path d='M5 5h40v9h-40z' fill='#333'/></svg>"}):r.fulfill({contentType:'text/html',body:html})); await p.goto('https://ornek.test/');
 const {frameTree}=await c.send('Page.getFrameTree'); const {executionContextId:id}=await c.send('Page.createIsolatedWorld',{frameId:frameTree.frame.id,worldName:'uzanti'});
 const ev=async e=>{const r=await c.send('Runtime.evaluate',{expression:e,contextId:id,awaitPromise:true,returnByValue:true}); if(r.exceptionDetails) console.log('HATA',JSON.stringify(r.exceptionDetails).slice(0,500)); return r.result.value;};
 const cfg={on:true,brightness:100,contrast:100,sepia:0,black:false,dimImages:false,off:[]};
 await ev(`globalThis.chrome={runtime:{sendMessage:async()=>({off:false,fixes:null,hints:null}),onMessage:{addListener(f){(globalThis.__d??=[]).push(f)}}}};globalThis.browser=chrome;globalThis.__gtKarartma={ayar:${JSON.stringify(cfg)}};`);
 await ev(fs.readFileSync(O+'sayfa.js','utf8')+';0'); await p.waitForTimeout(2200);
 const oku=()=>p.evaluate(()=>({zemin:getComputedStyle(document.body).backgroundColor,renk:getComputedStyle(document.body).color,logo:document.querySelector('#l')?.hasAttribute('data-gt-logo'),svg:document.querySelector('#s')?.hasAttribute('data-gt-logo'),bg:document.querySelector('#bg')?.hasAttribute('data-gt-logo'),cizgi:document.querySelector('#cizgi')?.hasAttribute('data-gt-logo'),yazi:document.querySelector('#yazi')?.hasAttribute('data-gt-logo'),turuncu:document.querySelector('#w')?.hasAttribute('data-gt-logo'),kip:document.documentElement.dataset.darkreaderMode}));
 const d=await oku(); console.log(ad,JSON.stringify(d)); if(ad==='acik'?!(d.logo&&d.svg&&d.bg&&d.cizgi&&!d.yazi&&!d.turuncu&&d.kip):d.kip) kalan++;
 for (const [n,x] of [['parlaklık60+siyah',{...cfg,brightness:60,black:true}],['site kapalı',{...cfg,off:['ornek.test']}],['yeniden',cfg]]) { await ev(`__d.forEach(f=>f({type:'ayar',ayar:${JSON.stringify(x)}}));0`); await p.waitForTimeout(900); console.log('  ',n,JSON.stringify(await oku())); }
 await p.close();
} await b.close(); console.log(kalan?`${kalan} sınama kaldı`:'hepsi geçti'); process.exit(kalan?1:0)})();
