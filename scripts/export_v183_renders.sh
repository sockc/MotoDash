#!/usr/bin/env bash
set -euo pipefail
mkdir -p theme-render
for theme in GT CYBER RACE MINIMAL CURVE; do
  for size in wide compact; do
    name="$theme-$size.png"
    if ! adb pull "/sdcard/Download/MotoDashV182/$name" "theme-render/$name"; then
      adb exec-out run-as com.sockc.motodash cat "files/theme-render-v182/$name" > "theme-render/$name"
    fi
    python3 -c 'import struct,sys; p=open(sys.argv[1],"rb").read(); assert p[:8]==b"\x89PNG\r\n\x1a\n" and p[-8:]==b"IEND\xaeB\x60\x82"; w,h=struct.unpack(">II",p[16:24]); assert w in (329,618) and h>=237, (w,h)' "theme-render/$name"
  done
done
for mode in day night; do
  for scene in 0 1 2 3 4; do
    name="GT-$mode-$scene.png"
    if ! adb pull "/sdcard/Download/MotoDashV182/$name" "theme-render/$name"; then
      adb exec-out run-as com.sockc.motodash cat "files/theme-render-v182/$name" > "theme-render/$name"
    fi
    python3 -c 'import struct,sys; p=open(sys.argv[1],"rb").read(); assert p[:8]==b"\x89PNG\r\n\x1a\n" and p[-8:]==b"IEND\xaeB\x60\x82"; w,h=struct.unpack(">II",p[16:24]); assert w==329 and h>=301, (w,h)' "theme-render/$name"
  done
done

for page in RANGE RANGE_SPEED RANGE_LIVE RANGE_HISTORY TRIP TRIP_CYCLE TRIP_TODAY TRIP_WEEK BATTERY BATTERY_CELLS BATTERY_COMPARE BATTERY_TEMP; do
  for mode in day night; do
    name="detail-$page-$mode.png"
    if ! adb pull "/sdcard/Download/MotoDashV182/$name" "theme-render/$name"; then
      adb exec-out run-as com.sockc.motodash cat "files/theme-render-v182/$name" > "theme-render/$name"
    fi
    python3 -c 'import struct,sys; p=open(sys.argv[1],"rb").read(); assert p[:8]==b"\x89PNG\r\n\x1a\n" and p[-8:]==b"IEND\xaeB\x60\x82"; assert struct.unpack(">II",p[16:24])==(618,293)' "theme-render/$name"
  done
done

