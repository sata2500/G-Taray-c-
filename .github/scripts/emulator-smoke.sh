#!/usr/bin/env bash
# Android öykünücüsünde (emulator) G-Tarayıcı'nın hata ayıklama sürümünü kurar, açar ve temel duman testini yapar.
# GitHub Actions'taki "Emülatör testi" iş akışı çalıştırır; sonuçlar iş özetine (Summary) yazılır, ekran görüntüleri
# ve logcat kaydı 1 gün saklanan küçük bir eserde (artifact) durur.
#
# Kullanım: emulator-smoke.sh <apk yolu> <çıktı klasörü>
# Ortam:    TEST_URL  açılacak sayfa (yalnızca https://; varsayılan https://example.com)
set -uo pipefail

APK="$1"
OUT="$2"
PKG="com.gtarayici.browser.debug"
ACTIVITY="com.gtarayici.browser.MainActivity"
URL="${TEST_URL:-https://example.com}"
case "$URL" in
  https://*) ;;
  *) echo "TEST_URL https:// ile başlamalı; varsayılan kullanılıyor."; URL="https://example.com" ;;
esac
HOST="$(printf '%s' "$URL" | sed -E 's#^https://([^/:]+).*#\1#')"

mkdir -p "$OUT"
SUMMARY="${GITHUB_STEP_SUMMARY:-$OUT/summary.md}"
FAILED=0
ROWS=""

row() { # durum, adım, ayrıntı
  ROWS+="| $1 | $2 | $3 |"$'\n'
  [ "$1" = "❌" ] && FAILED=1
  echo "[$1] $2 — $3"
}
shot() { adb exec-out screencap -p > "$OUT/$1.png" 2>/dev/null || true; }
# Ekranın arayüz dökümü. uiautomator, ekran o an hareket ediyorsa ("idle" olmadıysa) boş dönebilir: birkaç kez dener.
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
# Ekranda görünen yazılar (tanı için günlüğe yazılır; ekran görüntüleri indirilemese de ne olduğu görülsün).
visible_text() { dump | tr '>' '\n' | sed -nE 's/.*text="([^"]+)".*/\1/p' | head -25 | tr '\n' '|'; echo; }
alive() { [ -n "$(adb shell pidof "$PKG" 2>/dev/null | tr -d '\r')" ]; }
# Öykünücü yavaşken başka bir sistem uygulaması (ör. "Pixel Launcher isn't responding") yanıt vermiyor penceresi
# açabiliyor ve ekranı kapatıp testi yanıltıyor. Pencere bizim uygulamamız için değilse "Wait" ile kapatılır; bizim
# uygulamamızın ANR'si kapatılmaz, 7. adımda logcat'ten yakalanır.
dismiss_system_anr() {
  local xml b
  xml="$(dump)" || return 0
  # Kesme işareti dökümde &apos; olarak yazılabilir.
  case "$xml" in *"t responding"*|*"yanıt vermiyor"*) ;; *) return 0 ;; esac
  case "$xml" in *"G-Tarayıcı"*|*"G-Tarayici"*) return 0 ;; esac
  b="$(printf '%s' "$xml" | tr '>' '\n' | grep -E 'text="(Wait|Bekle)"' | head -1 | sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p')"
  [ -z "$b" ] && return 0
  set -- $b
  adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
  echo "Sistem uygulamasının yanıt vermiyor penceresi kapatıldı."
  sleep 2
}
# Ekrandaki "metin"in ortasına dokunur (uiautomator dökümündeki bounds="[x1,y1][x2,y2]" değerinden).
tap_text() {
  local b=""
  # Arayüz yavaş açılabilir: düğme görünene kadar ~30 sn bekler.
  for _ in $(seq 1 10); do
    dismiss_system_anr
    b="$(dump | tr '>' '\n' | grep -F "text=\"$1\"" | head -1 | sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p')"
    [ -n "$b" ] && break
    sleep 3
  done
  [ -z "$b" ] && return 1
  set -- $b
  adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
}

adb logcat -c || true
adb logcat -v time > "$OUT/logcat-full.txt" 2>/dev/null &
LOGCAT_PID=$!

# 1. Kurulum (-g: çalışma zamanı izinleri, ör. bildirim izni, önceden verilir; izin penceresi testi bölmesin)
# Önbellekteki sanal telefonda önceki bir çalıştırmadan kalan (başka bir deneme anahtarıyla imzalı) uygulama olabilir;
# o zaman güncelleme imza uyuşmazlığıyla reddedilir. Her çalıştırma temiz kurulumla (ve ilk açılış rehberiyle) başlar.
adb uninstall "$PKG" >/dev/null 2>&1 || true
if adb install -g "$APK" > "$OUT/install.txt" 2>&1; then
  row "✅" "Kurulum" "$(basename "$APK")"
