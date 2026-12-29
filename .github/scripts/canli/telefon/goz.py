"""Telefondaki göz programıyla konuşur (kopunca yeniden bağlanır)."""
import json, subprocess, threading, time, queue
class Goz:
    def __init__(self): self.p = None; self.lock = threading.Lock()
    def open(self):
        if self.p and self.p.poll() is None: return
        subprocess.run(["adb", "shell", "ls /data/local/tmp/gt-goz.jar"], capture_output=True, timeout=30)
        self.p = subprocess.Popen(["adb", "shell", "-T", "CLASSPATH=/data/local/tmp/gt-goz.jar app_process /system/bin Goz"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        self.q = queue.Queue(); p, q = self.p, self.q
        def read():
            for line in p.stdout: q.put(line.decode(errors="replace").rstrip("\n"))
            q.put(None)
        threading.Thread(target=read, daemon=True).start()
        if self.q.get(timeout=25) != "hazir": raise OSError("göz açılmadı")
    def ask(self, cmd, timeout=25):
        with self.lock:
            for attempt in range(3):
                try:
                    self.open(); self.p.stdin.write((cmd + "\n").encode()); self.p.stdin.flush()
                    r = self.q.get(timeout=timeout)
                    if r is None: raise OSError("kapandı")
                    return r
                except (OSError, queue.Empty):
                    if self.p: self.p.kill(); self.p = None
                    time.sleep(1.5)
            raise OSError("göz yanıt vermiyor")
    def look(self, idle=120, most=1200): return json.loads(self.ask(f"bak {idle} {most}"), strict=False)
goz = Goz()
if __name__ == "__main__":
    for _ in range(4):
        t = time.time(); d = goz.look(); print(round(time.time() - t, 2), d["durum"], [(w["paket"], w["tur"], len(w["dugum"])) for w in d["pencereler"]])
    print([n[1] or n[2] for w in d["pencereler"] if "gtarayici" in w["paket"] for n in w["dugum"] if n[1] or n[2]][:40])
