#!/usr/bin/env bash
set -euo pipefail
mkdir -p theme-render
for scene in 3 4 7 8; do
  name="UI-RC2-GT-wide-${scene}.png"
  adb pull "/sdcard/Download/MotoDashV182/$name" "theme-render/$name"
  test -s "theme-render/$name"
done
for scene in 0 1 2 3 4 5 6 7 8; do
  for mode in day night; do
    name="GT-$mode-$scene.png"
    adb pull "/sdcard/Download/MotoDashV182/$name" "theme-render/$name"
    test -s "theme-render/$name"
  done
done
