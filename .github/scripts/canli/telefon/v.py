"""Elle denemeler için: python3 v.py 'komut; komut' — t(p) dokun, g(p) gör, y(metin) yaz, e() ekran yazıları, r(ad) resim"""
import sys, os, time
os.environ.setdefault("SITE_KOK", os.path.abspath("site")); os.environ.setdefault("CIKTI", os.path.abspath("cikti-v")); os.makedirs("cikti-v", exist_ok=True)
sys.argv[1:], prog = [], sys.argv[1]
import telefon as T
s = T.s; s.W, s.H = 1080, 2400
class L:
    step_name = ""
    def __getattr__(self, n): return lambda *a, **k: None
s.log = L()
t, g, y, r = s.tap, s.see, s.type_text, s.shot
def e(): print([x[:80] for x in s.texts()])
exec(prog)
