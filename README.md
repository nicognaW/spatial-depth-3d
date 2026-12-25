<div align="center">

<br />

# Spatial Depth 3D

**Turn any photo into a 60 FPS, glasses-free 3D parallax live wallpaper — 100% offline on-device.**

<p>
  <a href="https://spatial-depth.pages.dev/">
    <img src="https://img.shields.io/badge/Live_Web_Demo-spatial--depth.pages.dev-8bcbb1?style=for-the-badge&labelColor=142620" alt="Live Web Demo" />
  </a>
  <a href="https://github.com/nicognaW/spatial-depth-3d/releases/latest">
    <img src="https://img.shields.io/badge/Android_APK-v2.0.0_arm64-86c7c5?style=for-the-badge&labelColor=142620" alt="Download APK" />
  </a>
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/License-MIT-bed6c9?style=for-the-badge&labelColor=142620" alt="MIT License" />
  </a>
</p>

<p>
  <img src="https://img.shields.io/badge/Expo-58-dfede5?style=flat-square&logo=expo&logoColor=dfede5&labelColor=0f1e19&color=2b5147" alt="Expo" />
  <img src="https://img.shields.io/badge/UI-shadcn%2Fui_×_Omarchy_Jade_Horse-8bcbb1?style=flat-square&labelColor=0f1e19" alt="Omarchy Jade Horse" />
  <img src="https://img.shields.io/badge/AI-ONNX_Runtime_NNAPI_FP16-8bcbb1?style=flat-square&labelColor=0f1e19" alt="ONNX Runtime" />
  <img src="https://img.shields.io/badge/Render-OpenGL_ES_3.0_60FPS-8bcbb1?style=flat-square&labelColor=0f1e19" alt="OpenGL ES 3.0" />
</p>

<p>
  <a href="https://spatial-depth.pages.dev/"><strong>Try Web Demo</strong></a> ·
  <a href="https://github.com/nicognaW/spatial-depth-3d/releases/latest"><strong>Download Android APK</strong></a> ·
  <a href="#features">Features</a> ·
  <a href="#architecture">Architecture</a> ·
  <a href="#building-from-source">Build from Source</a>
</p>

<br />

<table>
  <tr>
    <td align="center" width="33%">
      <img src="docs/screenshot-empty.png" width="240" alt="Empty onboarding screen" /><br />
      <sub><strong>Minimal Onboarding</strong> · Zero bundled clutter</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/screenshot-studio.png" width="240" alt="3D preview studio" /><br />
      <sub><strong>Interactive 3D Studio</strong> · Drag to peek depth</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/screenshot-tune.png" width="240" alt="3D effect tuning controls" /><br />
      <sub><strong>Real-Time Tuning</strong> · Omarchy Jade Horse UI</sub>
    </td>
  </tr>
</table>

</div>

---

## Try It Now

