#!/bin/bash
# kos.sh <ad> <bölüm|adımlar> [ilk]
export PATH=/tmp/claude-0/s/202864302976/scratchpad/adb-indir/platform-tools:$PATH ANDROID_SERIAL=127.0.0.1:5599 SITE_KOK=/tmp/claude-0/s/202864302976/scratchpad/tel/site CIKTI=/tmp/claude-0/s/202864302976/scratchpad/tel/cikti-$1
cd /tmp/claude-0/s/202864302976/scratchpad/tel; adb reverse tcp:8099 tcp:8099 >/dev/null
if [ "$1" = kur ]; then
  b=$(date +%s); { cp ../kucuk/yeni.apk ../kucuk/b.apk; cp ../kucuk/yeni.apk.idsig ../kucuk/b.apk.idsig; adb install -r -t ../kucuk/b.apk; echo "süre $(( $(date +%s)-b )) sn"; } > cikti-kur.txt 2>&1; exit
fi
PYTHONUNBUFFERED=1 python3 telefon.py "$2" $3 > cikti-$1.txt 2>&1; echo "çıkış $?" >> cikti-$1.txt
