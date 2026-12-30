#!/bin/bash
# ozet.sh: biten/süren bölümlerin kısa sonucu; en çok 100 sn bir bölüm bitişi bekler
cd /tmp/claude-0/s/202864302976/scratchpad/tel; n=$(wc -l < sira.log); for i in $(seq 1 ${1:-10}); do [ $(wc -l < sira.log) != $n ] && break; sleep 10; done
tail -${2:-3} sira.log; for a in $(tail -${2:-3} sira.log | awk '{print $2}'); do [ -f cikti-$a.txt ] && { echo "== $a"; grep -E "  OK|  YOK|adım geçti|çökme:|HATA" cikti-$a.txt | cut -c1-260; }; done
