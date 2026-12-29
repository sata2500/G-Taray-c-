#!/bin/bash
# durum.sh <ad> : önemli satırlar
grep -vE "E/(GeckoConsole|WebExtensions|GeckoLibLoad)|I/Choreographer" /tmp/claude-0/s/202864302976/scratchpad/tel/cikti-$1.txt | cut -c1-420 | tail -${2:-40}; tail -1 /tmp/claude-0/s/202864302976/scratchpad/kopru2.txt | cut -c1-90
