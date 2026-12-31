#!/usr/bin/env python3
"""Uygulamanın özelliklerini sırayla deneyen canlı test. Kullanım: test.py <apk> <gezinme|dosya|araclar>"""
import base64, json, os, re, subprocess, sys, time
import surucu as s
from surucu import SITE, PKG, Missing, back, click, find, gone, hold, home, key, menu, open_url, say, see, sh, shot, start, step, swipe, tap, type_text


@step("Tanıtım ve ana sayfa")
def onboarding():
    tap(r"Başla")
    see(r"Ara veya adres gir…?")
    see(r"(Günaydın|İyi günler|İyi akşamlar|İyi geceler).*")


def fill_fields(text, count):
    """Penceredeki metin alanlarını doldurur; klavye açılınca pencere kaydığı için yerler her seferinde yeniden okunur."""
    for i in range(count):
        fields = [n for n in s.nodes() if n.cls == "EditText"]
        if len(fields) <= i:  # ikinci alan, ilki dolunca belirebilir
            raise Missing(f"metin alanı {len(fields)}/{count}")
        for _ in range(4):
            s.click(*fields[i].center)
            time.sleep(2)
            fields = [n for n in s.nodes() if n.cls == "EditText"]
            if len(fields) <= i:
                raise Missing(f"metin alanı {len(fields)}/{count}")
            if fields[i].focused:
                break
        type_text(text)


# ================= gezinme =================
@step("Haber akışı")
def feed():
    # İlk açılışta reklam engelleyici satırı sonradan gelip kartı aşağı kaydırır: düğmenin yeri sabitlenince dokunulur.
    see(r"Reflex: reklam ve izleyiciler engelleniyor", 60)
    before = None
    for _ in range(8):
        n = find(r"Aç", 5)
        if n and before == n.center:
            break
        before = n and n.center
        time.sleep(1)
    tap(r"Aç")
    see(r"Gündem", 40)
    tap(r"Ekonomi")
    time.sleep(6)
    swipe(0.75, 0.25)
    shot("haber-kaydirinca")
    swipe(0.3, 0.85)
    time.sleep(4)  # yavaş emülatörde kayma sürerken dokunuş alttaki karta denk geliyordu
    tap(r"Haber ayarları")
    see(r"Ana sayfada haber akışı")


@step("Adres yazıp sayfa açma")
def address():
    tap(r"Ara veya adres gir…?")
    type_text("10.0.2.2:8099/index.html")
    see(r"10\.0\.2\.2:8099/index\.html", 15)
    key("KEYCODE_ENTER")
    time.sleep(2)
    s.allow_if_asked()
    see(r"Deneme Sitesi", 40)


@step("Arama önerileri", False)
def suggestions():
    start(action="NEW_TAB")
    tap(r"Ara veya adres gir…?")
    type_text("istanbul")
    time.sleep(3)
    shot("arama-onerileri")
    hits = [t for t in s.texts() if "istanbul" in t.lower()]
    if len(hits) < 2:
        raise Missing(f"öneri yok: {hits}")
    return f"{len(hits)} öneri"


@step("Bağlantı, geri ve ileri", False)
def links():
    open_url(f"{SITE}/index.html", r"İkinci sayfa")
    tap(r"İkinci sayfa")
    see(r"Buraya bağlantıyla gelindi\.", 20)
    back()
    see(r"İkinci sayfa", 20)


@step("Kaydırınca adres çubuğu", False)
def toolbar():
    open_url(f"{SITE}/index.html", r"Deneme Sitesi")
    swipe(0.8, 0.3)
    swipe(0.8, 0.3)
    shot("cubuk-kaydirinca")
    if find(r"10\.0\.2\.2.*", 0):
        raise Missing("gizli çubuğun adresi sayfanın üstünde kaldı")
    swipe(0.4, 0.7)
    see(r"Menü", 8)


@step("Sayfada bul")
def find_in_page():
    open_url(f"{SITE}/index.html", r"Deneme Sitesi")
    menu(r"Sayfada bul")
    type_text("Paragraf 40")
    see(r"1 ?/ ?1", 10)


@step("Masaüstü görünümü", False)
def desktop():
    open_url(f"{SITE}/index.html", r"Deneme Sitesi")
    menu(r"Masaüstü", 4)
    home()
    shot("masaustu")
    menu(r"Masaüstü", 3)


@step("Yer imi ekle ve listele")
def bookmarks():
    open_url(f"{SITE}/ikinci.html", r"Buraya bağlantıyla.*")
    tap(r"Menü")
    tap(r"(Kaydet|Yer imlerine ekle)")
    home()
    menu(r"Yer imleri")
    see(r"İkinci Sayfa")


@step("Geçmiş")
def history():
    menu(r"Geçmiş")
    see(r"Bugün")
    see(r"(Deneme Sitesi|İkinci Sayfa)")


@step("Sonra oku ve okuma listesi")
def reading():
    open_url("https://tr.wikipedia.org/wiki/Ankara", r"Menü")
    time.sleep(12)
    menu(r"Sonra oku", 6)
    home()
    menu(r"Okuma listesi")
    see(r".*Ankara.*", 10)
    tap(r".*Ankara.*")
    time.sleep(3)


@step("Okuma görünümü")
def reader():
    open_url("https://tr.wikipedia.org/wiki/Ankara", r"Menü")
    tap(r"Okuma görünümünü aç", 30, wait=4)
    menu(r"Okuma ayarı")
    see(r"Yazı tipi")
    tap(r"Sepya")


@step("Sesli oku")
def read_aloud():
    open_url("https://tr.wikipedia.org/wiki/Ankara", r"Menü")
    time.sleep(6)
    menu(r"Sesli oku", 6)


@step("Site bilgisi ve yazı boyutu")
def site_info():
    open_url("https://example.com/", r"Menü")
    tap(r"Site bilgisi")
    see(r"Güvenli")
    tap(r"Yazıyı büyüt", scroll=3)
    see(r"%1[01]\d", 5)


@step("Konum izni ve uyarı penceresi")
def permission():
    open_url(f"{SITE}/izin.html", r"İzin Sayfası")
    tap(r"Uyari", wait=2)
    see(r"Uyari-metni")
    tap(r"(Tamam|OK)")


@step("Parola kaydetme")
def login():
    open_url(f"{SITE}/giris.html", r"Giriş Sayfası")
    for i, text in enumerate(("ayse", "Gizli123x")):
        fields = [n for n in s.nodes() if n.cls == "EditText" and n.box[1] < s.H * 0.8]
        if len(fields) < 2:
            raise Missing(f"form alanı {len(fields)}/2")
        s.click(*fields[i].center)
        time.sleep(2)
        type_text(text)
    back()
    tap(r"Oturum ac")
    see(r"Parola kaydedilsin mi\?", 15)
    shot("parola-kaydet")
    tap(r"Kaydet")
    open_url(f"{SITE}/giris.html", r"Giriş Sayfası")


@step("Sekmeler, arama ve seçme")
def tabs():
    home()
    tap(r"Sekmeler: \d+")
    see(r"Sekmelerde ara")
    shot("sekmeler")
    tap(r"Sekmelerde ara")
    type_text("Deneme")
    see(r".*Deneme Sitesi.*", 6)


@step("Sekme grubu")
def groups():
    open_url(f"{SITE}/index.html", r"Deneme Sitesi")
    tap(r"Sekmeler: \d+")
    hold(r".*Deneme Sitesi.*")
    tap(r"Gruba ekle", 6)
    shot("grup-penceresi")
    tap(r"Yeni grup")
    type_text("Is")
    tap(r"(Kaydet|Tamam|Oluştur)")
    see(r".*Is.*", 6)


def private_page():
    """Yeni gizli sekmede sayfa açar; arama alanı kendiliğinden açılır. Yavaş emülatör harf atlayabildiği için yazı denetlenir."""
    start(action="NEW_PRIVATE_TAB")
    see(r"Gizli arama yap veya adres gir", 25)
    time.sleep(3)
    for i in range(4):
        for part in ("10.0.2.2:8099", "/ikinci", ".html"):
            type_text(part)
        time.sleep(1)
        field = [n.text for n in s.nodes() if n.cls == "EditText"]
        say(f"  yazılan: {field} klavye: {'mInputShown=true' in sh('dumpsys input_method')}")
        if field and field[0] == "10.0.2.2:8099/ikinci.html":
            break
        if field and field[0].strip() and find(r"Temizle", 1):
            tap(r"Temizle", 2)
        else:
            tap(r"Gizli arama yap veya adres gir", 2)
        time.sleep(1)
    key("KEYCODE_ENTER")
    see(r"Buraya bağlantıyla.*", 25)


@step("Gizli sekme")
def private():
    private_page()
    tap(r"Sekmeler: \d+")
    see(r"Sekmelerde ara")


@step("Gizli sekmeler: süreç ölünce geri gelme ve görünüm")
def private_keep():
    s.killing = True
    root()
    home()
    menu(r"Ayarlar")
    tap(r"Ayarlarda ara")
    for _ in range(4):
        type_text("gizli sekmelerde")
        if find(r"Gizli sekmelerde ekran görüntüsünü engelle", 5):
            break
        tap(r"Temizle", 3)
    tap(r"Gizli sekmelerde ekran görüntüsünü engelle", 5)  # ekran görüntüleri siyah çıkmasın
    home()
    start(action="NEW_PRIVATE_TAB")
    see(r"Gizli arama yap veya adres gir", 25)
    time.sleep(2)
    shot("gizli-vurgu")
    for _ in range(3):  # önce klavye, sonra arama alanı kapanır
        if find(r"Sekmeler: \d+", 3):
            break
        back()
        time.sleep(2)
        say(f"  geri: klavye {'mInputShown=true' in sh('dumpsys input_method')} · {s.texts()[:3]} · {sh('logcat -d -t 200 | grep -iE \"CoreBackPreview|OnBackInvoked|KEYCODE_BACK\" | tail -3')[:400]}")
    else:
        tap(r"Geri", 3)
        time.sleep(2)
        say(f"  ok düğmesi: {s.texts()[:4]}")
    shot("gizli-ana-sayfa")
    tap(r"Sekmeler: \d+")
    tap(r"Kapanma: .*", 8)
    shot("gizli-kapanma-secenek")
    tap(r"1 gün kullanılmayınca", 5)
    see(r"Kapanma: 1 gün.*", 5)
    home()
    private_page()
    shot("gizli-sayfa")
    time.sleep(5)
    say("  kayıt: " + sh(f"ls -l /data/data/{PKG}/no_backup/private-tabs").strip()[:300])
    leak = sh(f"grep -rl 'ikinci.html' /data/data/{PKG}/no_backup/private-tabs").strip()
    if leak:
        raise Missing("gizli sekme kaydı şifresiz")
    key("KEYCODE_HOME")
    time.sleep(3)
    sh(f"am kill {PKG}")
    time.sleep(2)
    if s.pid():
        sh(f"kill -9 {s.pid()}")
        time.sleep(1)
    start()
    see(r"Buraya bağlantıyla.*", 40)
    shot("gizli-geri-geldi")
    tap(r"Sekmeler: \d+")
    see(r"Kapanma: 1 gün.*", 8)
    shot("gizli-sekmeler")


