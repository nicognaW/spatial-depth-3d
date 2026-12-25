package com.nk.spatialdepth;

import android.app.Activity;
import android.app.WallpaperInfo;
import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

import androidx.annotation.NonNull;

import com.facebook.react.bridge.ActivityEventListener;
import com.facebook.react.bridge.Arguments;
import com.facebook.react.bridge.BaseActivityEventListener;
import com.facebook.react.bridge.Promise;
import com.facebook.react.bridge.ReactApplicationContext;
import com.facebook.react.bridge.ReactContextBaseJavaModule;
import com.facebook.react.bridge.ReactMethod;
import com.facebook.react.bridge.ReadableMap;
import com.facebook.react.bridge.WritableArray;
import com.facebook.react.bridge.WritableMap;
import com.facebook.react.modules.core.DeviceEventManagerModule;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SpatialEngineModule extends ReactContextBaseJavaModule {
    private static final String TAG = "SpatialEngineModule";
    public static final String NAME = "SpatialEngineModule";
    private static final int REQ_PICK_MODEL = 9412;

    private final DepthAiEngine aiEngine = new DepthAiEngine();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile Promise pendingModelPromise = null;

    private final ActivityEventListener activityListener = new BaseActivityEventListener() {
        @Override
        public void onActivityResult(Activity activity, int requestCode, int resultCode, Intent data) {
            if (requestCode != REQ_PICK_MODEL) return;
            Promise p = pendingModelPromise;
            pendingModelPromise = null;
            if (p == null) return;

            if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
                p.resolve(false);
                return;
            }
            Uri uri = data.getData();
            executor.execute(() -> {
                try {
                    aiEngine.importModelFromUri(getReactApplicationContext(), uri, SpatialEngineModule.this::emitProgress);
                    p.resolve(true);
                } catch (Throwable t) {
                    Log.e(TAG, "importModelFromUri failed", t);
                    p.reject("MODEL_IMPORT_ERR", t.getMessage(), t);
                }
            });
        }
    };

    public SpatialEngineModule(ReactApplicationContext reactContext) {
        super(reactContext);
        reactContext.addActivityEventListener(activityListener);
    }

    @NonNull
    @Override
    public String getName() {
        return NAME;
    }

    @ReactMethod
    public void addListener(String eventName) {}

    @ReactMethod
    public void removeListeners(int count) {}

    private void emitProgress(String msg) {
        try {
            getReactApplicationContext()
                    .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter.class)
                    .emit("SpatialProgress", msg);
        } catch (Throwable ignored) {}
    }

    @ReactMethod
    public void isModelReady(Promise promise) {
        try {
            promise.resolve(aiEngine.isModelReady(getReactApplicationContext()));
        } catch (Throwable t) {
            promise.resolve(false);
        }
    }

    @ReactMethod
    public void pickAndImportModel(Promise promise) {
        Activity act = getCurrentActivity();
        if (act == null) {
            promise.reject("NO_ACTIVITY", "当前无法打开文件选择器");
            return;
        }
        if (pendingModelPromise != null) {
            promise.reject("BUSY", "文件选择器已打开");
            return;
        }
        pendingModelPromise = promise;
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            act.startActivityForResult(intent, REQ_PICK_MODEL);
        } catch (Throwable t) {
            pendingModelPromise = null;
            promise.reject("PICK_ERR", t.getMessage(), t);
        }
    }

    @ReactMethod
    public void listPhotos(Promise promise) {
        try {
            List<SpatialLibrary.PhotoItem> items = SpatialLibrary.listPhotos(getReactApplicationContext());
            WritableArray arr = Arguments.createArray();
            for (SpatialLibrary.PhotoItem p : items) {
                arr.pushMap(photoToMap(p));
            }
            promise.resolve(arr);
        } catch (Throwable t) {
            promise.reject("LIST_ERR", t);
        }
    }

    @ReactMethod
    public void getConfig(Promise promise) {
        try {
            SpatialConfig c = SpatialConfig.load(getReactApplicationContext());
            promise.resolve(configToMap(c));
        } catch (Throwable t) {
            promise.reject("CFG_ERR", t);
        }
    }

    @ReactMethod
    public void updateConfig(ReadableMap patch, Promise promise) {
        try {
            SpatialConfig c = SpatialConfig.load(getReactApplicationContext());
            if (patch.hasKey("activePhotoId")) c.activePhotoId = patch.getString("activePhotoId");
            if (patch.hasKey("depthStrength")) c.depthStrength = (float) patch.getDouble("depthStrength");
            if (patch.hasKey("focusPlane")) c.focusPlane = (float) patch.getDouble("focusPlane");
            if (patch.hasKey("twoLayerFill")) c.twoLayerFill = patch.getBoolean("twoLayerFill");
            if (patch.hasKey("depthLight")) c.depthLight = patch.getBoolean("depthLight");
            if (patch.hasKey("motionMode")) c.motionMode = patch.getString("motionMode");
            c.saveAndNotify(getReactApplicationContext());
            SpatialPreviewViewManager.reloadFromPrefs(getReactApplicationContext());
            promise.resolve(configToMap(c));
        } catch (Throwable t) {
            promise.reject("CFG_SAVE_ERR", t);
        }
    }

    @ReactMethod
    public void selectPhoto(String id, Promise promise) {
        try {
            SpatialConfig c = SpatialConfig.load(getReactApplicationContext());
            c.activePhotoId = (id == null) ? "" : id;
            c.saveAndNotify(getReactApplicationContext());
            SpatialPreviewViewManager.reloadFromPrefs(getReactApplicationContext());
            promise.resolve(null);
        } catch (Throwable t) {
            promise.reject("SELECT_ERR", t);
        }
    }

    @ReactMethod
    public void deletePhoto(String id, Promise promise) {
        try {
            SpatialLibrary.deletePhoto(getReactApplicationContext(), id);
            SpatialConfig c = SpatialConfig.load(getReactApplicationContext());
            if (id != null && id.equals(c.activePhotoId)) {
                List<SpatialLibrary.PhotoItem> rem = SpatialLibrary.listPhotos(getReactApplicationContext());
                c.activePhotoId = rem.isEmpty() ? "" : rem.get(0).id;
                c.saveAndNotify(getReactApplicationContext());
            }
            SpatialPreviewViewManager.reloadFromPrefs(getReactApplicationContext());
            promise.resolve(null);
        } catch (Throwable t) {
            promise.reject("DEL_ERR", t);
        }
    }

    @ReactMethod
    public void importPhotoFromUri(String uriStr, Promise promise) {
        executor.execute(() -> {
            try {
                DepthAiEngine.Result r = aiEngine.processUri(
                        getReactApplicationContext(), Uri.parse(uriStr), this::emitProgress);
                SpatialLibrary.PhotoItem saved = SpatialLibrary.savePhoto(
                        getReactApplicationContext(), "我的 3D 照片", r.rgb, r.bg, r.depth);
                r.rgb.recycle();
                r.bg.recycle();
                r.depth.recycle();

                SpatialConfig c = SpatialConfig.load(getReactApplicationContext());
                c.activePhotoId = saved.id;
                c.saveAndNotify(getReactApplicationContext());
                SpatialPreviewViewManager.reloadFromPrefs(getReactApplicationContext());
                promise.resolve(photoToMap(saved));
            } catch (Throwable t) {
                Log.e(TAG, "importPhotoFromUri failed", t);
                promise.reject("IMPORT_ERR", t.getMessage(), t);
            }
        });
    }

    @ReactMethod
    public void applyLiveWallpaper(Promise promise) {
        try {
            SpatialConfig c = SpatialConfig.load(getReactApplicationContext());
            c.saveAndNotify(getReactApplicationContext());
            Intent i = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
            i.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    new ComponentName(getReactApplicationContext(), SpatialWallpaperService.class));
            Activity act = getCurrentActivity();
            if (act != null) {
                act.startActivity(i);
            } else {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getReactApplicationContext().startActivity(i);
            }
            promise.resolve(true);
        } catch (Throwable t) {
            promise.reject("WP_ERR", t);
        }
    }

    @ReactMethod
    public void isWallpaperActive(Promise promise) {
        try {
            WallpaperInfo info = WallpaperManager.getInstance(getReactApplicationContext()).getWallpaperInfo();
            boolean active = info != null && getReactApplicationContext().getPackageName().equals(info.getPackageName());
            promise.resolve(active);
        } catch (Throwable t) {
            promise.resolve(false);
        }
    }

    @ReactMethod
    public void setTouchPeek(boolean active, double nx, double ny) {
        SpatialPreviewViewManager.setTouchPeek(active, (float) nx, (float) ny);
    }

    @ReactMethod
    public void recenter() {
        SpatialPreviewViewManager.recenter();
    }

    @Override
    public void invalidate() {
        super.invalidate();
        getReactApplicationContext().removeActivityEventListener(activityListener);
        aiEngine.close();
        executor.shutdownNow();
    }

    private static WritableMap photoToMap(SpatialLibrary.PhotoItem p) {
        WritableMap m = Arguments.createMap();
        m.putString("id", p.id);
        m.putString("title", p.title);
        m.putDouble("createdAt", (double) p.createdAt);
        m.putInt("width", p.width);
        m.putInt("height", p.height);
        m.putString("thumbUri", "file://" + p.thumbPath);
        m.putBoolean("hasThreeLayer", p.hasThreeLayer);
        return m;
    }

    private static WritableMap configToMap(SpatialConfig c) {
        WritableMap m = Arguments.createMap();
        m.putString("activePhotoId", c.activePhotoId == null ? "" : c.activePhotoId);
        m.putDouble("depthStrength", c.depthStrength);
        m.putDouble("focusPlane", c.focusPlane);
        m.putBoolean("twoLayerFill", c.twoLayerFill);
        m.putBoolean("depthLight", c.depthLight);
        m.putString("motionMode", c.motionMode == null ? SpatialConfig.MOTION_TILT : c.motionMode);
        return m;
    }
}
