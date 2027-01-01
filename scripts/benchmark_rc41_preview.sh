#!/usr/bin/env bash
# Build exact RC4 and candidate with identical benchmark source, then run both
# sequentially on one emulator. This never calls the AA host/vehicle or migration.
set -euo pipefail
root=$(git rev-parse --show-toplevel)
base=21de6390de0fdcb0e98dacffd67c479e48ef89b6
test_path=app/src/androidTest/java/com/sockc/motodash/AnimationSettingsPerformanceTest.kt
mode=${1:?prepare or run}
baseline=${2:?absolute baseline worktree}
out=${3:?absolute artifact directory}
mkdir -p "$out"
case "$mode" in
prepare)
  git worktree add --detach "$baseline" "$base"
  test "$(git -C "$baseline" rev-parse HEAD)" = "$base"
  test -z "$(git -C "$baseline" status --porcelain)"
  cp "$root/$test_path" "$baseline/$test_path"
  cmp "$root/$test_path" "$baseline/$test_path"
  {
    printf 'baseline_commit=%s\ncandidate_commit=%s\n' "$base" "$(git -C "$root" rev-parse HEAD)"
    printf 'identical_test_sha256='
    sha256sum "$root/$test_path" | cut -d ' ' -f1
    printf 'baseline_worktree_only_added_test:\n'
    git -C "$baseline" status --porcelain
  } | tee "$out/provenance.txt"
  gradle --no-daemon -p "$baseline" :app:assembleDebug :app:assembleDebugAndroidTest
  gradle --no-daemon -p "$root" :app:assembleDebug :app:assembleDebugAndroidTest
  for dir in "$baseline" "$root"; do
    test -s "$dir/app/build/outputs/apk/debug/app-debug.apk"
    test -s "$dir/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
  done
  {
    printf 'baseline app/test SHA-256:\n'
    sha256sum "$baseline/app/build/outputs/apk/debug/app-debug.apk" "$baseline/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
    printf 'candidate app/test SHA-256:\n'
    sha256sum "$root/app/build/outputs/apk/debug/app-debug.apk" "$root/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
  } >> "$out/provenance.txt"
  ;;
run)
  test -s "$out/provenance.txt"
  cmp "$root/$test_path" "$baseline/$test_path"
  adb wait-for-device
  adb shell input keyevent KEYCODE_WAKEUP || true
  adb shell wm dismiss-keyguard || true
  {
    adb devices -l
    adb shell getprop ro.build.version.sdk
    adb shell getprop ro.product.model
    adb shell wm size
    adb shell wm density
    for setting in window_animation_scale transition_animation_scale animator_duration_scale; do
      printf '%s=' "$setting"; adb shell settings get global "$setting"
    done
  } > "$out/emulator.txt"
  run_one() {
    local name=$1 src=$2 code=$3 dest="$out/$1"
    mkdir -p "$dest"
    # Do not reuse app data, caches, or instrumentation between the two builds.
    adb uninstall com.sockc.motodash.test >/dev/null 2>&1 || true
    adb uninstall com.sockc.motodash >/dev/null 2>&1 || true
    adb install -g "$src/app/build/outputs/apk/debug/app-debug.apk" || return 1
    adb install -g "$src/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk" || return 1
    adb shell dumpsys package com.sockc.motodash > "$dest/installed-package.txt" || return 1
    grep -q "versionCode=$code " "$dest/installed-package.txt" || return 1
    local result=0
    adb shell am instrument -w -e class 'com.sockc.motodash.AnimationSettingsPerformanceTest#actualSettingsInteractivePreviewBenchmark' com.sockc.motodash.test/androidx.test.runner.AndroidJUnitRunner \
      | tee "$dest/instrumentation.txt" || result=1
    adb exec-out run-as com.sockc.motodash cat files/rc41-preview-performance.json > "$dest/preview-performance.json" || result=1
    for file in fx_wide charge_wide charge_split; do
      adb exec-out run-as com.sockc.motodash cat "files/rc41-perf-$file.png" > "$dest/$file.png" || true
    done
    grep -Fq 'OK (1 test)' "$dest/instrumentation.txt" || result=1
    return "$result"
  }
  result=0
  run_one rc4-162 "$baseline" 162 || result=1
  run_one rc4.1-163 "$root" 163 || result=1
  # Summary uses actual raw reports. Missing/failed metrics are never invented.
  python3 - "$out" <<'PY' || result=1
import json, sys
from pathlib import Path
out=Path(sys.argv[1]); reports={}; valid=True
for label,code in [('rc4-162',162),('rc4.1-163',163)]:
    path=out/label/'preview-performance.json'
    try:
        r=json.loads(path.read_text()); reports[label]=r
        assert r['schema']=='MotoDashAnimationPreviewPerfV1'
        assert r['versionCode']==code and r['status']=='PASS'
        assert r['phaseMeasurements'] and r['allWindowFrameMetrics']>0
    except (OSError,ValueError,KeyError,AssertionError) as e:
        print(label, 'unverified:', repr(e)); valid=False
        reports.pop(label,None)
fields=['elapsedMs','swipes','frameCount','totalMedianMs','totalP95Ms','drawMedianMs','drawP95Ms','layoutMeasureP95Ms','droppedMetricReports']
rows=['build\tphase\t'+'\t'.join(fields)]
for label,r in reports.items():
    for phase in r['phaseMeasurements']:
        def show(v): return '--' if v is None else (f'{v:.3f}' if isinstance(v,float) else str(v))
        rows.append(label+'\t'+phase['phase']+'\t'+'\t'.join(show(phase.get(f)) for f in fields))
(out/'comparison.tsv').write_text('\n'.join(rows)+'\n')
print('\n'.join(rows))
if len(reports)==2:
    a,b=(reports[k]['phaseMeasurements'] for k in ['rc4-162','rc4.1-163'])
    if [x['phase'] for x in a] != [x['phase'] for x in b]:
        print('incomparable phase lists'); valid=False
sys.exit(0 if valid else 1)
PY
  exit "$result"
  ;;
*) echo "Usage: $0 {prepare|run} BASELINE_WORKTREE ARTIFACT_DIR" >&2; exit 2;;
esac