@step("Profil ekle ve değiştir")
def profiles():
    menu(r"Profiller")
    tap(r"Profil ekle")
    tap(r"Profil adı")
    type_text("Kedi")
    time.sleep(1)
    shot("profil-ekle")
    tap(r"Kaydet")
    # Yeni profil kaydedilince uygulama doğrudan ona geçer.
    time.sleep(4)
    home()
    tap(r"Menü")
    see(r"Kedi ?")
    tap(r"Kedi ?")
    see(r"Kişisel")
    tap(r"Kişisel", last=True, wait=4)


@step("Yatay ekran", False)
def rotate():
    open_url(f"{SITE}/index.html", r"Deneme Sitesi")
    sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1")
    time.sleep(3)
    shot("yatay-sayfa")
    tap(r"Menü")
    shot("yatay-menu")
    back()
    start(action="NEW_TAB")
    time.sleep(2)
    shot("yatay-ana-sayfa")
    sh("settings put system user_rotation 0")
    time.sleep(2)


@step("Büyük yazı ve koyu tema", False)
def accessibility():
    sh("settings put system font_scale 1.6; cmd uimode night yes")
    time.sleep(4)
    start(action="NEW_TAB")
    time.sleep(2)
    home()
    shot("buyuk-yazi-ana-sayfa")
    tap(r"Menü")
    shot("buyuk-yazi-menu")
    tap(r"Ayarlar")
    shot("buyuk-yazi-ayarlar")
    home()
    tap(r"Sekmeler: \d+")
    shot("buyuk-yazi-sekmeler")
    sh("settings put system font_scale 1.0; cmd uimode night no")
    time.sleep(3)


@step("Süreç öldürülünce geri yükleme", False)
def process_death():
    s.killing = True
    open_url(f"{SITE}/ikinci.html", r"Buraya bağlantıyla.*")
    time.sleep(4)
    before = see(r"Sekmeler: \d+").desc
    key("KEYCODE_HOME")
    time.sleep(3)
    old = s.pid()
    sh(f"am kill {PKG}")
    time.sleep(2)
    if s.pid() == old:
        sh(f"run-as {PKG} kill -9 {old}")
        time.sleep(1)
    began = time.time()
    start()
    see(r"Buraya bağlantıyla.*", 40)
    after = see(r"Sekmeler: \d+").desc
    if before != after:
        raise Missing(f"sekme sayısı değişti: {before} → {after}")
    return f"geri yükleme {time.time() - began:.0f} sn"


@step("Etkinlik yok edilince geri dönüş", False)
def activity_death():
    open_url(f"{SITE}/ikinci.html", r"Buraya bağlantıyla.*")
    sh("settings put global always_finish_activities 1")
    try:
        for _ in range(3):
            key("KEYCODE_HOME")
            time.sleep(2)
            start()
            time.sleep(2)
        see(r"Buraya bağlantıyla.*", 20)
    finally:
        sh("settings put global always_finish_activities 0")


@step("Çevrimdışı sayfa", False)
def offline():
    sh("cmd connectivity airplane-mode enable")
    time.sleep(3)
    try:
        start(url="https://www.iana.org/")
        time.sleep(8)
        shot("cevrimdisi")
    finally:
        sh("cmd connectivity airplane-mode disable")
    time.sleep(8)


@step("Rastgele dokunma (monkey)", False)
def monkey():
    out = sh(f"monkey -p {PKG} -s 42 --throttle 60 --pct-syskeys 0 --pct-appswitch 2 --ignore-security-exceptions 2500", 420)
    sh("settings put system user_rotation 0; cmd statusbar collapse")
    if "CRASH" in out or "NOT RESPONDING" in out:
        raise RuntimeError(out[-1500:])
    return "2500 olay"


# ================= dosya ve medya =================
def digest(name):
    """Dosya, türünün alt klasöründedir (Download/G-Tarayıcı/Diğer gibi)."""
    return sh(f"find /sdcard/Download -name '{name}' -exec sha256sum {{}} +")


def expect_digest(name, timeout):
    want = s.run("sha256sum", f"{os.environ['SITE_KOK']}/{name}").split(" ")[0]
    end = time.time() + timeout
    while time.time() < end:
        if want in digest(name):
            return
        time.sleep(3)
    raise RuntimeError(f"{name} doğru inmedi: {sh('ls -laR /sdcard/Download')}")


def ask_download(link):
    open_url(f"{SITE}/index.html", r"Deneme Sitesi")
    tap(link)
    see(r"Dosya indirilsin mi\?", 15)
    tap(r"İndir")


@step("Dosya indirme ve bütünlük")
def download():
    ask_download(r"Büyük dosya")
    expect_digest("buyuk.bin", 90)
    start(action="OPEN_DOWNLOADS")
    see(r"buyuk\.bin")


@step("Duraklat, sürdür, ağ kesintisi")
def pause_resume():
    ask_download(r"Yavaş dosya")
    start(action="OPEN_DOWNLOADS")
    time.sleep(3)
    shot("indirme-suruyor")
    tap(r"(Duraklat|Tümünü duraklat)")
    see(r".*Duraklatıldı.*", 8)
    tap(r"(Sürdür|Tümünü sürdür)")
    time.sleep(3)
    sh("cmd connectivity airplane-mode enable")
    time.sleep(6)
    shot("indirme-ag-yok")
    sh("cmd connectivity airplane-mode disable")
    expect_digest("yavas.bin", 150)


@step("İndirirken uygulama ölürse", False)
def download_kill():
    s.killing = True
    sh("find /sdcard/Download -name 'yavas*' -delete")
    open_url(f"{SITE}/index.html", r"Deneme Sitesi")
    tap(r"Yavaş dosya", wait=3)
    tap(r"(İndir|Yeniden indir)")
    time.sleep(5)
    sh(f"run-as {PKG} kill -9 {s.pid()}")
    time.sleep(3)
    start(action="OPEN_DOWNLOADS")
    time.sleep(3)
    shot("indirme-olumden-sonra")
    if find(r"(Sürdür|Tümünü sürdür|Yeniden dene)", 2):
        tap(r"(Sürdür|Tümünü sürdür|Yeniden dene)")
    want = s.run("sha256sum", f"{os.environ['SITE_KOK']}/yavas.bin").split(" ")[0]
    end = time.time() + 120
    while time.time() < end:
        if want in digest("yavas*"):
            return
        time.sleep(3)
    raise RuntimeError(sh("ls -laR /sdcard/Download"))


