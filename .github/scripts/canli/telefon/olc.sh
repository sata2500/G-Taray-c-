S=/tmp/claude-0/s/202864302976/scratchpad
o(){ echo "$1: $(adb shell "P=com.gtarayici.browser.benchmark; dumpsys gfxinfo \$P reset >/dev/null; $2; dumpsys gfxinfo \$P framestats" | python3 $S/tel/fs.py | grep -E "komut|swap|toplam" | tr -s ' \n' ' ')"; }
K='input swipe 540 1700 540 900 200; sleep 0.4; input swipe 540 900 540 1700 200; sleep 0.4'
adb shell am start -n com.gtarayici.browser.benchmark/com.gtarayici.browser.MainActivity >/dev/null 2>&1; sleep 3
for i in 1 2 3; do o "sekmeler aç" 'input tap 859 2235; sleep 1'; o "sekmeler kapa" 'input keyevent 4; sleep 1'; done
adb shell 'input tap 859 2235; sleep 1.5'; o "sekmelerde kaydırma" "$K"; o "sekmelerde kaydırma" "$K"; adb shell 'input keyevent 4; sleep 1'
