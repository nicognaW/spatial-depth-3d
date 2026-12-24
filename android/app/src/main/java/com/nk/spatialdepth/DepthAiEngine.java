package com.nk.spatialdepth;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;

import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.providers.NNAPIFlags;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;

/**
 * On-device AI depth + ghost-free background completion engine.
 * Loads Pico 770x434 FP16 ONNX model either from user-imported app-private storage
 * or from build-time bundled assets, handles EXIF rotation cleanly, runs NNAPI(FP16)
 * with silent CPU fallback, and generates a clean 2-layer background plate.
 */
public final class DepthAiEngine {
    private static final String TAG = "DepthAiEngine";
    private static final String ASSET_MODEL = "models/pico_770x434_fp16.onnx";
    private static final String LOCAL_MODEL = "pico_770x434_fp16.onnx";

    private static final int MW = 770;
    private static final int MH = 434;
    private static final int FEAT_SIZE = 1 * 48 * 128 * 128;

    private static final float PICO_ZSCORE_BIAS = 1.26f;
    private static final float PICO_ZSCORE_SCALE = 0.3003247f;
    private static final float PICO_ZNORM_FLOOR = 0.075f;
    private static final float PICO_ZNORM_CEIL = 1.05f;

    public interface ProgressListener {
        void onStep(String message);
    }

    public static final class Result {
        public Bitmap rgb;
        public Bitmap bg;
        public Bitmap depth;
        public long totalMs;
    }

    private OrtEnvironment env;
    private OrtSession session;

