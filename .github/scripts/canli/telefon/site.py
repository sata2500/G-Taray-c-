#!/usr/bin/env python3
"""Canlı emülatör testinin yerel sitesi: video, HLS, form, kitap, büyük dosya. Emülatörden http://127.0.0.1:8099."""
import base64, hashlib, http.server, itertools, os, random, re, shutil, subprocess, sys, threading, time, zipfile

ROOT = sys.argv[1]
PORT = 8099


def page(title, body):
    return (f"<!doctype html><html lang=tr><meta charset=utf-8><meta name=viewport content='width=device-width'>"
            f"<title>{title}</title><body style='font:18px sans-serif;padding:16px'><h1>{title}</h1>{body}</body></html>")


def build():
    os.makedirs(ROOT, exist_ok=True)
    p = lambda n: os.path.join(ROOT, n)
    text = "".join(f"<p>Paragraf {i}. Bu, kaydırma ve arama denemesi için yazılmış bir cümledir.</p>" for i in range(80))
    links = "".join(f"<p><a href='{h}'>{t}</a></p>" for h, t in [
        ("buyuk.bin", "Büyük dosya"), ("yavas.bin", "Yavaş dosya"), ("sinirli.bin", "Sınırlı dosya"), ("kitap.epub", "Kitap"), ("turkce.txt", "Metin"), ("ikinci.html", "İkinci sayfa")])
    open(p("index.html"), "w").write(page("Deneme Sitesi", links + text))
    open(p("ikinci.html"), "w").write(page("İkinci Sayfa", "<p>Buraya bağlantıyla gelindi.</p>"))
    open(p("sizinti.html"), "w").write(page("Sızıntı Sayfası", "<p>Doğrudan bağlanıldı</p><img src=sizinti-resim.png>"))
    # Bölüm gizleme: iki benzer tanıtım, adı rastgele bir kutu ve ayrı dosyadan gelen ölçüm betiği.
    open(p("olcum.js"), "w").write("document.getElementById('d').textContent='ölçüm yüklendi'")
    open(p("filtre.html"), "w").write(page("Filtre Sayfası", "".join(
        f"<div class='tanitim-kutusu' style='padding:28px;margin:12px 0;background:#fdd'><p>Tanıtım {i}</p></div>" for i in ("bir", "iki"))
        + "<a href=ikinci.html style='display:block;padding:24px;background:#def'>Asıl yazı</a><p id=d>bekliyor</p>"
        + "<script src=olcum.js onerror=\"d.textContent='ölçüm engellendi'\"></script>"))
    open(p("video.html"), "w").write(page("Video Sayfası", "<video id=v src=video.webm controls playsinline loop style='width:100%'></video>"
        "<p><button onclick='v.play()' style='font-size:28px;padding:20px'>Oynat</button></p><p id=d>durum: bekliyor</p>"
        "<script>v.onerror=()=>d.textContent='durum: hata '+v.error.code+' '+v.error.message;"
        "v.ontimeupdate=()=>{if(!v.error)d.textContent='durum: '+v.currentTime.toFixed(0)+' sn, '+v.videoWidth+'x'+v.videoHeight+', '"
        "+v.getVideoPlaybackQuality().totalVideoFrames+' kare'}</script>"))
    open(p("ses.html"), "w").write(page("Ses Sayfası", "<audio id=a src=ses.mp3 controls loop></audio>"
        "<p><button onclick='a.play()' style='font-size:28px;padding:20px'>Oynat</button></p>"))
    open(p("giris.html"), "w").write(page("Giriş Sayfası", "<form method=post action=giris-tamam.html>"
        "<p><input name=username autocomplete=username placeholder='Kullanici' style='font-size:24px;width:90%'></p>"
        "<p><input name=password type=password autocomplete=current-password placeholder='Sifre' style='font-size:24px;width:90%'></p>"
        "<p><button style='font-size:28px;padding:20px'>Oturum ac</button></p></form>"))
    link = "ss://" + base64.urlsafe_b64encode(b"aes-256-gcm:denemeparola").decode().rstrip("=") + "@127.0.0.1:8388#Deneme"
    open(p("vpn.html"), "w").write(page("VPN Sayfası", f"<textarea id=t rows=5 style='width:90%'>{link}</textarea>"
        "<p><button onclick=\"t.select();document.execCommand('copy')\" style='font-size:28px;padding:20px'>Kopyala</button></p>"))
    open(p("giris-tamam.html"), "w").write(page("Giriş Tamam", "<p>Hoş geldiniz.</p>"))
    open(p("izin.html"), "w").write(page("İzin Sayfası", "<button onclick=\"navigator.geolocation.getCurrentPosition(()=>{d.textContent='konum-tamam'},()=>{d.textContent='konum-yok'})\" "
        "style='font-size:28px;padding:20px'>Konum</button><button onclick=\"alert('Uyari-metni')\" style='font-size:28px;padding:20px'>Uyari</button><p id=d></p>"))
    open(p("turkce.txt"), "wb").write("Şarkı, ığdır, çağrı ve göğüs.\n".encode("cp1254") * 5)
    random.seed(7)
    open(p("buyuk.bin"), "wb").write(random.randbytes(24 * 1024 * 1024))
    open(p("yavas.bin"), "wb").write(random.randbytes(12 * 1024 * 1024))
    with zipfile.ZipFile(p("kitap.epub"), "w") as z:
        z.writestr("mimetype", "application/epub+zip")
        z.writestr("META-INF/container.xml", '<container><rootfiles><rootfile full-path="O/c.opf"/></rootfiles></container>')
        n = range(1, 4)
        z.writestr("O/c.opf", '<package xmlns:dc="d"><metadata><dc:title>Deneme Kitabı</dc:title><dc:creator>Yazar</dc:creator><dc:language>tr</dc:language></metadata>'
            '<manifest><item id="nav" href="nav.xhtml" properties="nav" media-type="application/xhtml+xml"/>'
            + "".join(f'<item id="b{i}" href="b{i}.xhtml" media-type="application/xhtml+xml"/>' for i in n)
            + "</manifest><spine>" + "".join(f'<itemref idref="b{i}"/>' for i in n) + "</spine></package>")
        z.writestr("O/nav.xhtml", "<html><body><nav><ol>" + "".join(f'<li><a href="b{i}.xhtml">Kısım {i}</a></li>' for i in n) + "</ol></nav></body></html>")
        for i in n:
            z.writestr(f"O/b{i}.xhtml", "<html><body>" + "".join(f"<p>Kısım {i}, cümle {j}. Kitap okuma denemesi.</p>" for j in range(40)) + "</body></html>")
    ff = ["ffmpeg", "-y", "-loglevel", "error"]
    src = ["-f", "lavfi", "-i", "testsrc2=size=640x360:rate=24", "-f", "lavfi", "-i", "sine=frequency=440"]
    enc = ["-c:v", "libx264", "-pix_fmt", "yuv420p", "-g", "48", "-c:a", "aac", "-t", "20"]
    # Emülatörün H.264 çözücüsü güvenilir değil; VP9'u motor kendisi çözer.
    subprocess.run(ff + src + ["-c:v", "libvpx-vp9", "-pix_fmt", "yuv420p", "-deadline", "realtime", "-cpu-used", "8", "-g", "48", "-b:v", "600k",
                               "-c:a", "libopus", "-t", "20", p("video.webm")], check=True)
    subprocess.run(ff + ["-f", "lavfi", "-i", "sine=frequency=330", "-t", "30", p("ses.mp3")], check=True)
    subprocess.run(ff + src + enc + ["-hls_time", "2", "-hls_playlist_type", "vod", "-hls_segment_filename", p("p%d.ts"), p("akis.m3u8")], check=True)
    open(p("hls.html"), "w").write(page("Akış Sayfası", "<script>fetch('akis.m3u8').then(r=>r.text()).then(()=>{document.title='Akış hazır'})</script><p>HLS</p>"))
    # Algılama sayfaları: adresinden video olduğu anlaşılmayan, çerez ve sayfa adresi isteyen dosya; türü ve adı gizli,
    # parça adresleri birkaç saniyede eskiyen akış; ses ve görüntüsü ayrı DASH.
    open(p("korumali.html"), "w").write(page("Korumalı Video", "<video id=v src=medya/7 controls playsinline loop style='width:100%'></video>"
        "<p><button onclick='v.play();setTimeout(()=>v.pause(),4000)' style='font-size:28px;padding:20px'>Oynat</button></p>"))
    open(p("gizli.html"), "w").write(page("Gizli Akış", "<script>fetch('liste/9').then(r=>r.text()).then(()=>{d.textContent='akış yüklendi'})</script><p id=d>bekliyor</p>"))
    open(p("dash.html"), "w").write(page("Dash Yayını", "<script>fetch('akis.mpd').then(r=>r.text()).then(()=>{d.textContent='akış yüklendi'})</script><p id=d>bekliyor</p>"))
    subprocess.run(ff + src + ["-c:v", "libx264", "-pix_fmt", "yuv420p", "-g", "24", "-c:a", "aac", "-t", "20", "-hls_time", "1", "-hls_playlist_type", "vod",
                               "-hls_segment_filename", p("g%d.ts"), p("gizli.m3u8")], check=True)
    subprocess.run(ff + src + enc + ["-f", "dash", "-seg_duration", "2", p("akis.mpd")], check=True, cwd=ROOT)
    # Tek dosyalı DASH (parçalar bayt aralığı): uygulama bunu aralıklara bölerek indirir.
    subprocess.run(ff + ["-f", "lavfi", "-i", "testsrc2=size=1280x720:rate=24,noise=alls=40:allf=t", "-f", "lavfi", "-i", "sine=frequency=440",
                         "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-g", "48", "-b:v", "10M", "-maxrate", "10M", "-bufsize", "10M",
                         "-c:a", "aac", "-t", "20", "-f", "dash", "-single_file", "1", "-single_file_name", "tek-stream$RepresentationID$.mp4", p("tek.mpd")], check=True, cwd=ROOT)
    open(p("tek.html"), "w").write(page("Hız Yayını", "<script>fetch('tek.mpd').then(r=>r.text()).then(()=>{d.textContent='akış yüklendi'})</script><p id=d>bekliyor</p>"))
    # Yenilikler: uygulama bağlantıları, şüpheli bağlantılar ve kendi oynatıcımız (bir dakikalık video ve aynı süreli yayın).
    big = "style='display:block;font-size:24px;padding:14px'"
    open(p("baglanti.html"), "w").write(page("Bağlantı Sayfası", "".join(f"<a {big} href='{h}'>{t}</a>" for h, t in [
        ("https://www.youtube.com/watch?v=aqz-KE-bpKQ", "Videoya git"),
        ("intent://yok#Intent;scheme=olmayanuygulama;package=com.ornek.yok;S.browser_fallback_url=http%3A%2F%2F127.0.0.1%3A8099%2Fikinci.html;end", "Yedekli niyet"),
        ("market://details?id=org.mozilla.firefox", "Magaza"),
        ("http://paypal.com@127.0.0.1:8099/ikinci.html", "Sahte adres"),
        ("https://www.itisatrap.org/firefox/its-a-trap.html", "Tuzak"),
        ("fatura.pdf.apk", "Fatura")])))
    open(p("fatura.pdf.apk"), "wb").write(b"PK" + bytes(4000))
    subprocess.run(ff + src + ["-c:v", "libvpx-vp9", "-pix_fmt", "yuv420p", "-deadline", "realtime", "-cpu-used", "8", "-g", "48", "-b:v", "500k",
                               "-c:a", "libopus", "-t", "60", p("uzun.webm")], check=True)
    subprocess.run(ff + src + enc[:-1] + ["60", "-hls_time", "4", "-hls_playlist_type", "vod", "-hls_segment_filename", p("u%d.ts"), p("uzun.m3u8")], check=True)
    play = "<p><button onclick='v.play()' style='font-size:28px;padding:20px'>Oynat</button></p>"
    open(p("uzun.html"), "w").write(page("Uzun Video", "<video id=v src=uzun.webm playsinline style='width:100%'><track kind=subtitles srclang=tr label=Türkçe src=uzun.vtt></video>" + play))
    open(p("uzun.vtt"), "w").write("WEBVTT\n\n00:00.000 --> 00:59.000\nAltyazı burada görünür\n")
    open(p("yayin.html"), "w").write(page("Uzun Yayın", "<video id=v playsinline style='width:100%'></video>" + play +
        "<script>fetch('uzun.m3u8').then(r=>r.text());fetch('uzun.webm').then(r=>r.blob()).then(b=>{v.src=URL.createObjectURL(b)})</script>"))
    # Kısa video akışı: YouTube Shorts gibi kökü kaymayan, hareketi pasif dinleyiciyle kendisi izleyen sayfa.
    open(p("akis-dikey.html"), "w").write("""<!doctype html><html lang=tr><meta charset=utf-8><meta name=viewport content='width=device-width'><title>Kısa Videolar</title>
<style>html,body{margin:0;height:100%;overscroll-behavior:none;background:#fff}#k{position:fixed;inset:0;overflow:hidden;touch-action:manipulation}
section{position:absolute;left:0;width:100%;height:100%;color:#fff;font:bold 34px sans-serif;transition:transform .25s}
video{position:absolute;width:100%;height:100%;object-fit:cover}b{position:absolute;left:20px;top:40%}i{position:absolute;left:20px;bottom:0;font-size:20px}</style>
<div id=k></div><script>let n=0,y=0,d=0;sessionStorage.a=+(sessionStorage.a||0)+1;const c=['#a33','#383','#33a','#a63','#638'];
const s=c.map((r,i)=>{const e=document.createElement('section');e.style.background=r;e.innerHTML='<video muted playsinline></video><b></b><i>alt kenar</i>';k.append(e);return e});
function ciz(m){s.forEach((e,i)=>{e.style.transform=`translateY(calc(${(i-n)*100}% + ${m||0}px))`;e.querySelector('b').textContent=i==n?`Video ${n+1} · açılış ${sessionStorage.a}`:''})}
k.addEventListener('touchstart',e=>{y=e.touches[0].clientY;d=0},{passive:true});k.addEventListener('touchmove',e=>{d=e.touches[0].clientY-y;ciz(d)},{passive:true});
k.addEventListener('touchend',()=>{if(d<-60&&n<4)n++;else if(d>60&&n>0)n--;history.replaceState(0,'','#v'+n);ciz()},{passive:true});k.addEventListener('touchcancel',()=>{document.title='iptal '+d;ciz()},{passive:true});ciz()</script></html>""")
    count = "<p id=s></p><script>sessionStorage.b=+(sessionStorage.b||0)+1;s.textContent='açılış '+sessionStorage.b</script>"
    open(p("yenile-kisa.html"), "w").write(page("Kısa Sayfa", count))
    open(p("yenile-uzun.html"), "w").write(page("Uzun Sayfa", count + text))
    shutil.copy(p("buyuk.bin"), p("sinirli.bin"))
    for n in ("buyuk.bin", "yavas.bin"):
        print(n, hashlib.sha256(open(p(n), "rb").read()).hexdigest())


