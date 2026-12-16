#!/usr/bin/env bash
# Masaüstü eklentisi kurulumunun ekran görüntüleri: Firefox Eklentileri sitesinde yalnızca masaüstü için olan bir
# eklentinin (OneTab) sayfası, menüdeki "Eklentiyi kur", inceleme penceresi, izin penceresi, Eklentiler ekranı ve
# adla kurma (Tree Style Tab). Görüntüler ui-shots.sh gibi günlüğe de yazılır.
#
# Kullanım: addon-shots.sh <apk yolu> <çıktı klasörü> (Actions → "Arayüz görüntüleri" → senaryo: eklenti)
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

# Yanıt vermeyen uygulama pencereleri görüntüleri kapatmasın. (Başlatıcı kapatılmaz: yeni sanal telefonda açılış "Pixel is starting…" ekranında takılıyor.)
# Telefon tam açılsın ("Pixel is starting…" ekranı geçsin); yoksa ilk görüntüler boş çıkıyor.
for _ in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 3; done
for _ in $(seq 1 40); do dump | grep -q "is starting" || break; sleep 3; done
adb shell input keyevent 82 >/dev/null 2>&1 || true
adb shell settings put global hide_error_dialogs 1 >/dev/null 2>&1 || true
adb uninstall "$PKG" >/dev/null 2>&1 || true
adb install -g "$APK" >/dev/null 2>&1 || { echo "Kurulum başarısız"; exit 1; }
adb shell cmd uimode night no >/dev/null 2>&1
adb shell am start -W -n "$PKG/$ACTIVITY" >/dev/null 2>&1
sleep 12
tap "Başla" || true
sleep 6
adb shell am start -a android.intent.action.VIEW -d "https://addons.mozilla.org/tr/firefox/addon/onetab/" -n "$PKG/$ACTIVITY" >/dev/null 2>&1
bounds "Menü" >/dev/null || true
sleep 30
shot 01-amo-sayfa 0
tap "Menü" && shot 02-menu 3
tap "Eklentiyi kur" && sleep 20 && shot 03-inceleme 0
tap "Yine de kur" || tap "Kur" || true
sleep 10
shot 04-izin 0
tap "Ekle" || true
sleep 6
shot 05-kuruldu 0
tap "Menü" && { tap "Eklentiler" || { tap "Daha fazla" && tap "Eklentiler"; }; } && shot 06-eklentiler 3
tap "Bağlantı ya da adla kur" && sleep 2
adb shell input text "tree-style-tab"
shot 07-baglanti 2
tap "Bul" && sleep 20 && shot 08-tst-inceleme 0
tap "Vazgeç" || true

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
