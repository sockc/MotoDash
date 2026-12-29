# Closed integration branch: RC4 + Smart BLE maintenance
- Merges RC4 asset history with V0.34.2 stable Smart BLE, version code 92, without touching the original RC4 branch.
- Asset scope resolver uses validated current CaptureTopology VEHICLE_BLE endpoint, selected vehicle UUID, exact bound device UUID and binding UUID. Battery swap does not inherit or invalidate vehicle permission by itself; rebind/new vehicle must have its own explicit grant.
- Profile keys are per vehicle, binding is independently stored and checked; global launch rate cap is shared across vehicles. Old address-only consent does not silently migrate to asset mode.
- Switching currently selected vehicle revokes previous runtime grant, not its independently saved profile consent. Switching back to a previously authorized same binding may resume only once exact scope and paired address match.
- Asset runtime and migration/activation gates remain closed. This is a reviewed integration checkpoint, not a formal release or permission to activate migration. The future coordinator must enforce quiesced switch/backup restore and verify actual device behavior before enabling gates.