    public synchronized boolean isModelReady(Context ctx) {
        File local = new File(new File(ctx.getFilesDir(), "models"), LOCAL_MODEL);
        if (local.exists() && local.length() > 1_000_000L) {
            return true;
        }
        try (InputStream is = ctx.getAssets().open(ASSET_MODEL)) {
            return is.read() != -1;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public synchronized void importModelFromUri(Context ctx, Uri uri, ProgressListener cb) throws Exception {
        if (cb != null) cb.onStep("正在导入本地深度模型...");
        File dir = new File(ctx.getFilesDir(), "models");
        if (!dir.exists()) dir.mkdirs();
        File tmp = new File(dir, LOCAL_MODEL + ".import.tmp");
        File dst = new File(dir, LOCAL_MODEL);

        long total = 0L;
        try (InputStream is = ctx.getContentResolver().openInputStream(uri);
             FileOutputStream fos = new FileOutputStream(tmp)) {
            if (is == null) throw new IllegalStateException("无法读取所选模型文件");
            byte[] buf = new byte[131072];
            int n;
            while ((n = is.read(buf)) > 0) {
                fos.write(buf, 0, n);
                total += n;
            }
        }
        if (total < 1_000_000L) {
            tmp.delete();
            throw new IllegalStateException("所选文件不是有效的 ONNX 深度模型");
        }

        close();
        if (dst.exists()) dst.delete();
        if (!tmp.renameTo(dst)) {
            tmp.delete();
            throw new IllegalStateException("保存模型文件失败");
        }

        if (cb != null) cb.onStep("正在校验 ONNX 推理引擎...");
        try {
            getSession(ctx);
        } catch (Throwable t) {
            close();
            dst.delete();
            throw new IllegalStateException("模型校验失败，请确认使用 pico_770x434_fp16.onnx", t);
        }
    }

    private synchronized File ensureModelFile(Context ctx) throws Exception {
        File dir = new File(ctx.getFilesDir(), "models");
        if (!dir.exists()) dir.mkdirs();
        File dst = new File(dir, LOCAL_MODEL);
        if (dst.exists() && dst.length() > 1_000_000L) {
            return dst;
        }
        File tmp = new File(dir, LOCAL_MODEL + ".tmp");
        try (InputStream is = ctx.getAssets().open(ASSET_MODEL);
             FileOutputStream fos = new FileOutputStream(tmp)) {
            byte[] buf = new byte[131072];
            int n;
            while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
        } catch (Throwable t) {
            tmp.delete();
            throw new IllegalStateException("未检测到深度模型权重，请先导入 pico_770x434_fp16.onnx", t);
        }
        if (dst.exists()) dst.delete();
        if (!tmp.renameTo(dst)) {
            throw new IllegalStateException("Failed staging AI model");
        }
        return dst;
    }

    private synchronized OrtSession getSession(Context ctx) throws Exception {
        if (session != null) return session;
        File model = ensureModelFile(ctx);
        if (env == null) env = OrtEnvironment.getEnvironment();

        // Try NNAPI(FP16) first, fall back silently to 6-thread ARM64 CPU
        OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
        opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
        opts.setIntraOpNumThreads(6);
        opts.setInterOpNumThreads(1);
        try {
            opts.addNnapi(EnumSet.of(NNAPIFlags.USE_FP16));
            session = env.createSession(model.getAbsolutePath(), opts);
            Log.i(TAG, "AI engine ready (NNAPI FP16)");
        } catch (Throwable t) {
            Log.w(TAG, "NNAPI init fallback to CPU: " + t.getMessage());
            opts.close();
            opts = new OrtSession.SessionOptions();
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            opts.setIntraOpNumThreads(6);
            opts.setInterOpNumThreads(1);
            session = env.createSession(model.getAbsolutePath(), opts);
            Log.i(TAG, "AI engine ready (CPU 6T)");
        } finally {
            try { opts.close(); } catch (Throwable ignored) {}
        }
        return session;
    }

    public synchronized void close() {
        if (session != null) {
            try { session.close(); } catch (Throwable ignored) {}
            session = null;
        }
    }

    public synchronized Result processUri(Context ctx, Uri uri, ProgressListener cb) throws Exception {
        long t0 = SystemClock.elapsedRealtime();
        if (cb != null) cb.onStep("正在读取照片...");
        Bitmap upright = decodeUprightUri(ctx, uri, 1440);
        if (upright == null) throw new IllegalStateException("无法读取所选照片");
        return processBitmap(ctx, upright, t0, cb);
    }

    public synchronized Result processFile(Context ctx, File file, ProgressListener cb) throws Exception {
        long t0 = SystemClock.elapsedRealtime();
        if (cb != null) cb.onStep("正在读取照片...");
        Bitmap upright = decodeUprightFile(file, 1440);
        if (upright == null) throw new IllegalStateException("无法读取照片文件");
        return processBitmap(ctx, upright, t0, cb);
    }

    private Result processBitmap(Context ctx, Bitmap rgb, long tStart, ProgressListener cb) throws Exception {
        if (cb != null) cb.onStep("AI 正在计算 3D 景深...");
        OrtSession sess = getSession(ctx);

        int w = rgb.getWidth();
        int h = rgb.getHeight();

        // Build [1, MH, MW, 4] uint8 BGRA tensor
        Bitmap scaled = Bitmap.createScaledBitmap(rgb, MW, MH, true);
        int[] pixels = new int[MW * MH];
        scaled.getPixels(pixels, 0, MW, 0, 0, MW, MH);
        scaled.recycle();

        ByteBuffer bgraBuf = ByteBuffer.allocateDirect(MW * MH * 4).order(ByteOrder.nativeOrder());
        for (int px : pixels) {
            bgraBuf.put((byte) (px & 0xFF));          // B
            bgraBuf.put((byte) ((px >> 8) & 0xFF));   // G
            bgraBuf.put((byte) ((px >> 16) & 0xFF));  // R
            bgraBuf.put((byte) 0xFF);                 // A
        }
        bgraBuf.rewind();

        float[] rawDepth = new float[MW * MH];
        try (OnnxTensor bgraTensor = OnnxTensor.createTensor(env, bgraBuf, new long[]{1, MH, MW, 4}, OnnxJavaType.UINT8)) {
            FloatBuffer featBuf = ByteBuffer.allocateDirect(FEAT_SIZE * 4)
                    .order(ByteOrder.nativeOrder()).asFloatBuffer();
            float[] featArr = new float[FEAT_SIZE];
            // 2 ConvGRU passes settle metric depth cleanly for still photographs
            for (int pass = 0; pass < 2; pass++) {
                featBuf.clear();
                featBuf.put(featArr);
                featBuf.rewind();
                try (OnnxTensor prefTensor = OnnxTensor.createTensor(env, featBuf, new long[]{1, 48, 128, 128})) {
                    Map<String, OnnxTensor> inputs = new HashMap<>();
                    inputs.put("bgra", bgraTensor);
                    inputs.put("prefeature", prefTensor);
                    try (OrtSession.Result res = sess.run(inputs)) {
                        ((OnnxTensor) res.get("depth").get()).getFloatBuffer().get(rawDepth);
                        ((OnnxTensor) res.get("feature").get()).getFloatBuffer().get(featArr);
                    }
                }
            }
        }

        if (cb != null) cb.onStep("正在智能补全 3D 背景层...");
        float[] disp = normalizePicoMetric(rawDepth);
        float[] smooth = bilateralSmooth3x3(disp, MW, MH);

        int dw = Math.max(320, w / 2);
        int dh = Math.max(320, h / 2);
        Bitmap depthSmall = floatToGrayBitmap(smooth, MW, MH);
        Bitmap depthBmp = Bitmap.createScaledBitmap(depthSmall, dw, dh, true);
        depthSmall.recycle();

        Bitmap bgBmp = buildGhostFreeBackground(rgb, depthBmp);

        Result out = new Result();
        out.rgb = rgb;
        out.bg = bgBmp;
        out.depth = depthBmp;
        out.totalMs = SystemClock.elapsedRealtime() - tStart;
        Log.i(TAG, "Processed photo (" + w + "x" + h + ") in " + out.totalMs + "ms");
        return out;
    }

    /**
     * Ghost-free on-device background completion:
     * Uses separable wide min-filter (~12% width) to identify protruding foreground objects,
     * masks the entire foreground protrusion + cliff fringe, and diffuses surrounding
     * background colors cleanly inward with a soft shallow-DoF feather.
     */
    private static Bitmap buildGhostFreeBackground(Bitmap rgb, Bitmap depthBmp) {
        int w = rgb.getWidth(), h = rgb.getHeight();
        int sw = Math.min(360, w);
        int sh = Math.max(128, Math.round(h * (sw / (float) w)));

        Bitmap sRgb = Bitmap.createScaledBitmap(rgb, sw, sh, true);
        Bitmap sDep = Bitmap.createScaledBitmap(depthBmp, sw, sh, true);

        int n = sw * sh;
        int[] col = new int[n];
        int[] dpx = new int[n];
        sRgb.getPixels(col, 0, sw, 0, 0, sw, sh);
        sDep.getPixels(dpx, 0, sw, 0, 0, sw, sh);
        sRgb.recycle();
        sDep.recycle();

        int[] dep = new int[n];
        for (int i = 0; i < n; i++) dep[i] = dpx[i] & 0xFF;

        // Separable morphological erosion (radius ~ 7% of short side -> 14% window)
        int rad = Math.max(12, Math.min(sw, sh) / 14);
        int[] minH = new int[n];
        int[] bgFloor = new int[n];
        for (int y = 0; y < sh; y++) {
            int row = y * sw;
            for (int x = 0; x < sw; x++) {
                int m = 255;
                int x0 = Math.max(0, x - rad), x1 = Math.min(sw - 1, x + rad);
                for (int xx = x0; xx <= x1; xx += 2) {
                    int v = dep[row + xx];
                    if (v < m) m = v;
                }
                minH[row + x] = m;
            }
        }
        for (int y = 0; y < sh; y++) {
            int y0 = Math.max(0, y - rad), y1 = Math.min(sh - 1, y + rad);
            for (int x = 0; x < sw; x++) {
                int m = 255;
                for (int yy = y0; yy <= y1; yy += 2) {
                    int v = minH[yy * sw + x];
                    if (v < m) m = v;
                }
                bgFloor[y * sw + x] = m;
            }
        }

        // Mask entire foreground protrusions + depth cliff edges
        boolean[] mask = new boolean[n];
        for (int y = 1; y < sh - 1; y++) {
            int row = y * sw;
            for (int x = 1; x < sw - 1; x++) {
                int idx = row + x;
                int diff = dep[idx] - bgFloor[idx];
                int gx = Math.abs(dep[idx + 1] - dep[idx - 1]);
                int gy = Math.abs(dep[idx + sw] - dep[idx - sw]);
                if (diff > 24 || ((gx + gy) > 16 && diff > 10)) {
                    mask[idx] = true;
                }
            }
        }

        // Dilate mask by 3px to catch foreground anti-aliased fringe
        boolean[] dil = mask.clone();
        for (int y = 3; y < sh - 3; y++) {
            for (int x = 3; x < sw - 3; x++) {
                if (mask[y * sw + x]) {
                    for (int dy = -3; dy <= 3; dy += 3) {
                        for (int dx = -3; dx <= 3; dx += 3) {
                            dil[(y + dy) * sw + (x + dx)] = true;
                        }
                    }
                }
            }
        }

        boolean[] filled = new boolean[n];
        int maskedCount = 0;
        for (int i = 0; i < n; i++) {
            filled[i] = !dil[i];
            if (dil[i]) maskedCount++;
        }
        if (maskedCount == 0 || maskedCount > (int) (n * 0.88f)) {
            return rgb.copy(Bitmap.Config.ARGB_8888, false);
        }

        // Iterative inward background color diffusion (28 passes covers wide foreground objects)
        int[] curCol = col.clone();
        int[] nextCol = col.clone();
        boolean[] nextFilled = filled.clone();
        int[] ox = {-1, 1, 0, 0, -1, 1, -1, 1};
        int[] oy = {0, 0, -1, 1, -1, -1, 1, 1};

        for (int iter = 0; iter < 28; iter++) {
            boolean anyLeft = false;
            for (int y = 0; y < sh; y++) {
                int row = y * sw;
                for (int x = 0; x < sw; x++) {
                    int idx = row + x;
                    if (filled[idx]) continue;
                    anyLeft = true;
                    int rS = 0, gS = 0, bS = 0, cnt = 0;
                    for (int k = 0; k < 8; k++) {
                        int nx = x + ox[k], ny = y + oy[k];
                        if (nx >= 0 && nx < sw && ny >= 0 && ny < sh) {
                            int ni = ny * sw + nx;
                            if (filled[ni]) {
                                int c = curCol[ni];
                                rS += (c >> 16) & 0xFF;
                                gS += (c >> 8) & 0xFF;
                                bS += c & 0xFF;
                                cnt++;
                            }
                        }
                    }
                    if (cnt > 0) {
                        nextCol[idx] = 0xFF000000 | ((rS / cnt) << 16) | ((gS / cnt) << 8) | (bS / cnt);
                        nextFilled[idx] = true;
                    }
                }
            }
            System.arraycopy(nextCol, 0, curCol, 0, n);
            System.arraycopy(nextFilled, 0, filled, 0, n);
            if (!anyLeft) break;
        }

        // Light 3x3 blur strictly on inpainted pixels for smooth natural DoF transition
        int[] soft = curCol.clone();
        for (int y = 1; y < sh - 1; y++) {
            for (int x = 1; x < sw - 1; x++) {
                int idx = y * sw + x;
                if (!dil[idx]) continue;
                int rS = 0, gS = 0, bS = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int c = curCol[(y + dy) * sw + (x + dx)];
                        rS += (c >> 16) & 0xFF;
                        gS += (c >> 8) & 0xFF;
                        bS += c & 0xFF;
                    }
                }
                soft[idx] = 0xFF000000 | ((rS / 9) << 16) | ((gS / 9) << 8) | (bS / 9);
            }
        }

        Bitmap outSmall = Bitmap.createBitmap(soft, sw, sh, Bitmap.Config.ARGB_8888);
        Bitmap out = Bitmap.createScaledBitmap(outSmall, w, h, true);
        outSmall.recycle();
        return out;
    }

