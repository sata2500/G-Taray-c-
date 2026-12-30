"""Canlı testi köprüyle bağlı gerçek telefonda çalıştırır: telefon.py <bölüm|adım,adım...> [ilk]
Telefonun genel ayarlarına, kişisel dosyalarına ve diğer uygulamalara dokunan adımlar çalıştırılmaz."""
import os, re, subprocess, sys, time, threading
HERE = "/home/user/G-Taray-c-/.github/scripts/canli"
sys.path.insert(0, HERE)
import surucu as s
HOST = "127.0.0.1"
s.SITE = f"http://{HOST}:8099"
BANNED = re.compile(r"airplane-mode|always_finish|KEYCODE_SLEEP|KEYCODE_POWER|setenforce|tcpdump|debuggerd|monkey|wm dismiss|pkill|ls -laR /sdcard/Download|ls /sdcard/Download /")
raw = s.sh
def sh(cmd, timeout=60):
    if BANNED.search(cmd):
        if "ls -laR" in cmd: return "(liste alınmadı)"
        raise s.Missing(f"telefonda atlandı: {BANNED.search(cmd)[0]}")
    return raw(cmd, timeout)
s.sh = sh
run0 = s.run
def run(*cmd, **k):
    if cmd[:2] == ("adb", "root"): return ""
    return run0(*cmd, **k)
s.run = run

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from goz import goz
last = []
def nodes():
    global last
    for _ in range(3):
        d = goz.look()
        out = []
        for w in d["pencereler"]:
            if w["tur"] != 1: continue
            for p, text, desc, cls, x1, y1, x2, y2, fl, state, hint in w["dugum"]:
                n = s.Node.__new__(s.Node)
                n.text, n.desc, n.cls, n.box = text or "", desc, cls.split(".")[-1], (x1, y1, x2, y2)
                n.focused, n.checked, n.checkable = "o" in fl, "i" in fl, "k" in fl
                n.flags, n.parent, n.state, n.hint, n.pkg, n.base = fl, p, state, hint, w["paket"], len(out)
                out.append(n)
        if out:
            last = d["pencereler"]; return out
        time.sleep(.5)
    return []
s.nodes = nodes

def audit(name):
    """Ekrandaki erişilebilirlik ve yerleşim pürüzleri."""
    try: d = goz.look()
    except Exception as e: return
    dp = DENSITY / 160
    for w in d["pencereler"]:
        if w["paket"] != s.PKG or w["tur"] != 1: continue
        ns = w["dugum"]
        kids = {}
        for i, n in enumerate(ns): kids.setdefault(n[0], []).append(i)
        def label(i): return ns[i][1] or ns[i][2] or ns[i][9] or ns[i][10] or next((l for k in kids.get(i, []) if "t" not in ns[k][8] and (l := label(k))), "")
        web = set()
        for i, n in enumerate(ns):
            if n[3].endswith("WebView") or n[0] in web: web.add(i); continue
            p, text, desc, cls, x1, y1, x2, y2, fl, *_ = n
            if "t" in fl:
                wd, hd = (x2 - x1) / dp, (y2 - y1) / dp
                l = label(i)
                if not l: AUDIT.add((name, "adsız", f"{cls.split('.')[-1]} {x1},{y1},{x2},{y2}"))
                edge = x1 <= 0 or y1 <= 0 or x2 >= s.W or y2 >= s.H
                if (wd < 47 or hd < 47) and not edge and wd > 1 and hd > 1: AUDIT.add((name, "küçük", f"{l[:40]!r} {wd:.0f}x{hd:.0f}dp"))
AUDIT = set()

DENSITY = 440
def tapsh(m): return goz.ask(f"dokun {m[1]} {m[2]}")
def fast(cmd):
    if m := re.fullmatch(r"input tap (\S+) (\S+)", cmd): return goz.ask(f"dokun {m[1]} {m[2]}")
    if m := re.fullmatch(r"input swipe (\S+) (\S+) (\S+) (\S+) (\d+)", cmd): return goz.ask(f"kaydir {' '.join(m.groups())}")
    return None
