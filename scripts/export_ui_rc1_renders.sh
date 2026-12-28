#!/usr/bin/env bash
set -euo pipefail
for theme in GT CURVE; do
  for mode in day night; do
    name="UI-RC1-$theme-$mode.png"
    if ! adb pull "/sdcard/Download/MotoDashV182/$name" "theme-render/$name"; then
      adb exec-out run-as com.sockc.motodash cat "files/theme-render-v182/$name" > "theme-render/$name"
    fi
    python3 -c 'import struct,sys; p=open(sys.argv[1],"rb").read(); assert p[:8]==b"\x89PNG\r\n\x1a\n" and p[-8:]==b"IEND\xaeB\x60\x82"; assert struct.unpack(">II",p[16:24])==(618,293)' "theme-render/$name"
  done
done
