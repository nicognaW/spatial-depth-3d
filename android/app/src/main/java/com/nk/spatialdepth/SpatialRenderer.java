package com.nk.spatialdepth;

import android.graphics.Bitmap;
import android.opengl.GLES30;
import android.opengl.GLUtils;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * Pure OpenGL ES 3.0 2-Layer Hardware Z-Buffered 3D Photo Renderer.
 * Renders an ambient obsidian aurora gradient when the user has not imported a photo yet,
 * and a tear-free 60/120fps 2-layer 3D parallax photo once any photo is active.
 */
public final class SpatialRenderer {
    private static final String TAG = "SpatialRenderer";
    private static final int GRID_X = 500;
    private static final int GRID_Y = 500;
    private static final int SMOOTH_GRID_X = 320;
    private static final int SMOOTH_GRID_Y = 320;
    private static final float MESH_PAD = 1.18f;

    private int viewW = 1, viewH = 1;
    private int mediaW = 1080, mediaH = 1920;

    private byte[] depthGray = null;
    private int depthW = 0, depthH = 0;
    private boolean needIboRebuild = false;

    private int progAmbient = 0;
    private int progPhotoBg = 0;
    private int progPhotoMesh = 0;
    private int progRgbaLayer = 0;
    private int progRainLayer = 0;

    private int quadVbo = 0;
    private int meshVbo = 0;
    private int meshIbo = 0;
    private int meshIndexCount = 0;
    private int smoothVbo = 0;
    private int smoothIbo = 0;
    private int smoothIndexCount = 0;

    private int texRgb = 0;
    private int texBg = 0;
    private int texDepth = 0;
    private int texBody = 0;
    private int texBodyDepth = 0;
    private int texBodyWind = 0;
    private int texHand = 0;
    private int texHandDepth = 0;

    private boolean hasPhoto = false;
    private boolean hasThreeLayer = false;
    private boolean hasBodyWind = false;
    private volatile SpatialLibrary.PhotoItem pendingPhoto;
    private volatile boolean needPhotoLoad = false;

    private volatile float depthStrength = 1.15f;
    private volatile float focusPlane = 0.46f;
    private volatile boolean twoLayerFill = true;
    private volatile boolean depthLight = true;

    private volatile boolean manualEye = false;
    private volatile float manualEyeX = 0f, manualEyeY = 0f;
    private final long startMs = SystemClock.uptimeMillis();

    public void applyConfig(SpatialConfig cfg) {
        depthStrength = cfg.depthStrength;
        focusPlane = cfg.focusPlane;
        if (twoLayerFill != cfg.twoLayerFill) {
            twoLayerFill = cfg.twoLayerFill;
            needIboRebuild = true;
        }
        depthLight = cfg.depthLight;
    }

    public void setManualEye(boolean enabled, float ex, float ey) {
        manualEye = enabled;
        manualEyeX = ex;
        manualEyeY = ey;
    }

    public void requestPhoto(SpatialLibrary.PhotoItem photo) {
        pendingPhoto = photo;
        needPhotoLoad = true;
    }

    public void onSurfaceCreated() {
        GLES30.glClearColor(0.078f, 0.149f, 0.125f, 1.0f); // Omarchy Jade Horse #142620
        GLES30.glEnable(GLES30.GL_DEPTH_TEST);
        GLES30.glDepthFunc(GLES30.GL_LESS);
        GLES30.glEnable(GLES30.GL_BLEND);
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);

        buildGeometry();
        progAmbient = linkProgram(VS_QUAD, FS_AMBIENT);
        progPhotoBg = linkProgram(VS_QUAD, FS_PHOTO_BG);
        progPhotoMesh = linkProgram(VS_PHOTO_MESH, FS_PHOTO_MESH);
        progRgbaLayer = linkProgram(VS_PHOTO_MESH, FS_RGBA_LAYER);
        progRainLayer = linkProgram(VS_QUAD, FS_RAIN_LAYER);

        int[] t = new int[8];
        GLES30.glGenTextures(8, t, 0);
        texRgb = t[0];
        texBg = t[1];
        texDepth = t[2];
        texBody = t[3];
        texBodyDepth = t[4];
        texHand = t[5];
        texHandDepth = t[6];
        texBodyWind = t[7];
        setupTex2D(texRgb, true);
        setupTex2D(texBg, true);
        setupTex2D(texDepth, false);
        setupTex2D(texBody, true);
        setupTex2D(texBodyDepth, false);
        setupTex2D(texHand, true);
        setupTex2D(texHandDepth, false);
        setupTex2D(texBodyWind, false);

