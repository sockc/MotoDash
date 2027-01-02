#!/usr/bin/env bash
set -euo pipefail
mkdir -p fullscreen-render
adb install "$RUNNER_TEMP/current-apks/app.apk"
adb install "$RUNNER_TEMP/current-apks/test.apk"
# The app honors users' disabled animations; run simulated motion with animations enabled.
adb shell settings put global animator_duration_scale 1
# The disposable emulator's first-ever immersive-mode education dialog is
# SystemUI, not MotoDash. Pre-acknowledge it only on this emulator, before
# starting any fullscreen fixture, so the entire real dashboard is recorded.
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r\n')" = 1
adb shell settings put secure immersive_mode_confirmations confirmed
test "$(adb shell settings get secure immersive_mode_confirmations | tr -d '\r\n')" = confirmed
bash scripts/rc38_ci/instrument.sh fullscreen-render/performance-test.txt 'com.sockc.motodash.VehicleFullscreenPerformanceTest#actualFullscreenRendererBenchmark'
adb exec-out run-as com.sockc.motodash cat files/fullscreen-performance.json > fullscreen-render/fullscreen-performance.json
python3 -m json.tool fullscreen-render/fullscreen-performance.json >/dev/null
bash scripts/rc38_ci/instrument.sh fullscreen-render/render-test.txt com.sockc.motodash.VehicleFullscreenRenderTest
for name in OFFLINE READY RIDE_0 RIDE_10 RIDE_30 RIDE_50 RIDE_80 CHARGING PAUSED FULL CLOUD_CHARGE CLOUD_STALE STALE AA_RIDE LIGHT NARROW-LARGE-FONT; do
  adb pull "/sdcard/Download/MotoDashV182/RC38RC2-$name.png" "fullscreen-render/RC38RC3-$name.png"
done
python3 - <<'PY'
import pathlib,struct
files=list(pathlib.Path('fullscreen-render').glob('RC38RC3-*.png'))
assert len(files)==16, 'required real emulator screenshots missing'
for p in files:
 b=p.read_bytes(); assert b[:8]==b'\x89PNG\r\n\x1a\n' and b[-8:]==b'IEND\xaeB\x60\x82',p
 w,h=struct.unpack('>II',b[16:24]); assert min(w,h)>=200 and (w>h or 'NARROW-LARGE-FONT' in p.name),(p,w,h)
PY
# Actual geometry acceptance is separate from the previous scene fixture.
bash scripts/rc38_ci/instrument.sh fullscreen-render/layout-test.txt com.sockc.motodash.VehicleFullscreenLayoutTest
adb logcat -d -s FullscreenLayout:I '*:S' > fullscreen-render/layout-geometry.txt
grep -F FullscreenLayout fullscreen-render/layout-geometry.txt
for name in RIDE-DARK RIDE-LIGHT NARROW-LARGE-FONT CHARGE-ENLARGED; do
  adb pull "/sdcard/Download/MotoDashV182/RC38RC3-LAYOUT-$name.png" "fullscreen-render/RC38RC3-LAYOUT-$name.png"
done
python3 - <<'PYLAYOUT'
import pathlib,struct
files=list(pathlib.Path("fullscreen-render").glob("RC38RC3-LAYOUT-*.png"))
assert len(files)==4,"Missing actual measured layout renders"
for p in files:
 b=p.read_bytes();assert b[:8]==b"\x89PNG\r\n\x1a\n" and b[-8:]==b"IEND\xaeB\x60\x82",p
 w,h=struct.unpack(">II",b[16:24]);assert min(w,h)>=200 and (w>h or "NARROW-LARGE-FONT" in p.name),(p,w,h)
