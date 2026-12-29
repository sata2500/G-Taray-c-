#!/bin/bash
S=/tmp/claude-0/s/202864302976/scratchpad; export PATH=$S/adb-indir/platform-tools:$PATH ANDROID_SERIAL=127.0.0.1:5599; cd $S/tel; timeout ${2:-100} python3 v.py "$1"