    private static float[] normalizePicoMetric(float[] raw) {
        int n = raw.length;
        int stride = Math.max(4, n / 16384);
        double sum = 0, sum2 = 0;
        int cnt = 0;
        for (int i = 0; i < n; i += stride) {
            float v = raw[i];
            if (Float.isFinite(v)) {
                sum += v;
                sum2 += (double) v * v;
                cnt++;
            }
        }
        float mean = (float) (sum / Math.max(cnt, 1));
        float std = (float) Math.sqrt(Math.max(1e-10, sum2 / Math.max(cnt, 1) - (double) mean * mean));

        float minD = 1.5f, maxD = 20.0f, medD = 3.0f;
        float dFloor = Math.max(minD / maxD, PICO_ZNORM_FLOOR);
        float[] zRaw = new float[n];
        for (int i = 0; i < n; i++) {
            float v = raw[i];
            if (!Float.isFinite(v)) {
                zRaw[i] = maxD;
            } else {
                float zn = ((v - mean) / std + PICO_ZSCORE_BIAS) * PICO_ZSCORE_SCALE + PICO_ZNORM_FLOOR;
                zn = Math.max(dFloor, Math.min(PICO_ZNORM_CEIL, Math.max(0f, Math.min(1f, zn))));
                zRaw[i] = minD / zn;
            }
        }

        int qCount = (n + stride - 1) / stride;
        float[] qSample = new float[qCount];
        int qi = 0;
        for (int i = 0; i < n; i += stride) qSample[qi++] = zRaw[i];
        Arrays.sort(qSample, 0, qi);
        float dmin = qSample[Math.max(0, (int) (qi * 0.01f))];
        float dCenter = Math.max(dmin, qSample[Math.max(0, (int) (qi * 0.10f))]);

        float targetFg = medD - minD;
        float delta = dCenter - dmin;
        float scaleFg = (delta > targetFg && delta > 1e-6f) ? (targetFg / delta) : 1.0f;
        float invMin = 1f / maxD;
        float invMax = 1f / minD;
        float invSpan = invMax - invMin;

        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            float zm = Math.max(minD, Math.min(maxD, medD + (zRaw[i] - dCenter) * scaleFg));
            out[i] = Math.max(0f, Math.min(1f, (1f / zm - invMin) / invSpan));
        }

