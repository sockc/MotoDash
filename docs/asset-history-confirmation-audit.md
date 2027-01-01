# Confirmed legacy history regression and audit

Base: 50e7cad04f4a4a79d32f66c768cf3da1b48effbc (Build 163).
This RC preserves Build 157's user-confirmed legacy history relationship and the
raw SQLite partitions. It does not migrate again, modify a historical row or
authorization, or change a gate.

- `AssetLegacyRecovery` stores one immutable source/vehicle/battery/BMS
  confirmation bounded strictly before the first verified BMS capture scope
  registration. A different source, mismatched migrated owner, or a session
  crossing that boundary stays unconfirmed. Repeated confirmation is idempotent.
- The original source is available in battery history; it is not admitted as an
  active capture or independent-capacity/range model namespace. New samples
  retain a different immutable capture scope key. Viewing another battery
  does not mutate the monitored vehicle/battery/connection topology.
- Restore validates confirmation against migrated source, physical device,
  first scope and cutoff, and replays the exact metadata snapshot idempotently.
  Counter periods are separate and never include post-cutoff old-source samples.
- Existing downgrade barrier: SessionStore schema 6 and BmsArchiveStore schema 4
  retain original raw rows and reject old SQLiteOpenHelper versions (automated
  tests cover the old helpers). The device-local cutover latch and switch journal
  forbid legacy acquisition after normal activation/resume; do not remove them,
  uninstall, clear data, or force a rollback.
- Added regression exercises original row/hash preservation, repeated backup
  restore, invalid cutoff refusal, unrelated/late/crossing history, stale
  callbacks across A→B→A, independent models and view-vs-monitor isolation
  inside an in-memory synthetic SQLite catalog. No user history is touched.

Known limit: Build 157 confirmation was a source/time-window relationship,
not an immutable membership snapshot for every row. A later imported row
bearing the same legacy source and a forged/backdated timestamp inside the
confirmed interval cannot be independently distinguished from authentic
existing historical data. Do not retroactively narrow the confirmed history:
that would hide legitimate original rows recorded before first capture but
after migration staging. Exact same-catalog backup conflict checks and source
cutoff validation remain in force; newly observed timestamps at/after cutoff
and unknown source IDs never inherit this relation. No real phone or vehicle
acceptance can be inferred from the synthetic fixture.
