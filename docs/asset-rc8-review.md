# V0.35 Asset Smart RC8.2 (Build 98) — audit candidate

Baseline: Build 97 (6a3f2788e34ebb102bc509b8e7ec2484d508f842), preserving the Build 92 integration and official V0.34.2 Smart BLE core. No new vehicle commands or BMS parameter writes. All four activation approvals, live migration and capture remain closed.

## Findings and corrections
- Profile backup/read: allowed JPEG profile data can be larger than an Android CursorWindow. Read payload in bounded SQLite substrings; export profile metadata separately, then exact payload. Keep same schema, payload format, and original per-vehicle identity.
- V10 restore: duplicate raw keys/model keys were not fully rejected before restore; conflict-ignore could silently skip a row after confirmation. Add private on-disk uniqueness index, exact existing-row comparison, strict inserts and readback within the transaction, and model conflict check at write time. Existing identical rows remain idempotent. Legacy v1–9 restore behavior is unchanged.
- Scope restore: validate original device kind, binding and installation, not just the self-consistent storage-key hash. Reject a charger presented as a BMS or an inconsistent historical relation.
- Preflight: reconstructed raw DB previously reused live prefs for its comparison. Decode actual portable preferences and wallpaper bytes from the private verified backup; resolve protected local values only on this same phone and compare the full manifest. Verify private metadata with the same structural validator. Refuse active recording/pending restore, close partial DB opens, and clean only earlier exact UUID-named rehearsal directories.
- Runtime projection: do not use the current vehicle's range model for a different or unknown partition. Refresh cached view selection after its mutating transaction without touching connections. Unknown explicit battery source does not inherit selected battery settings.
- Add migration gate consistency guard.

## Acceptance
CI must compile and verify fixed signature, prove V0.34.2 ancestry and byte-identical Smart BLE core, run upgrade from Build 91 and the regression tests including large profile, duplicate/conflicting raw records, restored settings, cleanup, and forged binding. Test fixtures are synthetic; emulator is not physical vehicle acceptance.

## Remaining release conditions
Real legacy data preflight on user's device, actual local cutover (confirmed installation and current verified bindings), real backup/restore and coordinated session recovery, physical BMS/vehicle/AA behavior. The isolated rehearsal does not enable live migration or transfer credentials. Fresh-device v10 restore requires a verified local receipt/adoption pathway; the dormant live migration path still needs an explicit worker-quiescence/cutover review. Main stays at V0.34.2 until these are verified. No automatic activation or formal release based solely on CI.
