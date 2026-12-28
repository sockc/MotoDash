# Smart BLE V0.32 — process ownership and independent UI return

Base: V0.31 Build 69. V0.32 Build 70 changes the timed experiment only; the stable mode's process/lock policy, GATT decoder, AA layout, ride records, BMS, and signing key are unchanged.

Device report: cold launch succeeded in 703 ms but the old single ps-based identity lookup returned null before the original-task restoration. The log does not prove which shell subcommand failed.

* Recheck stopped state and absence of the exact official process immediately before cold launch.
* Restore the recorded physical user-0 task immediately on a confirmed cold launch, using the exact current NIU task and the original component/task recheck. Do not depend on process identity for UI restoration. Do not manipulate virtual display tasks or inject keys.
* Independently resolve the official main PID via pidof, then exact ps ARGS/NAME fallbacks; check the exact proc cmdline, application UID and PID/start ticks. Use the Android system clock tick rate with boot-relative elapsed time to prove birth in the current launch window. Unknown, ambiguous, wrong UID or wrong start time fails closed.
* Retry a not-yet-visible process only within a bounded acquisition window (up to 5 attempts, at most 5 s after confirmed launch to begin a probe, and no birth outside the configured short launch window). Once a token is acquired never replace it. The timer starts at confirmed cold launch; root command/teardown latency may exceed the requested seconds.
* Recheck foreground and exact identity immediately before a single force-stop. Observe user task changes throughout the attempt; one-way foreground fallback from V0.31 remains limited to explicit restoration failure. When stop succeeds, up to 3 read-only stopped-state/process checks may follow. No repeated force-stop or Thanox settings changes.
* New diagnostic includes restoration status, PID source/failure code, proof attempts, observed PID/start ticks, stop result/verification, and actual timings. No raw proc/task dumps.
* Device testing remains required. A manual reopen in the same activity between samples is not perfectly detectable; unsupported shell/proc visibility or ambiguous ownership intentionally leaves NIU running rather than risking a user app session. NIU may briefly flash. Parking with no frames does not prove speed failure; verify later when vehicle data is available.
