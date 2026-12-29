# V0.34.1 Smart BLE focused maintenance
- Base: v0.34 build 80. No database changes; asset RC branches are not modified.
- One timed worker for lockscreen and Android Auto; lock state gates initial admission, not cleanup authorization.
- Restore the verified physical display task immediately; no HOME/BACK, unlock, or virtual display changes. If visible NIU or ambiguous unlocked ownership remains, do not force-stop. On locked dark screen, exact cold-start identity and final power guard permit cleanup.
- Keep previously saved local vehicle consent, stop interval and rolling launch budget. No Thanox API or integration.
- New AA recovery only after bounded interval and actual motion; parked valid zero/qualified data remain valid. After manual ownership, bounded read-only checks resume when official is verified stopped.
- BLE notification registration / missing known channel failures enter bounded reconnect. No new vehicle commands.
- Real device acceptance still required: ColorOS / Android 16 keyguard task snapshots, cold launch latency, original app restoration, 2/3 second stop with Thanox, AA/BLE speed recovery.
- Existing config retains address-bound authorization; future asset branch must integrate persistent Vehicle ID binding with explicit reauthorization on vehicle changes.
