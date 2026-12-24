# Depth Model Weights

Model weights are **not** committed to this repository.

## How to obtain `pico_770x434_fp16.onnx`

Contributors can obtain the compatible temporal monocular depth ONNX model (`pico_770x434_fp16.onnx`) from:

- **https://github.com/xkeyc/ImmersiveVR**

Place the file here before building a self-contained APK:

```
android/app/src/main/assets/models/pico_770x434_fp16.onnx
```

Alternatively, if you build the APK without bundling the `.onnx` file, the app will prompt you on first launch to import `pico_770x434_fp16.onnx` directly from device storage.
