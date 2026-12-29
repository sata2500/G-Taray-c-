"""Canlı emülatör testinin sürücüsü: ekranı okur, dokunur ve logcat'i anlık dinleyip hataları hemen günlüğe yazar."""
import base64, collections, os, re, subprocess, threading, time, traceback
import xml.etree.ElementTree as ET

PKG = "com.gtarayici.browser.debug"
ACT = f"{PKG}/com.gtarayici.browser.MainActivity"
SITE = "http://10.0.2.2:8099"
OUT = os.environ.get("CIKTI", "canli")
os.makedirs(OUT, exist_ok=True)
T0 = time.time()

step_name = "açılış"
results = []


def say(msg):
    print(f"[{time.time() - T0:6.0f}s] {msg}", flush=True)


def run(*cmd, timeout=60, binary=False):
    try:
        r = subprocess.run(cmd, capture_output=True, timeout=timeout)
        return r.stdout if binary else (r.stdout + r.stderr).decode(errors="replace")
    except subprocess.TimeoutExpired:
        return b"" if binary else ""


def sh(cmd, timeout=60):
    return run("adb", "shell", cmd, timeout=timeout)


# ---- logcat dinleyicisi ----
FATAL = re.compile(r"FATAL EXCEPTION|ANR in com\.gtarayici|Fatal signal|>>> com\.gtarayici|Process com\.gtarayici\.browser\.debug \(pid \d+\) has died|Input dispatching timed out|"
                   r"ForegroundService\w*Exception|JNI DETECTED ERROR|OutOfMemoryError")
JS = re.compile(r"(moz-extension|JavaScript Error|resource://android/assets)", re.I)