else
  row "❌" "Kurulum" "$(grep -m1 -E 'Failure|Error|error' "$OUT/install.txt" || tail -n 3 "$OUT/install.txt" | tr '\n' ' ')"
fi

# 2. Soğuk açılış süresi
START="$(adb shell am start -W -n "$PKG/$ACTIVITY" 2>&1 | tr -d '\r')"
TOTAL="$(printf '%s\n' "$START" | sed -n 's/^TotalTime: //p')"
if [ -n "$TOTAL" ]; then row "✅" "Soğuk açılış" "${TOTAL} ms (öykünücüde, yazılım grafikle; telefondan yavaştır)"; else row "❌" "Soğuk açılış" "Uygulama açılmadı"; fi
sleep 12
shot 01-acilis

# 3. İlk açılış rehberi: "Başla"
if tap_text "Başla"; then
  sleep 3
  row "✅" "İlk açılış rehberi" "\"Başla\" ile geçildi"
else
  row "⚠️" "İlk açılış rehberi" "\"Başla\" düğmesi görünmedi (rehber açılmamış olabilir)"
  echo "Ekrandaki yazılar: $(visible_text)"
fi
shot 02-ana-sayfa
if alive; then row "✅" "Ana ekran" "Uygulama çalışıyor"; else row "❌" "Ana ekran" "Uygulama kapandı"; fi

# 4. Başka uygulamadan gelen bağlantıyla sayfa açma
adb shell am start -a android.intent.action.VIEW -d "$URL" -n "$PKG/$ACTIVITY" >/dev/null 2>&1
LOADED=0
for _ in $(seq 1 30); do
  sleep 2
  dismiss_system_anr
  if dump | grep -qiF "$HOST"; then LOADED=1; break; fi
done
sleep 3
shot 03-sayfa
if [ "$LOADED" = 1 ]; then row "✅" "Sayfa açma" "$URL yüklendi"; else
  row "❌" "Sayfa açma" "$URL 60 sn içinde ekranda görünmedi"
  echo "Ekrandaki yazılar: $(visible_text)"
fi

# 5. Arka plana alıp geri dönme
adb shell input keyevent KEYCODE_HOME
sleep 3
adb shell am start -n "$PKG/$ACTIVITY" >/dev/null 2>&1
sleep 5
shot 04-geri-donus
if alive; then row "✅" "Arka plan → ön plan" "Uygulama çalışmaya devam ediyor"; else row "❌" "Arka plan → ön plan" "Uygulama kapandı"; fi

# 6. Döndürme (yatay ekran)
adb shell settings put system accelerometer_rotation 0 >/dev/null 2>&1
adb shell settings put system user_rotation 1 >/dev/null 2>&1
sleep 4
shot 05-yatay
adb shell settings put system user_rotation 0 >/dev/null 2>&1
sleep 2
if alive; then row "✅" "Ekranı döndürme" "Uygulama çalışıyor"; else row "❌" "Ekranı döndürme" "Uygulama kapandı"; fi

# 7. Çökme ve ANR denetimi
kill "$LOGCAT_PID" 2>/dev/null || true
sleep 1
CRASH="$(grep -A25 -E "FATAL EXCEPTION|ANR in $PKG|Process: $PKG" "$OUT/logcat-full.txt" | grep -B2 -A25 "$PKG" | head -60)"
if [ -n "$CRASH" ]; then
  row "❌" "Çökme / ANR" "logcat'te bulundu (aşağıda)"
  # Kayıt iş günlüğünde de görünsün (özet ve eser her yerden okunamıyor).
  printf '%s\n' "$CRASH"
else
  row "✅" "Çökme / ANR" "Yok"
fi
# Eser küçük kalsın: yalnızca hatalar/uyarılar ve uygulamanın satırları, en fazla 4000 satır.
grep -E " [EWF]/|gtarayici|GeckoView|AndroidRuntime" "$OUT/logcat-full.txt" | tail -4000 > "$OUT/logcat.txt" || true
rm -f "$OUT/logcat-full.txt"

{
  echo "## G-Tarayıcı öykünücü testi"
  echo
  echo "| Durum | Adım | Ayrıntı |"
  echo "|---|---|---|"
  printf '%s' "$ROWS"
  echo
  if [ -n "$CRASH" ]; then
    echo "### Çökme kaydı"
    echo '```'
    printf '%s\n' "$CRASH"
    echo '```'
  fi
  echo "Ekran görüntüleri ve logcat: bu çalıştırmanın **Artifacts** bölümünde (1 gün saklanır)."
} >> "$SUMMARY"

exit "$FAILED"
