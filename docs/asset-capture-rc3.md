# MotoDash V0.35 Asset RC3 – closed capture routing

Baseline: formal V0.34 (80), RC1 (81), RC2 (82). Candidate Build83.
Both AssetMigration.RUNTIME_ENABLED and AssetCaptureRuntime.ENABLED remain false.
No production migration, new device commands, BLE polling, location polling,
background scheduling, root grant, Smart BLE logic, or Thanox integration.
The existing capture/energy/charging/display behaviour remains in use.

## Capture boundaries
- Resolve the explicitly selected monitored battery, current vehicle, recorded
  installation, active hardware binding, and non-ambiguous matching configured
  address. Names, signal strength and SOC are not identity evidence. Browsed
  battery is ignored. An installed battery in a different vehicle is not
  standalone. No implied installation is inferred from RC2.
- Process-unique connection token, incrementing generation; original GATT object
  checks remain. A detached or replaced token cannot admit late callbacks.
  Reconnect to the unchanged binding retains scope; silence is not disconnect.
- Ingress hooks are at MonitorService BMS connect/receive and GPS start/callback,
  VehicleProbeService connect/receive and the existing SessionStore checkpoint
  writer. GPS/vehicle speed may be paired only with the same current installation.
  A standalone battery cannot request vehicle initialization or GPS capture.
- The physical partition is a SHA-256 key derived from permanent IDs plus the
  binding/installation, not from a Bluetooth address. Immutable asset_capture_scopes
  in the existing SessionStore database maps that partition to exact source
  identities. Existing BMS archive rows still use pack as their storage key;
  candidate scoped writes use this partition, including queued writes already
  accepted prior to disconnect. No additional database or duplicate raw samples.
- Sessions pin original start, kind, battery, device and (ride only) vehicle.
  The existing SessionStore write can atomically remember ownership and write
  checkpoint. Reject attaching ownership to a pre-existing unowned legacy row.
  Active ride/charge (including initial unqualified intervals) protect the
  candidate router from transitions. No UI can invoke asset mutations yet.
- Charger ownership endpoint is reserved for known bound hardware; no unverified
  charger communication or capture is activated.

## RC4 requirements before any runtime gate change
Aggregate physical source partitions by permanent battery and vehicle+battery
instead of legacy pack; reconcile BMS replacement/reset counter cycles without
mixing counts; restore session ownership across a process restart; unify
battery snapshot, alarms, engine, health, notice, range, backup and retention
queries. Add the asset mutation coordinator that serializes connection detach,
queue flush, session boundary, asset binding/installation transaction and
new connection, and never infer historical attribution. Validate migration with
collectors quiesced; handle all legacy data and local authorizations. Review
candidate refusal/recovery paths, UI/settings and real hardware before enabling.
RC3 validates routing and provenance in isolation. It does not claim live
multi-vehicle or independent battery switching or real hardware acceptance.