| Platform | Link | Highlights |
| :--- | :--- | :--- |
| **Web Demo** *(Community Build)* | [**spatial-depth.pages.dev**](https://spatial-depth.pages.dev/) | Runs depth estimation, two-layer background fill, and 3D parallax directly in your browser — drag or tilt your phone, inspect the depth map, and export PNG snapshots with zero uploads. |
| **Android Live Wallpaper** | [**GitHub Releases (`v2.0.0`)**](https://github.com/nicognaW/spatial-depth-3d/releases/latest) | Ready-to-install `arm64-v8a` APK with bundled offline ONNX depth model, **flagship 3-layer RGBA Mio Kurosuzu default template**, 60 FPS OpenGL ES 3.0 shader engine, and posture-adaptive 200 Hz quaternion IMU tracking. |

> [!TIP]
> Want to test how your favorite photos look in 3D before installing the Android app? Drop any image straight into [**spatial-depth.pages.dev**](https://spatial-depth.pages.dev/) — everything runs locally on your device.

---

## Features

### Offline On-Device AI Pipeline & Anti-Tear Engine (v2.0)
- **Any Photo → 3D**: Pick any image from your gallery; ONNX Runtime runs **NNAPI FP16** (with automatic 6-thread ARM64 CPU fallback) to generate a metric depth map and a **7-level Depth-Guided Pyramid Pull-Push** background plate (zero skin/hair ghosting, <25 ms on-device).
- **Screen-Space UV Jacobian Anti-Tear Shader**: Dynamically detects stretched cliff-wall fragments (`dFdx(vUv)/dFdy(vUv)`) and feathers them cleanly into the aligned background layer at steep tilt angles while keeping 100% of thin foreground edges intact at neutral view.
- **100% Private**: Zero cloud servers, zero analytics.

### Flagship 3-Layer RGBA Parallax & 60 FPS Dynamic Shaders (New in v2.0)
- **Built-In Default Template (`黒鈴ミヲ · 本所雨夜`)**: Ships ready out-of-the-box with a handcrafted 3-layer RGBA parallax stack (`bg` + `layer_body` + `layer_hand`) with 4-tap RGSS silhouette supersampling (`320×320` smooth meshes).
- **Continuous Zero-IMU Atmosphere**: Depth-interleaved multi-plane Makoto Shinkai rain, Zavie perspective wet-alley puddle ripples, 6 calligraphic Bezier emerald spirit arcs, Ofuda thermal shimmer, rising crystal splinters, and non-periodic 3-channel Live2D wind physics (hair, neckerchief ribbons, pleated skirt).
- **Posture-Adaptive 200 Hz Quaternion IMU**: Automatically adapts its neutral center to however you hold the phone (vertical, 45°, flat, or cover-screen Flex Window) with smart pickup grace and steady-hold recentering.

### Multi-Form-Factor Adaptive UI
Built with **Expo (React Native)** and **shadcn/ui** primitives (`cva` + NativeWind v4) styled in the [**Omarchy Jade Horse**](https://github.com/dhh/omarchy-jade-horse-theme) palette:

| Form Factor | Layout Adaptation |
| :--- | :--- |
| **Bar Smartphones** *(Portrait)* | Edge-to-edge safe-area insets, compact top bar, bottom gallery dock & slide-up tuning sheet |
| **Clamshell Cover Screens** *(Z Flip / Razr)* | Dedicated compact density & proportions (handles both native and virtual-scaled cover displays) |
| **Book Foldables** *(Z Fold / Pixel Fold / Tablets)* | Floating right-side inspector dock keeping the 3D viewport unobstructed |
| **Landscape Phones** | Compact side dock with toggleable gallery / tuning sheet |

<details>
<summary><strong>Design Language · Omarchy Jade Horse Palette</strong></summary>

<br />

| Token | Hex | Role |
| :--- | :--- | :--- |
| `background` | `#142620` | Primary canvas & ambient backdrop |
| `card` | `#0f1e19` | Translucent glass surfaces & sheets |
| `popover` | `#0a1713` | Deep overlay scrims & dark icon contrast |
| `secondary` | `#203b31` | Subtle containers & interactive wells |
| `border` | `#2b5147` | Crisp 1px structural borders & selection |
| `primary` | `#8bcbb1` | Jade accent CTAs, active toggles & slider fill |
| `foreground` | `#dfede5` | Primary typography |
| `muted-foreground` | `#91ad9f` | Secondary captions & labels |

</details>

---

## Architecture

```mermaid
flowchart LR
    A["Gallery Photo<br/>(EXIF-corrected)"] --> B["DepthAiEngine<br/>ONNX Runtime NNAPI FP16 / CPU"]
    B --> C["Metric Depth Map<br/>+ Ghost-Free Background Plate"]
    C --> D["SpatialLibrary<br/>App-Private 3D Store"]
    E["ImuParallaxTracker<br/>200Hz Quaternion + Touch Peek"] --> F["SpatialRenderer<br/>OpenGL ES 3.0 160x160 2-Layer Mesh"]
    D --> F
    F --> G["Expo Studio Preview<br/>(GLSurfaceView)"]
    F --> H["Android Live Wallpaper<br/>(WallpaperService EGL14)"]
```

<details>
<summary><strong>Project Directory Layout</strong></summary>

```text
.
├── App.tsx                                # Multi-form-factor Expo + shadcn/ui Studio screen
├── src/
│   ├── theme/jadeHorse.ts                 # Omarchy Jade Horse color tokens
│   ├── components/ui/primitives.tsx       # shadcn/ui (Button, Card, Badge, Slider, Switch, Tabs)
│   └── native/SpatialEngine.ts            # Typed JS <-> Native bridge & <SpatialPreviewView />
├── scripts/patch-worklets.mjs             # Postinstall CMake definition for RN Worklets 0.15
└── android/app/src/main/
    ├── assets/models/README.md            # Contributor model placement guide
    └── java/com/nk/spatialdepth/
        ├── DepthAiEngine.java             # ONNX Runtime NNAPI FP16/CPU + background completion
        ├── SpatialRenderer.java           # OpenGL ES 3.0 160x160 dual-layer Z-buffered mesh
        ├── SpatialWallpaperService.java   # Android Live WallpaperService (EGL14 ES3)
        ├── ImuParallaxTracker.java        # 200 Hz quaternion IMU + rotation + scroll + touch peek
        ├── SpatialLibrary.java            # App-private user photo storage
        ├── SpatialConfig.java             # SharedPreferences + live reload broadcast
        ├── SpatialPreviewViewManager.java # Native GLSurfaceView bridged to React Native
        └── SpatialEngineModule.java       # React Native native module bridge
```

</details>

---

## Building from Source

### 1. Download Depth Model Weights

> [!IMPORTANT]
> Model weights are **excluded from this git repository**. Contributors should download `pico_770x434_fp16.onnx` from [**xkeyc/ImmersiveVR**](https://github.com/xkeyc/ImmersiveVR) and place it at:
>
> ```text
> android/app/src/main/assets/models/pico_770x434_fp16.onnx
> ```
>
> If you build without bundling the `.onnx` file, the app still compiles cleanly and prompts you on first launch to import `pico_770x434_fp16.onnx` directly from device storage.

### 2. Install & Build Release APK

**Prerequisites**: [Bun](https://bun.sh) (or Node.js 20+), JDK 17+, Android SDK (`compileSdk 37`, NDK `27.1.12297006`).

```bash
# Install JS dependencies (automatically patches worklets CMake via postinstall)
bun install

# Build signed arm64-v8a Release APK
cd android
./gradlew assembleRelease --no-daemon
```

The output APK is written to:

```text
android/app/build/outputs/apk/release/app-release.apk
```

Install directly to a connected device:

```bash
adb install -r android/app/build/outputs/apk/release/app-release.apk
```

---

## Acknowledgements

- **Live Web Demo**: [spatial-depth.pages.dev](https://spatial-depth.pages.dev/)
- **Depth Model Pipeline**: [xkeyc/ImmersiveVR](https://github.com/xkeyc/ImmersiveVR)
- **Color Theme**: [dhh/omarchy-jade-horse-theme](https://github.com/dhh/omarchy-jade-horse-theme)
- **UI Primitives**: [shadcn/ui](https://ui.shadcn.com)

## License

Released under the [MIT License](LICENSE).
