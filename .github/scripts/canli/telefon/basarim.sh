P=com.gtarayici.browser.benchmark; A=$P/com.gtarayici.browser.MainActivity
soguk(){ for i in 1 2 3 4 5; do am force-stop $P; sleep 2; am start -W -n $A | grep TotalTime; sleep 4; done; }
kare(){ dumpsys gfxinfo $P reset >/dev/null; eval "$2"; echo "$1: $(dumpsys gfxinfo $P | grep -E 'Total frames|Janky frames:|50th|90th|95th|99th' | head -6 | tr -s ' \n' ' ')"; }
kay(){ for i in 1 2 3; do input swipe 540 1800 540 700 250; sleep 0.5; done; for i in 1 2 3; do input swipe 540 700 540 1800 250; sleep 0.5; done; }
