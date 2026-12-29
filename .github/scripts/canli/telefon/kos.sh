#!/bin/bash
# kos.sh <ad> <bölüm|adımlar> [ilk]
export PATH=/tmp/claude-0/s/202864302976/scratchpad/adb-indir/platform-tools:$PATH ANDROID_SERIAL=127.0.0.1:5599 SITE_KOK=/tmp/claude-0/s/202864302976/scratchpad/tel/site CIKTI=/tmp/claude-0/s/202864302976/scratchpad/tel/cikti-$1
cd /tmp/claude-0/s/202864302976/scratchpad/tel; adb reverse tcp:8099 tcp:8099 >/dev/null
[ "$1" = tut ] && { touch tut; while [ -f tut ]; do sleep 2; done; exit; }
if [ "$1" = kur ]; then # telefondaki paketten yalnızca farkı gönderir, orada birleştirip kurar
  b=$(date +%s); K=../kucuk; P=com.gtarayici.browser.debug
  { cp $K/yeni.apk $K/yeni-kur.apk; M=$(python3 ../yama/yama.py $K/b.apk $K/yeni-kur.apk $K/fark); echo "$M"; M=${M##* }
    adb push ../yama/yama.jar $K/fark /data/local/tmp/
    adb shell "cd /data/local/tmp; E=\$(pm path $P | sed s/package://); CLASSPATH=yama.jar app_process /system/bin Yama \$E fark gt-yeni.apk && md5sum gt-yeni.apk | grep -q $M && pm install -r -t gt-yeni.apk; rm -f gt-yeni.apk fark yama.jar" | tee /tmp/kur.$$
    if grep -q Success /tmp/kur.$$; then mv $K/yeni-kur.apk $K/b.apk; else cp $K/yeni.apk $K/b.apk; adb install --no-incremental -r -t $K/b.apk; fi
    rm -f /tmp/kur.$$; echo "süre $(( $(date +%s)-b )) sn"; } > cikti-kur.txt 2>&1; exit
fi
PYTHONUNBUFFERED=1 python3 telefon.py "$2" $3 > cikti-$1.txt 2>&1; echo "çıkış $?" >> cikti-$1.txt