        needPhotoLoad = true;
    }

    public void onSurfaceChanged(int w, int h) {
        viewW = Math.max(1, w);
        viewH = Math.max(1, h);
        GLES30.glViewport(0, 0, viewW, viewH);
        needIboRebuild = true;
    }

    public void release() {
        hasPhoto = false;
        hasThreeLayer = false;
        hasBodyWind = false;
        int[] texs = {texRgb, texBg, texDepth, texBody, texBodyDepth, texHand, texHandDepth, texBodyWind};
        try { GLES30.glDeleteTextures(8, texs, 0); } catch (Throwable ignored) {}
        int[] bufs = {quadVbo, meshVbo, meshIbo, smoothVbo, smoothIbo};
        try { GLES30.glDeleteBuffers(5, bufs, 0); } catch (Throwable ignored) {}
        if (progAmbient != 0) GLES30.glDeleteProgram(progAmbient);
        if (progPhotoBg != 0) GLES30.glDeleteProgram(progPhotoBg);
        if (progPhotoMesh != 0) GLES30.glDeleteProgram(progPhotoMesh);
        if (progRgbaLayer != 0) GLES30.glDeleteProgram(progRgbaLayer);
        if (progRainLayer != 0) GLES30.glDeleteProgram(progRainLayer);
        progAmbient = progPhotoBg = progPhotoMesh = progRgbaLayer = progRainLayer = 0;
    }

    public void drawFrame(float eyeX, float eyeY) {
        if (needPhotoLoad) {
            needPhotoLoad = false;
            loadPhotoOnGlThread(pendingPhoto);
        }

        if (manualEye) {
            eyeX = manualEyeX;
            eyeY = manualEyeY;
        }

        GLES30.glViewport(0, 0, viewW, viewH);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT | GLES30.GL_DEPTH_BUFFER_BIT);

        if (!hasPhoto) {
            GLES30.glDisable(GLES30.GL_DEPTH_TEST);
            drawAmbient(eyeX, eyeY);
            GLES30.glEnable(GLES30.GL_DEPTH_TEST);
            return;
        }

        float sar = viewW / (float) viewH;
        float mar = mediaW / (float) Math.max(1, mediaH);
        float overscan = hasThreeLayer ? 1.22f : 1.24f;
        float uScale, vScale;
        if (mar > sar) {
            uScale = (sar / mar) / overscan;
            vScale = 1.0f / overscan;
        } else {
            uScale = 1.0f / overscan;
            vScale = (mar / sar) / overscan;
        }
        float uOff = 0.5f - 0.5f * uScale;
        if (hasThreeLayer) {
            // Frame Mio's high-tension up-right Ofuda + full-length right arm cleanly inside cover display even at W (-1.15)
            uOff = Math.max(0.018f, uOff - 0.014f);
        }
        float vOff = 0.5f - 0.5f * vScale;
        float timeSec = ((SystemClock.uptimeMillis() - startMs) % 3600000L) * 0.001f;

        if (hasThreeLayer) {
            // True 3-Layer Alpha-Matted Parallax Stack with Depth-Interleaved Cinematic Rain:
            // Layer 0 (inpainted empty BG + animated perspective puddle ripples)
            //   -> Rain Pass 0 (far/mid-back alley rain + drifting rain mist BEHIND Mio)
            //   -> Layer 1 (Mio body + inpainted sleeve + hair + skirt)
            //   -> Rain Pass 1 (mid-front rain BETWEEN Mio's body and extended hand)
            //   -> Layer 2 (Mio extended hand + glowing ofuda)
            //   -> Rain Pass 2 (out-of-focus foreground bokeh rain + subtle spirit motes)
            GLES30.glDisable(GLES30.GL_DEPTH_TEST);
            GLES30.glDepthMask(false);
            drawPhotoBg(eyeX, eyeY, uScale, vScale, uOff, vOff, timeSec);
            drawRainLayer(0, eyeX, eyeY, uScale, vScale, uOff, vOff, timeSec);

            GLES30.glDepthMask(true);
            GLES30.glEnable(GLES30.GL_DEPTH_TEST);
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA);

            GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT);
            drawRgbaLayer(texBody, texBodyDepth, eyeX, eyeY, uScale, vScale, uOff, vOff, timeSec, 1);

            GLES30.glDisable(GLES30.GL_DEPTH_TEST);
            GLES30.glDepthMask(false);
            drawRainLayer(1, eyeX, eyeY, uScale, vScale, uOff, vOff, timeSec);

            GLES30.glDepthMask(true);
            GLES30.glEnable(GLES30.GL_DEPTH_TEST);
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA);
            GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT);
            drawRgbaLayer(texHand, texHandDepth, eyeX, eyeY, uScale, vScale, uOff, vOff, timeSec, 2);

            GLES30.glDisable(GLES30.GL_DEPTH_TEST);
            GLES30.glDepthMask(false);
            drawRainLayer(2, eyeX, eyeY, uScale, vScale, uOff, vOff, timeSec);

            GLES30.glDepthMask(true);
            GLES30.glEnable(GLES30.GL_DEPTH_TEST);
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
            return;
        }

        if (needIboRebuild) {
            needIboRebuild = false;
            rebuildFilteredIbo(uScale, vScale, uOff, vOff);
        }

        if (twoLayerFill) {
            GLES30.glDisable(GLES30.GL_DEPTH_TEST);
            GLES30.glDepthMask(false);
            drawPhotoBg(eyeX, eyeY, uScale, vScale, uOff, vOff, timeSec);
            GLES30.glDepthMask(true);
            GLES30.glEnable(GLES30.GL_DEPTH_TEST);
        }
        drawPhotoMesh(eyeX, eyeY, uScale, vScale, uOff, vOff);
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
    }

    private void drawAmbient(float ex, float ey) {
        GLES30.glUseProgram(progAmbient);
        float t = (SystemClock.uptimeMillis() - startMs) * 0.001f;
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progAmbient, "uTime"), t);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progAmbient, "uEye"), ex, ey);
        drawQuad(progAmbient);
    }

    private void drawPhotoBg(float ex, float ey, float us, float vs, float uo, float vo, float timeSec) {
        GLES30.glUseProgram(progPhotoBg);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texBg);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(progPhotoBg, "uBgTex"), 0);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texDepth);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(progPhotoBg, "uDepthTex"), 1);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progPhotoBg, "uUvScale"), us, vs);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progPhotoBg, "uUvOff"), uo, vo);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progPhotoBg, "uEye"), ex, ey);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progPhotoBg, "uStrength"), depthStrength);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progPhotoBg, "uFocus"), focusPlane);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progPhotoBg, "uTime"), timeSec);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progPhotoBg, "uIsThreeLayer"), hasThreeLayer ? 1.0f : 0.0f);
        drawQuad(progPhotoBg);
    }

    private void drawRainLayer(int pass, float ex, float ey, float us, float vs, float uo, float vo, float timeSec) {
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE);
        GLES30.glUseProgram(progRainLayer);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texBg);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(progRainLayer, "uBgTex"), 0);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progRainLayer, "uUvScale"), us, vs);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progRainLayer, "uUvOff"), uo, vo);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progRainLayer, "uEye"), ex, ey);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progRainLayer, "uStrength"), depthStrength);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progRainLayer, "uFocus"), focusPlane);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progRainLayer, "uTime"), timeSec);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progRainLayer, "uAspect"), viewW / (float) Math.max(1, viewH));
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progRainLayer, "uSpiritAura"), hasThreeLayer ? 1.0f : 0.0f);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(progRainLayer, "uPass"), pass);
        drawQuad(progRainLayer);
    }

    private void drawQuad(int prog) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo);
        int loc = GLES30.glGetAttribLocation(prog, "aPos");
        GLES30.glEnableVertexAttribArray(loc);
        GLES30.glVertexAttribPointer(loc, 2, GLES30.GL_FLOAT, false, 8, 0);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
        GLES30.glDisableVertexAttribArray(loc);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
    }

    private void drawRgbaLayer(int rgbTex, int depTex, float ex, float ey, float us, float vs, float uo, float vo, float timeSec, int layerRole) {
        GLES30.glUseProgram(progRgbaLayer);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, rgbTex);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(progRgbaLayer, "uRgbTex"), 0);

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depTex);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(progRgbaLayer, "uDepthTex"), 1);

        GLES30.glUniform2f(GLES30.glGetUniformLocation(progRgbaLayer, "uUvScale"), us, vs);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progRgbaLayer, "uUvOff"), uo, vo);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progRgbaLayer, "uEye"), ex, ey);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progRgbaLayer, "uStrength"), depthStrength);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progRgbaLayer, "uFocus"), focusPlane);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progRgbaLayer, "uLight"), depthLight ? 1f : 0f);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progRgbaLayer, "uTime"), timeSec);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(progRgbaLayer, "uLayerRole"), layerRole);

        GLES30.glActiveTexture(GLES30.GL_TEXTURE2);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texBodyWind);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(progRgbaLayer, "uWindTex"), 2);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progRgbaLayer, "uWindTime"), timeSec);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progRgbaLayer, "uHasWind"), (layerRole == 1 && hasBodyWind) ? 1.0f : 0.0f);

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, smoothVbo);
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, smoothIbo);
        int loc = GLES30.glGetAttribLocation(progRgbaLayer, "aGrid");
        GLES30.glEnableVertexAttribArray(loc);
        GLES30.glVertexAttribPointer(loc, 2, GLES30.GL_FLOAT, false, 8, 0);
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, smoothIndexCount, GLES30.GL_UNSIGNED_INT, 0);
        GLES30.glDisableVertexAttribArray(loc);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    private void drawPhotoMesh(float ex, float ey, float us, float vs, float uo, float vo) {
        GLES30.glUseProgram(progPhotoMesh);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texRgb);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(progPhotoMesh, "uRgbTex"), 0);

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texDepth);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(progPhotoMesh, "uDepthTex"), 1);

        GLES30.glUniform2f(GLES30.glGetUniformLocation(progPhotoMesh, "uUvScale"), us, vs);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progPhotoMesh, "uUvOff"), uo, vo);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progPhotoMesh, "uEye"), ex, ey);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progPhotoMesh, "uStrength"), depthStrength);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progPhotoMesh, "uFocus"), focusPlane);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progPhotoMesh, "uTwoLayer"), twoLayerFill ? 1f : 0f);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progPhotoMesh, "uLight"), depthLight ? 1f : 0f);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progPhotoMesh, "uHasWind"), 0f);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progPhotoMesh, "uNominalUvStep"),
                us / Math.max(1f, (float) viewW), vs / Math.max(1f, (float) viewH));

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, meshVbo);
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, meshIbo);
        int loc = GLES30.glGetAttribLocation(progPhotoMesh, "aGrid");
        GLES30.glEnableVertexAttribArray(loc);
        GLES30.glVertexAttribPointer(loc, 2, GLES30.GL_FLOAT, false, 8, 0);
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, meshIndexCount, GLES30.GL_UNSIGNED_INT, 0);
        GLES30.glDisableVertexAttribArray(loc);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    private void loadPhotoOnGlThread(SpatialLibrary.PhotoItem p) {
        if (p == null) {
            hasPhoto = false;
            return;
        }
        Bitmap rgb = SpatialLibrary.decodeBitmap(p.rgbPath);
        Bitmap dep = SpatialLibrary.decodeBitmap(p.depthPath);
        Bitmap bg = SpatialLibrary.decodeBitmap(p.bgPath);
        if (rgb == null || dep == null) {
            if (rgb != null) rgb.recycle();
            if (dep != null) dep.recycle();
            if (bg != null) bg.recycle();
            hasPhoto = false;
            return;
        }
        mediaW = rgb.getWidth();
        mediaH = rgb.getHeight();
        // Cache grayscale depth bytes so we can physically omit stretched cliff triangles from meshIbo
        depthW = dep.getWidth();
        depthH = dep.getHeight();
        int[] px = new int[depthW * depthH];
        dep.getPixels(px, 0, depthW, 0, 0, depthW, depthH);
        byte[] g = new byte[px.length];
        for (int i = 0; i < px.length; i++) {
            g[i] = (byte) ((px[i] >> 16) & 0xFF);
        }
        depthGray = g;
        needIboRebuild = true;

        uploadBitmap(texRgb, rgb, true);
        uploadBitmap(texDepth, dep, false);
        uploadBitmap(texBg, bg != null ? bg : rgb, true);
        rgb.recycle();
        dep.recycle();
        if (bg != null) bg.recycle();

        // Check for optional 3-layer RGBA parallax assets in the same photo directory
        hasThreeLayer = false;
        hasBodyWind = false;
        File dir = new File(p.rgbPath).getParentFile();
        if (dir != null) {
            File fBody = new File(dir, "layer_body.png");
            File fBodyDep = new File(dir, "layer_body_depth.png");
            File fHand = new File(dir, "layer_hand.png");
            File fHandDep = new File(dir, "layer_hand_depth.png");
            if (fBody.exists() && fBodyDep.exists() && fHand.exists() && fHandDep.exists()) {
                Bitmap bBody = SpatialLibrary.decodeBitmap(fBody.getAbsolutePath());
                Bitmap bBodyDep = SpatialLibrary.decodeBitmap(fBodyDep.getAbsolutePath());
                Bitmap bHand = SpatialLibrary.decodeBitmap(fHand.getAbsolutePath());
                Bitmap bHandDep = SpatialLibrary.decodeBitmap(fHandDep.getAbsolutePath());
                if (bBody != null && bBodyDep != null && bHand != null && bHandDep != null) {
                    uploadBitmap(texBody, bBody, true);
                    uploadBitmap(texBodyDepth, bBodyDep, false);
                    uploadBitmap(texHand, bHand, true);
                    uploadBitmap(texHandDepth, bHandDep, false);
                    hasThreeLayer = true;
                    File fWind = new File(dir, "layer_body_wind.png");
                    if (fWind.exists()) {
                        Bitmap bWind = SpatialLibrary.decodeBitmap(fWind.getAbsolutePath());
                        if (bWind != null) {
                            uploadBitmap(texBodyWind, bWind, false);
                            bWind.recycle();
                            hasBodyWind = true;
                        }
                    }
                    Log.i(TAG, "Loaded 3-layer RGBA parallax stack for " + p.id + " (wind=" + hasBodyWind + ")");
                }
                if (bBody != null) bBody.recycle();
                if (bBodyDep != null) bBodyDep.recycle();
                if (bHand != null) bHand.recycle();
                if (bHandDep != null) bHandDep.recycle();
            }
        }

        hasPhoto = true;
        Log.i(TAG, "Loaded user 3D photo: " + p.id + " (" + mediaW + "x" + mediaH + ", depth " + depthW + "x" + depthH + ", 3layer=" + hasThreeLayer + ")");
    }

    private float sampleDepthNorm(float u, float v) {
        if (depthGray == null || depthW <= 0 || depthH <= 0) return 0.5f;
        float fx = Math.max(0f, Math.min(depthW - 1.001f, u * (depthW - 1)));
        float fy = Math.max(0f, Math.min(depthH - 1.001f, v * (depthH - 1)));
        int x0 = (int) fx;
        int y0 = (int) fy;
        int x1 = Math.min(depthW - 1, x0 + 1);
        int y1 = Math.min(depthH - 1, y0 + 1);
        float tx = fx - x0;
        float ty = fy - y0;
        float d00 = (depthGray[y0 * depthW + x0] & 0xFF) / 255f;
        float d10 = (depthGray[y0 * depthW + x1] & 0xFF) / 255f;
        float d01 = (depthGray[y1 * depthW + x0] & 0xFF) / 255f;
        float d11 = (depthGray[y1 * depthW + x1] & 0xFF) / 255f;
        float a = d00 + (d10 - d00) * tx;
        float b = d01 + (d11 - d01) * tx;
        return a + (b - a) * ty;
    }

    private void rebuildFilteredIbo(float uScale, float vScale, float uOff, float vOff) {
        int row = GRID_X + 1;
        int vCount = row * (GRID_Y + 1);
        float[] vD = new float[vCount];
        for (int y = 0; y <= GRID_Y; y++) {
            float gy = y / (float) GRID_Y;
            float gPadY = (gy - 0.5f) * MESH_PAD + 0.5f;
            float v = Math.max(0.002f, Math.min(0.998f, (1.0f - gPadY) * vScale + vOff));
            int base = y * row;
            for (int x = 0; x <= GRID_X; x++) {
                float gx = x / (float) GRID_X;
                float gPadX = (gx - 0.5f) * MESH_PAD + 0.5f;
                float u = Math.max(0.002f, Math.min(0.998f, gPadX * uScale + uOff));
                vD[base + x] = sampleDepthNorm(u, v);
            }
        }

        int maxIdx = GRID_X * GRID_Y * 6;
        int[] indices = new int[maxIdx];
        int count = 0;
        boolean filterCliffs = twoLayerFill && depthGray != null;

        // Emit smooth non-cliff triangles using adaptive contour-aligned diagonal splitting.
        // Cut ONLY the single bridging stretched cliff wall (span > 0.135) — NO 2-ring dilation!
        // Preserves 100% of thin foreground silhouettes (wings, hair strands, fences) while cleanly
        // eliminating rubber-stretched cliff walls so the ghost-free background fill shines through.
        for (int y = 0; y < GRID_Y; y++) {
            int r0 = y * row;
            int r1 = r0 + row;
            for (int x = 0; x < GRID_X; x++) {
                int i0 = r0 + x;
                int i1 = i0 + 1;
                int i2 = r1 + x;
                int i3 = i2 + 1;
                float diffSlash = Math.abs(vD[i1] - vD[i2]); // diagonal /
                float diffBack  = Math.abs(vD[i0] - vD[i3]); // diagonal \
                if (diffBack < diffSlash) {
                    if (!filterCliffs || !shouldCutTri(vD, i0, i1, i3)) {
                        indices[count++] = i0;
                        indices[count++] = i1;
                        indices[count++] = i3;
                    }
                    if (!filterCliffs || !shouldCutTri(vD, i0, i3, i2)) {
                        indices[count++] = i0;
                        indices[count++] = i3;
                        indices[count++] = i2;
                    }
                } else {
                    if (!filterCliffs || !shouldCutTri(vD, i0, i1, i2)) {
                        indices[count++] = i0;
                        indices[count++] = i1;
                        indices[count++] = i2;
                    }
                    if (!filterCliffs || !shouldCutTri(vD, i1, i3, i2)) {
                        indices[count++] = i1;
                        indices[count++] = i3;
                        indices[count++] = i2;
                    }
                }
            }
        }

        IntBuffer ib = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asIntBuffer();
        ib.put(indices, 0, count).position(0);
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, meshIbo);
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, count * 4, ib, GLES30.GL_STATIC_DRAW);
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0);
        meshIndexCount = count;
        Log.i(TAG, "Rebuilt cliff-free mesh IBO: " + (count / 3) + " tris (cut " + ((maxIdx - count) / 3) + " cliff tris)");
    }

    private static boolean shouldCutTri(float[] vD, int i0, int i1, int i2) {
        float a = vD[i0], b = vD[i1], c = vD[i2];
        float dMin = Math.min(a, Math.min(b, c));
        float dMax = Math.max(a, Math.max(b, c));
        float span = dMax - dMin;
        return (span > 0.135f && dMin < 0.78f);
    }

    private static void uploadBitmap(int texId, Bitmap bmp, boolean generateMipmaps) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId);
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0);
        if (generateMipmaps) {
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D);
        }
    }

    private static void setupTex2D(int texId, boolean mipmapped) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER,
                mipmapped ? GLES30.GL_LINEAR_MIPMAP_LINEAR : GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
    }

    private void buildGeometry() {
        float[] quad = {0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f};
        FloatBuffer qb = ByteBuffer.allocateDirect(quad.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        qb.put(quad).position(0);

        int vCount = (GRID_X + 1) * (GRID_Y + 1);
        FloatBuffer vb = ByteBuffer.allocateDirect(vCount * 2 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        for (int y = 0; y <= GRID_Y; y++) {
            float fy = y / (float) GRID_Y;
            for (int x = 0; x <= GRID_X; x++) {
                vb.put(x / (float) GRID_X).put(fy);
            }
        }
        vb.position(0);

        meshIndexCount = GRID_X * GRID_Y * 6;
        IntBuffer ib = ByteBuffer.allocateDirect(meshIndexCount * 4).order(ByteOrder.nativeOrder()).asIntBuffer();
        int row = GRID_X + 1;
        for (int y = 0; y < GRID_Y; y++) {
            for (int x = 0; x < GRID_X; x++) {
                int i0 = y * row + x;
                int i1 = i0 + 1;
                int i2 = i0 + row;
                int i3 = i2 + 1;
                ib.put(i0).put(i1).put(i2);
                ib.put(i1).put(i3).put(i2);
            }
        }
        ib.position(0);

        int svCount = (SMOOTH_GRID_X + 1) * (SMOOTH_GRID_Y + 1);
        FloatBuffer svb = ByteBuffer.allocateDirect(svCount * 2 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        for (int y = 0; y <= SMOOTH_GRID_Y; y++) {
            float fy = y / (float) SMOOTH_GRID_Y;
            for (int x = 0; x <= SMOOTH_GRID_X; x++) {
                svb.put(x / (float) SMOOTH_GRID_X).put(fy);
            }
        }
        svb.position(0);

        smoothIndexCount = SMOOTH_GRID_X * SMOOTH_GRID_Y * 6;
        IntBuffer sib = ByteBuffer.allocateDirect(smoothIndexCount * 4).order(ByteOrder.nativeOrder()).asIntBuffer();
        int srow = SMOOTH_GRID_X + 1;
        for (int y = 0; y < SMOOTH_GRID_Y; y++) {
            for (int x = 0; x < SMOOTH_GRID_X; x++) {
                int i0 = y * srow + x;
                int i1 = i0 + 1;
                int i2 = i0 + srow;
                int i3 = i2 + 1;
                sib.put(i0).put(i1).put(i2);
                sib.put(i1).put(i3).put(i2);
            }
        }
        sib.position(0);

        int[] bufs = new int[5];
        GLES30.glGenBuffers(5, bufs, 0);
        quadVbo = bufs[0];
        meshVbo = bufs[1];
        meshIbo = bufs[2];
        smoothVbo = bufs[3];
        smoothIbo = bufs[4];

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.length * 4, qb, GLES30.GL_STATIC_DRAW);

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, meshVbo);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vCount * 8, vb, GLES30.GL_STATIC_DRAW);

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, meshIbo);
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, meshIndexCount * 4, ib, GLES30.GL_STATIC_DRAW);

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, smoothVbo);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, svCount * 8, svb, GLES30.GL_STATIC_DRAW);

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, smoothIbo);
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, smoothIndexCount * 4, sib, GLES30.GL_STATIC_DRAW);

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    private static int compileShader(int type, String src) {
        int s = GLES30.glCreateShader(type);
        GLES30.glShaderSource(s, src);
        GLES30.glCompileShader(s);
        int[] ok = new int[1];
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            throw new RuntimeException("Shader error: " + GLES30.glGetShaderInfoLog(s));
        }
        return s;
    }

    private static int linkProgram(String vs, String fs) {
        int v = compileShader(GLES30.GL_VERTEX_SHADER, vs);
        int f = compileShader(GLES30.GL_FRAGMENT_SHADER, fs);
        int p = GLES30.glCreateProgram();
        GLES30.glAttachShader(p, v);
        GLES30.glAttachShader(p, f);
        GLES30.glLinkProgram(p);
        int[] ok = new int[1];
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) {
            throw new RuntimeException("Link error: " + GLES30.glGetProgramInfoLog(p));
        }
        GLES30.glDeleteShader(v);
        GLES30.glDeleteShader(f);
        return p;
    }

    private static final String VS_QUAD =
        "#version 300 es\n" +
        "in vec2 aPos;\n" +
        "out vec2 vGrid;\n" +
        "void main() {\n" +
        "  vGrid = aPos;\n" +
        "  gl_Position = vec4(aPos * 2.0 - 1.0, 0.99, 1.0);\n" +
        "}\n";

    // Omarchy Jade Horse ambient pine + celadon nephrite jade glow (#0a1713 -> #142620 -> #8bcbb1)
    private static final String FS_AMBIENT =
        "#version 300 es\n" +
        "precision highp float;\n" +
        "in vec2 vGrid;\n" +
        "uniform float uTime;\n" +
        "uniform vec2 uEye;\n" +
        "out vec4 fragColor;\n" +
        "void main() {\n" +
        "  vec2 p = vGrid * 2.0 - 1.0;\n" +
        "  vec2 c1 = vec2(-0.36 + 0.10 * sin(uTime * 0.38), 0.34 + 0.09 * cos(uTime * 0.28)) + uEye * 0.14;\n" +
        "  vec2 c2 = vec2(0.38 + 0.09 * cos(uTime * 0.32), -0.34 + 0.10 * sin(uTime * 0.26)) - uEye * 0.10;\n" +
        "  float g1 = exp(-dot(p - c1, p - c1) * 2.2);\n" +
        "  float g2 = exp(-dot(p - c2, p - c2) * 2.0);\n" +
        "  vec3 col = vec3(0.039, 0.090, 0.075)\n" +
        "           + vec3(0.086, 0.175, 0.145) * g1\n" +
        "           + vec3(0.055, 0.140, 0.125) * g2;\n" +
        "  fragColor = vec4(col, 1.0);\n" +
        "}\n";

    private static final String FS_PHOTO_BG =
        "#version 300 es\n" +
        "precision highp float;\n" +
        "in vec2 vGrid;\n" +
        "uniform sampler2D uBgTex;\n" +
        "uniform sampler2D uDepthTex;\n" +
        "uniform vec2 uUvScale;\n" +
        "uniform vec2 uUvOff;\n" +
        "uniform vec2 uEye;\n" +
        "uniform float uStrength;\n" +
        "uniform float uFocus;\n" +
        "uniform float uTime;\n" +
        "uniform float uIsThreeLayer;\n" +
        "out vec4 fragColor;\n" +
        "// Artifact-free Dave Hoskins hash (no sin() drift on mobile GPUs)\n" +
        "vec3 hash32(vec2 p) {\n" +
        "  vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));\n" +
        "  p3 += dot(p3, p3.yxz + 33.33);\n" +
        "  return fract((p3.xxy + p3.yzz) * p3.zyx);\n" +
        "}\n" +
        "// Zavie-style perspective puddle ripples (returns xy refraction normal, z specular ring)\n" +
        "vec3 evalPuddleRipples(vec2 gPlane, float time) {\n" +
        "  vec2 grad = vec2(0.0);\n" +
        "  float spec = 0.0;\n" +
        "  for (int layer = 0; layer < 2; layer++) {\n" +
        "    float fl = float(layer);\n" +
        "    vec2 p = gPlane * (1.55 + fl * 0.85) + vec2(fl * 13.7, fl * 7.3);\n" +
        "    vec2 cell = floor(p);\n" +
        "    vec2 f = fract(p);\n" +
        "    for (int j = -1; j <= 1; j++) {\n" +
        "      for (int i = -1; i <= 1; i++) {\n" +
        "        vec2 nb = vec2(float(i), float(j));\n" +
        "        vec2 id = cell + nb;\n" +
        "        vec3 h = hash32(id + fl * 31.17);\n" +
        "        float cycle = time * (0.68 + 0.34 * h.z) + h.x * 7.0;\n" +
        "        float epoch = floor(cycle);\n" +
        "        float t = fract(cycle);\n" +
        "        vec3 h2 = hash32(id + epoch * 17.3 + fl * 53.1);\n" +
        "        if (h2.z < 0.28) continue;\n" +
        "        vec2 center = nb + 0.18 + 0.64 * h2.xy;\n" +
        "        vec2 dv = f - center;\n" +
        "        float d = length(dv);\n" +
        "        float radius = t * 0.56;\n" +
        "        float env = smoothstep(0.0, 0.06, t) * exp(-3.4 * t);\n" +
        "        float band = smoothstep(0.14, 0.0, abs(d - radius));\n" +
        "        float wave = sin((d - radius) * 44.0) * band * env;\n" +
        "        grad += (dv / (d + 0.004)) * wave;\n" +
        "        float ring = smoothstep(0.042, 0.0, abs(d - radius)) * env;\n" +
        "        float ring2 = smoothstep(0.032, 0.0, abs(d - max(0.0, radius - 0.11))) * env * 0.45;\n" +
        "        float impact = smoothstep(0.055, 0.0, d) * smoothstep(0.10, 0.0, t) * 1.4;\n" +
        "        spec += ring + ring2 + impact;\n" +
        "      }\n" +
        "    }\n" +
        "  }\n" +
        "  return vec3(grad, spec);\n" +
        "}\n" +
        "void main() {\n" +
        "  float bgDepth;\n" +
        "  if (uIsThreeLayer > 0.5) {\n" +
        "    // Custom 3-layer shrine alley: perspective ground-to-sky depth ramp\n" +
        "    bgDepth = mix(0.40, 0.06, clamp(vGrid.y, 0.0, 1.0));\n" +
        "  } else {\n" +
        "    // 2-layer photos: anchor revealed bg to the photo's actual local background floor depth\n" +
        "    // so disoccluded bg aligns seamlessly with the surrounding background at any tilt!\n" +
        "    vec2 uv0 = clamp(vec2(vGrid.x, 1.0 - vGrid.y) * uUvScale + uUvOff, vec2(0.002), vec2(0.998));\n" +
        "    float d0 = texture(uDepthTex, uv0).r;\n" +
        "    float dL = texture(uDepthTex, clamp(uv0 - vec2(0.08, 0.0), vec2(0.002), vec2(0.998))).r;\n" +
        "    float dR = texture(uDepthTex, clamp(uv0 + vec2(0.08, 0.0), vec2(0.002), vec2(0.998))).r;\n" +
        "    float dU = texture(uDepthTex, clamp(uv0 - vec2(0.0, 0.08), vec2(0.002), vec2(0.998))).r;\n" +
        "    float dD = texture(uDepthTex, clamp(uv0 + vec2(0.0, 0.08), vec2(0.002), vec2(0.998))).r;\n" +
        "    float dMin = min(d0, min(min(dL, dR), min(dU, dD)));\n" +
        "    bgDepth = clamp(smoothstep(0.03, 0.97, dMin), 0.04, 0.48);\n" +
        "  }\n" +
        "  float bgRelZ = bgDepth - uFocus;\n" +
        "  vec2 ndc = vGrid * 2.0 - 1.0;\n" +
        "  vec2 shift = uEye * bgRelZ * (0.215 * uStrength);\n" +
        "  vec2 g = ((ndc - shift) / (1.0 + bgRelZ * 0.045 * uStrength)) * 0.5 + 0.5;\n" +
        "  vec2 uv = vec2(g.x, 1.0 - g.y) * uUvScale + uUvOff;\n" +
        "  uv = clamp(uv, vec2(0.002), vec2(0.998));\n" +
        "  float groundMask = (uIsThreeLayer > 0.5) ? smoothstep(0.44, 0.24, g.y) : 0.0;\n" +
        "  vec3 col;\n" +
        "  if (groundMask > 0.005) {\n" +
        "    float yPersp = max(0.07, 0.48 - g.y);\n" +
        "    vec2 gPlane = vec2((g.x - 0.5) * (1.35 / yPersp), 1.45 / yPersp);\n" +
        "    vec3 rip = evalPuddleRipples(gPlane, uTime);\n" +
        "    vec2 refractUv = clamp(uv + rip.xy * vec2(0.0046, 0.0026) * groundMask, vec2(0.002), vec2(0.998));\n" +
        "    col = texture(uBgTex, refractUv).rgb;\n" +
        "    // Local lantern/sky luminance tints the specular puddle ripple rings naturally\n" +
        "    vec3 lit = textureLod(uBgTex, uv, 3.0).rgb;\n" +
        "    vec3 rimCol = mix(vec3(0.58, 0.86, 0.96), lit * 2.0 + vec3(0.30, 0.24, 0.12), 0.62);\n" +
        "    col += rimCol * min(rip.z, 1.45) * groundMask * 0.44;\n" +
        "  } else {\n" +
        "    col = texture(uBgTex, uv).rgb;\n" +
        "  }\n" +
        "  fragColor = vec4(col, 1.0);\n" +
        "}\n";

    // Depth-Interleaved Makoto Shinkai Rain + Organic Ink-in-Water Spiritual Diffusion (ZERO mechanical circles!)
    private static final String FS_RAIN_LAYER =
        "#version 300 es\n" +
        "precision highp float;\n" +
        "in vec2 vGrid;\n" +
        "uniform sampler2D uBgTex;\n" +
        "uniform vec2 uUvScale;\n" +
        "uniform vec2 uUvOff;\n" +
        "uniform vec2 uEye;\n" +
        "uniform float uStrength;\n" +
        "uniform float uFocus;\n" +
        "uniform float uTime;\n" +
        "uniform float uAspect;\n" +
        "uniform float uSpiritAura;\n" +
        "uniform int uPass;\n" +
        "out vec4 fragColor;\n" +
        "vec3 hash32(vec2 p) {\n" +
        "  vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));\n" +
        "  p3 += dot(p3, p3.yxz + 33.33);\n" +
        "  return fract((p3.xxy + p3.yzz) * p3.zyx);\n" +
        "}\n" +
        "float vnoise(vec2 p) {\n" +
        "  vec2 i = floor(p);\n" +
        "  vec2 f = fract(p);\n" +
        "  vec2 u = f * f * (3.0 - 2.0 * f);\n" +
        "  float a = hash32(i).x;\n" +
        "  float b = hash32(i + vec2(1.0, 0.0)).x;\n" +
        "  float c = hash32(i + vec2(0.0, 1.0)).x;\n" +
        "  float d = hash32(i + vec2(1.0, 1.0)).x;\n" +
        "  return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);\n" +
        "}\n" +
        "// 3-octave smooth fBM for silky ink-in-water occult wisps\n" +
        "float fbm3(vec2 p) {\n" +
        "  float v = 0.0;\n" +
        "  float a = 0.54;\n" +
        "  mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);\n" +
        "  for (int i = 0; i < 3; i++) {\n" +
        "    v += a * vnoise(p);\n" +
        "    p = rot * p * 2.03 + vec2(11.3, 7.1);\n" +
        "    a *= 0.50;\n" +
        "  }\n" +
        "  return v;\n" +
        "}\n" +
        "vec2 projectDepthPlane(vec2 grid, float planeDepth) {\n" +
        "  float relZ = planeDepth - uFocus;\n" +
        "  vec2 ndc = grid * 2.0 - 1.0;\n" +
        "  vec2 shift = uEye * relZ * (0.220 * uStrength);\n" +
        "  return ((ndc - shift) / (1.0 + relZ * 0.045 * uStrength)) * 0.5 + 0.5;\n" +
        "}\n" +
        "// Organic, asymmetric domain-warped spiritual mist & calligraphic jade wisps\n" +
        "// peeling naturally off Mio's Ofuda, Kuji-in hand, painted chest spirit arcs & shattered shards\n" +
        "vec3 evalOrganicSpiritWisps(vec2 p, float faceClear, float depthLayer) {\n" +
        "  // Organic buoyant flow tilted slightly with the rainy wind\n" +
        "  vec2 wp = vec2(p.x * uAspect, p.y) * 3.1;\n" +
        "  vec2 drift = vec2(-0.12, -0.34) * uTime;\n" +
        "  vec2 q = vec2(fbm3(wp + drift), fbm3(wp + drift * 1.15 + vec2(4.7, 2.3)));\n" +
        "  vec2 r = vec2(fbm3(wp + 2.1 * q + vec2(1.7, 9.2) - vec2(0.0, uTime * 0.22)),\n" +
        "                fbm3(wp + 2.1 * q + vec2(8.3, 2.8) + vec2(uTime * 0.10, -uTime * 0.28)));\n" +
        "  float f = fbm3(wp + 2.35 * r + vec2(0.0, -uTime * 0.16));\n" +
        "  // Silky razor-thin glowing spiritual incense / Ufotable energy threads (deep OLED contrast, zero milky fog!)\n" +
        "  float ridge = 1.0 - abs(f * 2.0 - 1.0);\n" +
        "  float filament = pow(clamp(ridge, 0.0, 1.0), 5.8);\n" +
        "  float softMist = smoothstep(0.52, 0.88, f) * smoothstep(0.32, 0.82, length(q));\n" +
        "  // Anchor organically to the painting's ACTUAL energy elements (asymmetric, non-circular!):\n" +
        "  // 1) Painted emerald energy swirl on Mio's chest & right arm (0.42, 0.36)\n" +
        "  vec2 dChest = (p - vec2(0.41, 0.36)) * vec2(uAspect * 1.05, 1.20);\n" +
        "  float chestZone = exp(-dot(dChest, dChest) * 11.5);\n" +
        "  // 2) Kuji-in fingertips & lower Ofuda edge (0.255, 0.610)\n" +
        "  vec2 dSeal = (p - vec2(0.255, 0.610)) * vec2(uAspect * 1.20, 0.95);\n" +
        "  float sealZone = exp(-dot(dSeal, dSeal) * 13.0);\n" +
        "  // 3) Shattered emerald glass shards along lower foreground (0.38, 0.13)\n" +
        "  vec2 dShard1 = (p - vec2(0.38, 0.13)) * vec2(uAspect * 0.78, 1.65);\n" +
        "  float shardZone = exp(-dot(dShard1, dShard1) * 10.5) * 0.80;\n" +
        "  // Warp the emitter envelope itself with low-frequency fBM so boundaries feel 100% fluid!\n" +
        "  float envNoise = 0.60 + 0.55 * fbm3(wp * 0.70 - vec2(0.0, uTime * 0.18));\n" +
        "  float mask = clamp((chestZone * 1.0 + sealZone * 0.90 + shardZone * 0.75) * envNoise, 0.0, 1.0);\n" +
        "  // Natural irregular breathing (sum of incommensurate waves, never mechanical!)\n" +
        "  float breath = 0.76 + 0.15 * sin(uTime * 1.13 + f * 3.0) + 0.09 * sin(uTime * 2.41 + q.x * 4.0);\n" +
        "  vec3 deepJade = vec3(0.03, 0.58, 0.34);\n" +
        "  vec3 brightEmerald = vec3(0.18, 1.0, 0.58);\n" +
        "  vec3 celadonCore = vec3(0.80, 1.0, 0.90);\n" +
        "  vec3 wispCol = deepJade * softMist * 0.08 + mix(brightEmerald, celadonCore, filament) * filament * 0.34;\n" +
        "  // Pass 0 (behind Mio) is subtle atmospheric glow; Pass 1 (between body & hand) carries crisp silk filaments\n" +
        "  float layerScale = mix(0.45, 0.92, depthLayer);\n" +
        "  return wispCol * mask * faceClear * breath * layerScale;\n" +
        "}\n" +
        "// Hand-painted anime calligraphic emerald spirit arc (matches the artwork's exact white-core jade arcs!)\n" +
        "// Traces a traveling tapered Bezier ribbon with organic crackle & dissolving spark tail\n" +
        "vec3 evalCalligraphicArc(vec2 p, vec2 p0, vec2 p1, vec2 p2, float period, float phaseOff, float arcLen, float baseW, float seed) {\n" +
        "  float cyc = (uTime + phaseOff) / period;\n" +
        "  float ep = floor(cyc);\n" +
        "  float ph = fract(cyc);\n" +
        "  // Natural breathing pause between arcs so they feel alive and unhurried\n" +
        "  if (ph > 0.84) return vec3(0.0);\n" +
        "  float nt = ph / 0.84;\n" +
        "  float head = nt * (1.0 + arcLen);\n" +
        "  float tail = head - arcLen;\n" +
        "  float t0 = clamp(tail, 0.0, 1.0);\n" +
        "  float t1 = clamp(head, 0.0, 1.0);\n" +
        "  if (t1 - t0 < 0.02) return vec3(0.0);\n" +
        "  // Slight per-cycle curve variation so no two arcs repeat identically\n" +
        "  vec3 eh = hash32(vec2(ep, seed));\n" +
        "  vec2 c1 = p1 + (eh.xy - 0.5) * vec2(0.075, 0.065);\n" +
        "  vec2 pa = vec2(p.x * uAspect, p.y);\n" +
        "  float minD = 1e5;\n" +
        "  float bestU = 0.0;\n" +
        "  float bestT = 0.0;\n" +
        "  vec2 prevPt = vec2(0.0);\n" +
        "  const int STEPS = 8;\n" +
        "  for (int i = 0; i <= STEPS; i++) {\n" +
        "    float fi = float(i) / float(STEPS);\n" +
        "    float tk = mix(t0, t1, fi);\n" +
        "    float it = 1.0 - tk;\n" +
        "    vec2 pt = it * it * p0 + 2.0 * it * tk * c1 + tk * tk * p2;\n" +
        "    vec2 tanV = 2.0 * it * (c1 - p0) + 2.0 * tk * (p2 - c1);\n" +
        "    vec2 nrm = normalize(vec2(-tanV.y, tanV.x) + vec2(1e-4, 0.0));\n" +
        "    float wave = sin(tk * 16.0 - uTime * 5.2 + seed * 3.7) * 0.0085\n" +
        "               + sin(tk * 33.0 + uTime * 8.4 + eh.z * 9.0) * 0.0038;\n" +
        "    pt += nrm * wave * sin(tk * 3.14159);\n" +
        "    vec2 curPt = vec2(pt.x * uAspect, pt.y);\n" +
        "    if (i > 0) {\n" +
        "      vec2 seg = curPt - prevPt;\n" +
        "      float hSeg = clamp(dot(pa - prevPt, seg) / max(dot(seg, seg), 1e-6), 0.0, 1.0);\n" +
        "      float d = length(pa - (prevPt + seg * hSeg));\n" +
        "      if (d < minD) {\n" +
        "        minD = d;\n" +
        "        float tHit = mix(t0, t1, (float(i - 1) + hSeg) / float(STEPS));\n" +
        "        bestU = clamp((tHit - tail) / max(arcLen, 0.001), 0.0, 1.0);\n" +
        "        bestT = tHit;\n" +
        "      }\n" +
        "    }\n" +
        "    prevPt = curPt;\n" +
        "  }\n" +
        "  if (minD > baseW * 6.5) return vec3(0.0);\n" +
        "  // Calligraphic whip taper: razor-sharp pointed head & delicate dissolving tail\n" +
        "  float taper = sin(bestU * 3.14159) * mix(0.32, 1.18, bestU);\n" +
        "  float endFade = smoothstep(0.0, 0.14, bestT) * smoothstep(1.0, 0.84, bestT);\n" +
        "  float env = smoothstep(0.0, 0.10, nt) * smoothstep(1.0, 0.82, nt) * endFade;\n" +
        "  float w = max(0.0014, baseW * taper);\n" +
        "  // Subtle electric-ink shimmer & dissolving spark breakup near tail\n" +
        "  float crackle = 0.78 + 0.22 * sin(bestT * 46.0 - uTime * 11.0 + seed * 5.0);\n" +
        "  float tailBreak = mix(smoothstep(0.30, 0.75, vnoise(vec2(bestT * 28.0, uTime * 4.5 + seed))), 1.0, smoothstep(0.05, 0.42, bestU));\n" +
        "  float dc = minD / (w * 0.42);\n" +
        "  float dm = minD / (w * 1.75);\n" +
        "  float do2 = minD / (w * 4.6);\n" +
        "  float core = exp(-(dc * dc));\n" +
        "  float mid  = exp(-(dm * dm));\n" +
        "  float halo = exp(-(do2 * do2));\n" +
        "  // Exact artwork palette: blazing celadon-white core + vibrant emerald neon bloom\n" +
        "  vec3 col = vec3(0.92, 1.0, 0.96) * core * 1.15\n" +
        "           + vec3(0.10, 1.0, 0.52) * mid * 0.72\n" +
        "           + vec3(0.04, 0.75, 0.40) * halo * 0.24;\n" +
        "  return col * env * crackle * tailBreak;\n" +
        "}\n" +
        "// Soft organic warm golden-vermilion spiritual shimmer hugging ONLY Mio's tilted Ofuda paper\n" +
        "vec3 evalOfudaHeatGlow(vec2 p) {\n" +
        "  vec2 c = vec2(0.256, 0.795);\n" +
        "  vec2 dv = (p - c) * vec2(uAspect, 1.0);\n" +
        "  float cs = 0.992, sn = 0.125;\n" +
        "  vec2 q = mat2(cs, -sn, sn, cs) * dv;\n" +
        "  vec2 b = vec2(0.052, 0.165);\n" +
        "  vec2 bd = abs(q) - b;\n" +
        "  float boxD = length(max(bd, 0.0)) + min(max(bd.x, bd.y), 0.0);\n" +
        "  float bPos = max(boxD, 0.0);\n" +
        "  // Upward-rising turbulent flame/incense heat shimmer along the talisman edges\n" +
        "  float wisp = fbm3(q * 11.0 - vec2(0.0, uTime * 1.35));\n" +
        "  float breath = 0.68 + 0.20 * sin(uTime * 1.45) + 0.12 * sin(uTime * 3.17 + wisp * 3.0);\n" +
        "  float e1 = (bPos + (wisp - 0.5) * 0.025) / 0.044;\n" +
        "  float e2 = bPos / 0.135;\n" +
        "  float rim = exp(-(e1 * e1)) * smoothstep(-0.025, 0.012, boxD);\n" +
        "  float halo = exp(-(e2 * e2)) * 0.30;\n" +
        "  // Warm gold-amber right on the paper edge, bleeding into faint emerald-jade where it meets the rain\n" +
        "  vec3 col = mix(vec3(1.0, 0.82, 0.30), vec3(0.36, 0.98, 0.64), smoothstep(0.015, 0.11, bPos));\n" +
        "  return col * (rim * 0.26 + halo * 0.14) * (0.55 + 0.65 * wisp) * breath;\n" +
        "}\n" +
        "// Single volumetric rain sheet with tapered teardrop heads, Gaussian bokeh width & zero grid rhythm\n" +
        "float evalRainSheet(vec2 p, float cols, float rows, float speed, float slant, float width, float density, float seed) {\n" +
        "  vec2 q = vec2((p.x - p.y * slant) * uAspect, p.y);\n" +
        "  float colId = floor(q.x * cols);\n" +
        "  vec3 ch = hash32(vec2(colId, seed));\n" +
        "  float colSpeed = speed * mix(0.84, 1.18, ch.x);\n" +
        "  float yScroll = q.y * rows + uTime * colSpeed + ch.y * 19.37;\n" +
        "  float rowId = floor(yScroll);\n" +
        "  vec2 f = vec2(fract(q.x * cols), fract(yScroll));\n" +
        "  vec3 h = hash32(vec2(colId, rowId) + seed * 41.7);\n" +
        "  if (h.x > density) return 0.0;\n" +
        "  float cx = 0.16 + 0.68 * h.y;\n" +
        "  float dropLen = mix(0.28, 0.72, h.z);\n" +
        "  float yStart = 0.04 + (0.90 - dropLen) * fract(h.x * 17.3);\n" +
        "  float s = (f.y - yStart) / dropLen;\n" +
        "  if (s < 0.0 || s > 1.0) return 0.0;\n" +
        "  float dx = abs(f.x - cx);\n" +
        "  float w = width * mix(1.18, 0.42, s);\n" +
        "  float radial = exp(-(dx * dx) / (w * w));\n" +
        "  float headFade = smoothstep(0.0, 0.10, s);\n" +
        "  float tailFade = pow(1.0 - s, 1.55);\n" +
        "  float headSpark = exp(-((s - 0.09) * (s - 0.09)) / 0.008) * exp(-(dx * dx) / (w * w * 0.45)) * 0.65;\n" +
        "  float intensity = mix(0.48, 1.0, fract(h.z * 9.7));\n" +
        "  return (radial * headFade * tailFade + headSpark) * intensity;\n" +
        "}\n" +
        "// True circular lens micro-bokeh + multi-scale organic rising spiritual motes\n" +
        "vec3 evalBokehAndMotes(vec2 p, vec3 sceneLight) {\n" +
        "  vec3 acc = vec3(0.0);\n" +
        "  // 1. Subtle circular out-of-focus foreground water droplets\n" +
        "  vec2 qb = vec2((p.x - p.y * 0.17) * uAspect, p.y);\n" +
        "  vec2 bp = qb * 6.5;\n" +
        "  bp.y += uTime * 3.8;\n" +
        "  vec2 bid = floor(bp);\n" +
        "  vec2 bf = fract(bp);\n" +
        "  vec3 bh = hash32(bid + 73.1);\n" +
        "  if (bh.x < 0.15) {\n" +
        "    vec2 bc = 0.22 + 0.56 * bh.yz;\n" +
        "    float d = length(bf - bc);\n" +
        "    float r = mix(0.042, 0.078, fract(bh.x * 31.0));\n" +
        "    float bokeh = smoothstep(r, r * 0.38, d) * (0.62 + 0.38 * smoothstep(r * 0.45, r * 0.88, d));\n" +
        "    vec3 bCol = mix(vec3(0.68, 0.90, 0.98), sceneLight * 1.8 + vec3(0.32, 0.24, 0.12), 0.55);\n" +
        "    acc += bCol * bokeh * 0.18;\n" +
        "  }\n" +
        "  // 2. Two layers of organic curling spiritual firefly sparks peeling off Ofuda, chest arcs & glass shards\n" +
        "  for (int layer = 0; layer < 2; layer++) {\n" +
        "    float fl = float(layer);\n" +
        "    float scale = 6.8 + fl * 5.2;\n" +
        "    vec2 ep = vec2(p.x * uAspect, p.y) * scale;\n" +
        "    ep.y -= uTime * (0.34 + fl * 0.18);\n" +
        "    ep.x += sin(uTime * (0.95 + fl * 0.35) + ep.y * 1.35 + fl * 2.1) * 0.32;\n" +
        "    vec2 eid = floor(ep);\n" +
        "    vec2 ef = fract(ep);\n" +
        "    vec3 eh = hash32(eid + 129.4 + fl * 67.3);\n" +
        "    if (eh.x < (0.28 - fl * 0.04)) {\n" +
        "      vec2 ec = 0.20 + 0.60 * eh.yz;\n" +
        "      float d = length(ef - ec);\n" +
        "      float twinkle = 0.40 + 0.60 * sin(uTime * (3.2 + 2.4 * eh.z) + eh.y * 23.0);\n" +
        "      float core = exp(-(d * d) / (0.00045 + fl * 0.00015));\n" +
        "      float halo = exp(-(d * d) / 0.0058) * 0.52;\n" +
        "      // Organic spatial weighting around Ofuda, chest emerald arcs & shattered shards\n" +
        "      float w1 = exp(-dot(p - vec2(0.26, 0.68), p - vec2(0.26, 0.68)) * 5.0);\n" +
        "      float w2 = exp(-dot(p - vec2(0.42, 0.36), p - vec2(0.42, 0.36)) * 5.8);\n" +
        "      float w3 = exp(-dot(p - vec2(0.35, 0.12), p - vec2(0.35, 0.12)) * 5.2) * 0.85;\n" +
        "      float auraMask = clamp(w1 + w2 + w3, 0.0, 1.0);\n" +
        "      float isGold = smoothstep(0.66, 0.88, p.y) * smoothstep(0.42, 0.22, p.x);\n" +
        "      vec3 haloCol = mix(vec3(0.16, 1.0, 0.56), vec3(1.0, 0.80, 0.30), isGold * 0.88);\n" +
        "      vec3 coreCol = mix(vec3(0.88, 1.0, 0.94), vec3(1.0, 0.97, 0.84), isGold);\n" +
        "      acc += (coreCol * core + haloCol * halo) * twinkle * auraMask * (0.72 - fl * 0.20);\n" +
        "    }\n" +
        "  }\n" +
        "  return acc;\n" +
        "}\n" +
        "// Tiny faceted emerald crystal splinters & glowing spirit embers rising gently off Mio's lower skirt & shards\n" +
        "vec3 evalSkirtCrystalShards(vec2 p) {\n" +
        "  float skirtBand = smoothstep(0.38, 0.22, p.y) * smoothstep(0.0, 0.04, p.y);\n" +
        "  if (skirtBand < 0.005) return vec3(0.0);\n" +
        "  vec3 acc = vec3(0.0);\n" +
        "  // Layer 1: tiny spinning diamond/prism crystal splinters drifting up from the shattered shards & skirt hem\n" +
        "  for (int layer = 0; layer < 2; layer++) {\n" +
        "    float fl = float(layer);\n" +
        "    float sc = 8.5 + fl * 5.5;\n" +
        "    vec2 sp = vec2(p.x * uAspect, p.y) * sc;\n" +
        "    sp.y -= uTime * (0.42 + fl * 0.24);\n" +
        "    sp.x += sin(uTime * (1.1 + fl * 0.4) + sp.y * 1.4 + fl * 2.5) * 0.28;\n" +
        "    vec2 id = floor(sp);\n" +
        "    vec2 f = fract(sp);\n" +
        "    vec3 h = hash32(id + 401.3 + fl * 89.7);\n" +
        "    if (h.x < (0.34 - fl * 0.04)) {\n" +
        "      vec2 c = 0.22 + 0.56 * h.yz;\n" +
        "      vec2 dv = f - c;\n" +
        "      // Rotate each tiny crystal splinter slowly as it floats upward\n" +
        "      float ang = h.y * 6.283 + uTime * (1.4 + 1.8 * h.z) * (h.x > 0.16 ? 1.0 : -1.0);\n" +
        "      float cs = cos(ang), sn = sin(ang);\n" +
        "      vec2 rdv = mat2(cs, -sn, sn, cs) * dv;\n" +
        "      // Elongated sharp diamond crystal SDF (echoes the sharp painted glass shards!)\n" +
        "      float diam = abs(rdv.x) * 1.9 + abs(rdv.y) * 0.72;\n" +
        "      float sz = mix(0.075, 0.145, fract(h.z * 13.7));\n" +
        "      float glint = 0.45 + 0.55 * pow(0.5 + 0.5 * sin(uTime * (3.6 + 2.8 * h.z) + h.y * 19.0), 2.0);\n" +
        "      float crystal = smoothstep(sz, sz * 0.22, diam);\n" +
        "      float core = exp(-dot(rdv, rdv) / 0.0012);\n" +
        "      float halo = exp(-dot(rdv, rdv) / 0.012) * 0.42;\n" +
        "      vec3 col = vec3(0.90, 1.0, 0.96) * (crystal * 0.65 + core * 0.85)\n" +
        "               + vec3(0.14, 1.0, 0.58) * (crystal * 0.55 + halo);\n" +
        "      acc += col * glint * (0.78 - fl * 0.20);\n" +
        "    }\n" +
        "  }\n" +
        "  // Concentrate naturally around Mio's skirt & shattered shards (x in 0.10..0.88)\n" +
        "  float horizMask = smoothstep(0.02, 0.18, p.x) * smoothstep(0.98, 0.78, p.x);\n" +
        "  return acc * skirtBand * horizMask;\n" +
        "}\n" +
        "// Tiny bright raindrop bounce crowns popping off the wet cobblestone floor\n" +
        "float evalGroundSplashes(vec2 p) {\n" +
        "  float groundBand = smoothstep(0.38, 0.22, p.y) * smoothstep(0.01, 0.09, p.y);\n" +
        "  if (groundBand < 0.01) return 0.0;\n" +
        "  vec2 sp = vec2(p.x * uAspect * 18.0, p.y * 22.0);\n" +
        "  vec2 id = floor(sp);\n" +
        "  vec2 f = fract(sp);\n" +
        "  vec3 h = hash32(id + 211.7);\n" +
        "  float cyc = uTime * (1.8 + 1.4 * h.z) + h.x * 11.0;\n" +
        "  float ep = floor(cyc);\n" +
        "  float t = fract(cyc);\n" +
        "  vec3 h2 = hash32(id + ep * 19.1 + 307.3);\n" +
        "  if (h2.z < 0.45 || t > 0.32) return 0.0;\n" +
        "  float nt = t / 0.32;\n" +
        "  float cx = 0.2 + 0.6 * h2.x;\n" +
        "  float cy = 0.2 + 0.5 * h2.y;\n" +
        "  float arcY = cy + (nt - nt * nt) * 0.95;\n" +
        "  float d1 = length((f - vec2(cx - nt * 0.24, arcY)) * vec2(1.0, 1.3));\n" +
        "  float d2 = length((f - vec2(cx + nt * 0.22, arcY * 0.98)) * vec2(1.0, 1.3));\n" +
        "  float flash = smoothstep(0.11, 0.0, length((f - vec2(cx, cy)) * vec2(0.8, 1.8))) * (1.0 - nt);\n" +
        "  float drops = (smoothstep(0.065, 0.0, d1) + smoothstep(0.065, 0.0, d2)) * (1.0 - nt);\n" +
        "  return (drops * 0.85 + flash * 0.65) * groundBand;\n" +
        "}\n" +
        "void main() {\n" +
        "  vec2 bgUv = clamp(vec2(vGrid.x, 1.0 - vGrid.y) * uUvScale + uUvOff, vec2(0.002), vec2(0.998));\n" +
        "  vec3 sceneLight = textureLod(uBgTex, bgUv, 4.0).rgb;\n" +
        "  vec3 baseRainCol = mix(vec3(0.62, 0.86, 0.98), sceneLight * 1.95 + vec3(0.36, 0.28, 0.15), 0.56);\n" +
        "  // Organic emerald glow catch near Mio's painted chest aura, Kuji-in hand & glass shards\n" +
        "  float emeraldCatch = exp(-dot(vGrid - vec2(0.34, 0.44), vGrid - vec2(0.34, 0.44)) * 7.0)\n" +
        "                     + exp(-dot(vGrid - vec2(0.38, 0.14), vGrid - vec2(0.38, 0.14)) * 9.0) * 0.7;\n" +
        "  baseRainCol = mix(baseRainCol, vec3(0.46, 1.0, 0.72), clamp(emeraldCatch, 0.0, 1.0) * 0.42);\n" +
        "  // Keep Mio's face & cover-screen clock digits 100% crisp and clear\n" +
        "  float faceDist = length((vGrid - vec2(0.55, 0.64)) * vec2(1.25, 1.0));\n" +
        "  float faceClear = mix(0.35, 1.0, smoothstep(0.15, 0.35, faceDist));\n" +
        "  float auraFaceClear = mix(0.12, 1.0, smoothstep(0.16, 0.38, faceDist));\n" +
        "  vec3 col = vec3(0.0);\n" +
        "  if (uPass == 0) {\n" +
        "    // PASS 0: BEHIND MIO (3 parallax rain planes + ground splashes + subtle drifting spirit-tinted alley mist)\n" +
        "    vec2 pFar = projectDepthPlane(vGrid, 0.14);\n" +
        "    vec2 pMid = projectDepthPlane(vGrid, 0.30);\n" +
        "    vec2 pNearBg = projectDepthPlane(vGrid, 0.46);\n" +
        "    float rFar = evalRainSheet(pFar, 64.0, 8.8, 1.55, 0.17, 0.052, 0.66, 1.0);\n" +
        "    float rMid = evalRainSheet(pMid, 40.0, 6.0, 2.40, 0.18, 0.046, 0.58, 2.0);\n" +
        "    float rNbg = evalRainSheet(pNearBg, 26.0, 4.4, 3.25, 0.19, 0.040, 0.48, 3.0);\n" +
        "    float splash = evalGroundSplashes(pMid);\n" +
        "    col += baseRainCol * (rFar * 0.32 + rMid * 0.48 + rNbg * 0.56 + splash * 0.42);\n" +
        "    // Soft drifting alley rain-mist illuminated by torii lamps & faint emerald aura behind Mio\n" +
        "    vec2 mistP = pMid * vec2(3.4, 2.3) + vec2(uTime * 0.055, uTime * 0.025);\n" +
        "    float mist = fbm3(mistP);\n" +
        "    float alleyBand = smoothstep(0.06, 0.34, vGrid.y) * smoothstep(0.95, 0.46, vGrid.y);\n" +
        "    vec3 mistCol = mix(vec3(0.30, 0.56, 0.64), sceneLight * 1.4, 0.52);\n" +
        "    if (uSpiritAura > 0.5) {\n" +
        "      mistCol = mix(mistCol, vec3(0.18, 0.88, 0.56), clamp(emeraldCatch * 0.65, 0.0, 0.72));\n" +
        "      col += evalOrganicSpiritWisps(pNearBg, 1.0, 0.0);\n" +
        "      // Arc C (Pass 0 BEHIND Mio): sweeping emerald spirit ribbon peeling off behind her shoulder into the left alley!\n" +
        "      col += evalCalligraphicArc(pNearBg, vec2(0.42, 0.44), vec2(0.14, 0.54), vec2(0.03, 0.84), 5.3, 1.4, 0.48, 0.0052, 11.0) * 0.82;\n" +
        "      // Subtle emerald spiritual reflection shimmering across the wet stones right beneath Mio's skirt\n" +
        "      float lowReflect = smoothstep(0.24, 0.02, vGrid.y) * smoothstep(0.05, 0.30, vGrid.x) * smoothstep(0.95, 0.68, vGrid.x);\n" +
        "      float rWave = 0.55 + 0.45 * fbm3(pMid * vec2(8.0, 14.0) + vec2(uTime * 0.35, -uTime * 0.25));\n" +
        "      col += vec3(0.08, 0.72, 0.46) * lowReflect * rWave * 0.14;\n" +
        "    }\n" +
        "    col += mistCol * smoothstep(0.40, 0.84, mist) * alleyBand * 0.10;\n" +
        "  } else if (uPass == 1) {\n" +
        "    // PASS 1: BETWEEN MIO'S BODY AND EXTENDED HAND (flowing wisps + calligraphic sakuga arcs + mid rain!)\n" +
        "    vec2 pMidFg = projectDepthPlane(vGrid, 0.78);\n" +
        "    float rMidFg = evalRainSheet(pMidFg, 20.0, 3.4, 3.95, 0.19, 0.038, 0.40, 4.0);\n" +
        "    if (uSpiritAura > 0.5) {\n" +
        "      col += evalOrganicSpiritWisps(pMidFg, auraFaceClear, 1.0);\n" +
        "      // Arc A (Pass 1): curling emerald spirit arc sweeping up Mio's chest & curling toward her extended arm!\n" +
        "      col += evalCalligraphicArc(pMidFg, vec2(0.49, 0.22), vec2(0.44, 0.46), vec2(0.29, 0.55), 4.1, 0.2, 0.52, 0.0056, 23.0) * faceClear;\n" +
        "      // Arc D (Pass 1): swift lower emerald arc skimming across the shattered floating glass shards!\n" +
        "      col += evalCalligraphicArc(pMidFg, vec2(0.16, 0.24), vec2(0.46, 0.11), vec2(0.72, 0.26), 6.1, 3.1, 0.46, 0.0048, 37.0) * 0.85;\n" +
        "      // Arc E (Pass 1): graceful emerald spirit arc sweeping across Mio's lower pleated skirt toward her left fist!\n" +
        "      col += evalCalligraphicArc(pMidFg, vec2(0.26, 0.04), vec2(0.56, 0.15), vec2(0.84, 0.25), 4.5, 0.9, 0.50, 0.0052, 67.0) * 0.90;\n" +
        "      // Whisper-soft golden starlight glint on Mio's Seiman hairpin (locked to face depth 0.66)\n" +
        "      vec2 pHair = projectDepthPlane(vGrid, 0.66);\n" +
        "      float hDist = length((pHair - vec2(0.694, 0.740)) * vec2(uAspect, 1.0));\n" +
        "      float hPulse = pow(0.5 + 0.5 * sin(uTime * 1.35 + 0.5 * sin(uTime * 0.71)), 2.5);\n" +
        "      col += vec3(1.0, 0.88, 0.42) * exp(-(hDist * hDist) / 0.0011) * hPulse * 0.24;\n" +
        "    }\n" +
        "    col += baseRainCol * rMidFg * 0.56 * faceClear;\n" +
        "  } else {\n" +
        "    // PASS 2: FOREGROUND BOKEH RAIN + OFUDA HEAT SHIMMER + FRONT SPIRALING ARCS + SKIRT CRYSTAL SHARDS\n" +
        "    vec2 pFg = projectDepthPlane(vGrid, 0.96);\n" +
        "    float rFg = evalRainSheet(pFg, 12.0, 2.1, 5.40, 0.20, 0.048, 0.30, 5.0);\n" +
        "    col += baseRainCol * rFg * 0.48 * faceClear;\n" +
        "    if (uSpiritAura > 0.5) {\n" +
        "      vec2 pOfuda = projectDepthPlane(vGrid, 0.94);\n" +
        "      col += evalOfudaHeatGlow(pOfuda);\n" +
        "      // Arc B (Pass 2 IN FRONT OF HAND & OFUDA): slender emerald arc spiraling from right wrist up past the glowing Ofuda!\n" +
        "      col += evalCalligraphicArc(pOfuda, vec2(0.30, 0.30), vec2(0.16, 0.58), vec2(0.26, 0.92), 4.7, 2.3, 0.46, 0.0050, 51.0) * 0.92;\n" +
        "      // Arc F (Pass 2 FOREGROUND SKIRT): vibrant emerald whip-arc gliding right across the bottom skirt hem & front shards!\n" +
        "      vec2 pSkirt = projectDepthPlane(vGrid, 0.88);\n" +
        "      col += evalCalligraphicArc(pSkirt, vec2(0.08, 0.18), vec2(0.38, 0.04), vec2(0.72, 0.14), 5.1, 2.9, 0.48, 0.0054, 79.0) * 0.95;\n" +
        "      // Rotating tiny faceted emerald crystal splinters rising gently off Mio's lower skirt & glass shards!\n" +
        "      col += evalSkirtCrystalShards(pSkirt);\n" +
        "    }\n" +
        "    vec2 pBokeh = projectDepthPlane(vGrid, 1.04);\n" +
        "    col += evalBokehAndMotes(pBokeh, sceneLight) * mix(0.50, 1.0, smoothstep(0.12, 0.32, faceDist));\n" +
        "  }\n" +
        "  fragColor = vec4(col, 1.0);\n" +
        "}\n";

    private static final String VS_PHOTO_MESH =
        "#version 300 es\n" +
        "precision highp float;\n" +
        "in vec2 aGrid;\n" +
        "uniform sampler2D uDepthTex;\n" +
        "uniform sampler2D uWindTex;\n" +
        "uniform vec2 uUvScale;\n" +
        "uniform vec2 uUvOff;\n" +
        "uniform vec2 uEye;\n" +
        "uniform float uStrength;\n" +
        "uniform float uFocus;\n" +
        "uniform float uWindTime;\n" +
        "uniform float uHasWind;\n" +
        "out vec2 vUv;\n" +
        "out float vDepth;\n" +
        "void main() {\n" +
        "  // Extend mesh slightly past [-1, 1] into the 1.24x overscan bleed so foreground borders\n" +
        "  // (like a character's lower body/skirt) never detach from screen edges at steep tilt angles.\n" +
        "  const float MESH_PAD = 1.18;\n" +
        "  vec2 gPad = (aGrid - 0.5) * MESH_PAD + 0.5;\n" +
        "  vec2 uv = clamp(vec2(gPad.x, 1.0 - gPad.y) * uUvScale + uUvOff, vec2(0.002), vec2(0.998));\n" +
        "  float dRaw = texture(uDepthTex, uv).r;\n" +
        "  float d = smoothstep(0.03, 0.97, dRaw);\n" +
        "  float relZ = d - uFocus;\n" +
        "  vec2 ndc = (aGrid * 2.0 - 1.0) * MESH_PAD;\n" +
        "  vec2 shift = uEye * relZ * (0.220 * uStrength);\n" +
        "  vec2 pos = ndc * (1.0 + relZ * 0.045 * uStrength) + shift;\n" +
        "  if (uHasWind > 0.5) {\n" +
        "    vec3 w = texture(uWindTex, uv).rgb;\n" +
        "    // Irregular non-periodic multi-harmonic wind gust envelope (organic, never mechanical!)\n" +
        "    float gust = 0.62 + 0.24 * sin(uWindTime * 0.53) + 0.14 * sin(uWindTime * 1.19 + 1.3);\n" +
        "    vec2 disp = vec2(0.0);\n" +
        "    // R = Windswept outer hair locks & wispy strands (silky long-wavelength anime ripple, zero frizz/shearing!)\n" +
        "    if (w.r > 0.005) {\n" +
        "      float hPh = uv.y * 6.8 + uv.x * 3.8;\n" +
        "      float hw1 = sin(hPh - uWindTime * 2.05);\n" +
        "      float hw2 = sin(hPh * 1.52 - uWindTime * 3.15 + 1.9) * 0.35;\n" +
        "      float hw = (hw1 + hw2) * gust;\n" +
        "      float hLift = (sin(uv.y * 5.8 - uWindTime * 1.65 + uv.x * 3.2)\n" +
        "                   + 0.35 * sin(uv.y * 9.5 - uWindTime * 2.55 - uv.x * 2.5)) * gust;\n" +
        "      disp += vec2(hw * 0.015, hLift * 0.014) * w.r;\n" +
        "    }\n" +
        "    // G = Fluttering white neckerchief ribbons (real traveling flag wave from fixed chest knot -> flying tips!)\n" +
        "    if (w.g > 0.005) {\n" +
        "      float rDist = max(0.0, uv.x - 0.63) * 4.6;\n" +
        "      float fw1 = sin(rDist * 6.2 - uWindTime * 3.65 + uv.y * 4.5);\n" +
        "      float fw2 = sin(rDist * 10.8 - uWindTime * 5.85 + 1.4) * 0.38;\n" +
        "      float fw = (fw1 + fw2) * gust;\n" +
        "      disp += vec2(fw * 0.009, fw * 0.022) * w.g;\n" +
        "    }\n" +
        "    // B = Heavy pleated sailor skirt hem (slow, graceful fabric billow matching 11-deg rain breeze)\n" +
        "    if (w.b > 0.005) {\n" +
        "      float sw1 = sin(uv.x * 11.2 + uWindTime * 1.55);\n" +
        "      float sw2 = sin(uv.x * 18.7 + uWindTime * 2.42 + 2.3) * 0.35;\n" +
        "      float sw = (sw1 + sw2) * gust;\n" +
        "      disp += vec2(sw * 0.010, sw * 0.007) * w.b;\n" +
        "    }\n" +
        "    pos += disp;\n" +
        "  }\n" +
        "  gl_Position = vec4(pos, 0.85 - d * 1.70, 1.0);\n" +
        "  vUv = uv;\n" +
        "  vDepth = d;\n" +
        "}\n";

    private static final String FS_RGBA_LAYER =
        "#version 300 es\n" +
        "precision highp float;\n" +
        "in vec2 vUv;\n" +
        "in float vDepth;\n" +
        "uniform sampler2D uRgbTex;\n" +
        "uniform sampler2D uDepthTex;\n" +
        "uniform vec2 uEye;\n" +
        "uniform float uLight;\n" +
        "uniform float uTime;\n" +
        "uniform int uLayerRole;\n" +
        "out vec4 fragColor;\n" +
        "void main() {\n" +
        "  vec4 c = texture(uRgbTex, vUv);\n" +
        "  // 4-tap Rotated-Grid Supersampling (RGSS) strictly along semi-transparent silhouette edges\n" +
        "  // eliminates diagonal finger & neckerchief jaggies at extreme ±1.15 tilt with zero interior cost!\n" +
        "  if (c.a > 0.006 && c.a < 0.994) {\n" +
        "    vec2 dx = dFdx(vUv);\n" +
        "    vec2 dy = dFdy(vUv);\n" +
        "    vec4 s1 = texture(uRgbTex, vUv + dx * 0.375 + dy * 0.125);\n" +
        "    vec4 s2 = texture(uRgbTex, vUv - dx * 0.375 - dy * 0.125);\n" +
        "    vec4 s3 = texture(uRgbTex, vUv - dx * 0.125 + dy * 0.375);\n" +
        "    vec4 s4 = texture(uRgbTex, vUv + dx * 0.125 - dy * 0.375);\n" +
        "    c = (c + s1 + s2 + s3 + s4) * 0.2;\n" +
        "  }\n" +
        "  if (c.a < 0.015) discard;\n" +
        "  if (uLight > 0.5) {\n" +
        "    vec2 ts = vec2(1.0) / vec2(textureSize(uDepthTex, 0));\n" +
        "    float dL2 = texture(uDepthTex, vUv - vec2(ts.x * 2.0, 0.0)).r;\n" +
        "    float dR2 = texture(uDepthTex, vUv + vec2(ts.x * 2.0, 0.0)).r;\n" +
        "    float dU2 = texture(uDepthTex, vUv - vec2(0.0, ts.y * 2.0)).r;\n" +
        "    float dD2 = texture(uDepthTex, vUv + vec2(0.0, ts.y * 2.0)).r;\n" +
        "    vec3 N = normalize(vec3(-(dR2 - dL2) * 4.0, (dD2 - dU2) * 4.0, 1.0));\n" +
        "    vec3 L = normalize(vec3(uEye.x * 1.25 + 0.2, uEye.y * 1.25 + 0.3, 1.0));\n" +
        "    vec3 H = normalize(L + vec3(0.0, 0.0, 1.0));\n" +
        "    float diff = 0.92 + 0.15 * max(dot(N, L), 0.0);\n" +
        "    float spec = pow(max(dot(N, H), 0.0), 24.0) * 0.065 * smoothstep(0.35, 0.95, vDepth);\n" +
        "    c.rgb = c.rgb * diff + vec3(spec) * c.a;\n" +
        "  }\n" +
        "  // Animate the PAINTED spiritual elements directly on the artwork meshes (100% art-native!):\n" +
        "  vec3 straight = c.rgb / max(c.a, 0.001);\n" +
        "  if (uLayerRole == 1) {\n" +
        "    // Living emerald spirit arcs on Mio's arm/chest + crystalline glint on shattered glass shards!\n" +
        "    float gExcess = straight.g - max(straight.r, straight.b);\n" +
        "    float emeraldMask = smoothstep(0.055, 0.22, gExcess) * smoothstep(0.24, 0.68, straight.g);\n" +
        "    if (emeraldMask > 0.005) {\n" +
        "      float flow1 = 0.5 + 0.5 * sin(vUv.y * 22.0 + uTime * 4.2 + sin(vUv.x * 16.0 - uTime * 1.9) * 2.4);\n" +
        "      float flow2 = 0.5 + 0.5 * sin(vUv.x * 31.0 - vUv.y * 19.0 - uTime * 5.6);\n" +
        "      float surge = pow(flow1, 1.8) * 0.72 + pow(flow2, 2.6) * 0.45;\n" +
        "      // Extra bright crystalline glint sweeping across the lower floating emerald glass shards\n" +
        "      float shardSweep = smoothstep(0.70, 0.80, vUv.y) * pow(0.5 + 0.5 * sin(vUv.x * 14.0 - vUv.y * 10.0 - uTime * 2.6), 5.0);\n" +
        "      vec3 glow = vec3(0.22, 0.88, 0.52) * surge * 0.34 + vec3(0.75, 1.0, 0.88) * (surge * 0.16 + shardSweep * 0.38);\n" +
        "      c.rgb += glow * emeraldMask * c.a;\n" +
        "    }\n" +
        "  } else if (uLayerRole == 2) {\n" +
        "    // Subtle living golden-vermilion spiritual heat shimmer right inside the painted Ofuda talisman!\n" +
        "    float ofudaY = smoothstep(0.43, 0.37, vUv.y);\n" +
        "    float warmMask = ofudaY * smoothstep(0.14, 0.40, straight.r - straight.b) * smoothstep(0.48, 0.86, straight.r);\n" +
        "    if (warmMask > 0.005) {\n" +
        "      float heat = 0.5 + 0.5 * sin(vUv.y * 26.0 + uTime * 3.8 + sin(vUv.x * 18.0 + uTime * 1.7) * 1.8);\n" +
        "      float breath = 0.55 + 0.45 * sin(uTime * 1.65 + sin(uTime * 0.83) * 0.8);\n" +
        "      c.rgb += vec3(0.32, 0.24, 0.06) * (heat * 0.65 + 0.35) * breath * warmMask * c.a;\n" +
        "    }\n" +
        "  }\n" +
        "  fragColor = c;\n" +
        "}\n";

    private static final String FS_PHOTO_MESH =
        "#version 300 es\n" +
        "precision highp float;\n" +
        "in vec2 vUv;\n" +
        "in float vDepth;\n" +
        "uniform sampler2D uRgbTex;\n" +
        "uniform sampler2D uDepthTex;\n" +
        "uniform vec2 uEye;\n" +
        "uniform float uTwoLayer;\n" +
        "uniform float uLight;\n" +
        "uniform vec2 uNominalUvStep;\n" +
        "out vec4 fragColor;\n" +
        "void main() {\n" +
        "  float alpha = 1.0;\n" +
        "  if (uTwoLayer > 0.5) {\n" +
        "    // Screen-space UV Jacobian stretch detector: cleanly dissolves ANY rubber-stretched\n" +
        "    // ramp-shoulder teeth (>1.65x stretch) or folded back-faces into the ghost-free bg\n" +
        "    // while keeping 100% of un-stretched crows, hair strands, fences & neutral-angle edges intact!\n" +
        "    vec2 jx = dFdx(vUv) / max(uNominalUvStep, vec2(1e-6));\n" +
        "    vec2 jy = dFdy(vUv) / max(uNominalUvStep, vec2(1e-6));\n" +
        "    float frontArea = -(jx.x * jy.y - jx.y * jy.x);\n" +
        "    if (frontArea <= 0.08) discard;\n" +
        "    // Singular value lower bound (exact 1D worst-case stretch in any direction)\n" +
        "    float maxAxis = max(length(jx), length(jy));\n" +
        "    float minAxis = frontArea / max(maxAxis, 1e-4);\n" +
        "    alpha = smoothstep(0.38, 0.64, minAxis);\n" +
        "    if (alpha < 0.04) discard;\n" +
        "  }\n" +
        "  vec3 col = texture(uRgbTex, vUv).rgb;\n" +
        "  if (uLight > 0.5) {\n" +
        "    vec2 ts = vec2(1.0) / vec2(textureSize(uDepthTex, 0));\n" +
        "    float dL2 = texture(uDepthTex, vUv - vec2(ts.x * 2.0, 0.0)).r;\n" +
        "    float dR2 = texture(uDepthTex, vUv + vec2(ts.x * 2.0, 0.0)).r;\n" +
        "    float dU2 = texture(uDepthTex, vUv - vec2(0.0, ts.y * 2.0)).r;\n" +
        "    float dD2 = texture(uDepthTex, vUv + vec2(0.0, ts.y * 2.0)).r;\n" +
        "    float gx = dR2 - dL2;\n" +
        "    float gy = dD2 - dU2;\n" +
        "    vec3 N = normalize(vec3(-gx * 4.0, gy * 4.0, 1.0));\n" +
        "    vec3 L = normalize(vec3(uEye.x * 1.25 + 0.2, uEye.y * 1.25 + 0.3, 1.0));\n" +
        "    vec3 H = normalize(L + vec3(0.0, 0.0, 1.0));\n" +
        "    float diff = 0.92 + 0.15 * max(dot(N, L), 0.0);\n" +
        "    float spec = pow(max(dot(N, H), 0.0), 24.0) * 0.065 * smoothstep(0.35, 0.95, vDepth);\n" +
        "    col = col * diff + vec3(spec);\n" +
        "  }\n" +
        "  fragColor = vec4(col, alpha);\n" +
        "}\n";
}
