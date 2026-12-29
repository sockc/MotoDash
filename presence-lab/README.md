# Smart Presence Lab 0.1
Independent installable package com.sockc.motodash.presence. No changes to MotoDash, no permissions on official NIU, no GATT, no real ride/charge capture. Uses filtered OS BLE PendingIntent scanning and optional companion association; does not request GPS, root, or battery optimization exemption.

## Handset acceptance
1. Install alongside MotoDash; grant Bluetooth/notification permissions. Choose the already bonded NIU vehicle (not BMS/car head unit). Arm at -60 dBm / 3 s (minimum 3 distinct samples). Thresholds are experimental, not a distance measurement.
2. At ~20 m, record RSSI and verify no NEAR_CONFIRMED. Approach parked vehicle; verify NEAR_CONFIRMED, FGS_REQUEST_ACCEPTED, FGS_STARTED and FGS_COMPLETED. Adjust threshold if necessary.
3. Leave until weak RSSI persists for 30 s, or a confirmed companion disappearance; manually rearm if broadcasts stop entirely. A missing broadcast alone is not sufficient to establish distance.
4. Arm while away, press Home, swipe lab from recents. Test screen off, screen on, several hours idle, Bluetooth off/on, phone reboot (after first unlock). For a real no-process test use adb shell am kill com.sockc.motodash.presence while it is backgrounded, verify pidof output is empty, then approach. Do NOT use force-stop for ordinary kill test; force-stop/freeze may block delivery. The process token and event times distinguish actual new process from resident process.
5. Compare BLE-only and optional CDM modes (associate exact target via system UI; enable observe; CDM appears is only range evidence). If FGS_REQUEST_DENIED with BLE-only, compare after association. Record all observations including failures and scan gaps.
6. Stop test with "关闭监听"; optionally disassociate. Do not freeze/uninstall the normal MotoDash to test this application. No vehicle control, no production migration.
7. Cold start of this test package is not proof that real MotoDash's monitor, BMS or Smart BLE can start in background. Integrate only after physical evidence, then test separate production lifecycle.

API 31–35 compile; Android 16 old CDM presence API retained for compatibility and tested on-device later. PendingIntent deliveries depend on advertiser, device/app association, permissions and OEM policies; no guaranteed wake latency. Registration errors are logged; notification permission controls visibility, not proof of FGS success. No automatic retry storm when service start is denied; rearm explicitly or after verified far.
