#!/usr/bin/env bash
set -euo pipefail
mkdir -p fullscreen-render
adb install "$RUNNER_TEMP/current-apks/app.apk"
adb install "$RUNNER_TEMP/current-apks/test.apk"
# The app honors users' disabled animations; run simulated motion with animations enabled.
adb shell settings put global animator_duration_scale 1
bash scripts/rc38_ci/instrument.sh fullscreen-render/performance-test.txt 'com.sockc.motodash.VehicleFullscreenPerformanceTest#actualFullscreenRendererBenchmark'
adb exec-out run-as com.sockc.motodash cat files/fullscreen-performance.json > fullscreen-render/fullscreen-performance.json
python3 -m json.tool fullscreen-render/fullscreen-performance.json >/dev/null
bash scripts/rc38_ci/instrument.sh fullscreen-render/render-test.txt com.sockc.motodash.VehicleFullscreenRenderTest
for name in OFFLINE READY RIDE_0 RIDE_10 RIDE_30 RIDE_50 RIDE_80 CHARGING PAUSED FULL CLOUD_CHARGE CLOUD_STALE STALE AA_RIDE LIGHT NARROW-LARGE-FONT; do
  adb pull "/sdcard/Download/MotoDashV182/RC38RC2-$name.png" "fullscreen-render/RC38RC2-$name.png"
done
python3 - <<'PY'
import pathlib,struct
files=list(pathlib.Path('fullscreen-render').glob('RC38RC2*.png'))
assert len(files)==16, 'required real emulator screenshots missing'
for p in files:
 b=p.read_bytes(); assert b[:8]==b'\x89PNG\r\n\x1a\n' and b[-8:]==b'IEND\xaeB\x60\x82',p
 w,h=struct.unpack('>II',b[16:24]); assert min(w,h)>=200 and (w>h or 'NARROW-LARGE-FONT' in p.name),(p,w,h)
PY
# Optional video is a separate benchmark invocation; never measure FPS with recorder overhead.
if adb shell command -v screenrecord >/dev/null 2>&1; then
  adb shell screenrecord --time-limit 90 /sdcard/rc38-rc2-demo.mp4 > fullscreen-render/screenrecord.txt 2>&1 &
  record=$!
  if ! bash scripts/rc38_ci/instrument.sh fullscreen-render/recording-test.txt 'com.sockc.motodash.VehicleFullscreenPerformanceTest#actualFullscreenRendererBenchmark' -e fullscreenRecording true; then
    echo "Optional recording invocation failed; see recording-test.txt" >> fullscreen-render/screenrecord.txt
  fi
  adb shell pkill -INT screenrecord || true
  wait "$record" || true
  adb pull /sdcard/rc38-rc2-demo.mp4 fullscreen-render/demo.mp4 || rm -f fullscreen-render/demo.mp4
  [[ ! -f fullscreen-render/demo.mp4 || -s fullscreen-render/demo.mp4 ]] || rm -f fullscreen-render/demo.mp4
fi
