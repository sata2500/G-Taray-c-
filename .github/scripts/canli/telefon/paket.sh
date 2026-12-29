#!/bin/bash
# Debug paketini derler, sıkıştırılmış dex ile küçültür: /tmp/claude-0/s/202864302976/scratchpad/kucuk/yeni.apk
set -e
cd /home/user/G-Taray-c-
/tmp/claude-0/s/202864302976/scratchpad/build.sh :app:assembleDebug -q </dev/null
BT=$(ls -d /root/android-sdk/build-tools/* | tail -1)
W=$(mktemp -d -p /tmp/claude-0/s/202864302976/scratchpad/kucuk); cp app/build/outputs/apk/debug/app-arm64-v8a-debug.apk $W/a.apk; cd $W
mkdir d; unzip -qo a.apk 'classes*.dex' -d d
zip -qd a.apk 'classes*.dex' 'META-INF/*.RSA' 'META-INF/*.SF' 'META-INF/MANIFEST.MF' || true
(cd d && zip -q9 ../a.apk classes*.dex)
$BT/zipalign -f -p 4 a.apk b.apk
$BT/apksigner sign --ks /root/.android/debug.keystore --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android --out c.apk b.apk
mv c.apk /tmp/claude-0/s/202864302976/scratchpad/kucuk/yeni.apk; [ -f c.apk.idsig ] && mv c.apk.idsig /tmp/claude-0/s/202864302976/scratchpad/kucuk/yeni.apk.idsig; cd ..; rm -rf $W
echo PAKET-HAZIR $(date +%T) $(stat -c %s /tmp/claude-0/s/202864302976/scratchpad/kucuk/yeni.apk)
