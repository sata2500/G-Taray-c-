#!/usr/bin/env bash
# Arayüz ekran görüntüleri: sanal telefonda uygulamanın ana ekranlarını açar ve görüntülerini alır.
# Görüntüler hem eserde (artifact) durur hem de çalıştırma günlüğüne küçültülmüş JPEG (base64) olarak yazılır;
# böylece eser indirilemeyen yerlerden de görülebilir.
#
# Kullanım: ui-shots.sh <apk yolu> <çıktı klasörü>
set -uo pipefail

APK="$1"
OUT="$2"
PKG="com.gtarayici.browser.debug"
ACTIVITY="com.gtarayici.browser.MainActivity"
mkdir -p "$OUT"

# Öykünücüde ara sıra çıkan "... yanıt vermiyor" sistem penceresini kapatır ("Wait"/"Bekle").
clear_dialogs() {
  local xml b
  adb shell uiautomator dump /sdcard/d.xml >/dev/null 2>&1
  xml="$(adb shell cat /sdcard/d.xml 2>/dev/null)"
  case "$xml" in *"responding"*|*"yanıt vermiyor"*) ;; *) return 0 ;; esac
  b="$(printf '%s' "$xml" | tr '>' '\n' | grep -E 'text="(Wait|Bekle)"' | head -1 \
    | sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p')"
  [ -n "$b" ] || { adb shell input keyevent KEYCODE_BACK; return 0; }
  set -- $b
  adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
  echo "Sistem penceresi kapatıldı"
  sleep 1
}
shot() { sleep "${2:-2}"; clear_dialogs; adb exec-out screencap -p > "$OUT/$1.png" 2>/dev/null || true; echo "Görüntü: $1"; }
dump() {
  local xml
  for _ in 1 2 3 4; do
    adb shell rm -f /sdcard/ui.xml >/dev/null 2>&1
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    xml="$(adb shell cat /sdcard/ui.xml 2>/dev/null)"
    case "$xml" in *"<hierarchy"*) printf '%s' "$xml"; return 0 ;; esac
    sleep 2
  done
  return 1
}
# Metne ya da erişilebilirlik açıklamasına (content-desc) göre öğenin sınırlarını verir: "x1 y1 x2 y2"
bounds() {
  local b=""
  for _ in $(seq 1 6); do
    b="$(dump | tr '>' '\n' | grep -E "(text|content-desc)=\"$1\"" | head -1 \
      | sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p')"
    [ -n "$b" ] && break
    sleep 2
  done
  [ -n "$b" ] && echo "$b"
}
tap() {
  clear_dialogs
  local b; b="$(bounds "$1")" || { echo "Bulunamadı: $1"; return 1; }
  set -- $b
  adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
}
back() { adb shell input keyevent KEYCODE_BACK; sleep 2; }

# Yanıt vermeyen uygulama pencereleri görüntüleri kapatmasın; başlatıcı bu deneyde gereksiz.
adb shell settings put global hide_error_dialogs 1 >/dev/null 2>&1 || true
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher >/dev/null 2>&1 || true
adb uninstall "$PKG" >/dev/null 2>&1 || true
adb install -g "$APK" >/dev/null 2>&1 || { echo "Kurulum başarısız"; exit 1; }
adb shell cmd uimode night no >/dev/null 2>&1
adb shell am start -W -n "$PKG/$ACTIVITY" >/dev/null 2>&1
sleep 12
shot 01-tanitim 0
tap "Başla" || true
sleep 6
shot 02-ana-sayfa
# Ana sayfa haber akışı: "açılsın mı?" kartı, akış, konu sekmesi, ayarlar ve koyu tema.
shot 20-haber-onerisi 0
if tap "Aç"; then
  sleep 25
  shot 21-haber-akisi 0
  adb shell input swipe 540 1600 540 500 400
  shot 22-haber-akisi-kaydirinca 3
  adb shell input swipe 540 700 540 1700 300
  sleep 2
  tap "Ekonomi" && sleep 15 && shot 23-haber-ekonomi 0
  tap "Haber ayarları" && shot 24-haber-ayarlari 3
  back
  adb shell cmd uimode night yes >/dev/null 2>&1
  shot 25-haber-koyu 6
  adb shell cmd uimode night no >/dev/null 2>&1
  sleep 3
