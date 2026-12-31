// Sade sayfanın (helper/quiet.js) örnek sayfalarda sınanması. Playwright gerekir: node scripts/sade-sayfa-testi.cjs
const {chromium}=require('playwright');const fs=require('fs');
const js=fs.readFileSync(require('path').join(__dirname,'../app/src/main/assets/extensions/helper/quiet.js'),'utf8');
const F='position:fixed;left:0;right:0;bottom:0;background:#fff;z-index:999;';
const back='<div id=back style="position:fixed;inset:0;background:#0008;z-index:900"></div>';
const long='<p>'+'uzun yazı '.repeat(800)+'</p>';
const T={
 hepsiburada:[`<div id=band style="height:60px;background:orange">Uygulamayı indir, kupon fırsatını yakala <a href="#x">Uygulamaya git →</a></div>${long}<div id=k style="${F}">İzin Tercihlerinizi Özelleştirelim. çerezler kullanılmakta. <span><u onclick="window.no=1;k.remove()">Reddet</u></span> seçeneğine tıklamanız <button>Çerez Ayarları</button><button onclick="window.yes=1">Kabul Et</button></div>`,{gone:['k','band'],no:1}],
 eksi:[`${long}${back}<div id=k style="${F}"><b>ekşi sözlük'e devam et</b><button aria-label=x onclick="window.no=1;k.remove();back.remove()">X</button><div>ekşi sözlük uygulaması <a href="https://app.example/">aç</a></div><div>tarayıcı <button onclick="window.no=1;k.remove();back.remove()">devam et</button></div></div>`,{gone:['k'],no:1}],
 onetrust:[`<style>body{overflow:hidden}</style>${long}${back}<div id=k style="${F}">We use cookies <button onclick="window.yes=1">Accept All</button><button onclick="window.no=1;k.remove();back.remove()">Reject All</button></div>`,{gone:['k'],no:1,scroll:1}],
 uygulamakarti:[`${long}<div id=k style="position:fixed;top:300px;left:40px;right:40px;padding:60px 0;background:#fff;z-index:99">Google Haritalar uygulaması açılsın mı? <button onclick="window.no=1;k.remove()">Web’i kullanmaya devam et</button><button onclick="window.yes=1">Devam</button></div>`,{gone:['k'],no:1}],
 cerezserit:[`${long}<div id=k style="${F}">Daha iyi hizmet için çerezleri kullanıyor. Kullanarak kabul etmiş olacaksınız. <a href="/cerez">Çerez Politikası</a><span class="closer" onclick="window.yes=1"><i></i></span></div>`,{gone:['k']}],
 bildirim:[`${long}<div id=k style="position:fixed;top:0;left:0;right:0;background:#fff;z-index:99">En son gelişmelerden anında haberdar olmak ister misiniz? <button onclick="window.no=1;k.remove()">DAHA SONRA</button><button onclick="window.yes=1">İZİN VER</button></div>`,{gone:['k'],no:1}],
 bildirimayar:[`${long}<div id=k style="${F}">Bildirim almak istediğiniz konular <button>Spor</button><button>Kaydet</button><button onclick="window.no=1">Kapat</button></div>`,{stay:['k']}],
 guardian:[`${long}<div id=k style="${F}">It's your choice. Cookies and other similar technologies <button onclick="window.yes=1">Yes, I accept</button><button onclick="window.no=1;k.remove()">No, thank you</button></div>`,{gone:['k'],no:1}],
 kabulsadece:[`<style>body{overflow:hidden}</style>${long}${back}<div id=k style="${F}">Sitemizde çerez kullanıyoruz <button onclick="window.yes=1">Kabul ediyorum</button></div>`,{gone:['k','back'],scroll:1}],
 okudum:[`${long}<div id=k style="${F}">Web sitemizdeki çerezleri (cookie) kullanıyoruz. Reddetmek istiyorsanız <a href="/kvkk">detaylı bilgi için tıklayınız.</a><button onclick="window.yes=1">OKUDUM</button></div>`,{gone:['k']}],
 bozukred:[`${long}<div id=k style="${F}">Bu sitede çerez var <button>Tümünü reddet</button><button>Kabul</button></div>`,{gone:['k']}],
 ode:[`${long}<div id=k style="${F}">Cookies: accept or subscribe for 3€ <button onclick="window.yes=1">Accept</button></div>`,{stay:['k']}],
 giris:[`${long}<div id=k style="${F}">Giriş yap. Çerez politikası <input type=email><button onclick="window.yes=1">Devam et</button><button>Kabul et</button></div>`,{stay:['k']}],
 cinsiyet:[`${long}${back}<div id=k style="${F}">Aradığın her şey Trendyol'da! <button onclick="window.no=1">X</button><button>Kadın</button><button>Erkek</button></div>`,{stay:['k','back']}],
 reddit:[`<div id=h style="position:sticky;top:0;height:60px;background:#eee"><button>menü</button><a id=b href="https://x.example/app">Uygulamayı aç</a><button>ara</button><button>...</button></div>${long}`,{gone:['b'],stay:['h']}],
 tamekran:[`<div id=root style="position:fixed;inset:0;overflow:auto"><div id=feed>${long}</div><div id=k style="position:absolute;z-index:200;bottom:0;left:0;right:0;background:#fff">TikTok'tan gelen çerezlere izin verilsin mi? <button onclick="window.no=1;k.remove()">İsteğe bağlı çerezleri reddet</button><button onclick="window.yes=1">Tümüne izin ver</button></div></div>`,{gone:['k'],stay:['root','feed'],no:1}],
 golge:[`${long}<div id=k style="${F}height:200px"></div><script>const r=k.attachShadow({mode:'open'});r.innerHTML='<div style="height:200px">Bu sitede çerezler var <button id=n>Reddet</button><button>Kabul et</button></div>';r.getElementById('n').onclick=()=>{window.no=1;k.remove()}</script>`,{gone:['k'],no:1}],
 tiktokapp:[`${long}${back}<div id=k style="position:fixed;top:200px;left:40px;right:40px;padding:40px;background:#fff;z-index:999">TRT Haber TikTok'ta. Uygulamada daha fazla içerik üreticisi keşfedin. <button>TikTok'u aç</button><button onclick="window.no=1;k.remove();back.remove()">Şimdi değil</button></div>`,{gone:['k'],no:1}],
 instagram:[`<div style="height:60px"><button>Giriş yap</button><a id=b href="https://x.example">Uygulamayı aç</a></div>${long}<div id=k role=dialog style="position:fixed;inset:0;background:#000a"><div role=button onclick="window.no=1;k.remove()"><svg aria-label=Kapat width=20 height=20></svg></div><p>Tam profili uygulamada gör</p><button>Instagram'ı aç</button><button>Kaydol</button></div>`,{gone:['k','b'],no:1}],
 instagram2:[`${long}<div id=d role=dialog style="position:fixed;inset:0;background:#000a"><div role=button onclick="window.no=1;d.remove()"><svg aria-label=Kapat width=20 height=20></svg></div></div><div id=k role=dialog style="position:fixed;top:200px;left:40px;right:40px;padding:60px;background:#fff"><p>Tam profili uygulamada gör</p><button>Instagram'ı aç</button><button>Kaydol</button></div>`,{gone:['k','d'],no:1}],
 instagram3:[`${long}<div style="position:fixed;top:0;left:0;right:0;height:0"><div id=d style="position:absolute;top:0;left:0;right:0;height:850px;background:rgba(0,0,0,0.6)"></div><div id=x role=button style="position:absolute;right:10px;top:10px;width:40px;height:40px" onclick="window.no=1;x.remove();k.remove()"><svg aria-label=Kapat width=20 height=20></svg></div><div id=k role=dialog style="position:fixed;top:200px;left:40px;right:40px;padding:60px;background:#fff"><img src="data:," width=50 height=50><p>Tam profili uygulamada gör</p><button>Instagram'ı aç</button></div></div>`,{gone:['d','x','k'],no:1}],
 makale:[`<div id=h style="position:sticky;top:0;background:#fff"><a href="/cerez">Çerez politikası</a><button>Menü</button></div>${long}<div id=k style="${F}"><button>Sepete ekle</button> Uygulamaya özel fiyat</div>`,{stay:['h','k']}],
 video:[`${long}<div id=k style="${F}height:200px"><video></video>Uygulamada izle <button>kapat</button></div>`,{stay:['k']}],
};
(async()=>{const b=await chromium.launch();let bad=0;
await Promise.all(Object.entries(T).map(async([n,[html,w]])=>{
 const p=await b.newPage({viewport:{width:393,height:850}});
 const errs=[];p.on('pageerror',e=>errs.push(e.message));
 await p.route('**/*',r=>r.fulfill({contentType:'text/html',body:'<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width"><body>'+html}));
 await p.goto('https://ornek.com/'+n);
 await p.evaluate("var browser={runtime:{sendMessage:()=>Promise.resolve({cookies:true,apps:true})}};"+js);
 await p.waitForTimeout(4500);
 const r=await p.evaluate(w=>{const v=i=>{const e=document.getElementById(i);return !!e&&e.getBoundingClientRect().height>0};
  const o=[];(w.gone||[]).forEach(i=>v(i)&&o.push(i+' duruyor'));(w.stay||[]).forEach(i=>!v(i)&&o.push(i+' kayboldu'));
  if(w.no&&!window.no)o.push('ret tıklanmadı');if(!w.no&&window.no)o.push('istenmeyen tıklama');if(window.yes)o.push('KABUL EDİLDİ');
  if(w.scroll&&getComputedStyle(document.body).overflowY==='hidden')o.push('kaydırma kilitli');if(!location.href.includes('ornek.com'))o.push('sayfa değişti');return o},w);
 if(r.length||errs.length)bad++;console.log(r.length||errs.length?'KALDI':'geçti',n,r.join(', '),errs.join());}));
await b.close();process.exitCode=bad?1:0;console.log(bad?bad+' hata':'hepsi geçti')})();
