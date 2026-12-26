# MotoDash BLE V0.5 — independent standard BLE probe
Separate app ID com.sockc.motodash.bleprobe; does not replace MotoDash, use LSPosed, GPS, BMS, network or background services.
Only user-selected bonded devices are supported. Android Nearby Devices permission required.
A: LE connection → service discovery → known notification characteristic → standard CCCD notification subscription.
B: same sequence, followed by standard requestMtu(512) and readPhy() (read only, not PHY control). Android 14+ may negotiate 517 instead. Actual callback values are reported.
Only CCCD is written, never a vehicle characteristic; no authentication implementation or replay, no control commands.
60-second session cap; only one reconnect on actual disconnection, not zero frames. Stops when app is no longer visible.
No identifiers, credentials, or raw frames are copied to report. Device picker locally shows bonded devices.
Speed samples above 25 km/h remain experimental. RX means notifications, not necessarily speed.
## Test procedure
Park safely with ignition in normal operating state. Disable the old diagnostic module during these tests and disconnect MotoDash's vehicle BLE connection to avoid competition. Keep BMS/ride data unchanged.
1. Force-stop official NIU app, toggle phone Bluetooth off/on, open this app and refresh paired list. Select the previously authorized NIU FX. Check cold self-report box only if accurate.
2. Run A for 60 seconds, copy report. Do not interpret absence of speed frames while stationary as proof of failure.
3. Repeat cold reset, run B, copy report.
4. Positive control: open official app normally, then force-stop it without toggling Bluetooth. Run A again and copy. Mark cold unchecked.
5. For actual speed verification use a separate safe test with a helper operating the phone; no spinning wheels on an unstable stand.
If NIU is not bonded, stop and use normal manufacturer-supported pairing; this probe does not initiate pairing or bypass authentication.
No official independent-access mechanism has been established. A/B only tests standard BLE configuration, not authentication.
