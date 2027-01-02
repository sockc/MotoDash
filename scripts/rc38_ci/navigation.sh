#!/usr/bin/env bash
set -euo pipefail
adb install "$RUNNER_TEMP/history/v0342-upgrade/app.apk"
adb shell am start -n com.sockc.motodash/.MainActivity
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=91'
adb shell am force-stop com.sockc.motodash
printf 'v034-existing-appdata' | adb shell "run-as com.sockc.motodash sh -c 'mkdir -p files; cat > files/asset_rc8_review_upgrade_marker'"
adb install -r "$RUNNER_TEMP/history/rc101-upgrade/app.apk"
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=142'
adb shell am start -n com.sockc.motodash/.MainActivity
adb shell am force-stop com.sockc.motodash
adb shell run-as com.sockc.motodash cat files/asset_rc8_review_upgrade_marker | grep v034-existing-appdata
printf '%s' '{"format":"MotoDashControlledStage1","run":"00000000-0000-4000-8000-000000000142","source":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","raw":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","profile":"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc","presence":"dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd","report":"RC10 安装及切换准备验收\n结果：PASS"}' | adb shell "run-as com.sockc.motodash sh -c 'cat > files/asset-controlled-stage-v1.json'"
printf '%s' '{"format":"MotoDashControlledStage1","run":"00000000-0000-4000-8000-000000000142","source":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","raw":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","profile":"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc","presence":"dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd","report":"PAUSED"}' | adb shell "run-as com.sockc.motodash sh -c 'cat > files/asset-runtime-cutover-v1.json'"
adb shell run-as com.sockc.motodash touch files/asset_release_upgrade_fixture
adb shell run-as com.sockc.motodash sha256sum files/asset-controlled-stage-v1.json > "$RUNNER_TEMP/legacy-receipt.before"
adb shell run-as com.sockc.motodash sha256sum files/asset-runtime-cutover-v1.json > "$RUNNER_TEMP/active-receipt.before"
adb install -r "$RUNNER_TEMP/history/rc36-76-upgrade/app.apk"
adb shell dumpsys package com.sockc.motodash | grep "versionCode=157"
adb shell run-as com.sockc.motodash sha256sum files/asset-controlled-stage-v1.json > "$RUNNER_TEMP/legacy-receipt.rc3"
diff "$RUNNER_TEMP/legacy-receipt.before" "$RUNNER_TEMP/legacy-receipt.rc3"
adb shell run-as com.sockc.motodash sha256sum files/asset-runtime-cutover-v1.json > "$RUNNER_TEMP/active-receipt.rc3"
diff "$RUNNER_TEMP/active-receipt.before" "$RUNNER_TEMP/active-receipt.rc3"
adb install -r "$RUNNER_TEMP/history/rc37-1-upgrade/app.apk"
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=159'
adb shell run-as com.sockc.motodash cat files/asset_rc8_review_upgrade_marker | grep v034-existing-appdata
adb install -r "$RUNNER_TEMP/history/rc37-2-upgrade/app.apk"
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=160'
adb shell run-as com.sockc.motodash cat files/asset_rc8_review_upgrade_marker | grep v034-existing-appdata
adb install -r "$RUNNER_TEMP/history/rc37-3-upgrade/app.apk"
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=161'
adb shell run-as com.sockc.motodash cat files/asset_rc8_review_upgrade_marker | grep v034-existing-appdata
adb install -r "$RUNNER_TEMP/history/rc37-4-upgrade/app.apk"
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=162'
adb shell run-as com.sockc.motodash cat files/asset_rc8_review_upgrade_marker | grep v034-existing-appdata
adb install -r "$RUNNER_TEMP/history/rc37-41-upgrade/app.apk"
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=163'
adb shell run-as com.sockc.motodash cat files/asset_rc8_review_upgrade_marker | grep v034-existing-appdata
adb install -r "$RUNNER_TEMP/history/rc37-5-upgrade/app.apk"
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=164'
adb shell run-as com.sockc.motodash cat files/asset_rc8_review_upgrade_marker | grep v034-existing-appdata
adb install -r "$RUNNER_TEMP/current-apks/test.apk"
adb shell am instrument -w -e class 'com.sockc.motodash.Rc6OverlayHistoryProofTest#seedRc5' com.sockc.motodash.test/androidx.test.runner.AndroidJUnitRunner > "$RUNNER_TEMP/rc6-raw-seed.txt"
cat "$RUNNER_TEMP/rc6-raw-seed.txt"
grep -F 'OK (1 test)' "$RUNNER_TEMP/rc6-raw-seed.txt"
adb shell run-as com.sockc.motodash cat files/rc6-overlay-raw-fingerprint.txt | tee "$RUNNER_TEMP/rc6-raw.before"
test -s "$RUNNER_TEMP/rc6-raw.before"
adb install -r "$RUNNER_TEMP/history/rc37-6-upgrade/app.apk"
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=165'
adb shell run-as com.sockc.motodash cat files/rc6-overlay-raw-fingerprint.txt > "$RUNNER_TEMP/rc6-raw.after-install"
diff "$RUNNER_TEMP/rc6-raw.before" "$RUNNER_TEMP/rc6-raw.after-install"
adb shell am instrument -w -e class 'com.sockc.motodash.Rc6OverlayHistoryProofTest#verifyRc6' com.sockc.motodash.test/androidx.test.runner.AndroidJUnitRunner > "$RUNNER_TEMP/rc6-raw-verify.txt"
cat "$RUNNER_TEMP/rc6-raw-verify.txt"
grep -F 'OK (1 test)' "$RUNNER_TEMP/rc6-raw-verify.txt"
adb install -r "$RUNNER_TEMP/history/rc37-7-upgrade/app.apk"
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=166'
adb shell run-as com.sockc.motodash cat files/asset_rc8_review_upgrade_marker | grep v034-existing-appdata
adb install -r "$RUNNER_TEMP/history/rc37-8-upgrade/app.apk"
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=167'
adb shell run-as com.sockc.motodash cat files/asset_rc8_review_upgrade_marker | grep v034-existing-appdata
adb install -r "$RUNNER_TEMP/history/rc37-9-upgrade/app.apk"
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=168'
adb shell run-as com.sockc.motodash cat files/asset_rc8_review_upgrade_marker | grep v034-existing-appdata
adb install -r "$RUNNER_TEMP/history/v037-upgrade/app.apk"
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=169'
adb shell run-as com.sockc.motodash cat files/asset_rc8_review_upgrade_marker | grep v034-existing-appdata
adb install -r "$RUNNER_TEMP/history/rc38-1-upgrade/app.apk"
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=170'
adb shell run-as com.sockc.motodash cat files/asset_rc8_review_upgrade_marker | grep v034-existing-appdata
adb install -r "$RUNNER_TEMP/history/rc38-2-upgrade/app.apk"
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=171'
adb shell run-as com.sockc.motodash cat files/asset_rc8_review_upgrade_marker | grep v034-existing-appdata
adb shell run-as com.sockc.motodash sha256sum files/asset_rc8_review_upgrade_marker files/asset-controlled-stage-v1.json files/asset-runtime-cutover-v1.json files/asset_release_upgrade_fixture > "$RUNNER_TEMP/rc2-to-rc3-before.txt"
test -s "$RUNNER_TEMP/rc2-to-rc3-before.txt"
adb install -r "$RUNNER_TEMP/current-apks/app.apk"
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=176'
adb shell run-as com.sockc.motodash sha256sum files/asset_rc8_review_upgrade_marker files/asset-controlled-stage-v1.json files/asset-runtime-cutover-v1.json files/asset_release_upgrade_fixture > "$RUNNER_TEMP/rc2-to-rc3-after.txt"
diff "$RUNNER_TEMP/rc2-to-rc3-before.txt" "$RUNNER_TEMP/rc2-to-rc3-after.txt"
adb shell run-as com.sockc.motodash cat files/asset_rc8_review_upgrade_marker | grep v034-existing-appdata
adb install -r "$RUNNER_TEMP/current-apks/test.apk"
adb shell am instrument -w -e requireUpgradeFixture true -e class 'com.sockc.motodash.AssetRuntimeCutoverTest#pausedReceiptSurvivesCoverUpgrade' com.sockc.motodash.test/androidx.test.runner.AndroidJUnitRunner > "$RUNNER_TEMP/upgrade-result.txt"
cat "$RUNNER_TEMP/upgrade-result.txt"
grep -F 'OK (1 test)' "$RUNNER_TEMP/upgrade-result.txt"
adb shell run-as com.sockc.motodash sha256sum files/asset-controlled-stage-v1.json > "$RUNNER_TEMP/legacy-receipt.after"
diff "$RUNNER_TEMP/legacy-receipt.before" "$RUNNER_TEMP/legacy-receipt.after"
adb shell run-as com.sockc.motodash sha256sum files/asset-runtime-cutover-v1.json > "$RUNNER_TEMP/active-receipt.after"
diff "$RUNNER_TEMP/active-receipt.before" "$RUNNER_TEMP/active-receipt.after"
adb shell am force-stop com.sockc.motodash
adb shell run-as com.sockc.motodash rm files/asset_release_upgrade_fixture files/asset-controlled-stage-v1.json files/asset-runtime-cutover-v1.json
adb shell am instrument -w -e class com.sockc.motodash.Rc4WakeIntegrationTest com.sockc.motodash.test/androidx.test.runner.AndroidJUnitRunner > "$RUNNER_TEMP/rc4-wake-result.txt"
cat "$RUNNER_TEMP/rc4-wake-result.txt"
grep -F 'OK (1 test)' "$RUNNER_TEMP/rc4-wake-result.txt"
adb shell settings put global animator_duration_scale 1
bash scripts/rc38_ci/instrument.sh "$RUNNER_TEMP/api35-regression.txt" "$(paste -sd, scripts/rc38_ci/api35-classes.txt)"
bash scripts/export_v183_renders.sh
for layout in wide split; do for theme in HALO MECHANICAL PULSE DIGITAL; do f="RC834-$layout-standby-$theme.png"; adb pull "/sdcard/Download/MotoDashV182/$f" "theme-render/$f"; test -s "theme-render/$f"; done; for theme in LIQUID RING MATRIX BAR; do f="RC834-$layout-charge-$theme.png"; adb pull "/sdcard/Download/MotoDashV182/$f" "theme-render/$f"; test -s "theme-render/$f"; done; done
for layout in wide split; do for theme in day night; do for standby in HALO MECHANICAL PULSE DIGITAL FX; do f="RC836-$layout-$theme-standby-$standby.png"; adb pull "/sdcard/Download/MotoDashV182/$f" "theme-render/$f"; test -s "theme-render/$f" || exit 1; done; for charge in LIQUID RING MATRIX BAR; do f="RC836-$layout-$theme-charge-$charge.png"; adb pull "/sdcard/Download/MotoDashV182/$f" "theme-render/$f"; test -s "theme-render/$f" || exit 1; done; for state in BOOT PAUSED AWAITING COMPLETE; do f="RC836-$layout-$theme-state-$state.png"; adb pull "/sdcard/Download/MotoDashV182/$f" "theme-render/$f"; test -s "theme-render/$f" || exit 1; done; done; done
for layout in wide split; do for theme in day night; do f="RC93-$layout-$theme-FX.png"; adb pull "/sdcard/Download/MotoDashV182/$f" "theme-render/$f"; test -s "theme-render/$f" || exit 1; done; done
for layout in wide split; do for theme in day night; do for scene in BOOT STANDBY; do f="RC364-$layout-$theme-$scene-FX.png"; adb pull "/sdcard/Download/MotoDashV182/$f" "theme-render/$f"; test -s "theme-render/$f" || exit 1; done; done; done
bash scripts/export_ui_rc1_renders.sh
bash scripts/export_ui_rc2_renders.sh
adb pull /sdcard/Download/MotoDashV182/RC820-device-status.png theme-render/RC820-device-status.png
test -s theme-render/RC820-device-status.png
for f in RC826-device-overview.png RC826-wake-permissions.png RC826-presence.png; do adb pull "/sdcard/Download/MotoDashV182/$f" "theme-render/$f"; test -s "theme-render/$f"; done
adb pull "/sdcard/Download/MotoDashV182/RC71-cloud-charge-controls.png" "theme-render/RC71-cloud-charge-controls.png"; test -s "theme-render/RC71-cloud-charge-controls.png"
for item in RC73-cloud-detail-night.png RC73-cloud-detail-day.png; do adb pull "/sdcard/Download/MotoDashV182/$item" "theme-render/$item"; test -s "theme-render/$item"; done
for scene in OFFLINE APPROACHING PREPARING RIDING TEMPORARY_STOP PARKED CHARGING CHARGE_PAUSED UNKNOWN light-riding narrow-largefont short-viewport RIDING-detail PARKED-detail CHARGING-detail; do f="RC830-$scene.png"; adb pull "/sdcard/Download/MotoDashV182/$f" "theme-render/$f"; test -s "theme-render/$f"; done
# Separate fresh-install smoke check on the CI emulator only.
# Capture the FULL package list before matching. grep -q on adb's streaming
# output under pipefail can close the pipe early (SIGPIPE), silently skipping
# a required uninstall even though the target package exists.
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
for pkg in com.sockc.motodash.test com.sockc.motodash; do
  packages="$(adb shell pm list packages | tr -d '\r')"
  if grep -Fx "package:$pkg" <<< "$packages" >/dev/null; then
    echo "Fresh-install preparation: uninstall $pkg on CI emulator"
    adb uninstall "$pkg"
  fi
  packages="$(adb shell pm list packages | tr -d '\r')"
  if grep -Fx "package:$pkg" <<< "$packages" >/dev/null; then
    echo "Fresh-install preparation FAILED: $pkg remains installed"
    exit 1
  fi
  echo "Fresh-install preparation PASS: $pkg absent"
done
adb install "$RUNNER_TEMP/current-apks/app.apk"
adb shell dumpsys package com.sockc.motodash | grep 'versionCode=176'
adb shell am start -W -n com.sockc.motodash/.MainActivity | tee "$RUNNER_TEMP/fresh-install.txt"
grep -F 'Status: ok' "$RUNNER_TEMP/fresh-install.txt"
sleep 2
adb shell run-as com.sockc.motodash test ! -e files/asset_rc8_review_upgrade_marker
adb shell pidof com.sockc.motodash
