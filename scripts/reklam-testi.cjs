// Sitenin kendi sunucusundan gelen reklamların (reflex/js/reklam.js) örnek sayfalarda sınanması.
// Playwright gerekir: node scripts/reklam-testi.cjs
const {chromium}=require('playwright');const fs=require('fs');
const js=fs.readFileSync(require('path').join(__dirname,'../app/src/main/assets/extensions/reflex/js/reklam.js'),'utf8');
const R='<svg xmlns="http://www.w3.org/2000/svg" width="300" height="40"><rect width="300" height="40" fill="gold"/></svg>';
const img=(src,alt='')=>`<img src="${src}" alt="${alt}" width=300 height=40>`;
const T={
 afis_etiketli:[`<div id=k><a id=a href="https://kisa.example/x" target=_blank>${img('/a.svg','Tam Genişlik Reklam - Xyz - Bölüm Sayfası')}</a></div><p id=m>yazı</p>`,{gone:['a','k'],stay:['m']}],
 afis_bahis_sitesi:[`<a id=a href="https://www.ornekbet123.com/?r=1">${img('/b.svg')}</a>`,{gone:['a']}],
 afis_yonlendirme:[`<a id=a href="/git/5" target=_blank>${img('/afis/deneme-bonusu.svg')}</a>`,{gone:['a']}],
 bos_kutular:[`<section id=k><span>Reklam</span>${[1,2,3].map(i=>`<div style="height:50px;border:1px solid"><a id=a${i} href="https://x${i}.example/" target=_blank aria-label="Reklam: Reklam" style="display:block;height:50px"></a></div>`).join('')}</section><p id=m>yazı</p>`,{gone:['a1','a2','a3','k'],stay:['m']}],
 iletisim:[`<footer><a id=a href="/reklam">Reklam</a> <a id=b href="https://medya.example/reklam" target=_blank>Reklam</a></footer>`,{stay:['a','b']}],
 haber:[`<a id=a href="https://baska.example/haber"><img src="/h.svg" alt="Yasa dışı bahis operasyonu" width=300 height=150><h3>Yasa dışı bahis operasyonunda 20 gözaltı var</h3></a><a id=b href="/haber/bahis-operasyonu">${img('/h2.svg','Bahis operasyonu')}</a>`,{stay:['a','b']}],
 sozcukler:[`<a id=a href="https://www.sohbet.example.com/">${img('/h.svg','Sohbet')}</a><a id=b href="https://diyabet.org/">${img('/i.svg')}</a><a id=c href="https://alphabet.xyz/">${img('/j.svg')}</a><a id=d href="https://rekabet.gov.tr/">${img('/l.svg')}</a>`,{stay:['a','b','c','d']}],
 ortak_logo:[`<div id=k><a id=a href="https://banka.example/">${img('/logo.svg','Örnek Banka')}</a></div>`,{stay:['a','k']}],
 kutuda_baska_sey:[`<div id=k><a id=a href="https://q.example/" target=_blank>${img('/a.svg','Reklam')}</a><button id=m>Oynat</button></div>`,{gone:['a'],stay:['k','m']}],
 izinli_site:[`<a id=a href="https://kisa.example/x" target=_blank>${img('/a.svg','Reklam')}</a>`,{stay:['a'],off:1}],
};
// Oynatıcı: sahte süreli video; "Reklam" etiketi ve düğmesi.
const player=(inside,dur)=>`<div id=p style="position:relative;width:360px;height:200px"><video id=v style="width:360px;height:200px"></video>${inside}</div>
<script>let t=0,d=${dur};Object.defineProperties(v,{duration:{get:()=>d},currentTime:{get:()=>t,set:x=>{window.jump=x;t=x}},currentSrc:{get:()=>'/v.mp4'},paused:{get:()=>false}});window.start=()=>v.dispatchEvent(new Event('playing'));</script>`;
const S='position:absolute;right:0;bottom:10px;';
const V={
 dugmeli:[player(`<span id=l style="position:absolute;top:0">Reklam</span><button id=s style="${S}" onclick="window.skip=1;l.remove();s.remove()">Reklamı geç ⏭</button>`,15),{skip:1,sound:1}],
 dugmesiz:[player(`<span id=l style="position:absolute;top:0">Reklam · 0:10</span>`,15),{jump:1}],
 bekleyen_dugme:[player(`<span id=l style="position:absolute;top:0">REKLAM</span><button id=s disabled style="${S}">Reklamı geç</button>`,15),{jump:1}],
 film:[player(`<span style="position:absolute;top:0">Reklam</span>`,5400),{sound:1}],
 girisi_atla:[player(`<button style="${S}" onclick="window.skip=1">Skip</button><button style="position:absolute" onclick="window.skip=1">Girişi atla</button>`,2400),{sound:1}],
 sade_film:[player(`<button style="${S}">Ayarlar</button>`,60),{sound:1}],
 alttaki_reklam_yazisi:[player('',60)+'<p style="margin-top:80px">Reklam</p>',{sound:1}],
};
(async()=>{const b=await chromium.launch();let bad=0;
const open=async(html,off)=>{const p=await b.newPage({viewport:{width:393,height:850}});p.errs=[];p.on('pageerror',e=>p.errs.push(e.message));
 await p.route('**/*',r=>/\.svg/.test(r.request().url())?r.fulfill({contentType:'image/svg+xml',body:R}):r.fulfill({contentType:'text/html',body:'<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width"><body>'+html}));
 await p.goto('https://ornek.com/sayfa');await p.waitForLoadState('load');
 await p.evaluate(`var vAPI=self.vAPI={bootstrap:undefined,domFilterer:${off?'null':'{}'}};`+js);return p;};
const say=(n,o,p)=>{o=o.concat(p.errs);if(o.length)bad++;console.log(o.length?'KALDI':'geçti',n,o.join(', '));};
await Promise.all([...Object.entries(T).map(async([n,[html,w]])=>{const p=await open(html,w.off);await p.waitForTimeout(1600);
 say(n,await p.evaluate(w=>{const v=i=>{const e=document.getElementById(i);return !!e&&e.getBoundingClientRect().height>0};
  return (w.gone||[]).filter(v).map(i=>i+' duruyor').concat((w.stay||[]).filter(i=>!v(i)).map(i=>i+' kayboldu'));},w),p);}),
 ...Object.entries(V).map(async([n,[html,w]])=>{const p=await open(html);await p.evaluate(()=>start());await p.waitForTimeout(1800);
 say(n,await p.evaluate(w=>{const o=[];if(!!window.skip!==!!w.skip)o.push('geç düğmesi '+(window.skip?'yanlışlıkla basıldı':'basılmadı'));if((window.jump!==undefined)!==!!w.jump)o.push('atlama '+window.jump);if(w.sound&&document.getElementById('v').muted)o.push('ses kapalı kaldı');return o},w),p);})]);
await b.close();process.exitCode=bad?1:0;console.log(bad?bad+' hata':'hepsi geçti')})();
