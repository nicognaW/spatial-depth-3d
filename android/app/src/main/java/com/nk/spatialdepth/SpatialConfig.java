package com.nk.spatialdepth;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

public final class SpatialConfig {
    public static final String PREFS = "spatial_wallpaper_v2";
    public static final String ACTION_RELOAD = "com.nk.spatialdepth.ACTION_RELOAD";

    public static final String MOTION_TILT = "tilt";
    public static final String MOTION_BREATHE = "breathe";

    public String activePhotoId = "";
    public float depthStrength = 1.45f;     // 0.40 .. 1.85
    public float focusPlane = 0.50f;        // 0.25 .. 0.75
    public boolean twoLayerFill = true;     // smart background fill behind foreground edges
    public boolean depthLight = false;      // subtle specular tilt depth lighting
    public String motionMode = MOTION_TILT; // tilt | breathe

    public static SpatialConfig load(Context ctx) {
        SpatialLibrary.ensureDefaultTemplates(ctx);
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        SpatialConfig c = new SpatialConfig();
        c.activePhotoId = p.getString("active_photo_id", "");
        c.depthStrength = p.getFloat("depth_strength", 1.45f);
        c.focusPlane = p.getFloat("focus_plane", 0.50f);
        c.twoLayerFill = p.getBoolean("two_layer_fill", true);
        c.depthLight = p.getBoolean("depth_light", false);
        c.motionMode = p.getString("motion_mode", MOTION_TILT);
        return c;
    }

    public void saveAndNotify(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString("active_photo_id", activePhotoId == null ? "" : activePhotoId)
            .putFloat("depth_strength", depthStrength)
            .putFloat("focus_plane", focusPlane)
            .putBoolean("two_layer_fill", twoLayerFill)
            .putBoolean("depth_light", depthLight)
            .putString("motion_mode", motionMode)
            .apply();
        Intent i = new Intent(ACTION_RELOAD);
        i.setPackage(ctx.getPackageName());
        ctx.sendBroadcast(i);
    }
}
