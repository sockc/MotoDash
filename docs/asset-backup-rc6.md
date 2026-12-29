# Asset Smart RC6 (94), closed backup and recovery candidate
Based on verified Build93 with all Build92/V0.34.2 Smart BLE fixes preserved.

Existing MotoDashStream v9 export/import remains unchanged for single-vehicle
legacy users. When a catalog is present, v10 includes original history and
model rows plus an allowlisted, typed asset metadata supplement: vehicles,
batteries, hardware IDs, historical bindings/installations, lifecycle events,
aliases, original record owners, capture partitions, unconfirmed migration
references, selection and compact counter ledger. No local migration receipt,
switch intent or Smart BLE authorization/budget is exported. SHA-256 covers
all rows. A new-phone restore cannot silently obtain old device authorization.

Metadata validation replays into isolated SQLite with foreign keys, overlap,
archive and identity constraints, validates counter sources, then verifies
exact readback. Archived objects are restored only after historical relations.
Same snapshot is idempotent. Different catalog or overlapping differing raw
record/model is a conflict; never overwrite history. v10 restore has a durable
pending file digest across the session DB, archive DB and model writes;
a partial restore blocks capture/asset mutation and requires exact-file retry.
Legacy backup operations retain the prior calculation and merge policy.

Asset restore admission remains closed until the real migration, backup
and hardware gates pass. Automated tests exercise the metadata replay and
failure marker; they do not constitute actual device backup/restore or
migration. A fresh-phone verified restore still needs explicit local
activation/connection authorization and a controlled receipt workflow.