class Log:
    def __init__(self):
        self.counts = collections.Counter()
        self.first = {}
        self.strict = collections.Counter()
        self.fatal = []
        self.pids = {}
        self.file = open(f"{OUT}/logcat.txt", "w")
        self.trace = 0
        self.in_strict = False
        threading.Thread(target=self.follow_pids, daemon=True).start()
        threading.Thread(target=self.follow, daemon=True).start()

    def follow_pids(self):
        while True:
            for line in run("adb", "shell", "ps -A -o PID,NAME").splitlines():
                m = re.match(r"\s*(\d+)\s+(com\.gtarayici\S*)", line)
                if m:
                    self.pids[m[1]] = m[2]
            time.sleep(4)

    def follow(self):
        while True:
            p = subprocess.Popen(["adb", "logcat", "-v", "threadtime", "-T", "1"], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
            for raw in p.stdout:
                line = raw.decode(errors="replace").rstrip()
                self.file.write(line + "\n")
                try:
                    self.handle(line)
                except Exception as e:  # dinleyici hiçbir satırda durmamalı
                    say(f"dinleyici: {e}")
            time.sleep(1)

    def stall(self):
        """Arayüz takıldığı anda grafik sürecinin (ve uygulamanın) ne beklediği: iş parçacıklarının izi."""
        say(f"  takılma başladı [{step_name}]")
        # Önce grafik süreci: Gecko onu takılmadan ~10 sn sonra kapatır.
        for line in sorted(run("adb", "shell", "ps -A -o PID,NAME").splitlines(), key=lambda x: ":gpu" not in x):
            m = re.match(r"\s*(\d+)\s+(com\.gtarayici\S*)", line)
            if not m or not (m[2] == PKG or ":gpu" in m[2] or ":media" in m[2]):
                continue
            dump = run("adb", "shell", f"su 0 debuggerd -b {m[1]}", timeout=20)
            wanted = r'"(Renderer|Compositor|binder:\S*|\S*Codec\S*|\S*Surface\S*|\S*Video\S*)' if m[2] != PKG else r'"(\S*gtarayici\S*|\S*browser.debug|main|binder:\S*|RenderThread)'
            out = [f"  takılma izi: {m[2]} ({len(dump)} karakter)", "  iş parçacıkları: " + " ".join(re.findall(r'^"([^"]+)"', dump, re.M))[:900]]
            for block in re.split(r"\n\s*\n", dump):
                rows = block.strip().splitlines()
                # Yeni iş bekleyen binder iş parçacıkları atlanır.
                if rows and re.match(wanted, rows[0]) and "joinThreadPool" not in "".join(rows[:7]):
                    out += [re.sub(r"\(BuildId.*?\)|/apex/\S*/|/data/app/\S*/|/system/lib64/|/vendor/lib64/", "", x)[:230] for x in rows[:34]]
            say("\n".join(out))
            open(f"{OUT}/takilma-{int(time.time() - T0)}.txt", "w").write(dump)

    def handle(self, line):
        m = re.match(r"\S+ \S+\s+(\d+)\s+\d+ ([VDIWEF]) (.*?)\s*: (.*)", line)
        if not m:
            return
        pid, level, tag, msg = m.groups()
        if tag == "GT-takılma" and "Compositor" in msg:
            threading.Thread(target=self.stall, daemon=True).start()
            return
        ours = pid in self.pids or "com.gtarayici" in msg
        if FATAL.search(msg) and (ours or "gtarayici" in msg):
            if "debug:tor" in msg:  # Tor'un kendi süreci: yerel kodu kapanırken çökebiliyor, tarayıcı etkilenmez
                say(f"  Tor süreci çöktü [{step_name}] {msg[:200]}")
                return
            if killing and "has died" in msg:  # adım uygulamayı kendisi öldürüyor
                return
            self.fatal.append((step_name, line))
            self.trace = 45
            say(f"!!! [{step_name}] {line}")
            return
        if self.trace and tag in ("AndroidRuntime", "DEBUG") and "RuntimeInit" not in msg:
            self.trace -= 1
            print("    " + msg[:260], flush=True)
            return
        if tag == "StrictMode" and pid in self.pids:
            if "policy violation" in msg or "violation" in msg.lower() and not msg.lstrip().startswith("at "):
                self.head, self.in_strict = msg[:160], True
            elif self.in_strict and "at com.gtarayici" in msg:
                self.in_strict = False
                key = f"{self.head.split('~')[0]} ← {msg.strip()}"
                self.strict[key] += 1
                if self.strict[key] == 1:
                    say(f"  katı [{step_name}] {key}")
            return
        if ours and pid in self.pids and (level in "EF" or level == "W" and JS.search(msg) or tag == "Choreographer" and "Skipped" in msg):
            if tag == "Choreographer":
                n = int(re.search(r"Skipped (\d+)", msg)[1])
                if n < 60:
                    return
            key = f"{level}/{tag}: " + re.sub(r"0x[0-9a-f]+|\d+", "#", msg)[:220]
            self.counts[key] += 1
            if self.counts[key] == 1:
                self.first[key] = step_name
                say(f"  log [{step_name}] {level}/{tag}: {msg[:300]}")


log = None
killing = False


# ---- ekran ----
class Node:
    def __init__(self, e):
        self.text = e.get("text") or ""
        self.desc = e.get("content-desc") or ""
        self.cls = (e.get("class") or "").split(".")[-1]
        self.focused = e.get("focused") == "true"
        self.checked = e.get("checked") == "true"
        self.checkable = e.get("checkable") == "true"
        self.box = tuple(map(int, re.findall(r"-?\d+", e.get("bounds") or "0 0 0 0")))

    @property
    def center(self):
        x1, y1, x2, y2 = self.box
        return (x1 + x2) // 2, (y1 + y2) // 2


def nodes():
    for _ in range(4):
        sh("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml", 40)
        xml = run("adb", "exec-out", "cat", "/sdcard/ui.xml")
        if "<hierarchy" in xml:
            try:
                found = [Node(e) for e in ET.fromstring(xml[xml.index("<?xml"):xml.rindex(">") + 1]).iter("node")]
            except (ET.ParseError, ValueError):
                continue
            wait = next((n for n in found if n.text in ("Wait", "Bekle")), None)
            if wait and any("responding" in n.text or "yanıt vermiyor" in n.text for n in found):
                say(f"  sistem 'yanıt vermiyor' penceresi: {[n.text for n in found if n.text][:3]}")
                click(*wait.center)
                continue
            return found
        time.sleep(1)
    return []


def texts():
    return [t for n in nodes() for t in (n.text, n.desc) if t]


def find(pattern, timeout=12, last=False):
    rx = re.compile(pattern)
    end = time.time() + timeout
    while True:
        hits = [n for n in nodes() if (rx.fullmatch(n.text) or rx.fullmatch(n.desc)) and n.box[3] > n.box[1]]
        if hits:
            return hits[-1 if last else 0]
        if time.time() > end:
            return None
        time.sleep(0.6)


class Missing(Exception):
    pass


def see(pattern, timeout=15):
    n = find(pattern, timeout)
    if not n:
        raise Missing(f"görünmedi: {pattern} · ekranda: {[t[:40] for t in texts()][:22]}")
    return n


def gone(pattern, timeout=10):
    end = time.time() + timeout
    while find(pattern, 0):
        if time.time() > end:
            raise Missing(f"kaybolmadı: {pattern}")


def click(x, y):
    sh(f"input tap {x} {y}")


def tap(pattern, timeout=12, scroll=0, last=False, wait=1.2):
    n = find(pattern, 2 if scroll else timeout, last)
    for _ in range(scroll):
        if n:
            break
        swipe(0.7, 0.35)
        n = find(pattern, 1, last)
    if not n:
        raise Missing(f"düğme yok: {pattern} · ekranda: {[t[:40] for t in texts()][:22]}")
    click(*n.center)
    time.sleep(wait)
    return n


def scroll_to(pattern, times):
    for _ in range(times):
        swipe(0.7, 0.35)
        if n := find(pattern, 1):
            return n
    return None


def hold(pattern, timeout=12):
    x, y = see(pattern, timeout).center
    sh(f"input swipe {x} {y} {x} {y} 900")
    time.sleep(1.2)


def size():
    m = re.findall(r"(\d+)x(\d+)", sh("wm size"))
    return tuple(map(int, m[-1])) if m else (1080, 2400)


W, H = 1080, 2400


def swipe(y1, y2, ms=350):
    sh(f"input swipe {W // 2} {int(H * y1)} {W // 2} {int(H * y2)} {ms}")
    time.sleep(1)


def key(name):
    sh(f"input keyevent {name}")
    time.sleep(1)


def back(n=1):
    for _ in range(n):
        key("KEYCODE_BACK")


def type_text(text, enter=False):
    sh("input text '" + text.replace(" ", "%s").replace("'", "") + "'")
    time.sleep(0.8)
    if enter:
        key("KEYCODE_ENTER")


def shot(name):
    png = run("adb", "exec-out", "screencap", "-p", binary=True)
    path = f"{OUT}/{name}.png"
    open(path, "wb").write(png)
    jpg = f"{OUT}/{name}.jpg"
    subprocess.run(["convert", path, "-resize", "480x", "-quality", "72", jpg], capture_output=True)
    if os.path.exists(jpg):
        print(f"==GORUNTU {name}==\n{base64.b64encode(open(jpg, 'rb').read()).decode()}\n==BITTI {name}==", flush=True)


# ---- uygulama ----
def pid():
    return sh(f"pidof {PKG}").strip()


def start(action=None, url=None):
    cmd = f"am start -W -n {ACT}"
    if url:
        cmd += f" -a android.intent.action.VIEW -d '{url}'"
    elif action:
        cmd += f" -a com.gtarayici.browser.{action}"
    return sh(cmd)


def open_url(url, expect=None, timeout=40):
    start(url=url)
    time.sleep(2)
    allow_if_asked()
    if expect:
        see(expect, timeout)


def allow_if_asked():
    """Android 17 yerel ağ izni: uygulama yerel bir sayfa açılırken sorar."""
    n = find(r"(Allow|İzin ver)", 1)
    if n:
        say("  izin penceresi: izin veriliyor")
        click(*n.center)
        time.sleep(2)
        return True
    return False


def home():
    """Açık sayfa ve pencereleri kapatıp tarayıcıya döner."""
    for _ in range(6):
        if find(r"Menü", 0) and find(r"Sekmeler: \d+", 0):
            return True
        if PKG not in sh("dumpsys activity activities | grep -E 'ResumedActivity' | head -2"):
            start()
            time.sleep(1.5)
            continue
        back()
    start(url=f"{SITE}/index.html")
    time.sleep(3)
    return False


def menu(item, wait=2):
    tap(r"Menü", 25)
    if not find(item, 1) and (more := find(r"Daha fazla", 0) or scroll_to(r"Daha fazla", 4)):
        click(*more.center)
        time.sleep(1.2)
    tap(item, 3, scroll=5, wait=wait)


def step(name, screenshot=True):
    """Adım süsleyicisi: sonuç yazılır, hata diğer adımları durdurmaz, sonda çökme denetlenir."""
    def deco(fn):
        def inner():
            global step_name, killing
            step_name, killing = name, False
            began, crashes, before = time.time(), len(log.fatal), pid()
            say(f"▶ {name}")
            state, detail = "OK", ""
            try:
                detail = fn() or ""
            except Missing as e:
                state, detail = "YOK", str(e)
            except Exception as e:
                state, detail = "HATA", f"{e} {traceback.format_exc(limit=-2)}"
            if screenshot or state != "OK":
                shot(f"{len(results):02d}-" + re.sub(r"[^a-z0-9]+", "-", name.lower().translate(str.maketrans("çğıöşüİ", "cgiosui"))).strip("-"))
            time.sleep(0.5)
            if len(log.fatal) > crashes:
                state = "ÇÖKME"
                detail += " | " + log.fatal[crashes][1][:300]
            results.append((state, name, detail, time.time() - began))
            say(f"  {state} {name} ({time.time() - began:.0f} sn) {detail}")
            if not pid():
                start()
                time.sleep(4)
            home()
            return state
        inner.title = name
        return inner
    return deco


def setup(apk):
    global log, W, H
    log = Log()
    W, H = size()
    sh("settings put global hide_error_dialogs 1; settings put secure show_ime_with_hard_keyboard 0; settings put global window_animation_scale 0.5")
    run("adb", "uninstall", PKG)
    say(run("adb", "install", "-g", apk, timeout=240).strip())
    sh(f"cmd locale set-app-locales {PKG} --locales tr-TR")
    if sdk() >= 37:
        sh(f"pm revoke {PKG} android.permission.ACCESS_LOCAL_NETWORK")
    began = time.time()
    say(start())
    try:
        see(r"Başla", 45)
    except Missing as e:
        # Yeni açılan emülatör ana ekranı uygulamanın önüne getirebiliyor. Çökme varsa gizlenmez, test düşer.
        crash = sh("logcat -b crash -d | tail -40").strip()
        say(f"ilk ekran gelmedi: {e}\nsüreç: {pid()}\nçökme kaydı: {crash or 'yok'}")
        say(sh("logcat -b events -d | grep -E 'wm_|am_(proc|kill|crash|anr)' | grep -iE 'gtarayici|launcher' | tail -25"))
        if PKG in crash or not pid():
            raise
        say(start())
        see(r"Başla", 60)
    say(f"ilk açılış {time.time() - began:.1f} sn")


def sdk():
    return int(re.sub(r"\D", "", sh("getprop ro.build.version.sdk")) or 0)


def finish():
    say("=== Uygulamanın tanılama kaydı ===")
    print(sh(f"run-as {PKG} cat files/diagnostics/log.txt")[-9000:], flush=True)
    mem = re.search(r"TOTAL PSS:\s+(\d+)", sh(f"dumpsys meminfo {PKG}"))
    gfx = sh(f"dumpsys gfxinfo {PKG}")
    say("bellek (PSS): " + (mem[1] if mem else "?") + " kB · " + " · ".join(re.findall(r"(?:Total frames rendered|Janky frames|90th percentile|99th percentile): [^\n]+", gfx)[:4]))
    say("=== Hata satırları (adet, ilk görüldüğü adım) ===")
    for k, n in log.counts.most_common(70):
        print(f"{n:5d} [{log.first[k]}] {k}", flush=True)
    say("=== Ana iş parçacığı ihlalleri ===")
    for k, n in log.strict.most_common(40):
        print(f"{n:5d} {k}", flush=True)
    say("=== SONUÇ ===")
    lines = [f"| {s} | {n} | {t:.0f} | {d[:200].replace('|', '/').replace(chr(10), ' ')} |" for s, n, d, t in results]
    print("\n".join(lines), flush=True)
    path = os.environ.get("GITHUB_STEP_SUMMARY")
    if path:
        with open(path, "a") as f:
            f.write("| durum | adım | sn | ayrıntı |\n|---|---|---|---|\n" + "\n".join(lines) + "\n")
    bad = [r for r in results if r[0] != "OK"]
    say(f"{len(results) - len(bad)}/{len(results)} adım geçti · çökme/ANR: {len(log.fatal)}")
    return 1 if bad or log.fatal else 0