@step("Kitap: kitaplık, içindekiler, dinleme")
def book():
    ask_download(r"Kitap")
    time.sleep(5)
    home()
    menu(r"Kitaplık", 3)
    see(r".*(Deneme Kitabı|kitap).*", 10)
    shot("kitaplik")
    tap(r".*(Deneme Kitabı|kitap)\S*")
    see(r"Kısım 1, cümle 1\. .*", 15)
    shot("kitap")
    s.click(s.W // 2, s.H // 2)
    time.sleep(1)
    tap(r"İçindekiler")
    tap(r"Kısım 3")
    see(r"Kısım 3, cümle.*", 8)
    if not find(r"Dinle", 1):
        s.click(s.W // 2, s.H // 2)
    tap(r"Dinle", wait=4)


@step("Türkçe metin dosyası")
def text_file():
    ask_download(r"Metin")
    time.sleep(3)
    start(action="OPEN_DOWNLOADS")
    tap(r"turkce\.txt", wait=3)
    see(r"(?s).*Şarkı, ığdır, çağrı ve göğüs.*", 10)


@step("Sayfadaki dosyalar ve akış")
def page_files():
    open_url(f"{SITE}/hls.html", r"(Akış Sayfası|HLS)")
    time.sleep(3)
    menu(r"(Sayfadaki dosyalar|Videoyu indir)", 5)
    see(r"(Video akışları|akis.*|Videolar).*", 15)


def saved_media(name, timeout, streams, original=None):
    """İnen videoyu bilgisayara alıp ffprobe ile denetler: izler tam ve süresi doğru olmalı."""
    end = time.time() + timeout
    problem = "dosya yok"
    while time.time() < end:
        path = sh(f"find /sdcard/Download -name '{name}' ! -name '.pending*' | head -1").strip()
        if path:
            data = s.run("adb", "exec-out", f"cat '{path}'", binary=True)
            open("inen.medya", "wb").write(data)
            info = s.run("ffprobe", "-v", "error", "-show_entries", "format=duration:stream=codec_type", "-of", "default=nw=1", "inen.medya")
            kinds = sorted(re.findall(r"codec_type=(\w+)", info))
            length = re.search(r"duration=([\d.]+)", info)
            # Baştan sona çözülür: bozuk ses ya da görüntü karesi hata satırı üretir; ses de görüntü kadar uzun olmalı.
            broken = s.run("ffmpeg", "-v", "error", "-xerror", "-i", "inen.medya", "-f", "null", "-").strip()
            sound = s.run("ffmpeg", "-v", "error", "-i", "inen.medya", "-map", "0:a", "-ac", "1", "-ar", "8000", "-f", "s16le", "-", binary=True)
            heard = len(sound) / 16000
            # Olduğu gibi inen dosya sunucudakiyle bayt bayt aynı olmalı (ffmpeg'in kaynağa dair uyarısı önemsiz).
            if original and data != open(f"{os.environ['SITE_KOK']}/{original}", "rb").read():
                print(f"  dosya sunucudakinden farklı: {len(data)} bayt", flush=True)
            elif (broken and not original) or heard < 18.5:
                print(f"  çözme: {broken[:600]} · ses {heard:.1f} sn", flush=True)
            elif kinds == streams and length and abs(float(length[1]) - 20) < 1.5:
                return f"{path.split('/')[-1]}: {len(data)} bayt, {length[1]} sn"
            problem = f"{path}: {kinds} {length and length[1]}"
            print(s.run("ffprobe", "-v", "error", "-show_entries", "stream=index,codec_type,start_time,duration,nb_frames,time_base:format=start_time,duration", "inen.medya"), flush=True)
            break
        time.sleep(3)
    raise RuntimeError(f"{name} doğru inmedi ({problem}): {sh('ls -laR /sdcard/Download')}")


@step("Oynayan videoyu algılama (gizli adres, çerez)")
def detect_video():
    open_url(f"{SITE}/korumali.html", r"Korumalı Video")
    tap(r"Oynat", wait=3)
    shot("video-dugmesi")
    time.sleep(3)  # video akarken ekran içeriği okunamıyor; sayfa onu 4 saniyede durdurur
    menu(r"Videoyu indir", 3)
    see(r".*WEBM.*", 10)
    shot("video-secenekleri")
    tap(r"İndir")
    return saved_media("Korumal*.webm", 60, ["audio", "video"], original="video.webm")


@step("Gizli akış: ölüm ve süresi dolan adresler")
def detect_stream():
    s.killing = True
    open_url(f"{SITE}/gizli.html", r"akış yüklendi")
    time.sleep(2)
    menu(r"Sayfadaki dosyalar", 5)
    see(r"Video akışları.*", 15)
    tap(r"İndir")
    time.sleep(5)
    sh(f"run-as {PKG} kill -9 {s.pid()}")
    time.sleep(2)
    start(action="OPEN_DOWNLOADS")
    time.sleep(3)
    shot("akis-olumden-sonra")
    if find(r"(Sürdür|Tümünü sürdür|Yeniden dene)", 2):
        tap(r"(Sürdür|Tümünü sürdür|Yeniden dene)")
    return saved_media("Gizli*.mp4", 90, ["audio", "video"])


@step("Hız: bağlantı sınırı olan sunucu")
def speed_file():
    open_url(f"{SITE}/index.html", r"Deneme Sitesi")
    tap(r"Sınırlı dosya")
    see(r"Dosya indirilsin mi\?", 15)
    tap(r"İndir")
    began = time.time()
    expect_digest("sinirli.bin", 400)
    return f"24 MB, {time.time() - began:.0f} sn (en iyi ~8 sn)"


@step("Hız: kopan ve sınırlı yayın")
def speed_stream():
    open_url(f"{SITE}/tek.html", r"akış yüklendi")
    menu(r"Videoyu indir", 3)
    tap(r"İndir")
    began = time.time()
    start(action="OPEN_DOWNLOADS")
    time.sleep(6)
    shot("hiz-yayin")
    result = saved_media("Hız*.mp4", 400, ["audio", "video"])
    return f"{result} · {time.time() - began:.0f} sn"


@step("DASH akışı (ses ve görüntü ayrı)")
def detect_dash():
    open_url(f"{SITE}/dash.html", r"akış yüklendi")
    shot("dash-dugmesi")
    menu(r"Videoyu indir", 3)
    shot("dash-secenekleri")
    tap(r"İndir")
    return saved_media("Dash*.mp4", 60, ["audio", "video"])


@step("Video ve resim içinde resim", False)
def pip():
    if s.sdk() >= 37:
        # Android 17 emülatörünün video çözücüsü (c2.goldfish) güvenlik kuralı yüzünden veriyi okuyamıyor; hata
        # emülatörün. Yalnız bu adımda kural gevşetilir.
        s.run("adb", "root")
        time.sleep(4)
        say("  SELinux: " + sh("setenforce 0; getenforce").strip())
    open_url(f"{SITE}/video.html", r"Video Sayfası")
    tap(r"Oynat", wait=5)
    # Video öndeyken uygulamaya bağlantı gelmesi ayrılma değildir: küçük pencere açılmamalı.
    open_url(f"{SITE}/index.html", r"Deneme Sitesi")
    time.sleep(3)
    if "pinned" in sh("dumpsys activity activities | grep -iE 'windowingMode=pinned' | head -3"):
        raise Missing("bağlantı gelince gereksiz küçük pencere açıldı")
    open_url(f"{SITE}/video.html", r"Video Sayfası")
    tap(r"Oynat", wait=5)
    shot("video-oynuyor")
    state = next((t for t in s.texts() if t.startswith("durum:")), "durum yok")
    say("  video " + state)
    if "hata" in state:
        print(sh("logcat -d -t 4000 | grep -iE 'codec|webcodec|MediaDecoder|MediaData|gecko.*(video|media)' | tail -40"), flush=True)
    key("KEYCODE_HOME")
    pinned = lambda: "pinned" in sh("dumpsys activity activities | grep -iE 'windowingMode=pinned' | head -3")
    end = time.time() + 20
    while not pinned() and time.time() < end:
        time.sleep(1)
    opened = pinned()
    time.sleep(3)
    shot("video-pip")
    if not opened:
        raise Missing("resim içinde resim açılmadı")
    start()
    time.sleep(3)
    shot("video-pip-donus")
    if "pinned" in sh("dumpsys activity activities | grep -iE 'windowingMode=pinned' | head -3"):
        raise Missing("resim içinde resimden çıkılmadı")


def playing():
    return re.search(rf"package={re.escape(PKG)}[\s\S]{{0,900}}?state=PlaybackState {{state=(?:PLAYING\()?3", sh("dumpsys media_session"))


@step("Ekran kapalıyken ses", False)
def background_audio():
    if s.sdk() >= 37:
        sh("setenforce 1")
    open_url(f"{SITE}/ses.html", r"Ses Sayfası")
    tap(r"Oynat", wait=5)
    if not playing():
        raise Missing("medya oturumu çalmıyor: " + sh("dumpsys media_session | grep -A3 -iE 'gtarayici' | head -20"))
    key("KEYCODE_HOME")
    key("KEYCODE_SLEEP")
    time.sleep(20)
    ok = playing()
    key("KEYCODE_WAKEUP")
    sh("wm dismiss-keyguard")
    start()
    if not ok:
        raise Missing("ekran kapanınca ses durdu")
    open_url(f"{SITE}/index.html", r"Deneme Sitesi")


@step("Gizli kasa")
def vault():
    menu(r"Gizli kasa", 3)
    shot("kasa-giris")
    if find(r"Devam", 1):
        tap(r"Devam", wait=3)
    see(r"Dosya ekle")
    tap(r"Dosya ekle", wait=4)
    shot("kasa-secici")
    tap(r"(turkce\.txt|buyuk\.bin|kitap\.epub)", 10, wait=4)
    if find(r"(Select|Seç|Open|Aç)", 1):
        tap(r"(Select|Seç|Open|Aç)", wait=4)
    see(r"Tümü · 1", 15)


# ================= araçlar ve ayarlar =================
@step("Ayar sayfaları", False)
def settings():
    def pages(*names):
        for page in names:
            tap(re.escape(page), scroll=4, wait=2)
            slug = page.lower().replace(" ", "-").translate(str.maketrans("çğıöşü", "cgiosu"))
            shot(f"ayar-{slug}-1")
            for i in range(2, 4):
                before = s.texts()
                swipe(0.8, 0.25)
                if s.texts() == before:
                    break
                shot(f"ayar-{slug}-{i}")
            back()

    menu(r"Ayarlar")
    shot("ayarlar-1")
    pages("Reflex koruması")
    pages("Gizli sekmeler", "Kilit ve parolalar", "VPN ve DNS", "Arama ve bağlantılar", "Görünüm", "Gezinme ve sekmeler", "Video ve ses",
          "Yedek ve eşitleme", "Veri ve depolama", "Yardım ve sorun giderme", "Hakkında ve güncelleme")
    shot("ayarlar-2")


@step("Reflex: düzey seçimi, alt sayfalar ve geri dönüş")
def reflex_settings():
    menu(r"Ayarlar")
    tap(r"Reflex koruması")
    tap(r"Güçlü", scroll=4, wait=2)
    tap(r"Zararlı ve güvensiz siteler", scroll=4, wait=2)
    tap(r"Yalnızca HTTPS", wait=2)
    back()
    see(r"1 açık, 2 kapalı|2 açık, 1 kapalı", 5)
    swipe(0.3, 0.9)
    see(r"Kapalı: yalnızca HTTPS", 5)
    shot("reflex-eksik")
    tap(r"Hepsini aç", wait=2)
    see(r"Korunuyorsunuz", 5)
    tap(r"Reklam ve izleyiciler", scroll=4, wait=2)
    tap(r"Reklam engelleme", wait=5)
    see(r"Kapalı: sayfalarda reklamlar görünür", 10)
    tap(r"Reklam engelleme", wait=5)
    see(r"Reflex motoru çalışıyor.*", 30)
    shot("reklam-engelleyici")
    back()
    tap(r"Gizli sekmeler", scroll=6, wait=2)
    see(r"Gizli sekmeleri kilitle", 5)
    back()
    see(r"Koruma düzeyi|Korumaları tek tek ayarla|İlgili ayarlar", 5)
    back()
    see(r"Gizlilik ve güvenlik", 5)


@step("Tema değiştirme")
def theme():
    menu(r"Ayarlar")
    tap(r"Görünüm", scroll=4)
    tap(r"(Koyu|Karanlık)", wait=3)
    shot("tema-koyu")
    tap(r"(Sistem.*|Telefon.*)", wait=3)


@step("Ayarlarda arama")
def settings_search():
    menu(r"Ayarlar")
    tap(r"Ayarlarda ara")
    type_text("dns")
    see(r"Güvenli DNS.*", 6)


@step("Uygulama parolası ve kilit")
def password():
    menu(r"Ayarlar")
    tap(r"Kilit ve parolalar", scroll=4)
    tap(r"Uygulama parolası", scroll=6)
    fill_fields("2468", 2)
    shot("parola-belirle")
    tap(r"(Kaydet|Tamam)", wait=4)
    for i in range(3):  # klavye kapanırken basılan ilk geri tuşu Android 14'te yutulabiliyor
        say(f"  geri {i + 1}: klavye {'mInputShown=true' in sh('dumpsys input_method')}")
        back()
        if find(r"Ayarlarda ara", 3):
            break
    tap(r"Gizli sekmeler", scroll=4)
    tap(r"Gizli sekmeleri kilitle", scroll=4, wait=2)
    start(action="NEW_PRIVATE_TAB")
    time.sleep(2)
    key("KEYCODE_HOME")
    time.sleep(2)
    start()
    time.sleep(2)
    shot("kilit")
    field = next((n for n in s.nodes() if n.cls == "EditText"), None)
    if not field:
        tap(r"Kilidi aç")
        field = see(r".*Parola.*")
    s.click(*field.center)
    type_text("1111", enter=True)
    see(r"Parola yanlış", 10)
    s.click(*field.center)
    key("KEYCODE_MOVE_END")
    for _ in range(4):
        sh("input keyevent KEYCODE_DEL")
    type_text("2468", enter=True)
    see(r"(Gizli sekmedesiniz|Gizli arama yap veya adres gir)", 15)


def typed():
    """Adres alanında yazan metin."""
    fields = [n for n in s.nodes() if n.cls == "EditText"]
    return fields[0].text if fields else None


@step("Adres tamamlama")
def completion():
    for page in ("index.html", "ikinci.html", "index.html"):
        open_url(f"{SITE}/{page}")
        time.sleep(4)
    start(action="NEW_TAB")
    time.sleep(2)
    type_text("10.0")
    time.sleep(3)
    shot("tamamlama")
    say(f"  alandaki metin: {typed()!r}")
    key("KEYCODE_ENTER")
    see(r"Deneme Sitesi", 30)  # "10.0" aranmadı, tamamlanan site açıldı
    start(action="NEW_TAB")
    time.sleep(2)
    type_text("10.0")
    time.sleep(2)
    key("KEYCODE_DEL")
    time.sleep(1)
    now = typed()
    if not now or "10.0" not in now or "10.0.2" in now:
        raise Missing(f"silme tuşu tamamlamayı kaldırmadı: {now!r}")
    type_text(" kedi")
    time.sleep(3)
    shot("oneriler")
    say(f"  silip yazınca: {typed()!r}")


@step("Hızlı yazma")
def fast_typing():
    """Adres çubuğuna arka arkaya yazılan harflerin hiçbiri kaybolmamalı (tamamlama varken ve yokken)."""
    bad = []
    for i, want in enumerate(("10.0.2.2:8099/index.html", "ornek-adres.com/uzun/yol/sayfa.html", "bugun hava nasil olacak istanbul") * 5):
        start(action="NEW_TAB")
        time.sleep(1.5)
        if clear := find(r"Temizle", 0):  # arama zaten açıksa önceki metin durur
            click(*clear.center)
            time.sleep(0.5)
        type_text(want)
        got = None
        for _ in range(8):
            time.sleep(1)
            if (got := typed()) == want:
                break
        if got != want:
            bad.append((i, want, got))
            say(f"  {i}. deneme: {got!r}")
    if bad:
        raise Missing(f"{len(bad)}/15 yazımda harf kayboldu: {bad[:3]}")
    return "15 yazım eksiksiz"


def thread_ms(pid):
    """Ana iş parçacığı ile çizim iş parçacığının işlemci süresi (ms)."""
    out = {}
    for line in sh(f"cat /proc/{pid}/task/{pid}/stat; for t in /proc/{pid}/task/*; do grep -q RenderThread $t/comm 2>/dev/null && cat $t/stat; done").splitlines():
        name, rest = re.match(r"\d+ \((.*)\) (.*)", line).groups()
        f = rest.split()
        out["çizim" if name == "RenderThread" else "ana"] = (int(f[11]) + int(f[12])) * 10
    return out


@step("Yazma hızı: yayındaki sürüm ve yeni sürüm")
def typing_speed():
    apks = {"önceki": "canli-apk/onceki.apk", "yeni": "canli-apk/app.apk"}
    texts = ("10.0.2.2:8099/index.html", "ornek-adres.com/uzun/yol", "bugun hava nasil olacak")
    totals = {}
    for name in ("önceki", "yeni", "yeni", "önceki"):
        s.run("adb", "install", "-r", "-d", "-g", apks[name], timeout=240)
        for page in ("index.html", "ikinci.html", "index.html"):
            open_url(f"{SITE}/{page}")
            time.sleep(3)
        time.sleep(8)
        for text in texts * 2:
            home()
            start(action="NEW_TAB")
            time.sleep(3)
            if clear := find(r"Temizle", 0):
                click(*clear.center)
                time.sleep(1)
            pid = s.pid()
            before, began = thread_ms(pid), time.time()
            sh("input text '" + text.replace(" ", "%s") + "'")
            wall = (time.time() - began) * 1000
            time.sleep(4)
            after, got = thread_ms(pid), typed()
            row = totals.setdefault(name, [])
            row.append((wall / len(text), (after["ana"] - before["ana"]) / len(text), (after["çizim"] - before["çizim"]) / len(text), got == text))
            say(f"  {name}: harf başına {row[-1][0]:.0f} ms (ana {row[-1][1]:.0f}, çizim {row[-1][2]:.0f}) {'tam' if got == text else repr(got)}")
    mid = lambda v: sorted(v)[len(v) // 2]
    return " · ".join(f"{n}: harf başına {mid([r[0] for r in v]):.0f} ms, ana {mid([r[1] for r in v]):.0f}, çizim {mid([r[2] for r in v]):.0f}, eksik {sum(not r[3] for r in v)}/{len(v)}" for n, v in totals.items())


@step("Geçmişte arama")
def history_search():
    menu(r"Geçmiş")
    see(r"İkinci Sayfa")
    field = next((n for n in s.nodes() if n.cls == "EditText"), None)
    if not field:
        raise Missing("arama alanı yok")
    s.click(*field.center)
    type_text("ikinci")
    see(r"İkinci Sayfa")
    time.sleep(2)
    if find(r"Deneme Sitesi", 0):
        raise Missing("süzme çalışmadı")


@step("Silinen parolayı ekrandan çıkınca geri alma")
def undo_after_leaving():
    menu(r"Ayarlar")
    tap(r"Kilit ve parolalar", scroll=4)
    tap(r"Parolalar", scroll=4)
    tap(r"Parola ekle")
    fill_fields("ornek.com", 3)
    tap(r"Kaydet")
    tap(r"ornek\.com")
    tap(r"Sil", wait=0.5)
    back()
    if not find(r"Geri al", 3):
        raise Missing("geri al düğmesi yok")
    tap(r"Geri al")
    tap(r"Parolalar", scroll=4)
    see(r"ornek\.com", 10)


@step("Seçili metinle arama")
def process_text():
    sh(f"am start -W -n {s.ACT} -a android.intent.action.PROCESS_TEXT -t text/plain --es android.intent.extra.PROCESS_TEXT '10.0.2.2:8099/ikinci.html'")
    time.sleep(2)
    s.allow_if_asked()
    see(r"Buraya bağlantıyla.*", 30)


@step("Ana ekran arama çubuğu")
def widget():
    menu(r"Ayarlar")
    tap(r"Arama ve bağlantılar", scroll=4)
    tap(r"Ana ekrana arama çubuğu ekle", scroll=6, wait=4)
    shot("parcacik-onizleme")
    tap(r"(Add to home screen|Add automatically|Add|Ana ekrana ekle|Otomatik olarak ekle|Ekle)", wait=3)
    key("KEYCODE_HOME")
    time.sleep(3)
    for _ in range(3):
        if find(r"Ara veya adres gir", 2):
            break
        sh(f"input swipe {int(s.W * 0.85)} {int(s.H * 0.5)} {int(s.W * 0.15)} {int(s.H * 0.5)} 250")
    shot("parcacik")
    tap(r"Ara veya adres gir", wait=3)
    if not typed() and PKG not in sh("dumpsys activity activities | grep -E 'ResumedActivity' | head -2"):
        raise Missing("arama açılmadı")


@step("Yedek oluşturma")
def backup():
    menu(r"Ayarlar")
    tap(r"Yedek ve eşitleme", scroll=6)
    tap(r"Yedek oluştur", scroll=8)
    fill_fields("yedekparola", 2)
    shot("yedek")
    tap(r"Kaydedilecek yeri seç", wait=4)
    tap(r"(SAVE|Save|Kaydet|KAYDET)", wait=6)
    if ".gt" not in (files := sh("ls /sdcard/Download /sdcard/Documents")) and "edek" not in files:
        raise Missing(f"yedek dosyası yok: {files}")


@step("Eklentiler ve reklam engelleyici")
def extensions():
    menu(r"Eklentiler", 3)
    see(r"Eklentileri şimdi güncelle", 40)


@step("Reklam engelleme çalışıyor mu", False)
def adblock():
    open_url("https://adblock-tester.com/", r"Menü")
    time.sleep(20)
    shot("reklam-testi")
    return str([t for t in s.texts() if re.search(r"\d+ (points|out)", t)][:3])


@step("Çeviri penceresi")
def translate():
    open_url("https://example.com/", r"Menü")
    time.sleep(4)
    menu(r"Çevir", 3)
    see(r"(Sayfayı çevir|Bu cihaz sayfa çevirisini desteklemiyor\.)")


@step("QR tarayıcı")
def qr():
    start(action="SCAN_QR")
    time.sleep(4)


@step("Rehber")
def guide():
    menu(r"Rehber")
    see(r"Neler yapabilirsiniz\?")


@step("Sorun bildir")
def report():
    menu(r"Sorun bildir")
    see(r"Ne ile ilgili\?")
    tap(r"Önizle", scroll=6)
    see(r"Gönderilecek metin")


@step("Yazdır, PDF, ekran görüntüsü, yükle", False)
def page_tools():
    for item in ("Yazdır", "PDF kaydet", "Ekran görüntüsü", "Bağlantıyı kopyala", "Uygulamayı yükle"):
        open_url(f"{SITE}/ikinci.html", r"Buraya bağlantıyla.*")
        menu(re.escape(item), 5)
        shot("arac-" + item.lower().split()[0].translate(str.maketrans("çğıöşü", "cgiosu")))
        home()


@step("Menüyü düzenleme")
def menu_edit():
    tap(r"Menü")
    tap(r"Menüyü düzenle", scroll=3)
    see(r"Ana menüye ekle", 8)


@step("Dış uygulamadan zararlı adres", False)
def hostile_intents():
    for url in ("javascript:alert(1)", "file:///data/data/x", "about:config", "intent://x#Intent;end", "content://x/y", "http://", "https://\u0131stanbul.example/%zz"):
        start(url=url)
        time.sleep(1)
        if not s.pid():
            raise RuntimeError(f"uygulama kapandı: {url}")
    sh(f"am start -n {s.ACT} -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'about:config'")
    time.sleep(2)
    sh(f"am start -n {s.ACT} -a android.intent.action.WEB_SEARCH --es query 'hava durumu'")
    time.sleep(3)


@step("VPN: sunucu ekle, bağlan, çıkışı doğrula")
def vpn():
    core = os.environ.get("VPN_APK")
    if core and os.path.exists(core):
        say(s.run("adb", "install", core, timeout=200).strip())
    # Bağlantı bir sayfadan kopyalanır: yazılsaydı emülatörün klavye düzeni işaretleri değiştirebiliyor.
    open_url(f"{SITE}/vpn.html", r"VPN Sayfası")
    tap(r"Kopyala", wait=2)
    start(action="OPEN_VPN")
    time.sleep(2)
    shot("vpn-bos")
    tap(r"Sunucu ekle")
    shot("vpn-ekle")
    tap(r"Kopyaladığım bağlantıyı ekle", wait=2)
    shot("vpn-bulundu")
    see(r"Deneme", 5)
    tap(r"Ekle ve bağlan", wait=5)
    see(r"Bağlı.*", 40)
    shot("vpn-bagli")
    home()
    mark = os.path.getsize("ss.log") if os.path.exists("ss.log") else 0
    open_url("https://example.com/?vpn", r"Menü")
    time.sleep(8)
    through = open("ss.log").read()[mark:] if os.path.exists("ss.log") else ""
    ok = "example.com" in through
    if not ok:
        print(open("ss.log").read()[-3000:] if os.path.exists("ss.log") else "ss.log yok", flush=True)
        start(action="OPEN_VPN")
        tap(r"Günlük")
        say(str(s.texts())[:4000])
        shot("vpn-gunluk")
        home()
    start(action="OPEN_VPN")
    tap(r"(Bağlantıyı kes|VPN.*kapat.*)", wait=3)
    see(r"VPN kapalı", 10)
    if not ok:
        raise RuntimeError(f"trafik sunucudan geçmedi: {through[-600:]}")
    return "trafik sunucudan geçti"


def top():
    return sh("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity|ResumedActivity:' | head -3")


def wait_top(pattern, timeout):
    end = time.time() + timeout
    while time.time() < end:
        if re.search(pattern, top()):
            return
        time.sleep(1)
    raise Missing(f"ön ekran {pattern} değil: {top()[:300]}")


@step("Uygulama bağlantısı: sorar ve açar")
def app_link():
    open_url(f"{SITE}/baglanti.html", r"Bağlantı Sayfası")
    tap(r"Videoya git")
    see(r".*(uygulamasında|Uygulamada) açılsın mı\?", 10)
    shot("uygulama-sorusu")
    tap(r"Tarayıcıda kal")
    time.sleep(8)
    shot("tarayicida-kal")
    if "MainActivity" not in top():
        raise Missing("tarayıcıda kalınmadı: " + top()[:200])


@step("Uygulama yoksa yedek sayfa ve mağaza")
def app_link_fallback():
    open_url(f"{SITE}/baglanti.html", r"Bağlantı Sayfası")
    tap(r"Yedekli niyet", wait=4)
    shot("yedekli-niyet")
    say("  " + str(s.texts())[:400])
    home()
    open_url(f"{SITE}/baglanti.html", r"Bağlantı Sayfası")
    tap(r"Magaza", wait=6)
    say("  " + str(s.texts())[:400] + top()[:200])


@step("Sahte adres uyarısı")
def fake_link():
    open_url(f"{SITE}/baglanti.html", r"Bağlantı Sayfası")
    tap(r"Sahte adres")
    see(r"Bu bağlantı güvenli görünmüyor", 10)
    shot("sahte-adres")
    tap(r"Yine de aç")
    see(r"Buraya bağlantıyla gelindi\.", 20)


@step("Tehlikeli site sayfası")
def danger_page():
    open_url(f"{SITE}/baglanti.html", r"Bağlantı Sayfası")
    tap(r"Tuzak", wait=10)
    shot("tehlikeli-site")
    say("  " + str(s.texts())[:600])
    tap(r"(Ayrıntı.*|Gelişmiş.*)")
    tap(r"Yine de aç", scroll=2, wait=8)
    shot("tehlikeli-site-devam")
    say("  " + str(s.texts())[:600])


@step("Uygulama dosyası uyarısı")
def risky_file():
    open_url(f"{SITE}/baglanti.html", r"Bağlantı Sayfası")
    tap(r"Fatura")
    see(r"Dikkat: bu dosya riskli", 15)


@step("Reflex ekranı")
def reflex():
    menu(r"Reflex.*", 4)
    see(r"Korunuyorsunuz|Reflex .*(güçte|açık|kapalı)", 8)
    shot("reflex-ust")
    swipe(0.8, 0.3)


@step("Reflex: bölüm gizleme")
def hide_part():
    open_url(f"{SITE}/filtre.html", r"Tanıtım bir")
    see(r"ölçüm yüklendi")
    menu(r"Bölüm gizle", 1)
    see(r"Gizlenecek bölüme dokunun")
    shot("secici-bos")
    tap(r"Asıl yazı")
    see(r"1 bölüm seçildi", 6)
    see(r"Asıl yazı", 1)  # bağlantı açılmadı
    tap(r"Tanıtım bir")
    see(r"1 bölüm seçildi", 6)
    tap(r"Genişlet")
    see(r"Benzerlerini de seç \(2\)", 6)
    shot("secici-genis")
    tap(r"Benzerlerini de seç.*")
    see(r"2 bölüm seçildi", 6)
    tap(r"Önizle")
    gone(r"Tanıtım (bir|iki)")
    shot("secici-onizleme")
    tap(r"Gizle", wait=0.5)
    shot("secici-kaydedildi")
    time.sleep(1)
    gone(r"Tanıtım (bir|iki)", 5)
    open_url(f"{SITE}/ikinci.html", r"Buraya bağlantıyla.*")
    open_url(f"{SITE}/filtre.html", r"Asıl yazı")
    time.sleep(2)
    gone(r"Tanıtım (bir|iki)", 2)
    shot("filtre-yeniden-acilis")


@step("Reflex: filtre listesi ve istek engelleme")
def my_filters():
    menu(r"Reflex.*", 4)
    tap(r"Filtrelerim", scroll=3)
    see(r"Bölüm gizli", 8)
    shot("filtrelerim")
    tap(r"Filtre ekle")
    tap(r"\|\|reklam\.example\^", 4)
    type_text("10.0.2.2")
    see(r".*Yazım tanınmadı", 5)
    shot("filtre-hatali")
    for _ in range(12):
        key("KEYCODE_DEL")
    line = "||10.0.2.2^8099/olcum.js"
    type_text(line)
    shot("filtre-ekle")
    if not find(re.escape(line), 3):
        raise Missing(f"yazı farklı: {s.texts()}")
    tap(r"Ekle")
    see(r"Engelli", 6)
    shot("filtrelerim-iki")
    home()
    open_url(f"{SITE}/filtre.html", r"Asıl yazı")
    see(r"ölçüm engellendi", 12)
    # Silince bölüm açık sayfaya hemen geri döner.
    menu(r"Reflex.*", 4)
    tap(r"Filtrelerim", scroll=3)
    see(r"Bölüm gizli", 8)
    tap(r"Sil", 5)
    tap(r"Sil", 5)
    see(r"Henüz filtre yok.*", 8)
    home()
    open_url(f"{SITE}/filtre.html", r"Tanıtım bir")
    see(r"ölçüm yüklendi", 12)


@step("Reflex: gizli sekmede bölüm gizleme")
def hide_part_private():
    root()
    private_page()
    menu(r"Bölüm gizle", 1)
    tap(r"Buraya bağlantıyla.*")
    see(r"1 bölüm seçildi", 6)
    tap(r"Gizle", wait=0.5)
    see(r"Gizli sekmeler kapanana kadar gizlendi", 5)
    gone(r"Buraya bağlantıyla.*", 5)
    time.sleep(2)
    if leak := sh(f"grep -rl '10.0.2.2##body' /data/data/{PKG}/shared_prefs /data/data/{PKG}/databases").strip():
        raise Missing(f"gizli sekmenin filtresi diske yazıldı: {leak}")


@step("Reflex: koruma düzeyleri")
def reflex_levels():
    menu(r"Reflex.*", 4)
    see(r"Koruma düzeyi", 8)
    shot("duzey-dengeli")
    tap(r"En üst")
    see(r"Sizi tanımak en zor hale gelir.*", 5)
    shot("duzey-en-ust")
    home()
    for url, title in ((f"{SITE}/filtre.html", r"Asıl yazı"), ("https://tr.wikipedia.org/wiki/Ankara", r"Menü")):
        open_url(url, title)
        time.sleep(4)
        shot("duzey-" + ("yerel" if "10.0" in url else "vikipedi"))


def private_open(url):
    """Yeni gizli sekmede adres açar; yavaş emülatör harf atlayabildiği için yazı denetlenir."""
    start(action="NEW_PRIVATE_TAB")
    see(r"Gizli arama yap veya adres gir", 25)
    time.sleep(2)
    for _ in range(5):
        for i in range(0, len(url), 9):
            type_text(url[i:i + 9])
        time.sleep(1)
        field = [n.text for n in s.nodes() if n.cls == "EditText"]
        if field and field[0] == url:
            break
        say(f"  yazılan: {field}")
        if find(r"Temizle", 1):
            tap(r"Temizle", 2)
    key("KEYCODE_ENTER")


def leaks():
    path = os.path.join(os.environ["SITE_KOK"], "sizinti.log")
    return open(path).read().split() if os.path.exists(path) else []


def listen(name):
    """Telefondan çıkan bütün trafiği dosyaya yazar."""
    subprocess.Popen(["adb", "shell", f"tcpdump -i any -n -s 0 -w /data/local/tmp/{name}.pcap 'not host 127.0.0.1' >/dev/null 2>&1"])
    time.sleep(2)


def heard(name):
    sh("pkill -INT tcpdump")
    time.sleep(2)
    size = sh(f"stat -c %s /data/local/tmp/{name}.pcap").strip()
    def count(what):
        return int(sh(f"grep -a -o -i '{what}' /data/local/tmp/{name}.pcap | wc -l").strip() or 0)
    udp = sh(f"tcpdump -n -r /data/local/tmp/{name}.pcap 'udp and not port 53 and not port 443 and not port 5353 and not port 123 and not port 67 and not port 68' 2>/dev/null | head -8").strip()
    dns = sh(f"tcpdump -n -r /data/local/tmp/{name}.pcap 'port 53' 2>/dev/null | grep -oE '(A|AAAA|HTTPS|Type65)\\? [^ ]+' | sort | uniq -c | sort -rn | head -14").strip()
    pcap = count
    count = lambda what: pcap(what) + dns.count(what)
    say(f"  dinleme {name}: {size} bayt\n  DNS: {dns}\n  başka UDP: {udp or 'yok'}")
    return count, udp


tor_ready = False


def need_tor():
    """Tor açılmadıysa sızıntı adımları anlamsızdır: koruma kapalıyken her bağlantı doğrudandır."""
    if not tor_ready:
        raise Missing("denenmedi: Tor açılamadı")


def private_home():
    """Yeni gizli sekme açar, arama alanını kapatıp gizli ana sayfayı gösterir."""
    start(action="NEW_PRIVATE_TAB")
    see(r"Gizli arama yap veya adres gir", 25)
    time.sleep(2)
    for _ in range(4):
        if find(r"Gizli sekmelerde Tor", 2):
            return
        if find(r"Sekmeler: \d+", 1):
            swipe(0.7, 0.35)
        elif arrow := find(r"Geri", 1):  # klavye açıkken geri tuşu Android 14'te yutuluyor
            click(*arrow.center)
        else:
            back()
        time.sleep(2)


@step("Tor: açma ve bağlanma")
def tor_on():
    global tor_ready
    root()
    menu(r"Ayarlar")
    tap(r"Gizli sekmeler", scroll=4)
    tap(r"Gizli sekmelerde ekran görüntüsünü engelle", scroll=30)
    home()
    private_home()
    tap(r"Gizli sekmelerde Tor", 10)
    if find(r"Tor açılsın mı\?", 3):
        tap(r"Sekmeleri kapat ve sürdür")
        private_home()
    shot("tor-baglaniyor")
    began = time.time()
    see(r"Tor bağlı.*", 150)
    shot("tor-bagli")
    tor_ready = True
    return f"{int(time.time() - began)} sn"


@step("Tor: gizli sekme Tor'dan, normal sekme doğrudan")
def tor_check():
    need_tor()
    s.killing = True
    listen("gizli")
    private_open("check.torproject.org")
    see(r"Congratulations.*", 90)
    shot("tor-sinama-gizli")
    count, udp = heard("gizli")
    if n := count("check.torproject.org"):
        raise Missing(f"gizli sekmenin site adı Tor dışında göründü ({n})")
    listen("normal")
    open_url("https://check.torproject.org/", r"Sorry.*", 60)
    shot("tor-sinama-normal")
    count, _ = heard("normal")
    if not count("check.torproject.org"):
        raise Missing("dinleme çalışmıyor: normal sekmenin adı görünmedi")


@step("Tor: WebRTC ve ad sızıntısı")
def tor_webrtc():
    need_tor()
    listen("webrtc")
    private_open("browserleaks.com/webrtc")
    see(r".*WebRTC Leak.*", 90)
    time.sleep(12)
    swipe(0.7, 0.4)
    shot("tor-webrtc")
    say(f"  sayfa: {[t[:60] for t in s.texts()][:40]}")
    count, udp = heard("webrtc")
    if n := count("browserleaks"):
        raise Missing(f"site adı Tor dışında göründü ({n})")
    if udp:
        raise Missing(f"WebRTC Tor dışına UDP gönderdi: {udp[:200]}")


@step("Tor: yerel adres ve yeni devre")
def tor_circuit():
    need_tor()
    before = len(leaks())
    private_open("10.0.2.2:8099/sizinti.html")
    time.sleep(12)
    shot("tor-yerel-adres")
    if len(leaks()) > before:
        raise Missing(f"gizli sekme doğrudan bağlandı: {leaks()[before:]}")
    private_open("check.torproject.org")
    see(r"Congratulations.*", 90)
    old = [t for t in s.texts() if re.search(r"\d+\.\d+\.\d+\.\d+", t)]
    menu(r"Yeni Tor devresi", 6)
    time.sleep(8)
    see(r"Congratulations.*", 90)
    say(f"  çıkış: {old} → {[t for t in s.texts() if re.search(r'[0-9]+[.][0-9]+[.][0-9]+[.][0-9]+', t)]}")


@step("Tor: soğuk açılışta sızıntı")
def tor_cold():
    need_tor()
    s.killing = True
    before = len(leaks())
    for i in range(2):
        key("KEYCODE_HOME")
        time.sleep(2)
        sh(f"kill -9 {s.pid()}")
        time.sleep(1)
        start(action="NEW_PRIVATE_TAB")
        for _ in range(40):
            if find(r"Gizli arama yap veya adres gir", 0):
                break
        for part in ("10.0.2.2:", "8099/", "sizinti", ".html"):
            type_text(part)
        key("KEYCODE_ENTER")
        time.sleep(1)
        say(f"  bekleme ekranı: {bool(find(r'.*(bağlanılıyor|Sayfa, bağlantı).*', 0))}")
        shot(f"tor-soguk-{i}")
        time.sleep(15)
        if len(leaks()) > before:
            raise Missing(f"açılışta gizli sekme doğrudan bağlandı: {leaks()[before:]}")
    open_url(f"{SITE}/sizinti.html", r"Doğrudan bağlanıldı")  # normal sekme çalışıyor, sayaç da
    if len(leaks()) == before:
        raise Missing("sayaç çalışmıyor")


@step("Tor: Snowflake köprüsü")
def tor_bridge():
    need_tor()
    menu(r"Ayarlar")
    tap(r"Gizli sekmeler", scroll=4)
    tap(r"Tor'a bağlanma yolu", scroll=30)
    tap(r"Snowflake köprüsü")
    began = time.time()
    home()
    private_open("check.torproject.org")
    time.sleep(1)
    shot("tor-bekleme")
    see(r"Congratulations.*", 200)
    took = int(time.time() - began)
    private_home()
    see(r"Tor bağlı \(köprüyle\)", 10)
    shot("tor-kopru")
    return f"{took} sn"


@step("Tor: kapatma")
def tor_off():
    need_tor()
    private_open("check.torproject.org")  # açık bir gizli sayfa varken onay sorulmalı
    see(r"Congratulations.*", 90)
    private_home()
    tap(r"Gizli sekmelerde Tor", 10)
    see(r"Tor kapatılsın mı\?", 6)
    shot("tor-kapatma")
    tap(r"Sekmeleri kapat ve sürdür")
    time.sleep(3)
    before = len(leaks())
    if sh("pidof com.gtarayici.browser.debug:tor").strip():
        raise Missing("Tor kapanmadı")
    home()
    private_open("10.0.2.2:8099/sizinti.html")
    see(r"Doğrudan bağlanıldı", 30)
    if len(leaks()) == before:
        raise Missing("Tor kapandığı halde sayfa açılmadı")


@step("Oynatıcı ayarı")
def player_setting():
    menu(r"Ayarlar")
    tap(r"Ayarlarda ara")
    for _ in range(4):  # yavaş emülatör bir harfi iki kez yazabiliyor
        type_text("oynat")
        if find(r"G Oynatıcı", 5):
            break
        tap(r"Temizle", 3)
    shot("oynatici-arama")
    tap(r"G Oynatıcı", wait=2)
    if not find(r"Videoları doğrudan oynatıcıda aç", 3):
        tap(r"G Oynatıcı", wait=2)
    see(r"Videoları doğrudan oynatıcıda aç", 5)


def root():
    s.run("adb", "root")
    time.sleep(3)
    sh("setenforce 0; settings put secure immersive_mode_confirmations confirmed")


def pinned():
    return "pinned" in sh("dumpsys activity activities | grep -iE 'windowingMode=pinned' | head -3")


def sounding():
    return "state:started" in sh("dumpsys audio | grep -E 'state:started' | head -3")


def watch(page, title):
    """Sayfadaki video başlatılır; düğmeye dokunmadan oynatıcı açılmalı, sayfa küçük pencereye geçmemeli."""
    root()
    open_url(f"{SITE}/{page}", title)
    time.sleep(2)
    tap(r"Oynat", wait=0)
    wait_top(r"PlayerActivity", 25)
    shot("oynatici-acilis-" + page)
    for _ in range(5):
        if pinned():
            raise Missing("sayfanın oynatıcısı küçük pencereye geçti")
        time.sleep(1)
    shot("oynatici-" + page)
    if not sounding():
        raise Missing("oynatıcı ses vermiyor")
    s.click(s.W * 0.5, s.H * 0.3)  # denetimleri göster
    time.sleep(1)
    shot("oynatici-denetim-" + page)


def paused():
    """Duraklatır: denetimler o zaman gizlenmez, düğmelere adlarıyla dokunulabilir."""
    for _ in range(4):
        time.sleep(5)  # açık denetimler gizlensin
        if find(r"Duraklat", 0) is None and find(r"Oynat", 0):
            return
        sh(f"input tap {s.W // 2} {int(s.H * .3)}; sleep 1; input tap {s.W // 2} {s.H // 2}")
        if find(r"Oynat", 6):
            return
    raise Missing("duraklatılamadı")


def drag(name, x1, y1, x2, y2):
    """Kesintisiz sürükleme; ortasında ekran görüntüsü alınır (ağır emülatörde bekleyen parmak basılı tutma sayılır)."""
    import threading
    move = threading.Thread(target=sh, args=(f"input swipe {int(x1)} {int(y1)} {int(x2)} {int(y2)} 4000",))
    move.start()
    time.sleep(2.2)
    shot(name)
    move.join()
    time.sleep(1)


def finger(name, moves, wait=1.2):
    """Parmağı kaldırmadan sürükler; ortasında ekran görüntüsü alır."""
    (x, y), rest = moves[0], moves[1:]
    sh(f"input motionevent DOWN {int(x)} {int(y)}")
    time.sleep(wait)
    shot(name + "-basili")
    for x, y in rest:
        sh(f"input motionevent MOVE {int(x)} {int(y)}")
        time.sleep(0.3)
    time.sleep(0.5)
    shot(name + "-kaydirinca")
    sh(f"input motionevent UP {int(x)} {int(y)}")
    time.sleep(1)


@step("Oynatıcı: hareketler, panel, konuşmayı öne çıkarma")
def player_controls():
    watch("uzun.html", r"Uzun Video")
    time.sleep(5)
    w, h = s.W, s.H
    finger("hiz", [(w * .5, h * .5), (w * .6, h * .5), (w * .7, h * .5), (w * .8, h * .5)])
    finger("hiz-sola", [(w * .5, h * .5), (w * .4, h * .5), (w * .3, h * .5)])
    drag("ses", w * .8, h * .7, w * .8, h * .1)
    drag("parlaklik", w * .2, h * .3, w * .2, h * .6)
    drag("sar", w * .2, h * .55, w * .8, h * .55)
    sh(";".join(f"input tap {int(w * .85)} {int(h * .5)}" for _ in range(3)))
    shot("cift-dokunma")
    paused()
    shot("denetimler")
    tap(r"Oynatıcı ayarları", 5)
    shot("panel-ana")
    tap(r"Oynatma hızı", 5)
    shot("panel-hiz")
    back()
    tap(r"Ses", 5)
    shot("panel-ses")
    tap(r"Yalnız konuşma", 5)
    time.sleep(2)
    back(2)
    tap(r"Oynat", 5)
    time.sleep(8)
    shot("yalniz-konusma")
    if not sounding():
        raise Missing("konuşma ayıklanırken ses kesildi")
    paused()
    tap(r"Konuşmayı öne çıkar", 5)
    shot("panel-ses-sonra")
    if find(r"(Telefon bu işleme yetişemediği|Bu videonun ses biçiminde).*", 0):
        say("  not: ayıklama kullanılamadı")
    tap(r"Kapalı", 3)
    back()
    sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1")
    time.sleep(4)
    shot("denetimler-yatay")
    tap(r"Oynatıcı ayarları", 5)
    shot("panel-yatay")
    back(2)
    sh("settings put system user_rotation 0")
    time.sleep(3)


@step("Dosya oynatıcısı: indirilen video")
def player_local():
    open_url(f"{SITE}/korumali.html", r"Korumalı Video")
    tap(r"Oynat", wait=6)
    if "PlayerActivity" in top():
        back()
        time.sleep(3)
    menu(r"Videoyu indir", 3)
    see(r".*WEBM.*", 10)
    tap(r"İndir")
    time.sleep(10)
    start(action="OPEN_DOWNLOADS")
    tap(r"Korumal.*", 15, wait=5)
    if (n := find(r"(Aç|Oynat)", 1)) and not find(r"Oynatıcı ayarları", 0):
        click(*n.center)
        time.sleep(4)
    shot("dosya-oynatici")
    paused()
    shot("dosya-oynatici-denetim")
    see(r"Oynatma konumu", 3)
    tap(r"Oynatıcı ayarları", 3)
    shot("dosya-oynatici-panel")
    back(2)


@step("Oynatıcı: kendiliğinden açılma, dosya, küçük pencere")
def player_file():
    watch("uzun.html", r"Uzun Video")
    paused()
    tap(r"Altyazı ve ses", 10)
    time.sleep(4)
    shot("oynatici-altyazi")
    see(r"Altyazı: Türkçe", 15)
    tap(r"Büyük", 5)
    tap(r"Altyazı kapalı", 15)
    time.sleep(1)
    shot("oynatici-altyazi-kapali")
    back()
    tap(r"Oynat", 5)
    time.sleep(2)
    key("KEYCODE_HOME")
    time.sleep(4)
    shot("oynatici-pip")
    if not pinned():
        raise Missing("küçük pencere açılmadı")
    start()
    time.sleep(3)
    shot("oynatici-pip-tarayici")
    open_url(f"{SITE}/yayin.html", r"Uzun Yayın")


@step("Oynatıcı: yayın, yatay ekran, kapatınca sayfa duraklar, menüden açma")
def player_stream():
    watch("yayin.html", r"Uzun Yayın")
    sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1")
    time.sleep(4)
    s.click(s.H * 0.5, s.W * 0.25)
    time.sleep(1)
    shot("oynatici-yatay")
    sh("settings put system user_rotation 0")
    time.sleep(3)
    back()
    wait_top(r"MainActivity", 10)
    see(r"Uzun Yayın", 15)
    time.sleep(4)
    shot("oynatici-kapandi")
    if "PlayerActivity" in top():
        raise Missing("kapatılan video yeniden açıldı")
    if pinned() or sounding():
        raise Missing("sayfa kendi kendine oynamayı sürdürdü")
    if find(r"(Videoyu indir|Oynatıcıda aç)", 2):
        raise Missing("sayfanın üstünde düğme var")
    menu(r"Oynatıcıda aç", 3)
    wait_top(r"PlayerActivity", 20)
    time.sleep(3)
    shot("oynatici-menuden")
    back()


@step("Oynatıcı: ekran kapanınca ses sürer")
def player_background():
    watch("uzun.html", r"Uzun Video")
    key("KEYCODE_SLEEP")
    time.sleep(6)
    playing_dark = sounding()
    say("  bildirim: " + sh("dumpsys notification --noredact | grep -E 'pkg=com.gtarayici' | head -3")[:300])
    key("KEYCODE_WAKEUP")
    sh("wm dismiss-keyguard")
    time.sleep(3)
    shot("oynatici-uyaninca")
    say("  üstte: " + top()[:200])
    back()
    if not playing_dark:
        raise Missing("ekran kapanınca ses kesildi")


@step("Oynatıcı: YouTube (ağ izin verirse)")
def player_youtube():
    open_url("https://m.youtube.com/watch?v=aqz-KE-bpKQ", r".*")
    for n in range(4):
        time.sleep(4)
        shot(f"youtube-{n}")
        say("  üstte: " + top()[:160].strip())
    if pinned():
        raise Missing("sayfanın oynatıcısı küçük pencereye geçti")
    if "PlayerActivity" in top():
        back()
        time.sleep(3)
        shot("youtube-kapandi")


@step("Web uygulaması: asistan")
def assistant():
    root()
    app = f"{SITE}/uzun.html"
    launch = f"am start -W -n {PKG}/com.gtarayici.browser.webapp.WebAppActivity -a mozilla.components.feature.pwa.VIEW_PWA -d {app}"
    # Test sitesi https olmadığı için yüklenemez; uygulamanın kaydı elle eklenir.
    sh(launch)
    time.sleep(4)
    manifest = json.dumps({"name": "Deneme", "start_url": app, "display": "standalone", "scope": SITE + "/"})
    db = sh(f"find /data/data/{PKG}/databases -name '*manifest*' ! -name '*-wal' ! -name '*-shm'").split()
    say("  kayıt: " + str(db))
    sh(f"am force-stop {PKG}")
    with open("/tmp/m.sql", "w") as f:
        f.write(f"INSERT OR REPLACE INTO manifests VALUES('{manifest}','{app}','{SITE}/',0,1,1,1);")
    s.run("adb", "push", "/tmp/m.sql", "/data/local/tmp/m.sql")
    say("  " + sh(f"sqlite3 {db[0]} < /data/local/tmp/m.sql; chown $(stat -c %u:%g {db[0]}) {db[0]}*"))
    sh(launch)
    time.sleep(8)
    wait_top(r"WebAppActivity", 10)
    shot("webapp")
    tap(r"Sayfa asistanını aç", 10, wait=3)
    shot("webapp-asistan")
    say("  " + str(s.texts())[:500])
    see(r"Bu sayfada video var", 5)
    see(r"PDF kaydet", 5)
    swipe(0.8, 0.3)
    shot("webapp-asistan-alt")
    tap(r"PDF kaydet", wait=5)
    shot("webapp-pdf")
    tap(r"İndir", 10, wait=4)
    shot("webapp-pdf-indi")
    tap(r"Sayfa asistanını aç", 10, wait=3)
    tap(r"İndir", 5, wait=5)
    shot("webapp-video-indir")
    back()
    time.sleep(2)
    tap(r"Oynat", wait=0)
    wait_top(r"PlayerActivity", 20)
    time.sleep(3)
    shot("webapp-oynatici")
    back()
    time.sleep(3)
    wait_top(r"WebAppActivity", 10)


@step("Donma: videosuz sayfaya dönüş")
def freeze_plain():
    open_url(f"{SITE}/index.html", r"Deneme Sitesi")
    for _ in range(2):
        key("KEYCODE_HOME")
        time.sleep(3)
        start()
        time.sleep(12)


@step("Donma: oynatıcıdan sayfaya dönüş")
def freeze_player():
    for page, title in (("uzun.html", r"Uzun Video"), ("yayin.html", r"Uzun Yayın"), ("uzun.html", r"Uzun Video")):
        watch(page, title)
        time.sleep(5)
        back()
        wait_top(r"MainActivity", 20)
        time.sleep(14)


def pulls():
    """Uygulamanın çekme kaydı (GT-yenile); okununca silinir."""
    out = [line.split(": ", 1)[-1].strip() for line in sh("logcat -d -s GT-yenile:I").splitlines() if "GT-yenile" in line]
    sh("logcat -b main -c")
    return out


def film(name, action, seconds=5):
    """Kısa ekran kaydından kareler: geçişin nereden başladığı görülür."""
    import subprocess, threading
    out = f"{s.OUT}/{name}"
    rec = threading.Thread(target=sh, args=(f"screenrecord --bit-rate 12000000 --time-limit {seconds} /sdcard/{name}.mp4", 30))
    rec.start()
    time.sleep(1)
    action()
    rec.join()
    s.run("adb", "pull", f"/sdcard/{name}.mp4", out + ".mp4")
    # Yalnız değişen kareler, dokuz karelik tek resim.
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", out + ".mp4", "-vf",
                    "mpdecimate=hi=2000:lo=800:frac=0.02,scale=200:-1,tile=10x1", "-frames:v", "1", out + ".jpg"], capture_output=True)
    if os.path.exists(out + ".jpg"):
        print(f"==GORUNTU {name}==\n{base64.b64encode(open(out + '.jpg', 'rb').read()).decode()}\n==BITTI {name}==", flush=True)


@step("Kısa video akışı: ileri, geri, çubuk")
def short_feed():
    open_url(f"{SITE}/akis-dikey.html", r"Video 1 · açılış 1")
    see(r"Menü", 5)
    swipe(0.7, 0.3, 200)
    see(r"Video 2 · açılış 1", 8)
    swipe(0.7, 0.3, 200)
    see(r"Video 3 · açılış 1", 8)
    time.sleep(1)
    shot("akis-cubuk-gizli")
    if find(r"Menü", 0):
        raise Missing("akışta çubuk gizlenmedi")
    # Yavaş ve hızlı geri kaydırma: önceki video gelir, sayfa yenilenmez.
    swipe(0.3, 0.75, 700)
    say(f"  geri: {pulls()} · {s.texts()[:3]}")
    see(r"Video 2 · açılış 1", 8)
    swipe(0.3, 0.7, 200)
    see(r"Video 1 · açılış 1", 8)
    if find(r"Menü", 0):
        raise Missing("geri gidince çubuk açıldı")
    handle = find(r"(Adres çubuğunu göster|.*çubu.*göster.*)", 2)
    say(f"  tutamak: {handle and handle.center} / {s.H}")
    tap(r"(Adres çubuğunu göster|.*çubu.*göster.*)", 5)
    see(r"Menü", 5)
    shot("akis-cubuk-acik")
    open_url(f"{SITE}/ikinci.html", r"Buraya bağlantıyla.*")
    see(r"Menü", 5)


@step("Çekerek yenileme yalnız istenince")
def pull_refresh():
    for path, title in (("yenile-kisa.html", "Kısa Sayfa"), ("yenile-uzun.html", "Uzun Sayfa")):
        open_url(f"{SITE}/{path}", title)
        n = see(r"açılış \d+", 10)
        first = int(re.search(r"\d+", n.text or n.desc)[0])
        time.sleep(1)
        pulls()
        for what, cmd in (
            ("fiske", f"input swipe {s.W // 2} {int(s.H * .3)} {s.W // 2} {int(s.H * .65)} 60"),
            ("kısa çekiş", f"input swipe {s.W // 2} {int(s.H * .25)} {s.W // 2} {int(s.H * .33)} 500"),
            ("çapraz", f"input swipe {int(s.W * .15)} {int(s.H * .3)} {int(s.W * .9)} {int(s.H * .5)} 500"),
        ):
            sh(cmd)
            time.sleep(2)
            trace = pulls()
            say(f"  {what}: {trace}")
            # Yavaş emülatörde fiske uzayabilir; o zaman gerçekten uzun bir çekiştir ve sayılmaz.
            slow = any(int(m[1]) >= 260 for t in trace if (m := re.search(r"bırakıldı: (\d+) ms", t)))
            if what == "fiske" and slow:
                first = int(re.search(r"\d+", next(t for t in s.texts() if t.startswith("açılış")))[0])
                continue
            see(f"açılış {first}", 5)
        swipe(0.2, 0.75, 800)    # bilerek çekme
        see(f"açılış {first + 1}", 12)
        say(f"  bilerek: {pulls()}")
    # Uzun sayfada başa hızlı kaydırma yenilemez.
    swipe(0.8, 0.3, 200)
    swipe(0.3, 0.8, 120)
    sh(";".join(f"input swipe {s.W // 2} {int(s.H * .3)} {s.W // 2} {int(s.H * .8)} 120" for _ in range(4)))
    time.sleep(2)
    say(f"  art arda fiske: {pulls()}")
    see(f"açılış {first + 1}", 8)


@step("Geçiş animasyonları")
def motion():
    open_url(f"{SITE}/index.html", r"Deneme Sitesi")
    # Geçişler ağır çekimde: yavaş emülatör normal hızda yalnızca bir iki kare yakalıyor.
    sh("settings put global animator_duration_scale 6")
    x, y = see(r"Sekmeler: .*", 8).center
    film("gecis-sekmeler-ac", lambda: click(x, y))
    see(r"Yeni sekme.*", 8)
    film("gecis-sekmeler-geri", lambda: sh("input keyevent KEYCODE_BACK"))
    tap(r"Sekmeler: .*")
    time.sleep(4)
    shot("sekmeler")
    card = see(r"Deneme Sitesi", 8, ).center
    film("gecis-sekme-sec", lambda: click(*card))
    see(r"Menü", 8)
    x, y = see(r"10\.0\.2\.2.*", 8).center
    film("gecis-arama", lambda: click(x, y))
    sh("settings put global animator_duration_scale 1")
    back(2)


@step("Gerçek YouTube Shorts (ağ izin verirse)")
def real_shorts():
    open_url("https://m.youtube.com/shorts/")
    time.sleep(20)
    say(f"  başlangıç: {pulls()}")
    shot("shorts-0")
    # Kayıttaki sayfa özeti (adresin kendisi yazılmaz) geri gidince önceki değerine dönmelidir.
    seen = []
    for i, (what, a, b, ms, wait) in enumerate((("ileri", .7, .3, 200, 25), ("ileri", .7, .3, 200, 25), ("ileri", .7, .3, 200, 10),
                                                ("geri", .3, .7, 200, 15), ("geri", .3, .75, 500, 15)), 1):
        swipe(a, b, ms)
        time.sleep(wait)
        ids = re.findall(r"sayfa (\w+):", " ".join(pulls()))
        seen.append(ids[-1] if ids else "?")
        say(f"  {i} {what}: {seen[-1]}")
        shot(f"shorts-{i}-{what}")
    if seen[2] != "?" and len(set(seen[:3])) == 3 and seen[3:] != [seen[1], seen[0]]:
        raise Missing(f"önceki videoya dönmedi: {seen}")


@step("Shorts: çubuk gizleme kapalı ve açıkken karşılaştırma")
def shorts_compare():
    for state in ("kapali", "acik"):
        open_url(f"{SITE}/ikinci.html", r"Buraya bağlantıyla.*")
        menu(r"Ayarlar")
        tap(r"Gezinme ve sekmeler", scroll=4)
        tap(r"Kaydırınca adres çubuğunu gizle", scroll=4)
        shot(f"ayar-{state}")
        back(2)
        open_url("https://m.youtube.com/shorts/")
        time.sleep(15)
        click(s.W // 2, int(s.H * .45))
        time.sleep(6)
        shot(f"{state}-0")
        for i in (1, 2):
            swipe(0.7, 0.3, 200)
            time.sleep(15)
            shot(f"{state}-{i}")
        swipe(0.3, 0.7, 300)
        time.sleep(10)
        shot(f"{state}-3-geri")


PARTS = {
    "tor": [tor_on, tor_check, tor_webrtc, tor_circuit, tor_cold, tor_bridge, tor_off, find_in_page],
    "vpn": [vpn, find_in_page],
    "reflex": [reflex, hide_part, my_filters, hide_part_private, reflex_levels, find_in_page],
    "shorts": [real_shorts, shorts_compare],
    "hareket": [short_feed, pull_refresh, motion, real_shorts],
    "gizli": [toolbar, private, private_keep, short_feed],
    "donma": [player_setting, freeze_plain, freeze_player],
    "yenilik": [app_link, app_link_fallback, fake_link, danger_page, risky_file, reflex, player_setting, player_file, player_stream, player_background,
                player_youtube, assistant],
    "oynatici": [player_setting, player_controls, player_local, player_file, player_stream, player_background, player_youtube, assistant],
    "gezinme": [feed, address, suggestions, links, toolbar, find_in_page, desktop, bookmarks, history, reading, reader, read_aloud,
                site_info, permission, login, tabs, groups, profiles, private, rotate, accessibility, process_death, activity_death, offline],
    "dosya": [download, pause_resume, download_kill, book, text_file, page_files, detect_video, detect_stream, detect_dash, speed_file, speed_stream, pip, background_audio, vault],
    "haber": [feed],
    "hiz": [speed_file, speed_stream],
    "duraklat": [pause_resume, download_kill],
    "indirme": [download, detect_video, detect_stream, detect_dash],
    "yazma": [typing_speed],
    "adres": [completion, fast_typing, history_search, undo_after_leaving, process_text, widget, backup],
    "ayarlar": [settings, reflex_settings, theme, settings_search, backup, password],
    "araclar": [settings, reflex_settings, theme, settings_search, extensions, adblock, translate, qr, guide, report, page_tools, menu_edit, hostile_intents,
                backup, vpn, password, monkey],
}

if __name__ == "__main__":
    s.setup(sys.argv[1])
    onboarding()
    if sys.argv[2] not in ("gezinme", "haber") and find(r"Şimdi değil", 3):
        tap(r"Şimdi değil")
    for fn in PARTS[sys.argv[2]]:
        fn()
        if "\tdevice" not in s.run("adb", "devices"):
            s.say("emülatör kapandı; kalan adımlar denenemez")
            sys.exit(3)
    sys.exit(s.finish())
