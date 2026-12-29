# Asset Smart RC5 (93), closed management candidate
Base 6a4501f093c7c39e74ba2f1659ff10abf2de7d5a (Build92), stable V0.34.2
Build91 29eebcfb55ce79c87b6c77938acc0280140f8295. No changes to Smart BLE
launch/stop scheduling, verification, authorization, rates, or protocols.

- Existing device page retains real legacy operation when gate closed.
- Closed candidate device management UI lists vehicles/batteries/devices,
  current monitor/view states, archive/restore, add/edit and relation actions
  with explicit confirmation. Historical viewed battery is not selected as
  monitor. Keeping existing connection and diagnostics controls; no new nav.
- Transaction validates catalog revision, active/archived state, actual
  compatibility confirmation and exact old relation before installation/
  replacement and binding. Never silently detach or delete historical assets.
- Coordinator refuses a running ride/charge, service, Root work or restore;
  uses main-thread admission, quiesced DB mutation and a durable pending
  journal. Preferences are cache, blocking automatic connection until
  journal replay succeeds. Never reset local Smart BLE launch budget.
  Vehicle BLE rebind changes the scope; battery replacement does not change
  the same vehicle/binding consent. User remains responsible for real physical
  installation compatibility. No vehicle/BMS writes.
- Still closed: complete backup/restore, persisted open-session recovery,
  real migration and real device approval, profile/AA and all-screen wiring.
  The UI fixture is not an enabled real-device asset screen. No formal release.
