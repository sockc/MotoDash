# Asset Smart RC7 (95) – closed page and profile candidate
Based on accepted RC6 (94), retaining the integrated V0.34.2 Smart BLE.
- Vehicle instrument configuration and bounded local wallpapers use an exact
  per-vehicle profile stored in the existing session database and v10 backup.
  Global preferences remain only the renderer cache. Switch journal saves
  old vehicle profile and restores target before reconnect. No auth or rate
  budget transferred. Initial legacy profile seeding must occur at verified
  activation, not speculative migration.
- Current monitoring selection and viewed battery are independent. Battery
  page offers asset and raw source selection, aggregate session/correction/
  counter summary, and original per-source logs. Other battery history does
  not execute monitor or BMS commands.
- Stats and notification filters use permanent asset IDs, including archived
  rows; unconfirmed legacy records remain only in all-assets history.
- Active scope projection caches exact historical source ownership; phone/
  AA range uses vehicle+battery model and battery engine independently.
  Car renderer refuses unrelated active partitions or standalone battery,
  original cycle-counter evidence stays within a physical source.
- Existing single-car paths remain unchanged when gates are closed. This is
  not real cutover. UI/AA/backup performance and physical cases remain pending,
  including deliberate setup of initial verified installation and local grant.
