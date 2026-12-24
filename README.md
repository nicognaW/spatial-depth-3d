# Spatial Depth 3D Wallpaper

Turn any photo from your gallery into a real-time, glasses-free 3D parallax live wallpaper on Android — completely offline on-device.

Built with **Expo (React Native)**, **shadcn/ui** primitives styled in the [**Omarchy Jade Horse**](https://github.com/dhh/omarchy-jade-horse-theme) palette, **ONNX Runtime (NNAPI FP16 / ARM64 CPU)** for on-device depth estimation, and a custom **OpenGL ES 3.0** dual-layer Z-buffered 3D mesh live wallpaper engine.

<p align="center">
  <img src="docs/screenshot-empty.png" width="260" alt="Empty onboarding screen" />
  <img src="docs/screenshot-studio.png" width="260" alt="3D preview studio" />
  <img src="docs/screenshot-tune.png" width="260" alt="3D effect tuning controls" />
</p>

## Highlights

- **Any Photo → 3D Live Wallpaper (100% Offline)**: Pick any image from your photo library; on-device AI computes a metric depth map and a ghost-free background completion layer in ~1.3s (Snapdragon 8 Gen 2, NNAPI FP16) with zero cloud uploads.
- **Native OpenGL ES 3.0 Dual-Layer Mesh**: 160×160 hardware Z-buffered displaced foreground mesh paired with an occluded background plate and tilt-responsive rim/sheen lighting at 60 FPS.
- **200 Hz Quaternion IMU Parallax**: Uses Android's `GAME_ROTATION_VECTOR` quaternion with automatic handling for all four `Surface.ROTATION_*` orientations, home-screen scroll offsets, and interactive finger-drag 3D peek.
- **Adaptive Multi-Form-Factor UI**: Designed for standard bar smartphones (edge-to-edge safe areas), clamshell cover screens (e.g. Galaxy Z Flip / Razr), landscape phones, and book-style unfolded foldables (e.g. Galaxy Z Fold / Pixel Fold).
- **Omarchy Jade Horse × shadcn/ui**: Minimalist consumer UI built with `cva` + NativeWind v4 tokens mapped directly from the Omarchy Jade Horse theme (`#142620`, `#0f1e19`, `#2b5147`, `#8bcbb1`, `#dfede5`).

## Download (Ready-to-Install APK)

Pre-built `arm64-v8a` APKs are published under [**GitHub Releases**](../../releases).

## Building from Source (For Contributors)

### 1. Download Depth Model Weights

Model weights are **not** included in this git repository. Please obtain `pico_770x434_fp16.onnx` from [**xkeyc/ImmersiveVR**](https://github.com/xkeyc/ImmersiveVR) and place it at:

```bash
android/app/src/main/assets/models/pico_770x434_fp16.onnx
```

> **Note**: If you build without placing the `.onnx` file in `assets/models/`, the app still builds cleanly and will guide you to import `pico_770x434_fp16.onnx` directly from your phone's storage on first launch.

### 2. Install Dependencies & Build Android APK

Prerequisites: Node.js / [Bun](https://bun.sh), JDK 17+, Android SDK (`compileSdk 37`, NDK `27.1.12297006`).

```bash
bun install
cd android
./gradlew assembleRelease --no-daemon
```

The output APK is written to:

```
android/app/build/outputs/apk/release/app-release.apk
```

Install via ADB:

```bash
adb install -r android/app/build/outputs/apk/release/app-release.apk
```

## Architecture

```
├── App.tsx                                # Responsive Expo + shadcn/ui Studio screen
├── src/
│   ├── theme/jadeHorse.ts                 # Omarchy Jade Horse color tokens
│   ├── components/ui/primitives.tsx       # shadcn/ui (Button, Card, Badge, Slider, Switch, Tabs)
│   └── native/SpatialEngine.ts            # Typed React Native bridge & <SpatialPreviewView />
├── scripts/patch-worklets.mjs             # Postinstall CMake flag for RN Worklets 0.15
└── android/app/src/main/java/com/nk/spatialdepth/
    ├── DepthAiEngine.java                 # ONNX Runtime NNAPI FP16/CPU + background completion
    ├── SpatialRenderer.java               # OpenGL ES 3.0 160x160 2-layer Z-buffered mesh renderer
    ├── SpatialWallpaperService.java       # Android Live WallpaperService (EGL14 ES3)
    ├── ImuParallaxTracker.java            # 200Hz quaternion IMU tilt + display rotation + touch peek
    ├── SpatialLibrary.java                # App-private user 3D photo library
    ├── SpatialConfig.java                 # SharedPreferences + live reload broadcast
    ├── SpatialPreviewViewManager.java     # Native GLSurfaceView bridged to React Native
    └── SpatialEngineModule.java           # JS-to-Native bridge module
```

## Acknowledgements

- Depth estimation model pipeline inspired by [xkeyc/ImmersiveVR](https://github.com/xkeyc/ImmersiveVR)
- Color system from [dhh/omarchy-jade-horse-theme](https://github.com/dhh/omarchy-jade-horse-theme)
- Component primitives inspired by [shadcn/ui](https://ui.shadcn.com)

## License

[MIT](LICENSE)
