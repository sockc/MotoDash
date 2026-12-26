# MotoDash NIU BLE Diagnostics 0.1.0

Independent LSPosed legacy module; does not replace MotoDash. Scope: com.niu.cloud only. No Android permissions, network, active BLE I/O, security bypass, or modification of hook parameters/results. Observe the two known vehicle service UUIDs and standard CCCD writes. Connection events do not contain device addresses. Raw vehicle payloads may contain secrets; do not post publicly. The local app-private file is capped at 2 MiB per process. Queue drops and size cutoffs are annotated. Old/new and inherited callbacks can duplicate observations; these are method calls rather than on-air HCI frames. An API request's return value alone is not delivery proof.

1. Install APK and enable module in LSPosed only for com.niu.cloud.
2. With the vehicle stationary, force stop the official app, open it and wait 30–60 seconds for the vehicle to connect and telemetry to appear. Avoid vehicle control functions. Force stop the official app to end capture.
3. Export just the newest log(s) via root. Review privately before sharing.
4. Disable module and force stop official app again. Existing app-private logs can be manually removed after analysis.

Location: /data/user/0/com.niu.cloud/no_backup/motodash_niu_diag_*.log
The module has not been validated on actual devices yet.
