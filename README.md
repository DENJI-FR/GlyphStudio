# HYDROGEN Prebuilt APKs

Direct downloads (`minSdk 34`, `targetSdk 35`, R8-minified, debug-signed with the same keystore so upgrades install in place):
- **Latest:** `HYDROGEN-v3.0.apk` (4.6 MB — Full rebrand to **HYDROGEN 3.0**: repo `DENJI-FR/HYDROGEN`, package `com.hydrogen.app`, `HydrogenApp`, `HydrogenTheme`, `versionCode 30`, `versionName 3.0`, all UI/tile/widget/intent labels updated; includes unified arbiter, responsive 3-axis Shake to Glyph, and Recording Indicator)
- Previous: `GlyphStudio-v1.8.4.apk` (4.6 MB — Responsive **Shake to Glyph**: 3-axis per-component gravity filter, default sensitivity raised to `70%` (`5.6 m/s²`), lowered threshold curve (`12.0 → 2.8 m/s²`), single strong-flick fast path + debounced 2-stroke detection (`65–750ms`), keeping `2.5s` anti-bounce cooldown)
- Previous: `GlyphStudio-v1.8.3.apk` (4.6 MB — Unified `GlyphController` priority state arbiter (**Priority 1:** Video Recording `B1–B5`, **Priority 2:** Shake Torch `0..35`, **Priority 3:** Idle) with single `arbiterJob`; fixed Shake latching with **2.5s cooldown** + buffer reset and removed competing `turnOff()` calls; both Shake Torch and Recording blink now work reliably and simultaneously)
- Previous: `GlyphStudio-v1.8.2.apk` (4.6 MB — Added fully togglable **Shake to Glyph** (`ShakeGlyphService` `specialUse` foreground service + persistent DataStore toggle/mode/sensitivity/brightness/lockscreen prefs, collapsible Nothing OS card in **Tools → System**, and 1-tap **`Shake Glyph`** Quick Settings Tile); preserves active Recording Indicator blinks on `B1–B5`)
- Previous: `GlyphStudio-v1.8.1.apk` (4.5 MB — Hardened `GlyphController` auto-reconnect on `onServiceDisconnected` & dead-binder IPC with 1.5s exponential backoff (max 8 attempts / 24s), guarded all `GlyphManager` / `GlyphFrame` calls in `try/catch`, kept `START_STICKY` in `RecordingIndicatorService`, and added on-the-fly reconnect checks before every blink tick, `turnOff()`, and `pushStripBFrame()`)
- Previous: `GlyphStudio-v1.8.0.apk` (4.5 MB — Fixed intermittent startup DataStore race, watcher auto-recovery, silent session refresh (`refreshSessionIfStale`), Quick Tile cold-start; added 5 Nothing Phone (3)-inspired Glyph Matrix toys: **Clock**, **Rock Paper Scissors**, **North Compass**, **Stopwatch**, **Battery Orb**)
- Previous: `GlyphStudio-v1.7.1.apk` (4.5 MB — Fixed Nothing Camera video recording blinking once and stopping: BFS 450-node scanner, multi-window fallback, `stateDescription`/`viewId`/`HH:MM:SS` matching, 1.5s/3-miss hysteresis, 700ms heartbeat inside `com.nothing.camera`, and 1s drop-grace hold)
- Previous: `GlyphStudio-v1.7.0.apk` (4.5 MB — First-party Nothing OS UI redesign: strict `#000000` / `#121212` / `#1F1F1F` / `#FFFFFF` / `#808080` / `#D71921` palette, bundled Doto N-Dot + Inter fonts, 4-tab floating pill nav (`Home`, `Create`, `Play`, `Tools`), 2×2 quick tiles, collapsed Diagnostics accordions, and `ModalBottomSheet` configuration drawers)
- Previous: `GlyphStudio-v1.6.8.apk` (4.0 MB — Standard Nothing Phone (3a) horizontal triple-lens pill camera bar layout (no 3a Pro circular periscope visor); fixed GlyphController session/binding lifecycle, atomic `setFrameColors` toggles, Torch/brightness session recovery, and added **Reconnect** button on Home)
- Previous: `GlyphStudio-v1.6.7.apk` (4.0 MB — `Video Only` mode blinks Strip B `31..35` strictly while recording video: requires `micActive` for third-party cameras, and active timer/stop/pause node (300ms throttled, ignoring idle `00:00`) or `micActive` fallback for `com.nothing.camera`, with live `stockRec` + `matchedText` diagnostics)
- Previous: `GlyphStudio-v1.6.6.apk` (4.0 MB — Lightweight `CameraWatcherAccessibilityService` fallback for `com.nothing.camera`)
- Previous: `GlyphStudio-v1.6.5.apk` (4.0 MB — Removed strict rear-camera drop filter, added live `lastCameraEvent` + `activeCamIds` + `micActive` log, continuous `UsageStatsManager` fallback)
- Previous: `GlyphStudio-v1.6.4.apk` (4.0 MB — Track all rear logical & physical sub-cameras and Nothing Camera detection)
- Previous: `GlyphStudio-v1.6.3.apk` (3.9 MB — Keep Strip B Recording Indicator blinking behind Nothing Camera)
- Previous: `GlyphStudio-v1.6.2.apk` (3.9 MB — Background Glyph keep-alive, Nothing OS 500ms mic poll, `Camera Active Only` default, single-call Strip B blink)
- Previous: `GlyphStudio-v1.6.1.apk` (3.9 MB — Recording Indicator Light defaults to Full Strip B `31..35`)
- Previous: `GlyphStudio-v1.6.0.apk` (3.9 MB — Strip B Recording Indicator Light tally blink, QR Drop, Flexes, Lie Detector & Air-Drum, JarvisAgent bridge)
- Previous: `GlyphStudio-v1.4.0.apk` (3.7 MB — Glyph Toys deck & `Glyph3A` Quick Settings Tile cycle mode)
- Previous: `GlyphStudio-v1.3.0.apk` (3.7 MB — Real Phone (3a) geometry, fixed gravity physics, flat AMOLED UI overhaul)
- Previous: `GlyphStudio-v1.2.0.apk` (3.7 MB — Reset to Original Settings in every tab)
- Previous: `GlyphStudio-v1.1.0.apk` (3.7 MB — Composer sequencer, 4-band FFT Pro Music Visualizer, `Glyph3A` Quick Settings Tile, Play extras, strict `Common.is24111()` lock)
- Previous: `GlyphStudio-v1.0.0.apk` (3.5 MB — Simulator Mode preview)

Source code lives on the [`main`](https://github.com/DENJI-FR/HYDROGEN/tree/main) branch.
