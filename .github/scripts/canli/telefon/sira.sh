#!/bin/bash
# sıradaki bölümleri art arda çalıştırır (sira.txt: "ad adımlar [ilk]")
cd "$(dirname "$0")"
while pgrep -f telefon.py >/dev/null; do sleep 2; done
while true; do
  l=$(head -1 sira.txt); [ -z "$l" ] && { sleep 3; [ -f dur ] && exit; continue; }
  sed -i 1d sira.txt; echo "$(date +%T) $l" >> sira.log
  ./kos.sh $l
done
