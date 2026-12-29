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
# additionalTestOutputDir verilmez: aynı klasörün başka yazımı verilince araç çıktıyı kendi üstüne kopyalamadan önce siliyor.
calistir() {
  adb shell am instrument -w -r -e class "$TEST.$1" -e androidx.benchmark.suppressErrors EMULATOR,LOW-BATTERY,UNLOCKED,NOT-PROFILEABLE \
    "$TEST/androidx.test.runner.AndroidJUnitRunner" | tee -a instrument.txt | grep -E "INSTRUMENTATION_STATUS: (test|stack)|OK \(|FAIL" | sort -u | cut -c1-400
}

if [ "$1" = profil-olc ]; then
  # Paylaşılan makine zamanla yavaşlayıp hızlanır; sıra dönüşümlü (ABBA BAAB) olmazsa bu, profilin etkisi sanılır.
  A=startupWithoutProfile B=startupWithBaselineProfile
  for t in $A $B $B $A $B $A $A $B; do
    calistir "StartupBenchmark#$t" >/dev/null
    adb shell dumpsys package com.gtarayici.browser.benchmark | grep -m1 -oE "status=[a-z-]+"
    adb shell "cat /sdcard/Android/media/$TEST/*benchmarkData.json" > olcum.json
    adb shell "rm -rf /sdcard/Android/media/$TEST/*"
    python3 - "$t" <<'PY'
import json, statistics, sys
for b in json.load(open("olcum.json"))["benchmarks"]:
    runs = b["metrics"]["timeToInitialDisplayMs"]["runs"]
    print(sys.argv[1], [round(r) for r in runs])
    open("sonuc.txt", "a").write(sys.argv[1] + " " + " ".join(map(str, runs)) + "\n")
PY
  done
  python3 - <<'PY'
import random, statistics as st
d = {}
for l in open("sonuc.txt"):
    k, *v = l.split(); d.setdefault(k, []).extend(map(float, v))
(a, x), (b, y) = d.items()
for k, v in d.items(): print(f"{k}: n={len(v)} medyan={st.median(v):.0f} ort={st.mean(v):.0f} ss={st.stdev(v):.0f} ms")
r = random.Random(1)
f = sorted(st.median(r.choices(y, k=len(y))) - st.median(r.choices(x, k=len(x))) for _ in range(5000))
print(f"{b} - {a}: medyan farkı {st.median(y) - st.median(x):+.0f} ms, %95 aralık [{f[125]:+.0f}, {f[4875]:+.0f}]")
PY
  exit $?
fi

calistir BaselineProfileGenerator
adb pull "/sdcard/Android/media/$TEST" cikti >/dev/null; find cikti -type f | head -30
# Profil küçüktür (sıkıştırılmış ~200 KB); eser kotası harcamamak için günlüğe basılır.
mkdir -p p
for f in $(find cikti -name '*-prof.txt'); do cp "$f" p/; wc -l "$f"; done
# Ekranlar gerçekten gezildi mi?
for k in SearchScreen HistoryScreen DownloadsScreen screens/settings NewsFeed; do echo "$k: $(grep -c "gtarayici/browser/.*$k" p/*baseline-prof.txt)"; done
echo "=== PROFIL-BASI"; tar cJ -C p . | base64 -w 200; echo "=== PROFIL-SONU"
grep -q "FAILURES\|Process crashed" instrument.txt && exit 1 || exit 0
