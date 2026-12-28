# Smart BLE V0.31 — physical foreground compatibility

Base: V0.30 (build 68). Only Smart BLE experimental timed initialization changed.

* Remove the dependency on the unavailable Android 16 `am task focus` command.
* Record user 0, physical display 0, original component and task. Start only from a verified stopped state and recheck the original foreground before launching; no-animation official public launcher.
* Immediately attempt `am start -W --user 0 --display 0 --activity-reorder-to-front --activity-no-animation -n <original component>` after confirmed cold launch and process ownership. No artificial foreground delay. Verify the original task afterwards. Never manipulate Android Auto virtual display tasks.
* A failed restoration permits a bounded foreground stop only when the explicit failure and unchanged exact owned NIU component/task are observed. If foreground becomes ambiguous or changes, that exception is permanently revoked for this attempt. Normal stop requires a non-NIU foreground or independent locked/dark power proof. Exact PID/start ticks are rechecked before force-stop. No restore retries, input injection, forced task locking, or Thanox settings changes.
* The configured timer still begins at confirmed cold launch; recovery failure does not add intentional delay. Root command latency may cause a later stop request. Report attempts, actual confirmed launches, restore outcome, launch/restore/stop-request duration.
* A user interaction in the same NIU activity between samples cannot be perfectly detected. A non-exported or removed original activity may not be restorable. The code cannot promise a completely invisible launch or exact original page on all OEMs.
* Stable persistent mode and 4-hour experiment separation unchanged. AA demand, recovery bounds, GATT passive listening, and data verification unchanged.
* Device acceptance: while parked with Android Auto connected and official app already stopped/frozen, set 3s and enable timed experiment. Test Termux, home, and a normal app. Verify original task restoration, stopVerified=true, and later independent telemetry/speed. Also manually open official app during timer to verify user priority. Do not test by interacting with the phone while riding.
