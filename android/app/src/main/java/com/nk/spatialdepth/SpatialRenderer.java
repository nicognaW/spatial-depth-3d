package com.nk.spatialdepth;

import android.graphics.Bitmap;
import android.opengl.GLES30;
import android.opengl.GLUtils;
import android.os.SystemClock;
import android.util.Log;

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
    private static final int GRID_X = 160;
    private static final int GRID_Y = 160;

    private int viewW = 1, viewH = 1;
    private int mediaW = 1080, mediaH = 1920;

    private int progAmbient = 0;
    private int progPhotoBg = 0;
    private int progPhotoMesh = 0;

    private int quadVbo = 0;
    private int meshVbo = 0;
    private int meshIbo = 0;
    private int meshIndexCount = 0;

    private int texRgb = 0;
    private int texBg = 0;
    private int texDepth = 0;

    private boolean hasPhoto = false;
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
        twoLayerFill = cfg.twoLayerFill;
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

        int[] t = new int[3];
        GLES30.glGenTextures(3, t, 0);
        texRgb = t[0];
        texBg = t[1];
        texDepth = t[2];
        setupTex2D(texRgb);
        setupTex2D(texBg);
        setupTex2D(texDepth);

        needPhotoLoad = true;
    }

    public void onSurfaceChanged(int w, int h) {
        viewW = Math.max(1, w);
        viewH = Math.max(1, h);
        GLES30.glViewport(0, 0, viewW, viewH);
    }

    public void release() {
        hasPhoto = false;
        int[] texs = {texRgb, texBg, texDepth};
        try { GLES30.glDeleteTextures(3, texs, 0); } catch (Throwable ignored) {}
        int[] bufs = {quadVbo, meshVbo, meshIbo};
        try { GLES30.glDeleteBuffers(3, bufs, 0); } catch (Throwable ignored) {}
        if (progAmbient != 0) GLES30.glDeleteProgram(progAmbient);
        if (progPhotoBg != 0) GLES30.glDeleteProgram(progPhotoBg);
        if (progPhotoMesh != 0) GLES30.glDeleteProgram(progPhotoMesh);
        progAmbient = progPhotoBg = progPhotoMesh = 0;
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
        float overscan = 1.24f;
        float uScale, vScale;
        if (mar > sar) {
            uScale = (sar / mar) / overscan;
            vScale = 1.0f / overscan;
        } else {
            uScale = 1.0f / overscan;
            vScale = (mar / sar) / overscan;
        }
        float uOff = 0.5f - 0.5f * uScale;
        float vOff = 0.5f - 0.5f * vScale;

        if (twoLayerFill) {
            GLES30.glDisable(GLES30.GL_DEPTH_TEST);
            GLES30.glDepthMask(false);
            drawPhotoBg(eyeX, eyeY, uScale, vScale, uOff, vOff);
            GLES30.glDepthMask(true);
            GLES30.glEnable(GLES30.GL_DEPTH_TEST);
        }
        drawPhotoMesh(eyeX, eyeY, uScale, vScale, uOff, vOff);
    }

    private void drawAmbient(float ex, float ey) {
        GLES30.glUseProgram(progAmbient);
        float t = (SystemClock.uptimeMillis() - startMs) * 0.001f;
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progAmbient, "uTime"), t);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progAmbient, "uEye"), ex, ey);
        drawQuad(progAmbient);
    }

    private void drawPhotoBg(float ex, float ey, float us, float vs, float uo, float vo) {
        GLES30.glUseProgram(progPhotoBg);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texBg);
        GLES30.glUniform1i(GLES30.glGetUniformLocation(progPhotoBg, "uBgTex"), 0);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progPhotoBg, "uUvScale"), us, vs);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progPhotoBg, "uUvOff"), uo, vo);
        GLES30.glUniform2f(GLES30.glGetUniformLocation(progPhotoBg, "uEye"), ex, ey);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progPhotoBg, "uStrength"), depthStrength);
        GLES30.glUniform1f(GLES30.glGetUniformLocation(progPhotoBg, "uFocus"), focusPlane);
        drawQuad(progPhotoBg);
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
        uploadBitmap(texRgb, rgb);
        uploadBitmap(texDepth, dep);
        uploadBitmap(texBg, bg != null ? bg : rgb);
        rgb.recycle();
        dep.recycle();
        if (bg != null) bg.recycle();
        hasPhoto = true;
        Log.i(TAG, "Loaded user 3D photo: " + p.id + " (" + mediaW + "x" + mediaH + ")");
    }

    private static void uploadBitmap(int texId, Bitmap bmp) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId);
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0);
    }

    private static void setupTex2D(int texId) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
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

        int[] bufs = new int[3];
        GLES30.glGenBuffers(3, bufs, 0);
        quadVbo = bufs[0];
        meshVbo = bufs[1];
        meshIbo = bufs[2];

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.length * 4, qb, GLES30.GL_STATIC_DRAW);

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, meshVbo);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vCount * 8, vb, GLES30.GL_STATIC_DRAW);

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, meshIbo);
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, meshIndexCount * 4, ib, GLES30.GL_STATIC_DRAW);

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
        "uniform vec2 uUvScale;\n" +
        "uniform vec2 uUvOff;\n" +
        "uniform vec2 uEye;\n" +
        "uniform float uStrength;\n" +
        "uniform float uFocus;\n" +
        "out vec4 fragColor;\n" +
        "void main() {\n" +
        "  float bgRelZ = 0.08 - uFocus;\n" +
        "  vec2 ndc = vGrid * 2.0 - 1.0;\n" +
        "  vec2 shift = uEye * bgRelZ * (0.205 * uStrength);\n" +
        "  vec2 g = ((ndc - shift) / (1.0 + bgRelZ * 0.075 * uStrength)) * 0.5 + 0.5;\n" +
        "  vec2 uv = vec2(g.x, 1.0 - g.y) * uUvScale + uUvOff;\n" +
        "  uv = clamp(uv, vec2(0.002), vec2(0.998));\n" +
        "  fragColor = vec4(texture(uBgTex, uv).rgb, 1.0);\n" +
        "}\n";

    private static final String VS_PHOTO_MESH =
        "#version 300 es\n" +
        "precision highp float;\n" +
        "in vec2 aGrid;\n" +
        "uniform sampler2D uDepthTex;\n" +
        "uniform vec2 uUvScale;\n" +
        "uniform vec2 uUvOff;\n" +
        "uniform vec2 uEye;\n" +
        "uniform float uStrength;\n" +
        "uniform float uFocus;\n" +
        "out vec2 vUv;\n" +
        "out float vDepth;\n" +
        "void main() {\n" +
        "  vec2 uv = vec2(aGrid.x, 1.0 - aGrid.y) * uUvScale + uUvOff;\n" +
        "  float dRaw = texture(uDepthTex, uv).r;\n" +
        "  float d = smoothstep(0.03, 0.97, dRaw);\n" +
        "  float relZ = d - uFocus;\n" +
        "  vec2 ndc = aGrid * 2.0 - 1.0;\n" +
        "  vec2 shift = uEye * relZ * (0.220 * uStrength);\n" +
        "  vec2 pos = ndc * (1.0 + relZ * 0.085 * uStrength) + shift;\n" +
        "  gl_Position = vec4(pos, 0.85 - d * 1.70, 1.0);\n" +
        "  vUv = uv;\n" +
        "  vDepth = d;\n" +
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
        "out vec4 fragColor;\n" +
        "void main() {\n" +
        "  vec3 col = texture(uRgbTex, vUv).rgb;\n" +
        "  vec2 ts = vec2(1.0) / vec2(textureSize(uDepthTex, 0));\n" +
        "  float dL = texture(uDepthTex, vUv - vec2(ts.x * 2.2, 0.0)).r;\n" +
        "  float dR = texture(uDepthTex, vUv + vec2(ts.x * 2.2, 0.0)).r;\n" +
        "  float dU = texture(uDepthTex, vUv - vec2(0.0, ts.y * 2.2)).r;\n" +
        "  float dD = texture(uDepthTex, vUv + vec2(0.0, ts.y * 2.2)).r;\n" +
        "  float gx = dR - dL;\n" +
        "  float gy = dD - dU;\n" +
        "  float grad = length(vec2(gx, gy));\n" +
        "  float alpha = 1.0;\n" +
        "  if (uTwoLayer > 0.5) {\n" +
        "    float tiltMag = length(uEye);\n" +
        "    float cliffCut = smoothstep(0.085, 0.21, grad) * smoothstep(0.10, 0.45, tiltMag);\n" +
        "    alpha = 1.0 - cliffCut * 0.95;\n" +
        "    if (alpha < 0.05) discard;\n" +
        "  }\n" +
        "  if (uLight > 0.5) {\n" +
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
