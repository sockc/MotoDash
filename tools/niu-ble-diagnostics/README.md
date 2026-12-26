# MotoDash NIU BLE Diagnostics 0.2.0

Independent LSPosed module for com.niu.cloud only. No active BLE I/O, result/argument changes, credentials, raw handshake payloads, network access or changes to MotoDash. Connection metadata, activity visibility, active network capabilities only (not IP/SSID), monotonic/wall timestamps and allowlisted numeric telemetry (0x35 candidate speed; other fields unknown). Frames outside whitelist, including all outbound characteristic writes, are length-only. Local logs in official app private no_backup directory, capped at 2 MiB per process. No passwords, keys or tokens requested. Timestamps can align with separately recorded MotoDash BMS diagnostic logs; this module cannot read MotoDash BMS directly. Check logs before sharing. API callbacks are not over-the-air evidence. Activity visibility is not OS foreground-service state. Active network validation is an OS snapshot, not an actual connectivity probe.

1. Uninstall old diagnostic module only if signatures conflict; do not uninstall MotoDash or official app. Enable new module only for com.niu.cloud.
2. Park safely; turn off Wi-Fi and mobile data, leave Bluetooth on. Force-stop official app, open and wait for connection, then press Home and wait 2 minutes. Observe MotoDash. Force-stop official app.
3. Export latest v02 log(s), review privately. Disable module after testing.
4. Location /data/user/0/com.niu.cloud/no_backup/motodash_niu_diag_v02_*.log.
Unknown field values are not motor power; no vehicle control functions.
