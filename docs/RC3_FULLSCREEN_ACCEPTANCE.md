# V0.38 RC3 fullscreen render evidence

RC2 comparison source: exact RC2 run 53282548046, artifact 18459697002. The artifact contains 16 actual simulator PNGs, a 25-phase performance report (PASS), and an H.264 demo MP4 of 57.840622 s/1168 frames. FFprobe identifies the recording stream as **320×640 portrait**, not landscape; decoded sample frames show a letterboxed landscape dashboard occupying only the middle band, and later blank/screen-off frames. This is an actual recording limitation, even though the simulator UI itself is landscape.

Selected RC2 standard quality measured renderer results (emulator, not a physical vehicle):
- 10 km/h: 29.1 FPS / 0.114094 ms renderer draw P95.
- 30 km/h: 29.8 FPS / 0.104784 ms.
- 50 km/h: 29.1 FPS / 0.106849 ms.
- 80 km/h: 29.8 FPS / 0.111617 ms.
- High-frequency display inputs: 25.8 FPS / 0.141956 ms.
- AA display-state fixture (does not connect a head unit): 29.7 FPS / 0.098055 ms.

RC3 must export independently measured Window FrameMetrics and actual renderer CPU/frame metrics, including sampled process heap/native/PSS, cache size/decode reuse, active resource release and new per-effect draw counters. The additional concurrent native AA software Canvas-render workload is explicitly a synthetic rendering-pressure fixture, not a physical AA connection or measured CarAppService/registered Surface.

`VehicleFullscreenPerformanceTest#actualFullscreenDemonstration` is a clean, uninterrupted actual-screen sequence. On an emulator with recording enabled it emits a ready file **after** a landscape screenshot is available. The host should then start landscape screenrecord and create the start marker; the test emits phase offsets and PNG frame pairs. The background-only phase disables wheel animation explicitly to test that real changing screen pixels are not just rotating wheel pixels. Simulated displayed speeds and SOC are not written into BLE/GPS collectors or history. The recording test is not used as the performance benchmark. Physical vehicle/BMS/AA acceptance remains NOT_TESTED.

Export paths under debug app private files:
- `fullscreen-performance.json`
- `fullscreen-recording-run.json`
- `rc3-demo-ready.png`, `rc3-demo-<phase>-a.png`, `rc3-demo-<phase>-b.png`
- Markers: `fullscreen-demo-ready`, `fullscreen-demo-start` (temporary; removed after test).

No RC3 measurements are claimed here before the actual RC3 CI run.

## RC3.1 corrective candidate (build 173)
The supplied phone video was active charging, not riding. RC3 used a separate old charge layout with fixed header/footer, so its riding-only geometry gate missed the smaller charging vehicle. RC3.1 shares height-first contour geometry in both scenes, relocates four time metrics to the side perimeter, and targets about 90% visible stock-body height on adequate aspect ratios. The new charging field uses full-height animated arcs and particles behind the vehicle, plus the existing ground effects and selected charge indicator. The riding background is wider, with higher low-speed contrast. No changes to collection, speed, AA renderer, asset schema or control. New tests measure charge geometry and upper-screen actual pixel motion (not just ground pulse). Emulator evidence is not physical acceptance. 

## RC3.2 home charge presentation (build 174)
RC3.1 CI 53291898735 completed successfully. A phone screenshot showed a running independent charge detector, live 80.1 V / -31.3 A / -2.51 kW, yet the portrait HUD remained PREPARING. The home presentation required a qualified charge session and confirmed speed-zero, while the charge tracker and AA presentation already accept qualified charge with unknown (not moving/possible-moving) motion. Use a scoped, fresh UI-only charge projection: a qualified live session, or strong fresh input corroborated by the current battery's fresh measured independent charge detector or measured stationary evidence. The latter is labelled detection only; it never fabricates session time/energy or permits vehicle control. Preserve AA pause, stale, positive flow, moving, conflicting, suspended and offscreen gates. Both portrait and fullscreen consult the same presentation projection. New unit and actual rendered-home motion/pause tests. Physical verification remains separate.


## RC4 (Build 175)
- Phone home enables standby mode for a current ON state with admitted stationary evidence; historical ON, conflict, and AA remain static.
- Shared finite signed-flow and motion-conflict predicates for phone and AA; AA still requires its independently admitted session and first-frame gate. Early phone detector remains UI-only; no change to BLE, recording, history, control, or AA host lifecycle.
- Shared scoped measured charge totals across portrait/landscape; no guessed Ah/Wh from SOC, no cloud times, no historical cross-pack mixing. Home replaces range/power anchors with measured Ah/kWh during charge; timing stays in the compact existing row.
- Home screen interactivity gate, full-charge static glow, blue regen cue, more visible background parallax, 35/65/100 strength presets and on-demand render metrics. Existing per-vehicle configuration unchanged.
- Real phone/vehicle, cloud charging, and AA host still require physical acceptance. Emulator tests are synthetic. This is a candidate, not a release.

## RC5 stabilization (Build 176)
Baseline exact accepted RC4 a50b903d39c09be16eccb5e6b0211fa4009f6089 / run 53299680725. Verified RC4 reports: 598 unit tests, 213 API35 instrumentation tests, 16 historical upgrade provenance files, actual synthetic fullscreen render/performance PASS; no physical vehicle/BMS/AA acceptance.
- A late/mismatched selected battery cannot color the phone HUD or authorize an animation. A fresh local charging session must not conflict with a pause or movement. Early independent detector evidence expires on a single cancellable deadline even without another detector publication.
- Landscape cloud charge requires the same scoped and timestamp-valid cloud eligibility as the portrait HUD; no animation for stale, conflicting or connected-local evidence. Emulator cloud fixture explicitly supplies synthetic permission, not a real network request.
- No capture, database, migration, BLE/Smart BLE, server protocol or control changes in RC5. Scope check additionally compares exactly against RC4.
- Physical acceptance before final rollout: upgrade over installed signed candidate without clearing app data; confirm existing vehicle/battery/history; verify BMS/AA connections with animations on/off, full/split host, dashboard start, real charge state/start/ETA when available, pause/reconnect; stationary controls only if independently safe. Check app background/screen-off and reopen. No real control commands or live data migrations performed by CI. No claim of full physical acceptance for JBD/JK or untested hardware.