PYLAYOUT
# Dedicated landscape demonstration is isolated from measured FPS.
# Remove previous-run proof so a failed or not-started phase cannot export stale evidence.
adb shell run-as com.sockc.motodash sh -c "'rm -f files/fullscreen-demo-ready files/fullscreen-demo-start files/fullscreen-recording-run.json files/rc3-demo-*.png'"
collect_demo_proof() {
  # Collect partial proof before failing an instrumentation/video gate. This
  # never marks a failed run as passed; it merely preserves the exact artifacts.
  adb exec-out run-as com.sockc.motodash cat files/fullscreen-recording-run.json > fullscreen-render/fullscreen-recording-run.json
  adb shell run-as com.sockc.motodash ls files | tr -d '\r' | grep '^rc3-demo-.*\.png$' | while IFS= read -r file; do
    [[ "$file" =~ ^rc3-demo-[A-Za-z0-9_-]+\.png$ ]]
    adb exec-out run-as com.sockc.motodash cat "files/$file" > "fullscreen-render/$file"
  done
}
result=0
adb shell rm -f /sdcard/rc38-rc3-demo.mp4
if adb shell command -v screenrecord >/dev/null 2>&1; then
  bash scripts/rc38_ci/instrument.sh fullscreen-render/recording-test.txt 'com.sockc.motodash.VehicleFullscreenPerformanceTest#actualFullscreenDemonstration' -e fullscreenRecording true &
  demo=$!
  ready=0
  for attempt in $(seq 1 150); do
    if adb shell run-as com.sockc.motodash test -f files/fullscreen-demo-ready; then ready=1; break; fi
    if ! kill -0 "$demo" 2>/dev/null; then break; fi
    sleep 0.2
  done
  if [[ "$ready" != 1 ]]; then
    wait "$demo" || true
    echo "::error::Landscape demo never reached ready marker"
    collect_demo_proof || true
    exit 1
  fi
  size=$(adb shell run-as com.sockc.motodash cat files/fullscreen-demo-ready | tr -d '\r\n')
  [[ "$size" =~ ^[0-9]+x[0-9]+$ ]]
  width=${size%x*}; height=${size#*x}
  (( width > height && width % 2 == 0 && height % 2 == 0 ))
  adb shell screenrecord --size "$size" --time-limit 90 /sdcard/rc38-rc3-demo.mp4 > fullscreen-render/screenrecord.txt 2>&1 &
  record=$!
  sleep 0.5
  adb shell run-as com.sockc.motodash touch files/fullscreen-demo-start
  result=0
  wait "$demo" || result=$?
  adb shell pkill -INT screenrecord || true
  wait "$record" || true
  if [[ "$result" != 0 ]]; then
    adb pull /sdcard/rc38-rc3-demo.mp4 fullscreen-render/demo.mp4 || true
    collect_demo_proof || true
    exit "$result"
  fi
  collect_demo_proof
  adb pull /sdcard/rc38-rc3-demo.mp4 fullscreen-render/demo.mp4
  ffprobe -v error -select_streams v:0 -show_streams -show_format -of json fullscreen-render/demo.mp4 > fullscreen-render/demo-video-proof.json
  python3 - <<'PYVIDEO'
import json
j=json.load(open("fullscreen-render/demo-video-proof.json"))
s=j["streams"][0]
assert s["codec_name"]=="h264" and s["width"]>s["height"] and float(j["format"]["duration"])>=10, s
PYVIDEO
  ffmpeg -v error -xerror -i fullscreen-render/demo.mp4 -map 0:v:0 -f null -
else
  echo "screenrecord unavailable: real-frame demo still required." > fullscreen-render/screenrecord.txt
  bash scripts/rc38_ci/instrument.sh fullscreen-render/recording-test.txt 'com.sockc.motodash.VehicleFullscreenPerformanceTest#actualFullscreenDemonstration' || result=$?
  if [[ "$result" != 0 ]]; then
    collect_demo_proof || true
    exit "$result"
  fi
  collect_demo_proof
fi
python3 -m json.tool fullscreen-render/fullscreen-recording-run.json >/dev/null
python3 - <<'PYDEMO'
import pathlib,struct
files=list(pathlib.Path("fullscreen-render").glob("rc3-demo-*.png"))
import json
report=json.load(open("fullscreen-render/fullscreen-recording-run.json"))
phases="OFFLINE READY RIDE_0 RIDE_10 RIDE_30 RIDE_50 RIDE_80 BACKGROUND_ONLY REGEN TEMP_STOP CHARGING PAUSED FULL AA_RIDE LIGHT".split()
assert report["status"]=="PASS" and report["appVersion"]=="0.38-rc3.1",report
assert [p["phase"] for p in report["actualScreenshotPairs"]]==phases,report
expected={"rc3-demo-ready.png"} | {f"rc3-demo-{phase}-{side}.png" for phase in phases for side in ("a","b")}
assert {p.name for p in files}==expected,"Missing actual demo frame pairs"
if pathlib.Path("fullscreen-render/demo-video-proof.json").is_file():
 video=json.load(open("fullscreen-render/demo-video-proof.json"))
 assert float(video["format"]["duration"])>=report["elapsedMs"]/1000-3,"Recording ended before completed demo"

for p in files:
 b=p.read_bytes();assert b[:8]==b"\x89PNG\r\n\x1a\n" and b[-8:]==b"IEND\xaeB`\x82",p
 w,h=struct.unpack(">II",b[16:24]);assert w>h and h>=200,(p,w,h)
PYDEMO
