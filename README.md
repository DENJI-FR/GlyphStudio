# HYDROGEN 3.0

An all-in-one, hardware-accurate creative studio, pixel/segment painter, physics lab, FFT music visualizer, Glyph Toys deck, and utility controller built exclusively for the **Nothing Phone (3a)** Glyph Interface (`DEVICE_24111`, 36 channels).

Built with **Kotlin**, **Jetpack Compose**, **Material 3**, **DataStore + kotlinx.serialization**, **Glance AppWidget**, and the official **Nothing Glyph Developer Kit** (`minSdk 34`, `targetSdk 35`, package `com.hydrogen.app`).

---

## Direct APK Download

- **Latest (`3.0`, signed, R8-minified):** https://raw.githubusercontent.com/DENJI-FR/HYDROGEN/apk/HYDROGEN-v3.0.apk
- **Prebuilt APKs branch:** [`apk`](https://github.com/DENJI-FR/HYDROGEN/tree/apk)

> Note: HYDROGEN 3.0 uses the new package ID `com.hydrogen.app`, so it installs cleanly as **HYDROGEN** alongside or in place of older GlyphStudio builds.

---

## Official 36-Channel Phone (3a) Mapping

| Zone | Physical Position | Labels | SDK Indices (`Glyph.Code_24111`) |
| --- | --- | --- | --- |
| **Arc C** | Top-left curved arc | `C1–C20` | `0..19` (`C1` bottom-left, `C20` top-right) |
| **Arc A** | Right curved arc | `A1–A11` | `20..30` (`A1` top-right, `A11` bottom-right) |
| **Strip B** | Bottom-left short strip | `B1–B5` | `31..35` (`B1` bottom-right, `B5` top-left of B) |

---

## Key Features

- **Unified Priority State Arbiter (`GlyphController.kt`):** Single `arbiterJob` coordinating **Priority 1** (Video Recording Indicator on `B1–B5`, keeping `0..30` lit when Shake Torch is active), **Priority 2** (Shake Torch latched on `0..35`), and **Priority 3** (Idle), with automatic reconnect and exponential backoff on service disconnects.
- **Shake to Glyph (`ShakeGlyphService.kt` + `ShakeGlyphTileService.kt`):** Persistent DataStore toggle, 3-axis per-component gravity filter, single strong-flick fast path + debounced 2-stroke detection (`65–750ms`), `2.5s` anti-bounce cooldown, lockscreen toggle, collapsible Nothing OS card, and 1-tap Quick Settings tile.
- **Recording Indicator Light (`RecordingIndicatorService.kt` + `CameraWatcherAccessibilityService.kt`):** Background `specialUse` tally blink on Full Strip B (`31..35`) or individual pixels, supporting third-party cameras (Snapchat/Lens via `CameraManager` + `micActive`) and stock Nothing Camera (`com.nothing.camera` timer/stop/pause detection).
- **Home (`DashboardScreen.kt`), Create (`Editor`, `Animator`, `Composer`), Play (`Toys`, `Lab`, `Extras`), Tools (`System`, `Flex`, `Bridge`).**
- **Strict Phone (3a) Hardware Lock (`Common.is24111()`).**

---

## Setup & Build

1. Download `sdk/glyph-matrix-sdk-2.0.aar` from [Nothing-Developer-Programme/Glyph-Developer-Kit](https://github.com/Nothing-Developer-Programme/Glyph-Developer-Kit) and save it to `app/libs/GlyphSDK.aar`.
2. Enable Glyph debug mode on your Nothing Phone (3a) (valid 48 hours):
   ```bash
   adb shell settings put global nt_glyph_interface_debug_enable 1
   ```
3. Build and install:
   ```bash
   gradle assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