        // Full dynamic range stretch (1.5% .. 98.5%) for strong crisp 3D relief on any photo
        int qi2 = 0;
        for (int i = 0; i < n; i += stride) qSample[qi2++] = out[i];
        Arrays.sort(qSample, 0, qi2);
        float lo = qSample[Math.max(0, (int) (qi2 * 0.015f))];
        float hi = qSample[Math.min(qi2 - 1, (int) (qi2 * 0.985f))];
        float span = Math.max(hi - lo, 0.08f);
        for (int i = 0; i < n; i++) {
            out[i] = Math.max(0f, Math.min(1f, (out[i] - lo) / span));
        }
        return out;
    }

    private static float[] bilateralSmooth3x3(float[] src, int w, int h) {
        float[] dst = new float[w * h];
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - 1), y2 = Math.min(h - 1, y + 1);
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - 1), x2 = Math.min(w - 1, x + 1);
                float c = src[y * w + x];
                float acc = c * 2f, wt = 2f;
                int[] nx = {x0, x, x2, x0, x2, x0, x, x2};
                int[] ny = {y0, y0, y0, y, y, y2, y2, y2};
                for (int k = 0; k < 8; k++) {
                    float nv = src[ny[k] * w + nx[k]];
                    float diff = Math.abs(nv - c);
                    float wgt = diff < 0.055f ? 1.0f : (diff < 0.13f ? 0.25f : 0.0f);
                    acc += nv * wgt;
                    wt += wgt;
                }
                dst[y * w + x] = acc / wt;
            }
        }
        return dst;
    }

    private static Bitmap floatToGrayBitmap(float[] d, int w, int h) {
        int[] px = new int[w * h];
        for (int i = 0; i < px.length; i++) {
            int v = Math.max(0, Math.min(255, Math.round(d[i] * 255f)));
            px[i] = 0xFF000000 | (v << 16) | (v << 8) | v;
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    private static Bitmap decodeUprightUri(Context ctx, Uri uri, int maxSide) throws Exception {
        int orient = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is != null) {
                orient = new ExifInterface(is).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            }
        } catch (Throwable ignored) {}

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(is, null, bounds);
        }
        int sample = computeSampleSize(bounds.outWidth, bounds.outHeight, maxSide);
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bmp;
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            bmp = BitmapFactory.decodeStream(is, null, opts);
        }
        return normalizeOrientationAndSize(bmp, orient, maxSide);
    }

    private static Bitmap decodeUprightFile(File file, int maxSide) throws Exception {
        int orient = ExifInterface.ORIENTATION_NORMAL;
        try {
            orient = new ExifInterface(file.getAbsolutePath()).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (Throwable ignored) {}

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxSide);
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        return normalizeOrientationAndSize(bmp, orient, maxSide);
    }

    private static int computeSampleSize(int w, int h, int maxSide) {
        int s = 1;
        int longest = Math.max(w, h);
        while (longest / (s * 2) >= maxSide) s *= 2;
        return s;
    }

    private static Bitmap normalizeOrientationAndSize(Bitmap bmp, int orient, int maxSide) {
        if (bmp == null) return null;
        Matrix m = new Matrix();
        switch (orient) {
            case ExifInterface.ORIENTATION_ROTATE_90: m.postRotate(90); break;
            case ExifInterface.ORIENTATION_ROTATE_180: m.postRotate(180); break;
            case ExifInterface.ORIENTATION_ROTATE_270: m.postRotate(270); break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: m.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: m.postScale(1, -1); break;
            default: break;
        }
        Bitmap oriented = bmp;
        if (!m.isIdentity()) {
            oriented = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            if (oriented != bmp) bmp.recycle();
        }
        int w = oriented.getWidth(), h = oriented.getHeight();
        if (Math.max(w, h) <= maxSide) return oriented;
        float sc = maxSide / (float) Math.max(w, h);
        Bitmap resized = Bitmap.createScaledBitmap(
                oriented, Math.max(1, Math.round(w * sc)), Math.max(1, Math.round(h * sc)), true);
        if (resized != oriented) oriented.recycle();
        return resized;
    }
}
