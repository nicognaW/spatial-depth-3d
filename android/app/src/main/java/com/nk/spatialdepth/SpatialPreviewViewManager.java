package com.nk.spatialdepth;

import android.content.Context;
import android.opengl.GLSurfaceView;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.facebook.react.uimanager.SimpleViewManager;
import com.facebook.react.uimanager.ThemedReactContext;
import com.facebook.react.uimanager.annotations.ReactProp;

import java.lang.ref.WeakReference;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Native OpenGL ES 3.0 3D Depth Preview View bridged into React Native / Expo.
 */
public final class SpatialPreviewViewManager extends SimpleViewManager<SpatialPreviewViewManager.SpatialGLView> {
    public static final String REACT_CLASS = "SpatialPreviewView";

    private static volatile WeakReference<SpatialGLView> activeViewRef = new WeakReference<>(null);

    public static void setTouchPeek(boolean active, float nx, float ny) {
        SpatialGLView v = activeViewRef.get();
        if (v != null) v.tracker.setTouchPeek(active, nx, ny);
    }

    public static void recenter() {
        SpatialGLView v = activeViewRef.get();
        if (v != null) v.tracker.recenter();
    }

    public static void reloadFromPrefs(Context ctx) {
        SpatialGLView v = activeViewRef.get();
        if (v != null) v.reload(ctx);
    }

    @NonNull
    @Override
    public String getName() {
        return REACT_CLASS;
    }

    @NonNull
    @Override
    protected SpatialGLView createViewInstance(@NonNull ThemedReactContext reactContext) {
        SpatialGLView view = new SpatialGLView(reactContext);
        activeViewRef = new WeakReference<>(view);
        return view;
    }

    @Override
    public void onDropViewInstance(@NonNull SpatialGLView view) {
        super.onDropViewInstance(view);
        view.teardown();
    }

    @ReactProp(name = "photoId")
    public void setPhotoId(SpatialGLView view, @Nullable String photoId) {
        view.setPhotoId(photoId);
    }

    @ReactProp(name = "depthStrength", defaultFloat = 1.15f)
    public void setDepthStrength(SpatialGLView view, float strength) {
        view.cfg.depthStrength = strength;
        view.renderer.applyConfig(view.cfg);
    }

    @ReactProp(name = "twoLayerFill", defaultBoolean = true)
    public void setTwoLayerFill(SpatialGLView view, boolean enabled) {
        view.cfg.twoLayerFill = enabled;
        view.renderer.applyConfig(view.cfg);
    }

    @ReactProp(name = "depthLight", defaultBoolean = true)
    public void setDepthLight(SpatialGLView view, boolean enabled) {
        view.cfg.depthLight = enabled;
        view.renderer.applyConfig(view.cfg);
    }

    @ReactProp(name = "motionMode")
    public void setMotionMode(SpatialGLView view, @Nullable String mode) {
        if (mode != null) {
            view.cfg.motionMode = mode;
            view.tracker.setMotionMode(mode);
        }
    }

    public static final class SpatialGLView extends GLSurfaceView {
        final SpatialRenderer renderer;
        final ImuParallaxTracker tracker;
        final SpatialConfig cfg;
        private final float[] eyeBuf = new float[2];
        private String currentPhotoId = "__unset__";

        public SpatialGLView(Context context) {
            super(context);
            cfg = SpatialConfig.load(context);
            tracker = new ImuParallaxTracker(context);
            renderer = new SpatialRenderer();

            setEGLContextClientVersion(3);
            setEGLConfigChooser(8, 8, 8, 8, 16, 0);
            setRenderer(new Renderer() {
                @Override
                public void onSurfaceCreated(GL10 gl, EGLConfig config) {
                    renderer.onSurfaceCreated();
                    renderer.applyConfig(cfg);
                    renderer.requestPhoto(SpatialLibrary.findPhoto(context, cfg.activePhotoId));
                }

                @Override
                public void onSurfaceChanged(GL10 gl, int width, int height) {
                    renderer.onSurfaceChanged(width, height);
                }

                @Override
                public void onDrawFrame(GL10 gl) {
                    tracker.sampleEye(eyeBuf);
                    renderer.drawFrame(eyeBuf[0], eyeBuf[1]);
                }
            });
            setRenderMode(RENDERMODE_CONTINUOUSLY);
        }

        void setPhotoId(@Nullable String photoId) {
            String next = (photoId == null) ? "" : photoId;
            if (next.equals(currentPhotoId)) return;
            currentPhotoId = next;
            cfg.activePhotoId = next;
            SpatialLibrary.PhotoItem p = next.isEmpty() ? null : SpatialLibrary.findPhoto(getContext(), next);
            renderer.requestPhoto(p);
        }

        void reload(Context ctx) {
            SpatialConfig fresh = SpatialConfig.load(ctx);
            cfg.activePhotoId = fresh.activePhotoId;
            cfg.depthStrength = fresh.depthStrength;
            cfg.focusPlane = fresh.focusPlane;
            cfg.twoLayerFill = fresh.twoLayerFill;
            cfg.depthLight = fresh.depthLight;
            cfg.motionMode = fresh.motionMode;
            currentPhotoId = "__reload__";
            tracker.setMotionMode(cfg.motionMode);
            renderer.applyConfig(cfg);
            setPhotoId(cfg.activePhotoId);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            tracker.setDisplay(getDisplay());
            tracker.setMotionMode(cfg.motionMode);
            tracker.start();
            onResume();
        }

        @Override
        protected void onDetachedFromWindow() {
            tracker.stop();
            onPause();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility == View.VISIBLE) {
                tracker.start();
                onResume();
            } else {
                tracker.stop();
                onPause();
            }
        }

        void teardown() {
            tracker.stop();
            queueEvent(renderer::release);
        }
    }
}
