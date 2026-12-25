package com.nk.spatialdepth;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.service.wallpaper.WallpaperService;
import android.view.SurfaceHolder;

/**
 * Battery-conscious OpenGL ES 3.0 Live Wallpaper Service rendering the user's selected
 * 3D photo with 200Hz IMU tilt & home-screen scroll parallax, pausing cleanly when hidden.
 */
public final class SpatialWallpaperService extends WallpaperService {
    @Override
    public Engine onCreateEngine() {
        return new SpatialEngine();
    }

    private final class SpatialEngine extends Engine {
        private HandlerThread glThread;
        private Handler glHandler;
        private SpatialRenderer renderer;
        private ImuParallaxTracker tracker;

        private EGLDisplay eglDisplay = EGL14.EGL_NO_DISPLAY;
        private EGLContext eglContext = EGL14.EGL_NO_CONTEXT;
        private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;

        private volatile boolean visible = false;
        private volatile boolean hasSurface = false;
        private int surfW = 1, surfH = 1;
        private final float[] eyeBuf = new float[2];

        private final BroadcastReceiver reloadRx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent != null && intent.hasExtra("debug_eye_x")) {
                    float ex = intent.getFloatExtra("debug_eye_x", 0f);
                    float ey = intent.getFloatExtra("debug_eye_y", 0f);
                    if (renderer != null) renderer.setManualEye(true, ex, ey);
                    return;
                }
                if (renderer != null) renderer.setManualEye(false, 0f, 0f);
                reloadConfig();
            }
        };

        private final Runnable frameLoop = new Runnable() {
            @Override
            public void run() {
                if (!visible || !hasSurface || eglSurface == EGL14.EGL_NO_SURFACE) return;
                if (tracker != null && renderer != null) {
                    tracker.sampleEye(eyeBuf);
                    renderer.drawFrame(eyeBuf[0], eyeBuf[1]);
                    EGL14.eglSwapBuffers(eglDisplay, eglSurface);
                }
                if (visible && glHandler != null) {
                    glHandler.postDelayed(this, 16);
                }
            }
        };

        @Override
        public void onCreate(SurfaceHolder surfaceHolder) {
            super.onCreate(surfaceHolder);
            setTouchEventsEnabled(false);
            tracker = new ImuParallaxTracker(SpatialWallpaperService.this);
            if (Build.VERSION.SDK_INT >= 29) {
                try {
                    Context dc = getDisplayContext();
                    if (dc != null && Build.VERSION.SDK_INT >= 30) {
                        tracker.setDisplay(dc.getDisplay());
                    }
                } catch (Throwable ignored) {}
            }
            renderer = new SpatialRenderer();

            glThread = new HandlerThread("SpatialWallpaperGL");
            glThread.start();
            glHandler = new Handler(glThread.getLooper());

            IntentFilter f = new IntentFilter(SpatialConfig.ACTION_RELOAD);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(reloadRx, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(reloadRx, f);
            }
            reloadConfig();
        }

        private void reloadConfig() {
            SpatialConfig cfg = SpatialConfig.load(SpatialWallpaperService.this);
            if (tracker != null) tracker.setMotionMode(cfg.motionMode);
            if (renderer != null) {
                renderer.applyConfig(cfg);
                SpatialLibrary.PhotoItem photo = SpatialLibrary.findPhoto(
                        SpatialWallpaperService.this, cfg.activePhotoId);
                renderer.requestPhoto(photo);
            }
        }

        @Override
        public void onSurfaceCreated(SurfaceHolder holder) {
            super.onSurfaceCreated(holder);
            glHandler.post(() -> {
                initEgl(holder);
                hasSurface = true;
                renderer.onSurfaceCreated();
                reloadConfig();
                if (visible) {
                    glHandler.removeCallbacks(frameLoop);
                    glHandler.post(frameLoop);
                }
            });
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            super.onSurfaceChanged(holder, format, width, height);
            surfW = Math.max(1, width);
            surfH = Math.max(1, height);
            glHandler.post(() -> {
                if (hasSurface && renderer != null) renderer.onSurfaceChanged(surfW, surfH);
            });
        }

        @Override
        public void onVisibilityChanged(boolean vis) {
            super.onVisibilityChanged(vis);
            visible = vis;
            if (vis) {
                if (tracker != null) tracker.start();
                glHandler.post(() -> {
                    reloadConfig();
                    glHandler.removeCallbacks(frameLoop);
                    if (hasSurface) glHandler.post(frameLoop);
                });
            } else {
                if (tracker != null) tracker.stop();
                glHandler.post(() -> glHandler.removeCallbacks(frameLoop));
            }
        }

        @Override
        public void onOffsetsChanged(float xOffset, float yOffset, float xStep, float yStep, int xPx, int yPx) {
            if (tracker != null) {
                // Only apply horizontal scroll parallax on multi-page home launchers;
                // lock screen / Flex Window reports xOffset=0 with xStep=0 or 1, which shouldn't bias center!
                if (xStep > 0.001f && xStep < 0.99f) {
                    tracker.setHomeScrollOffset(xOffset);
                } else {
                    tracker.setHomeScrollOffset(0.5f);
                }
            }
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder holder) {
            super.onSurfaceDestroyed(holder);
            visible = false;
            hasSurface = false;
            if (tracker != null) tracker.stop();
            glHandler.post(() -> {
                glHandler.removeCallbacks(frameLoop);
                if (renderer != null) renderer.release();
                destroyEgl();
            });
        }

        @Override
        public void onDestroy() {
            super.onDestroy();
            try { unregisterReceiver(reloadRx); } catch (Throwable ignored) {}
            if (tracker != null) tracker.stop();
            if (glThread != null) {
                glThread.quitSafely();
                glThread = null;
            }
        }

        private void initEgl(SurfaceHolder holder) {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            int[] ver = new int[2];
            EGL14.eglInitialize(eglDisplay, ver, 0, ver, 1);

            int[] msaaAttribs = {
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_SAMPLE_BUFFERS, 1,
                EGL14.EGL_SAMPLES, 4,
                EGL14.EGL_RENDERABLE_TYPE, 0x00000040,
                EGL14.EGL_NONE
            };
            int[] cfgAttribs = {
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_RENDERABLE_TYPE, 0x00000040,
                EGL14.EGL_NONE
            };
            EGLConfig[] configs = new EGLConfig[1];
            int[] num = new int[1];
            EGL14.eglChooseConfig(eglDisplay, msaaAttribs, 0, configs, 0, 1, num, 0);
            if (num[0] <= 0 || configs[0] == null) {
                EGL14.eglChooseConfig(eglDisplay, cfgAttribs, 0, configs, 0, 1, num, 0);
            }

            int[] ctxAttribs = {EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE};
            eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0);
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, configs[0], holder, new int[]{EGL14.EGL_NONE}, 0);
            EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext);
            EGL14.eglSwapInterval(eglDisplay, 1);
        }

        private void destroyEgl() {
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface);
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext);
                EGL14.eglTerminate(eglDisplay);
            }
            eglDisplay = EGL14.EGL_NO_DISPLAY;
            eglContext = EGL14.EGL_NO_CONTEXT;
            eglSurface = EGL14.EGL_NO_SURFACE;
        }
    }
}
