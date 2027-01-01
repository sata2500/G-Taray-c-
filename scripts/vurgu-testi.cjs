// Vurguların (helper/marks.js) örnek sayfalarda sınanması. Playwright gerekir: node scripts/vurgu-testi.cjs
const { chromium } = require('playwright'); const fs = require('fs'); const path = require('path');
const read = (f) => fs.readFileSync(path.join(__dirname, '../app/src/main/assets/extensions/helper/' + f), 'utf8');
const js = read('marks.js') + ';window.gtMarks=gtMarks;window.out=[];window.cmd=(m)=>gtMarks.command(m,(s)=>out.push(s));';
const css = read('marks.css');
const HTML = `<h1>Başlık</h1><p id=a>Birinci cümle burada. <b>Kalın</b> yazı ve   çok
 boşluk var.</p><p id=b>Aynı söz. İlk.</p><p id=c>Aynı söz. İkinci.</p><script>var x="Aynı söz. Gizli"</script><div id=d></div><p id=e style="margin-top:2000px">Aşağıdaki cümle.</p>`;
const yap = { bad: 0 };
const ol = (ad, tamam, ek) => { if (!tamam) yap.bad++; console.log(tamam ? 'geçti' : 'KALDI', ad, tamam ? '' : JSON.stringify(ek)); };
(async () => {
  const b = await chromium.launch();
  for (const eski of [false, true]) {
    const p = await b.newPage({ viewport: { width: 393, height: 850 } });
    const tag = eski ? ' (yedek boyama)' : '';
    await p.setContent('<!doctype html><meta name=viewport content="width=device-width"><style>' + css + '</style><body>' + HTML);
    if (eski) await p.evaluate('Object.defineProperty(CSS,"highlights",{value:undefined})');
    await p.evaluate(js);
    const text = () => p.evaluate((e) => e ? [...document.querySelectorAll('gt-mark')].map((m) => m.textContent).join('|')
      : [...CSS.highlights].flatMap(([n, h]) => [...h].map((r) => n + ':' + r.toString().replace(/\s+/g, ' '))).join('|'), eski);
    // Seçimden alıntı: kalın yazıdan geçen ve fazla boşluk içeren seçim.
    const sel = (from, fo, to, t) => p.evaluate(([f, fo, to, t]) => { const r = document.createRange(); const n = (q) => { const e = document.querySelector(q[0]); return q[1] == null ? e : e.childNodes[q[1]]; };
      r.setStart(n(f), fo); r.setEnd(n(to), t); getSelection().removeAllRanges(); getSelection().addRange(r); out.length = 0; cmd({ cmd: 'select' }); return [out[0], getSelection().isCollapsed]; }, [from, fo, to, t]);
    let [s, boş] = await sel(['#a', 0], 8, ['#a', 2], 14);
    ol('seçim' + tag, s.quote === 'cümle burada. Kalın yazı ve çok' && s.before.endsWith('Birinci ') && s.after.startsWith(' boşluk') && boş, s);
    await p.evaluate((q) => cmd({ cmd: 'set', items: [{ id: '1', quote: q.quote, before: q.before, after: q.after, color: 'yellow', note: 'n' }] }), s);
    ol('boyama' + tag, (await text()).includes(eski ? 'Kalın' : 'gt-mark-yellow:cümle burada. Kalın yazı ve çok'), await text());
    // Aynı yazı iki yerde: bağlamı uyan seçilir.
    [s] = await sel(['#c', 0], 0, ['#c', 0], 9);
    await p.evaluate((q) => cmd({ cmd: 'set', items: [{ id: '2', quote: q.quote, before: q.before, after: q.after, color: 'green', note: '' }] }), s);
    const yer = await p.evaluate((e) => (e ? document.querySelector('gt-mark') : [...CSS.highlights.get('gt-mark-green')][0].startContainer.parentElement).closest('p').id, eski);
    ol('aynı yazı, doğru yer' + tag, yer === 'c' && !(await text()).includes('yellow'), [yer, await text()]);
    // Sonradan gelen içerik.
    await p.evaluate(() => { cmd({ cmd: 'set', items: [{ id: '3', quote: 'Geç gelen yazı', before: '', after: '', color: 'blue', note: '' }] }); setTimeout(() => { d.innerHTML = '<p>Geç gelen yazı</p>'; }, 300); });
    await p.waitForTimeout(1100);
    ol('sonradan gelen içerik' + tag, (await text()).includes('Geç gelen yazı'), await text());
    // Dokunma ve kaydırma.
    await p.evaluate(() => { out.length = 0; cmd({ cmd: 'set', items: [{ id: '4', quote: 'Aşağıdaki cümle.', before: '', after: '', color: 'pink', note: '' }] }); cmd({ cmd: 'scroll', id: '4' }); });
    await p.waitForTimeout(900);
    const k = await p.evaluate(() => { const r = e.getBoundingClientRect(); return [r.left + 20, r.top + r.height / 2]; });
    await p.mouse.click(k[0], k[1]);
    ol('kaydırma ve dokunma' + tag, k[1] > 0 && k[1] < 850 && await p.evaluate(() => out.some((m) => m.state === 'tap' && m.id === '4')), [k, await p.evaluate(() => out)]);
    await p.evaluate(() => cmd({ cmd: 'set', items: [] }));
    const html = await p.evaluate(() => document.getElementById('a').innerHTML.replace(/\s+/g, ' '));
    ol('kaldırma, sayfa aynı' + tag, (await text()) === '' && html === 'Birinci cümle burada. <b>Kalın</b> yazı ve çok boşluk var.', [await text(), html]);
    // Olmayan alıntı.
    await p.evaluate(() => { out.length = 0; cmd({ cmd: 'set', items: [{ id: '9', quote: 'yok böyle', before: '', after: '', color: 'pink', note: '' }] }); });
    ol('bulunamayan' + tag, (await text()) === '', await text());
    await p.close();
  }
  await b.close(); process.exitCode = yap.bad ? 1 : 0; console.log(yap.bad ? yap.bad + ' hata' : 'hepsi geçti');
})();
