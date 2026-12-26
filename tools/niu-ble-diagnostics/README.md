# MotoDash NIU BLE Diagnostics 0.4.0

Independent LSPosed module for com.niu.cloud only. No active BLE I/O, result/argument changes, credentials, raw handshake payloads, network access or changes to MotoDash. Connection metadata, activity visibility, active network capabilities only (not IP/SSID), monotonic/wall timestamps and allowlisted numeric telemetry (0x35 candidate speed; other fields unknown). Frames outside whitelist, including all outbound characteristic writes, are length-only. Local logs in official app private no_backup directory, capped at 2 MiB per process. No passwords, keys or tokens requested. Timestamps can align with separately recorded MotoDash BMS diagnostic logs; this module cannot read MotoDash BMS directly. Check logs before sharing. API callbacks are not over-the-air evidence. Activity visibility is not OS foreground-service state. Active network validation is an OS snapshot, not an actual connectivity probe.

1. Uninstall old diagnostic module only if signatures conflict; do not uninstall MotoDash or official app. Enable new module only for com.niu.cloud.
2. Park safely; turn off Wi-Fi and mobile data, leave Bluetooth on. Force-stop official app, open and wait for connection, then press Home and wait 2 minutes. Observe MotoDash. Force-stop official app.
3. Export latest v02 log(s), review privately. Disable module after testing.
4. Location /data/user/0/com.niu.cloud/no_backup/motodash_niu_diag_v04_*.log.
Unknown field values are not motor power; no vehicle control functions.

## 0.3 lifecycle experiment

Captures Bluetooth adapter state broadcasts while the official process is alive, operation IDs, GATT connect/disconnect and MTU/PHY metadata, confirmed CCCD results (mode based on the observed request; unknown when absent), and process-local per-link timing/counts. TX means accepted local write initiation, not over-the-air completion. Adapter off clears timing state; no Bluetooth changes are made by this module. No payload reconstruction, credentials, or authorization changes. No collection from MotoDash or system processes.

Park safely; keep mobile data and Wi-Fi off. Start official app and connect, then press Home (do not force-stop yet), verify MotoDash receives data. Turn Bluetooth off and back on, observe MotoDash before reopening the official app, then reopen official app and observe recovery. Copy V03 logs from all matching processes for this specific test plus matching MotoDash diagnostic report, with approximate order/times of manual steps. Official background automatic reconnection may change the result; report it if observed. Force-stop terminates observation, so absence of events after force-stop is not evidence that the vehicle stopped emitting. Adapter broadcast delivery may vary by firmware.

## 0.4 public configuration observation

Adds one allowlisted NIU-package caller frame for standard framework connection/discovery/notification/CCCD/MTU/PHY/priority configuration only, not for application characteristic writes or authentication. No full stacks, file names, lines, arguments, credentials, internal method hooks or auth result changes. Records bond state of the recognized already-connected vehicle at successful service discovery and first allowed telemetry/speed milestones, using existing permissions only; unknown when unavailable. No active read/write protocol operations or pairing requests. A system bond is not proof of application-layer authorization. A first speed frame can be delayed by vehicle inactivity. Callback and timing traces do not establish which application-layer operation enables telemetry or whether a supported independent API exists. Capture only with the vehicle parked; no throttle or wheel movement required to study configuration.
