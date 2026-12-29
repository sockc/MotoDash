# MotoDash V0.35 Asset RC4 (84), closed candidate

RC4 adds a read-side projection on the existing databases. Neither real
migration nor capture activation is enabled. Original V0.34 code paths,
protocol, sampling cadence, charge/ride integrations, Smart BLE and AA remain
unchanged with the gate closed. No new user-facing asset controls.

- SessionStore reads historical rows and attribution coherently from the
  existing DB worker. Explicit exact session ownership is required. Imported
  legacy JSON keys are recognized and kept unconfirmed; unknown rows appear
  in all-history and an unconfirmed subtotal, never guessed into a selected
  vehicle or battery. All-history totals deduplicate original IDs including
  the active checkpoint. Vehicle km and charge ownership are separate;
  charging belongs to battery only. Odometer baseline plus post-creation
  monitored rides is separate from raw ride totals.
- Scope intervals derive from immutable capture registry + historical binding
  / installation, not current selection. A standalone interval excludes
  installed intervals. Historical raw telemetry, health, corrections and
  notices are projected with source keys; session-linked notices can use
  verified matching original session. Corrections use existing grouping per
  source and never bridge sources. Source labels can still be opened at the
  original pack/time. Legacy history that cannot be verified remains in the
  original history until user-confirmed attribution is separately implemented.
- Existing ChargeContinuity grouping and StatsReports totals remain the
  calculation authority. Asset group constraints prevent cross-source merge
  or intervening rides being hidden. No new charge/ride energy equations.
- Counter index within the original BMS archive transaction reuses existing
  saved physical samples, retains only two counters, time and flags. Repeated
  event labels merge by physical source timestamp; contradictory counter
  samples flagged, never averaged. Reset/rollback and implausible delta start
  new baseline. A single ordered battery chronology prevents counting across
  intervening scopes. Counter evidence is a separate report – never actual Ah,
  Wh, ride, charge, cycle capacity or learning numerator. Explicit ordinary
  telemetry retention policy remains 30 days; performance/size validation of
  the additional compact counter index is needed before activation.
- Vehicle+battery model key remains stable across replacement BMS and
  installations of the same pair, changes on a different vehicle/battery.
  Source-specific speed model logic is reused. No fixed-speed extrapolation
  or training from corrections. Optional explicit baseline is reference only;
  without valid evidence/configuration do not invent a range value.
- Independent battery engine key is stable by physical battery. On changed
  source, keep measured sums and compatible prior capacity/rest evidence,
  invalidate witness, cycle, confidence and full anchor; never use the old
  counters as the new baseline. Source metadata is embedded in the existing
  engine JSON checkpoint, no extra database. Model history is not reset by
  changing vehicles or BMS, but live independent SOC must be re-established.
- Session ownership write validates original interval; older queued writes
  valid only within their original scope. No silent reassignment.

RC4 does not establish safe production cutover. The new explicit activation
fence also requires quiesced real migration, full asset-aware backup/restore
(including scope/owner and counter index, not existing v9 alone), atomic switch/
binding coordinator, restored open-session ownership, real device validation.
RC5 can prepare closed UI; do not open real binding/switch controls until
these gates are proven. Combined statistics and notifications/UI wiring will
continue in RC5–7, without a new navigation or database.
