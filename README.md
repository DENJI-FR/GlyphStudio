# GlyphStudio

An all-in-one, hardware-accurate creative studio, segment painter, physics lab, on-device audio visualizer, and utility controller built exclusively for the **Nothing Phone (3a) / (3a) Pro** Glyph Interface (`DEVICE_24111`, 36 channels).

Built with **Kotlin**, **Jetpack Compose**, **Material 3**, **DataStore + kotlinx.serialization**, **Glance AppWidget**, and the official **Nothing Glyph Developer Kit** (`minSdk 34`, `targetSdk 35`).

---

## Official 36-Channel Phone (3a) / (3a) Pro Mapping

| Zone | Physical Position | Labels | SDK Indices (`Glyph.Code_24111`) |
| --- | --- | --- | --- |
| **Arc C** | Left / Top long curved arc | `C1–C20` | `0..19` (`C1` bottom-left, `C20` top-right) |
| **Arc A** | Right curved arc | `A1–A11` | `20..30` (`A1` top-right, `A11` bottom-right) |
| **Strip B** | Bottom short strip | `B1–B5` | `31..35` (`B1` bottom-right, `B5` top-left of B) |

---

## Features

1. **Dashboard** — Real-time hero mirror of the 36 curved LED tubes, connection status pill (`Glyph Connected` / `Simulator Mode`), master **Brightness** slider, **Torch** override, **Turn Off All**, quick preset launcher, and copyable ADB debug command card.
2. **Segment Editor** — Single-tap toggle and smooth drag-to-paint/erase across all 36 individually addressable curved tubes (`C1–C20`, `A1–A11`, `B1–B5`). Includes **Paint**, **Erase**, **Fill Arc**, **Clear**, **Invert**, **Mirror**, **Undo / Redo**, **Per-Segment Brightness (0%–100%)**, **Live Hardware Sync**, and saved static designs.
3. **Frame-by-Frame Animator** — Horizontal timeline of mini bent-tube thumbnails, **+ Add**, **Duplicate**, **Delete**, **Reorder**, **Play / Pause**, **Loop**, **Ping-Pong**, **40ms–1000ms** speed slider, 7 editable starter presets (*Arc Wave*, *Comet Sweep*, *Double Chase*, *Pixel Rain*, *Heartbeat*, *Equalizer Bounce*, *SOS Beacon*), DataStore persistence, and **Export / Import JSON**.
4. **Physics Lab & Audio Visualizer**
   - **Physics Lab**: Accelerometer/gravity-driven simulations constrained to the A/B/C ring (**Gravity Roll**, **Fluid Slosh**, **Sand Drop**, **Pinball**, **Magnet**, **Zero-G**) plus a manual tilt pad for desk/simulator testing.
   - **On-Device Audio Visualizer**: Strictly local `AudioRecord` capture with Goertzel Bass/Mid/Treble energy mapping (**Pulse**, **Wave**, **Beat**, **Glow**). Never recorded or uploaded.
5. **System Utilities, Quick Settings Tile & Glance Widget** — Live **Battery Gauge** on Arc C (`0..19`), **Pomodoro / Focus Timer** with shrinking ring & completion pulse, one-tap **Quick Settings Tile** (`TileService`), and compact **Glance Home-Screen Widget** (`Torch` / `Preset` / `Off`).

---

## Setup & Build Instructions

### 1. Drop in the official Nothing Glyph SDK AAR

Download `sdk/glyph-matrix-sdk-2.0.aar` from [Nothing-Developer-Programme/Glyph-Developer-Kit](https://github.com/Nothing-Developer-Programme/Glyph-Developer-Kit) and save it as `app/libs/GlyphSDK.aar`:

```bash
curl -L -o app/libs/GlyphSDK.aar \
  https://raw.githubusercontent.com/Nothing-Developer-Programme/Glyph-Developer-Kit/main/sdk/glyph-matrix-sdk-2.0.aar
```

### 2. Enable Glyph Debug Mode on Phone (3a) / (3a) Pro

The manifest ships with `<meta-data android:name="NothingKey" android:value="test" />` and `<uses-permission android:name="com.nothing.ketchum.permission.ENABLE" />`. For debug builds on a Nothing Phone (3a) / (3a) Pro running Android 14/15, run:

```bash
adb shell settings put global nt_glyph_interface_debug_enable 1
```

> Debug mode stays active for 48 hours on Nothing OS. For production releases targeting Android 14–15, replace `"test"` with your Nothing Developer API key. (On Android 16+, Nothing removed the API key restriction, though keeping the `NothingKey` metadata tag is still recommended.)

### 3. Build & Install

```bash
gradle assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On non-Phone (3a) devices or emulators, `Common.is24111()` returns `false` and **GlyphStudio** automatically enters **Simulator Mode**, so every module renders and responds interactively on screen.

---

## Project Structure

```text
GlyphStudio/
├── app/
│   ├── build.gradle.kts
│   ├── proguard-rules.pro
│   ├── libs/README.md                       # Instructions to place GlyphSDK.aar
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── res/                             # Adaptive icon, tile icon, widget xml, themes
│       └── java/com/glyphstudio/app/
│           ├── GlyphStudioApp.kt
│           ├── MainActivity.kt
│           ├── glyph/
│           │   ├── GlyphMapping.kt          # Exact 36-ch 24111 mapping + arc geometry
│           │   └── GlyphController.kt       # GlyphManager/GlyphFrame/Common wrapper + Simulator
│           ├── data/
│           │   ├── GlyphModels.kt
│           │   ├── StarterPresets.kt        # 7 editable built-in presets
│           │   └── AnimationStore.kt        # DataStore + JSON Export/Import
│           ├── engine/
│           │   ├── PlaybackEngine.kt
│           │   ├── PhysicsEngine.kt
│           │   ├── AudioVisualizerEngine.kt
│           │   └── UtilityEngine.kt
│           ├── system/
│           │   ├── GlyphTileService.kt
│           │   └── GlyphWidget.kt
│           └── ui/
│               ├── theme/                   # Color.kt, Type.kt, Theme.kt
│               ├── components/              # GlyphCanvas.kt, StudioComponents.kt
│               ├── DashboardScreen.kt
│               ├── EditorScreen.kt
│               ├── AnimatorScreen.kt
│               ├── LabScreen.kt
│               └── UtilitiesScreen.kt
├── gradle/libs.versions.toml
├── build.gradle.kts
├── settings.gradle.kts
└── gradle.properties
```
