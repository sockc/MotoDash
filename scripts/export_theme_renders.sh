#!/usr/bin/env bash
set -euo pipefail
mkdir -p theme-render
for theme in GT CYBER RACE MINIMAL CURVE; do
  for size in wide compact; do
    name="$theme-$size.png"
    adb pull "/data/local/tmp/motodash-v181-$name" "theme-render/$name"
    python3 -c 'import struct,sys; p=open(sys.argv[1],"rb").read(); assert p[:8]==b"\x89PNG\r\n\x1a\n" and p[-8:]==b"IEND\xaeB\x60\x82"; w,h=struct.unpack(">II",p[16:24]); assert w in (329,618) and h>=237, (w,h)' "theme-render/$name"
  done
done
