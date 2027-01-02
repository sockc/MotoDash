#!/usr/bin/env python3
import subprocess
BASE="964df52d602784879bacffd4b920a981390ca184"
subprocess.run(["git","merge-base","--is-ancestor",BASE,"HEAD"],check=True)
paths=set(subprocess.check_output(["git","diff","--name-only",BASE,"HEAD"],text=True).splitlines())
# Exact allowlist: core collection, protocol, store, cloud/control, service and AA Surface registration/render worker remain unchanged. SurfaceAnimation is presentation policy only.
allowed={
    'app/src/androidTest/java/com/sockc/motodash/VehicleFullscreenRenderTest.kt',
    'app/src/main/java/com/sockc/motodash/SurfaceAnimation.kt',
    'app/src/main/java/com/sockc/motodash/ChargeEtaProjection.kt',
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
RC32="e6012e7087d71f10eadbbe9ab8396c4d4fc778c0"
subprocess.run(["git","merge-base","--is-ancestor",RC32,"HEAD"],check=True)
RC4="a50b903d39c09be16eccb5e6b0211fa4009f6089"
subprocess.run(["git","merge-base","--is-ancestor",RC4,"HEAD"],check=True)
rc5paths=set(subprocess.check_output(["git","diff","--name-only",RC4,"HEAD"],text=True).splitlines())
rc5allowed={
    "app/src/main/java/com/sockc/motodash/HomeFxEffects.kt",
    "app/src/main/java/com/sockc/motodash/SmartHomeVehicleHud.kt",
    "app/src/main/java/com/sockc/motodash/VehicleFullscreen.kt",
    "app/src/androidTest/java/com/sockc/motodash/VehicleFullscreenRenderTest.kt",
    "app/src/androidTest/java/com/sockc/motodash/VehicleFullscreenLayoutTest.kt",
    "app/src/test/java/com/sockc/motodash/HomeFxPolicyTest.kt",
    "app/src/androidTest/java/com/sockc/motodash/SmartHomeRenderTest.kt",
    "app/build.gradle.kts",
    "scripts/rc38_ci/verify_current.py",
    "scripts/rc38_ci/fullscreen.sh",
    "scripts/rc38_ci/navigation.sh",
    ".github/workflows/v0.38-rc3.yml",
    "scripts/rc38_ci/verify_scope.py",
    "docs/RC3_FULLSCREEN_ACCEPTANCE.md",
}
if unexpected:=rc5paths-rc5allowed: raise SystemExit("Unexpected RC5 source scope: "+repr(sorted(unexpected)))
if not rc5paths: raise SystemExit("RC5 diff empty")
print(f"PASS exact RC5 source scope: {len(rc5paths)} files")
if unexpected:=paths-allowed: raise SystemExit("Unexpected RC3 source scope: "+repr(sorted(unexpected)))
if not paths: raise SystemExit("RC3 diff empty")
print(f"PASS exact RC3 source scope: {len(paths)} files")
