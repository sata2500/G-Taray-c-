#!/usr/bin/env bash
# Canlı test: emülatörü açar, yerel siteyi (ve VPN denemesi için Shadowsocks sunucusunu) başlatır, testi çalıştırır.
# Kullanım: baslat.sh <apk> <bölüm> <sistem imajı, ör. android-34;google_apis;x86_64>
set -uo pipefail
APK="$1"; PART="$2"; IMAGE="system-images;$3"
HERE="$(cd "$(dirname "$0")" && pwd)"
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
export ANDROID_AVD_HOME="$HOME/.android/avd"; mkdir -p "$ANDROID_AVD_HOME"
export SITE_KOK="$PWD/canli-site" CIKTI="$PWD/canli"

python3 "$HERE/site.py" "$SITE_KOK" --build || exit 1
python3 "$HERE/site.py" "$SITE_KOK" & SITE_PID=$!

if [[ "$PART" =~ ^(araclar|vpn)$ ]] && [ -n "${GH_TOKEN:-}" ]; then
  gh release download --repo "$GITHUB_REPOSITORY" --pattern 'G-Tarayici-VPN-x86_64-core.apk' --output vpn-core.apk && export VPN_APK="$PWD/vpn-core.apk"
  V=1.14.10
  curl -fsSL "https://github.com/SagerNet/sing-box/releases/download/v$V/sing-box-$V-linux-amd64.tar.gz" | tar xz --strip-components=1 "sing-box-$V-linux-amd64/sing-box"
  echo '{"log":{"level":"info"},"inbounds":[{"type":"shadowsocks","listen":"0.0.0.0","listen_port":8388,"method":"aes-256-gcm","password":"denemeparola"}],"outbounds":[{"type":"direct"}]}' > ss.json
  ./sing-box run -c ss.json > ss.log 2>&1 &
fi

echo no | avdmanager create avd -f -n canli -k "$IMAGE" -d pixel_6 >/dev/null || exit 1
sed -i '/^hw.ramSize/d;/^disk.dataPartition.size/d;/^hw.keyboard/d' "$ANDROID_AVD_HOME"/canli.avd/config.ini
printf 'hw.ramSize=4096\ndisk.dataPartition.size=6000M\nhw.keyboard=yes\n' >> "$ANDROID_AVD_HOME"/canli.avd/config.ini
# Android 14 imajında eski SwiftShader GLES sürücüsü haber akışı kaydırılırken emülatörü çökertiyor; ANGLE sağlam.
GPU="swiftshader_indirect"
case "$IMAGE" in *android-34*) GPU="swangle_indirect";; esac
emulator -avd canli -no-window -gpu "$GPU" -noaudio -no-boot-anim -no-snapshot -camera-back virtualscene > emulator.log 2>&1 & EMU_PID=$!
timeout 300 bash -c 'adb wait-for-device; until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d "\r")" = 1 ]; do sleep 2; done' || { echo "Emülatör açılmadı"; tail -40 emulator.log; exit 1; }
adb shell input keyevent 82; sleep 8
echo "Emülatör hazır: Android $(adb shell getprop ro.build.version.release) (API $(adb shell getprop ro.build.version.sdk))"


PYTHONPATH="$HERE" timeout 2700 python3 "$HERE/test.py" "$APK" "$PART"; CODE=$?
kill -0 "$EMU_PID" 2>/dev/null || { echo "EMÜLATÖR ÇÖKTÜ (-gpu $GPU)"; tail -60 emulator.log; }
adb emu kill >/dev/null 2>&1; kill "$SITE_PID" "$EMU_PID" 2>/dev/null
exit $CODE