fi
tap "Ara veya adres gir" && shot 03-arama 3
back
# Sayfa: menü düğmesi görünene kadar bekle, ardından sayfanın çizilmesi için biraz daha.
adb shell am start -a android.intent.action.VIEW -d "https://tr.m.wikipedia.org/wiki/%C4%B0stanbul" -n "$PKG/$ACTIVITY" >/dev/null 2>&1
bounds "Menü" >/dev/null || true
sleep 30
shot 04-sayfa 0
# Sayfayı aşağı kaydır: adres çubuğu küçük hapa dönüşür.
adb shell input swipe 540 1700 540 700 400
shot 05-kaydirinca 3
# Yukarı kaydırınca çubuk geri gelir.
adb shell input swipe 540 900 540 1500 300
sleep 2
tap "Menü" && shot 06-menu 3
tap "Daha fazla" && shot 07-menu-tam 3
back
# Sekmeler: sayaç düğmesinin açıklaması "Sekmeler: N".
tap "Sekmeler: [0-9]+" && shot 08-sekmeler 3
back
tap "Menü" && tap "Ayarlar" && shot 09-ayarlar 3
back
# Koyu tema
adb shell cmd uimode night yes >/dev/null 2>&1
sleep 4
shot 10-sayfa-koyu 3
tap "Menü" && shot 11-menu-koyu 3
back
tap "Sekmeler: [0-9]+" && shot 12-sekmeler-koyu 3
back
adb shell cmd uimode night no >/dev/null 2>&1

# İndirme yöneticisi: küçük bir PDF (biter) ve büyük bir dosya (sürer) indirilir; kategoriler, duraklatma ve ayarlar.
adb shell am start -a android.intent.action.VIEW -d "https://www.w3.org/WAI/ER/tests/xhtml/testfiles/resources/pdf/dummy.pdf" -n "$PKG/$ACTIVITY" >/dev/null 2>&1
sleep 8
shot 13-indirme-istegi 0
tap "(İndir|Download)" || true
adb shell am start -a android.intent.action.VIEW -d "https://proof.ovh.net/files/100Mb.dat" -n "$PKG/$ACTIVITY" >/dev/null 2>&1
sleep 8
tap "(İndir|Download)" || true
sleep 4
adb shell am start -a com.gtarayici.browser.OPEN_DOWNLOADS -n "$PKG/$ACTIVITY" >/dev/null 2>&1
sleep 3
# Onay penceresi geç açılabilir (öykünücü dili İngilizce olduğunda düğme "Download").
tap "(İndir|Download)" || true
shot 14-indirilenler 4
tap "Tümünü duraklat" && shot 15-duraklatildi 3
tap "Belgeler · [0-9]+" && shot 16-kategori-belgeler 2
tap "Tümü · [0-9]+" || true
tap "İndirme ayarları" && shot 17-indirme-ayarlari 3
back
adb shell cmd uimode night yes >/dev/null 2>&1
sleep 3
shot 18-indirilenler-koyu 2
tap "Tümünü sürdür" || true
adb shell cmd uimode night no >/dev/null 2>&1

# Günlüğe küçük JPEG olarak yaz (eser indirilemeyen yerler için).
for f in "$OUT"/*.png; do
  [ -s "$f" ] || continue
  name="$(basename "$f" .png)"
  if command -v convert >/dev/null 2>&1; then
    convert "$f" -resize 540x -quality 78 "$OUT/$name.jpg"
    src="$OUT/$name.jpg"
  else
    src="$f"
  fi
  echo "==GORUNTU $name=="
  base64 -w 0 "$src"; echo
  echo "==BITTI $name=="
done
