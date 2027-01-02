#!/usr/bin/env python3
import subprocess
BASE="964df52d602784879bacffd4b920a981390ca184"
subprocess.run(["git","merge-base","--is-ancestor",BASE,"HEAD"],check=True)
paths=set(subprocess.check_output(["git","diff","--name-only",BASE,"HEAD"],text=True).splitlines())
# Exact allowlist: all collection, protocol, store, asset capture, cloud/control,
# service, history and Android Auto Surface implementation files must remain unchanged.
allowed={
    '.github/workflows/v0.38-rc3.yml',
    'app/build.gradle.kts',
    'app/src/main/java/com/sockc/motodash/HomeFxEffects.kt',
    'app/src/main/java/com/sockc/motodash/HomeOverview.kt',
    'app/src/main/java/com/sockc/motodash/SmartHomeVehicleHud.kt',
    'app/src/test/java/com/sockc/motodash/HomeFxPolicyTest.kt',
    'app/src/androidTest/java/com/sockc/motodash/SmartHomeRenderTest.kt',
    'app/src/androidTest/java/com/sockc/motodash/FullscreenMotionSettingsTest.kt',
    'app/src/androidTest/java/com/sockc/motodash/VehicleFullscreenLayoutTest.kt',
    'app/src/androidTest/java/com/sockc/motodash/VehicleFullscreenPerformanceTest.kt',
    'app/src/main/java/com/sockc/motodash/FullscreenKinematics.kt',
    'app/src/main/java/com/sockc/motodash/FullscreenRidingBackground.kt',
    'app/src/main/java/com/sockc/motodash/HomeVehicleAppearance.kt',
    'app/src/main/java/com/sockc/motodash/VehicleFullscreen.kt',
    'app/src/main/java/com/sockc/motodash/VehicleFullscreenArt.kt',
    'app/src/test/java/com/sockc/motodash/FullscreenKinematicsTest.kt',
    'docs/RC3_FULLSCREEN_ACCEPTANCE.md',
    'docs/v0.38-rc3-ci.md',
    'scripts/rc38_ci/fullscreen.sh',
    'scripts/rc38_ci/history.json',
    'scripts/rc38_ci/history.py',
    'scripts/rc38_ci/layout_comparison.py',
    'scripts/rc38_ci/navigation.sh',
    'scripts/rc38_ci/test_history.py',
    'scripts/rc38_ci/timing.py',
    'scripts/rc38_ci/verify_current.py',
    'scripts/rc38_ci/verify_scope.py',
}
if unexpected:=paths-allowed: raise SystemExit("Unexpected RC3 source scope: "+repr(sorted(unexpected)))
if not paths: raise SystemExit("RC3 diff empty")
print(f"PASS exact RC3 source scope: {len(paths)} files")
