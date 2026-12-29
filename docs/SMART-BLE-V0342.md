# Smart BLE V0.34.2 closing pass
- Actual timer derives from strictly verified process birth ticks on the monotonic boot clock. Stop is requested no sooner than the configured duration; proof and root command latency still add time. Both request and verified stop timing remain in the report.
- Locked dark physical-display focus fallback is guarded by the power state inside root operations. Ambiguous or changed task aborts rather than sending Home/Back. Strict foreground verification still governs unlocked cleanup.
- Admission wake is bounded and screen-off can start it before delayed keyguard recognition. No screen wake or unlock action.
- Manual official ownership uses read-only backoff (1, 2, 4, 8, then 15 minutes) while AA persists. Non-AA stops after six checks until newly observed demand. No force-stop of a user-owned app. Recovery still uses shared rolling launch budget.
- AA virtual visibility also permits bounded GATT reconnect after the previous attempt budget expires; no vehicle writes.
- Vehicle scope contract pins the authorization to immutable scope and binding in RAM, settings namespace per profile. Legacy mode keeps existing stored consent and global rate limits. The closed asset branch must supply verified asset selection and binding before activating; no asset database migration in this maintenance release.
- Real vehicle/ColorOS tests remain required. No Thanox API changes.