sh_shell = s.sh
def sh(cmd, timeout=60):
    cmd = cmd.replace("cmd uimode night no", "cmd uimode night auto")  # telefonun kendi ayarı
    # Uçak modu köprüyü keserdi: ağ kesintisi, deneme sitesinin bağlantısı koparılarak taklit edilir.
    if cmd == "cmd connectivity airplane-mode enable": return s.run("adb", "reverse", "--remove", "tcp:8099")
    if cmd == "cmd connectivity airplane-mode disable": return s.run("adb", "reverse", "tcp:8099", "tcp:8099")
    r = fast(cmd)
    return r if r is not None else sh_shell(cmd, timeout)
s.sh = sh

def shot(name):
    audit(name)
    open(f"{s.OUT}/{name}.png", "wb").write(run0("adb", "exec-out", "screencap", "-p", binary=True))
    subprocess.run(["convert", f"{s.OUT}/{name}.png", "-resize", "540x", "-quality", "80", f"{s.OUT}/{name}.jpg"], capture_output=True)
    os.path.exists(f"{s.OUT}/{name}.jpg") and os.remove(f"{s.OUT}/{name}.png")
s.shot = shot

class Log(s.Log):
    def follow(self):
        uid = re.search(r"uid:(\d+)", raw(f"pm list packages -U {s.PKG}"))[1]
        while True:
            p = subprocess.Popen(["adb", "logcat", f"--uid={uid}", "-v", "threadtime", "-T", "1"], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
            for line in p.stdout:
                line = line.decode(errors="replace").rstrip()
                self.file.write(line + "\n"); self.file.flush()
                try: self.handle(line)
                except Exception as e: s.say(f"dinleyici: {e}")
            time.sleep(2)
    def stall(self): s.say(f"  takılma [{s.step_name}]")

src = open(f"{HERE}/test.py").read().replace("10\\.0\\.2\\.2", "127\\.0\\.0\\.1").replace("10.0.2.2", HOST)
src = src.replace('type_text("10.0")', 'type_text("127.0")').replace('"10.0" not in now or "10.0.2" in now', '"127.0" not in now or "127.0.0" in now')
src = src.replace('sh("ls /sdcard/Download /sdcard/Documents")', 'sh("ls -d /sdcard/Download/*edek* /sdcard/Documents/*edek* 2>/dev/null")')
src = src.replace("    end = time.time() + timeout\n    while time.time() < end:\n        if want in digest(name):", "    end = time.time() + timeout * 2.5\n    while time.time() < end:\n        if want in digest(name):")
src = src.replace("find /sdcard/Download -name '{name}' -exec", "find /sdcard/Download -name '{name.replace('.', '*.')}' -exec")
src = src.split("if __name__")[0]
t = {"__name__": "test"}
exec(compile(src, "test.py", "exec"), t)
t["root"] = lambda: None

if __name__ == "__main__":
    s.log = Log()
    s.W, s.H = s.size(); DENSITY = int(re.findall(r"\d+", raw("wm density"))[-1]); s.say(f"yoğunluk {DENSITY}")
    raw(f"cmd locale set-app-locales {s.PKG} --locales tr-TR")
    if "ilk" in sys.argv:
        raw(f"pm clear {s.PKG}"); raw(f"pm grant {s.PKG} android.permission.POST_NOTIFICATIONS")
        s.say(s.start()); t["onboarding"]()
        if "feed" not in sys.argv[1] and s.find(r"Şimdi değil", 3): s.tap(r"Şimdi değil")
    else:
        s.start(); time.sleep(2); s.home()
    fns = t["PARTS"].get(sys.argv[1]) or [t[n] for n in sys.argv[1].split(",")]
    for fn in fns:
        fn()
        if "\tdevice" not in run0("adb", "devices"): s.say("telefon koptu"); sys.exit(3)
    code = s.finish()
    print("=== ARAYÜZ DENETİMİ ===")
    for x in sorted(AUDIT): print("  ", *x)
    print(raw(f"dumpsys activity exit-info {s.PKG} | grep -E 'timestamp|reason|description' | head -12"))
    sys.exit(code)
