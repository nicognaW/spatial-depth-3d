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
  <a href="https://github.com/nicognaW/spatial-depth-3d/releases/latest"><strong>Download v2.0.0 APK</strong></a> ·
  <a href="#flagship-3-layer-rgba-engine-new-in-v20">3-Layer Engine</a> ·
  <a href="#anti-tear-2-layer-background-fill">Anti-Tear Pipeline</a> ·
  <a href="#architecture">Architecture</a> ·
  <a href="#building-from-source">Build from Source</a>
</p>

<br />

<table>
  <tr>
    <td align="center" width="34%">
      <img src="docs/showcase-mio-cover.jpg" width="248" alt="Flagship 3-layer Mio live wallpaper on Galaxy Z Flip5 cover screen" /><br />
      <sub><strong>Flagship Default Template</strong> · Live on Z Flip5</sub>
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
| **Android Live Wallpaper** | [**GitHub Releases (`v2.0.0`)**](https://github.com/nicognaW/spatial-depth-3d/releases/latest) | Ready-to-install `arm64-v8a` APK with bundled offline ONNX depth model, **built-in flagship 3-layer RGBA template (`黒鈴ミヲ · 本所雨夜`)**, 60 FPS OpenGL ES 3.0 atmospheric shaders, and posture-adaptive 200 Hz IMU tracking. |

> [!TIP]
> Want to preview how your own photos look in 3D before installing the Android app? Drop any image straight into [**spatial-depth.pages.dev**](https://spatial-depth.pages.dev/) — everything runs locally on your device.

---

## Flagship 3-Layer RGBA Engine *(New in v2.0)*

**v2.0.0** ships out-of-the-box with a handcrafted 3-layer RGBA parallax template (**`黒鈴ミヲ · 本所雨夜`** / `tpl_mio_shrine`), automatically seeded on first launch with zero setup.

<div align="center">
  <img src="docs/showcase-mio-layers.jpg" width="100%" alt="3-layer RGBA parallax breakdown: wet shrine alley, Mio body with wind physics, Kuji-in hand and Ofuda" />
  <br />
  <sub><strong>True Depth-Interleaved 3-Layer RGBA Stack</strong> · Zero edge stretching across ±1.15 extreme tilt angles</sub>
</div>

<br />

### 60 FPS Zero-IMU Continuous Shader Pipeline
Every pass runs natively in OpenGL ES 3.0 at 60 FPS — even while the phone rests completely stationary:

| Pass | Layer / Effect | Technical Detail |
| :--- | :--- | :--- |
| **0** | **Background Plate (`FS_PHOTO_BG`)** | Perspective ground-to-sky depth ramp + Zavie-style wet-alley puddle ripples refracting lantern light |
| **1** | **Back Rain & Mist (`FS_RAIN_LAYER · Pass 0`)** | 3 parallax rain sheets, drifting alley mist, ground splash crowns, and background calligraphic spirit arc |
| **2** | **Subject Body (`FS_RGBA_LAYER · Layer 1`)** | `320×320` smooth premultiplied RGBA mesh with 4-tap RGSS silhouette supersampling + 3-channel non-periodic Live2D wind physics (hair, neckerchief tails, pleated skirt) with a 22 px rigid-cloth isolation moat |
| **3** | **Mid-Depth Spirit & Rain (`Pass 1`)** | Depth-interleaved rain between body and extended hand + domain-warped emerald wisps + chest & skirt calligraphic Bezier arcs |
| **4** | **Foreground Hand & Ofuda (`Layer 2`)** | Independent monotonic 3D hand/Ofuda mesh with living golden-vermilion thermal shimmer |
| **5** | **Foreground Bokeh & Shards (`Pass 2`)** | Out-of-focus lens bokeh rain, curling firefly sparks, wrist-to-Ofuda spirit arc, and rotating faceted crystal splinters rising off the lower skirt |

---

## Anti-Tear 2-Layer Background Fill

For any photo you import from your gallery, **v2.0.0** completely replaces the legacy single-pass diffusion with a two-stage anti-tear pipeline:

<div align="center">
  <img src="docs/showcase-antitear.jpg" width="88%" alt="Real Galaxy Z Flip5 side-by-side comparison of Jacobian Anti-Tear ON vs OFF at extreme E +1.10 tilt" />
  <br />
  <sub><strong>Real Galaxy Z Flip5 Cover Screen Capture (`E +1.10`, Strength `145%`)</strong> · Left: Anti-Tear ON · Right: Anti-Tear OFF</sub>
</div>

<br />

- **7-Level Depth-Guided Pyramid Pull-Push (`DepthAiEngine.java`)**: Isolates foreground subjects via an 18% wide separable min-filter + global depth band (`p55 + 16`) + 5 px fringe dilation, then propagates pure background colors through a multi-scale Gaussian Pull-Push pyramid in **<25 ms** on-device — eliminating foreground skin/hair ghosting.
- **Screen-Space UV Jacobian Stretch Feathering (`FS_PHOTO_MESH`)**: Evaluates `dFdx(vUv)` / `dFdy(vUv)` per fragment to measure worst-case 1D screen stretch along any direction. Neutral views lose **0 pixels** (keeping thin hair strands, wings, and fences intact), while stretched cliff walls (`>1.6×`) and folded back-faces dissolve smoothly into the background plate aligned to the photo's local background floor depth.
- **Native 3-Layer Awareness**: On 3-layer RGBA templates, the tuning sheet cleanly displays **`三层已启用`** instead of a redundant toggle.

---

## Posture-Adaptive IMU & Multi-Form-Factor UI

### 200 Hz Quaternion IMU Parallax
- Tracks Android's `GAME_ROTATION_VECTOR` quaternion across all four `Surface.ROTATION_*` orientations plus reverse cover displays (`Display 1` Flex Window).
- **Posture-Aware Recentering**: Automatically adapts its neutral center to however you hold the phone (vertical, 45°, flat, or lying down) with a 0.6 s wake-up pickup grace window, 1.5 s steady-hold convergence, and a rock-solid 16 s lock while actively tilting.

### Adaptive Studio UI
Built with **Expo 58 (React Native)** and **shadcn/ui** primitives (`cva` + NativeWind v4) in the [**Omarchy Jade Horse**](https://github.com/dhh/omarchy-jade-horse-theme) palette:

| Form Factor | Layout Adaptation |
| :--- | :--- |
| **Bar Smartphones** *(Portrait)* | Edge-to-edge safe-area insets, compact top bar, bottom gallery dock & slide-up tuning sheet |
| **Clamshell Cover Screens** *(Z Flip / Razr)* | Dedicated compact density & proportions (handles both native and virtual-scaled Flex Window displays) |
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
    A["Gallery Photo<br/>(EXIF-corrected)"] --> B["DepthAiEngine<br/>ONNX NNAPI FP16 / CPU<br/>+ 7-Level Pull-Push Fill"]
    T["Bundled Template<br/>mio_shrine (3-Layer RGBA)"] --> D["SpatialLibrary<br/>App-Private 3D Store"]
    B --> D
    E["ImuParallaxTracker<br/>200Hz Posture-Adaptive<br/>Quaternion + Touch Peek"] --> F["SpatialRenderer (OpenGL ES 3.0)<br/>3-Layer 320x320 RGBA + Rain/Spirit/Wind<br/>or 2-Layer 500x500 + UV Jacobian Anti-Tear"]
    D --> F
    F --> G["Expo Studio Preview<br/>(GLSurfaceView)"]
    F --> H["Android Live Wallpaper<br/>(WallpaperService EGL14)"]
```

<details>
<summary><strong>Project Directory Layout</strong></summary>

```text
.
├── App.tsx                                # Multi-form-factor Expo + shadcn/ui Studio screen
├── docs/                                  # README screenshots & v2.0 visual showcases
├── src/
│   ├── theme/jadeHorse.ts                 # Omarchy Jade Horse color tokens
│   ├── components/ui/primitives.tsx       # shadcn/ui (Button, Card, Badge, Slider, Switch, Tabs)
│   └── native/SpatialEngine.ts            # Typed JS <-> Native bridge & <SpatialPreviewView />
├── scripts/patch-worklets.mjs             # Postinstall CMake definition for RN Worklets 0.15
└── android/app/src/main/
    ├── assets/
    │   ├── models/README.md               # Contributor model placement guide (*.onnx gitignored)
    │   └── templates/mio_shrine/          # Bundled flagship 3-layer RGBA Mio default template
    └── java/com/nk/spatialdepth/
        ├── DepthAiEngine.java             # ONNX NNAPI FP16/CPU + 7-level Pull-Push bg completion
        ├── SpatialRenderer.java           # OpenGL ES 3.0 3-layer RGBA & 2-layer Jacobian engine
        ├── SpatialWallpaperService.java   # Android Live WallpaperService (EGL14 ES3)
        ├── ImuParallaxTracker.java        # 200 Hz posture-adaptive quaternion IMU + touch peek
        ├── SpatialLibrary.java            # App-private 3D library + one-time default template seeder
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
> If you build without bundling the `.onnx` file, the app still compiles cleanly and ships with the built-in 3-layer Mio template working immediately — prompting for `pico_770x434_fp16.onnx` only when importing new gallery photos.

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