# Hız denemesi: bağlantı sayısını sınırlayan sunucu. Fazla istekler reddedilmez, sıra gelene kadar yanıtsız bekler;
# her bağlantı saniyede ~1 MB verir. Yayında her 4. yanıt 1,2 MB'ta kesilir, her 5. yanıt saniyede ~130 KB verir.
LIMITED = {"sinirli.bin": (3, False), "tek-stream0.mp4": (6, True), "tek-stream1.mp4": (6, True)}
COUNTS = {name: itertools.count(1) for name in LIMITED}
SLOTS = {name: threading.Semaphore(limit) for name, (limit, _) in LIMITED.items()}


class Handler(http.server.SimpleHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    extensions_map = {**http.server.SimpleHTTPRequestHandler.extensions_map, ".m3u8": "application/vnd.apple.mpegurl", ".mpd": "application/dash+xml",
                      ".webm": "video/webm", ".ts": "video/mp2t", ".epub": "application/epub+zip", ".bin": "application/octet-stream"}

    def __init__(self, *a, **k):
        super().__init__(*a, directory=ROOT, **k)

    def log_message(self, *a):
        pass

    def do_POST(self):
        self.rfile.read(int(self.headers.get("Content-Length", 0)))
        self.do_GET()

    def special(self):
        """Algılama sayfalarının adresleri: (dosya, tür) ya da yanıt zaten verildiyse None."""
        if self.path == "/medya/7":
            if "izle=1" not in self.headers.get("Cookie", "") or "korumali.html" not in self.headers.get("Referer", ""):
                print(f"  site: korumalı dosya reddedildi (çerez: {'Cookie' in self.headers}, sayfa: {self.headers.get('Referer')})", flush=True)
                self.send_error(403)
                return None
            return os.path.join(ROOT, "video.webm"), "video/webm"
        if self.path == "/liste/9":
            text = open(os.path.join(ROOT, "gizli.m3u8")).read()
            text = re.sub(r"g(\d+)\.ts", lambda m: f"parca/{m[1]}?z={int(time.time())}", text).encode()
            print("  site: gizli liste verildi", flush=True)
            self.send_response(200)
            self.send_header("Content-Type", "text/plain")
            self.send_header("Content-Length", str(len(text)))
            self.end_headers()
            self.wfile.write(text)
            return None
        m = re.match(r"/liste/parca/(\d+)\?z=(\d+)$", self.path)
        if m:
            if time.time() - int(m[2]) > 5:
                self.send_error(403)
                return None
            time.sleep(3)
            return os.path.join(ROOT, f"g{m[1]}.ts"), "application/octet-stream"
        return self.translate_path(self.path), None

    def stream_limited(self, path, start, end, rough):
        number = next(COUNTS[os.path.basename(path)])
        cut = 1_200_000 if rough and number % 4 == 0 else 0
        pause = 0.48 if rough and number % 5 == 0 else 0.06
        try:
            with open(path, "rb") as f:
                f.seek(start)
                left, sent = end - start + 1, 0
                while left > 0:
                    data = f.read(min(65536, left))
                    self.wfile.write(data)
                    left -= len(data)
                    sent += len(data)
                    if cut and sent >= cut and left > 0:
                        self.close_connection = True
                        return
                    time.sleep(pause)
        except OSError:
            self.close_connection = True

    def do_GET(self):
        name = os.path.basename(self.path.split("?")[0])
        if "sizinti" in name:  # Tor sınaması: gizli sekmeden buraya gelen her istek sızıntıdır
            with open(os.path.join(ROOT, "sizinti.log"), "a") as log:
                log.write(self.path + "\n")
        if name not in SLOTS:
            return self.answer()
        print(f"  site: {name} {self.headers.get('Range')}", flush=True)
        with SLOTS[name]:
            self.answer()

    def answer(self):
        found = self.special()
        if found is None:
            return
        path, forced = found
        if os.path.isdir(path):
            path = os.path.join(path, "index.html")
        if not os.path.isfile(path):
            if "favicon" not in self.path and "icon" not in self.path:
                print(f"  site: bulunamadı {self.path}", flush=True)
            self.send_error(404)
            return
        size = os.path.getsize(path)
        start, end, code = 0, size - 1, 200
        m = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
        if m:
            start, code = int(m[1]), 206
            end = min(int(m[2]), size - 1) if m[2] else size - 1
        self.send_response(code)
        self.send_header("Content-Type", forced or self.guess_type(path))
        self.send_header("Content-Length", str(end - start + 1))
        self.send_header("Accept-Ranges", "bytes")
        if code == 206:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        if path.endswith("korumali.html"):
            self.send_header("Set-Cookie", "izle=1; Path=/")
        if path.endswith((".bin", ".epub", ".txt")):
            self.send_header("Content-Disposition", f'attachment; filename="{os.path.basename(path)}"')
        self.end_headers()
        limited = LIMITED.get(os.path.basename(path))
        if limited:
            self.wfile.flush()
            self.stream_limited(path, start, end, limited[1])
            return
        slow = path.endswith("yavas.bin")
        with open(path, "rb") as f:
            f.seek(start)
            left = end - start + 1
            while left > 0:
                data = f.read(min(32768 if slow else 262144, left))
                try:
                    self.wfile.write(data)
                except OSError:
                    self.close_connection = True
                    return
                left -= len(data)
                if slow:
                    time.sleep(0.4)


if __name__ == "__main__":
    if "--build" in sys.argv:
        build()
    else:
        http.server.ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
