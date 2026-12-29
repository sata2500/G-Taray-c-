#!/usr/bin/env bash
# Emülatörde açılış profili üretir (profil-uret) ya da açılışı ölçer (profil-olc). Sonuç günlüğe basılır.
set -uo pipefail
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
export ANDROID_AVD_HOME="$HOME/.android/avd"; mkdir -p "$ANDROID_AVD_HOME"
echo no | avdmanager create avd -f -n profil -k "system-images;android-34;google_apis;x86_64" -d pixel_6 >/dev/null || exit 1
sed -i '/^hw.ramSize/d;/^disk.dataPartition.size/d' "$ANDROID_AVD_HOME"/profil.avd/config.ini
printf 'hw.ramSize=4096\ndisk.dataPartition.size=8000M\n' >> "$ANDROID_AVD_HOME"/profil.avd/config.ini
emulator -avd profil -no-window -gpu swangle_indirect -noaudio -no-boot-anim -no-snapshot -camera-back none > emulator.log 2>&1 &
timeout 300 bash -c 'adb wait-for-device; until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d "\r")" = 1 ]; do sleep 2; done' || { tail -40 emulator.log; exit 1; }
# Android 13+ profil ve ölçüm için yönetici (root) kipi istemez.
adb shell input keyevent 82; sleep 8

TEST=com.gtarayici.browser.baselineprofile
VARIANT=$([ "$1" = profil-uret ] && echo nonMinifiedRelease || echo benchmarkRelease)
app="$(ls app/build/outputs/apk/"$VARIANT"/*x86_64*.apk | head -1)"
test="$(ls baselineprofile/build/outputs/apk/"$VARIANT"/*.apk | head -1)"
echo "uygulama: $app · test: $test"
adb install -r -g -t "$app" && adb install -r -t "$test" || exit 1
CLASS=$([ "$1" = profil-uret ] && echo BaselineProfileGenerator || echo StartupBenchmark)
# additionalTestOutputDir verilmez: aynı klasörün başka yazımı verilince araç çıktıyı kendi üstüne kopyalamadan önce siliyor.
adb shell am instrument -w -r -e class "$TEST.$CLASS" -e androidx.benchmark.suppressErrors EMULATOR,LOW-BATTERY,UNLOCKED,NOT-PROFILEABLE \
  "$TEST/androidx.test.runner.AndroidJUnitRunner" | tee instrument.txt | grep -E "INSTRUMENTATION_STATUS: (test|stack|android.studio)|Error|OK|FAIL|timeToInitial|frame" | cut -c1-400
adb pull "/sdcard/Android/media/$TEST" cikti >/dev/null; find cikti -type f | head -30
if [ "$1" = profil-uret ]; then
  # Profil küçüktür (sıkıştırılmış ~200 KB); eser kotası harcamamak için günlüğe basılır.
  mkdir -p p
  for f in $(find cikti -name '*-prof.txt'); do cp "$f" p/; wc -l "$f"; done
  # Ekranlar gerçekten gezildi mi?
  for k in SearchScreen HistoryScreen DownloadsScreen screens/settings NewsFeed; do echo "$k: $(grep -c "gtarayici/browser/.*$k" p/*baseline-prof.txt)"; done
  echo "=== PROFIL-BASI"; tar cJ -C p . | base64 -w 200; echo "=== PROFIL-SONU"
else
  find cikti -name '*benchmarkData.json' -exec cat {} \; > olcum.json; [ -s olcum.json ] && python3 -c '
import json,sys
for b in json.load(sys.stdin)["benchmarks"]:
    for k,m in b["metrics"].items(): print(b["name"],k,{x:round(m[x],1) for x in ("minimum","median","maximum")})
    for k,m in b.get("sampledMetrics",{}).items(): print(b["name"],k,{x:round(v,1) for x,v in m.items() if x!="runs"})' < olcum.json
fi
grep -q "FAILURES\|Process crashed" instrument.txt && exit 1 || exit 0
