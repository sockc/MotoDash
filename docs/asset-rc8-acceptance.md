# V0.35 Asset Smart RC8 (96) – acceptance candidate
Formal baseline V0.34.2 (91), exact integrated Build92 commit
6a4501f093c7c39e74ba2f1659ff10abf2de7d5a. RC5 device catalog + durable switch,
RC6 v10 metadata backup and conflict recovery, RC7 profiles + pages.
No formal release or activation.

## New on-device read-only rehearsal
Device > Advanced diagnostics > Asset upgrade isolated verification.
Stop BMS and vehicle monitoring, end riding/charging; keep the app idle.
The runner drains the two original DB workers separately, copies exact raw
tables into private temporary SQLite DBs, runs RC2 additive migration, checks
original per-row SHA and sums, replays typed preflight backup raw rows and
asset metadata/profile into fresh temporary DBs twice, exercises controlled
synthetic catalog mutation only on the restored copy, and rescans original
DBs/settings for equality. Local grants are hashed for the migration
manifest and left local. It deletes all temporary copies. No hardware
command, new polling, actual migration, or capture switching. The report
contains aggregate counts/digest, not raw addresses/IDs. File space or source
change fails closed, without replacing user data.

## Remaining real-device release gate
1. Run the read-only rehearsal on the actual phone with nonempty original
   history; record digest/counts and outcomes; do not convert uncertain
   legacy identity into confirmed ownership by assumption.
2. Verify a full user-controlled backup/restore on isolated actual phone
   data and validate profile/wallpaper, historical notices and credentials
   remain local. The v10 live restore gate stays closed; no claim of a
   fresh-device authorized cutover. Verified initial physical installation
   and same-phone default binding / profile seed must be established.
3. Controlled physical acceptance: parking and normal riding, BMS/NIU
   reconnect, official App lock/unlock restore + stop, AA full/split,
   standalone battery and explicit installation/BMS change, charge across
   midnight, reboot and live switch protection. Do not run vehicle control
   or BMS parameter writes. Test power/memory/storage on real device.
4. Only after actual acceptance and the remaining open-session/mutation/
   restore paths are reviewed, approve a separate gated cutover and then
   formal release. Do not change READY flags merely because CI passes.

Additive same-phone grant promotion planner checks exact verified local
receipt vehicle/device, current binding, old exact address and bond state,
not paused. The method is closed behind all activation gates and does not
modify global frequency budget or run/launch the official App.
