package com.nk.spatialdepth;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Local 3D photo library stored in app-private storage, with automatic one-time
 * seeding of the bundled flagship 3-layer RGBA template on first launch / v2 upgrade.
 */
public final class SpatialLibrary {
    private static final String TAG = "SpatialLibrary";
    private static final String TEMPLATE_ASSET_ROOT = "templates/mio_shrine";
    public static final String DEFAULT_TEMPLATE_ID = "tpl_mio_shrine";
    private static final int TEMPLATE_SEED_VERSION = 3;
    private static volatile boolean templatesSeeded = false;

    public static final class PhotoItem {
        public String id;
        public String title;
        public long createdAt;
        public int width;
        public int height;
        public String rgbPath;
        public String bgPath;
        public String depthPath;
        public String thumbPath;
        public boolean hasThreeLayer;
    }

    public static File getLibraryDir(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "library");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static synchronized void ensureDefaultTemplates(Context ctx) {
        if (templatesSeeded) return;
        SharedPreferences prefs = ctx.getSharedPreferences(SpatialConfig.PREFS, Context.MODE_PRIVATE);
        int seededVer = prefs.getInt("default_template_version", 0);
        File targetDir = new File(getLibraryDir(ctx), DEFAULT_TEMPLATE_ID);

        if (seededVer < TEMPLATE_SEED_VERSION) {
            try {
                AssetManager am = ctx.getAssets();
                String[] files = am.list(TEMPLATE_ASSET_ROOT);
                if (files != null && files.length > 0) {
                    if (!targetDir.exists() && !targetDir.mkdirs()) {
                        Log.w(TAG, "Cannot create template dir: " + targetDir);
                    } else {
                        byte[] buf = new byte[16384];
                        for (String name : files) {
                            File dst = new File(targetDir, name);
                            try (InputStream in = am.open(TEMPLATE_ASSET_ROOT + "/" + name);
                                 FileOutputStream out = new FileOutputStream(dst)) {
                                int n;
                                while ((n = in.read(buf)) > 0) {
                                    out.write(buf, 0, n);
                                }
                            }
                        }
                        SharedPreferences.Editor ed = prefs.edit()
                                .putInt("default_template_version", TEMPLATE_SEED_VERSION);
                        String curActive = prefs.getString("active_photo_id", "");
                        if (curActive == null || curActive.isEmpty()) {
                            ed.putString("active_photo_id", DEFAULT_TEMPLATE_ID);
                        }
                        ed.apply();
                        Log.i(TAG, "Seeded default 3-layer template " + DEFAULT_TEMPLATE_ID + " (" + files.length + " files)");
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "Failed seeding default template", t);
            }
        }
        templatesSeeded = true;
    }

    public static List<PhotoItem> listPhotos(Context ctx) {
        ensureDefaultTemplates(ctx);
        List<PhotoItem> out = new ArrayList<>();
        File root = getLibraryDir(ctx);
        File[] dirs = root.listFiles();
        if (dirs == null) return out;

        Arrays.sort(dirs, Comparator.comparingLong(File::lastModified).reversed());
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            File meta = new File(d, "meta.json");
            File rgb = new File(d, "rgb.jpg");
            File depth = new File(d, "depth.png");
            File bg = new File(d, "bg.jpg");
            File thumb = new File(d, "thumb.jpg");
            if (!meta.exists() || !rgb.exists() || !depth.exists()) continue;
            try {
                JSONObject o = new JSONObject(readFile(meta));
                PhotoItem item = new PhotoItem();
                item.id = o.getString("id");
                item.title = o.optString("title", "我的 3D 照片");
                item.createdAt = o.optLong("createdAt", d.lastModified());
                item.width = o.optInt("width", 1080);
                item.height = o.optInt("height", 1920);
                item.rgbPath = rgb.getAbsolutePath();
                item.bgPath = bg.exists() ? bg.getAbsolutePath() : rgb.getAbsolutePath();
                item.depthPath = depth.getAbsolutePath();
                item.thumbPath = thumb.exists() ? thumb.getAbsolutePath() : rgb.getAbsolutePath();
                item.hasThreeLayer = new File(d, "layer_body.png").exists()
                        && new File(d, "layer_body_depth.png").exists()
                        && new File(d, "layer_hand.png").exists()
                        && new File(d, "layer_hand_depth.png").exists();
                out.add(item);
            } catch (Exception e) {
                Log.w(TAG, "Skip broken item " + d.getName(), e);
            }
        }
        return out;
    }

    public static PhotoItem findPhoto(Context ctx, String id) {
        List<PhotoItem> all = listPhotos(ctx);
        if (id != null && !id.isEmpty()) {
            for (PhotoItem p : all) {
                if (id.equals(p.id)) return p;
            }
        }
        return all.isEmpty() ? null : all.get(0);
    }

    public static PhotoItem savePhoto(
            Context ctx,
            String title,
            Bitmap rgb,
            Bitmap bg,
            Bitmap depth
    ) throws Exception {
        long now = System.currentTimeMillis();
        String id = "p_" + now;
        File dir = new File(getLibraryDir(ctx), id);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IllegalStateException("Cannot create storage directory");
        }

        File rgbFile = new File(dir, "rgb.jpg");
        File bgFile = new File(dir, "bg.jpg");
        File depthFile = new File(dir, "depth.png");
        File thumbFile = new File(dir, "thumb.jpg");
        File metaFile = new File(dir, "meta.json");

        try (FileOutputStream fos = new FileOutputStream(rgbFile)) {
            rgb.compress(Bitmap.CompressFormat.JPEG, 92, fos);
        }
        try (FileOutputStream fos = new FileOutputStream(bgFile)) {
            bg.compress(Bitmap.CompressFormat.JPEG, 88, fos);
        }
        try (FileOutputStream fos = new FileOutputStream(depthFile)) {
            depth.compress(Bitmap.CompressFormat.PNG, 100, fos);
        }

        Bitmap thumb = makeSquareThumb(rgb, 240);
        try (FileOutputStream fos = new FileOutputStream(thumbFile)) {
            thumb.compress(Bitmap.CompressFormat.JPEG, 86, fos);
        }
        thumb.recycle();

        JSONObject meta = new JSONObject();
        meta.put("id", id);
        meta.put("title", (title == null || title.trim().isEmpty()) ? "3D 空间照片" : title.trim());
        meta.put("createdAt", now);
        meta.put("width", rgb.getWidth());
        meta.put("height", rgb.getHeight());
        try (FileOutputStream fos = new FileOutputStream(metaFile)) {
            fos.write(meta.toString(2).getBytes(StandardCharsets.UTF_8));
        }

        PhotoItem item = new PhotoItem();
        item.id = id;
        item.title = meta.getString("title");
        item.createdAt = now;
        item.width = rgb.getWidth();
        item.height = rgb.getHeight();
        item.rgbPath = rgbFile.getAbsolutePath();
        item.bgPath = bgFile.getAbsolutePath();
        item.depthPath = depthFile.getAbsolutePath();
        item.thumbPath = thumbFile.getAbsolutePath();
        return item;
    }

    public static void deletePhoto(Context ctx, String id) {
        if (id == null || id.isEmpty()) return;
        File dir = new File(getLibraryDir(ctx), id);
        deleteRec(dir);
    }

    public static Bitmap decodeBitmap(String path) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        opts.inScaled = false;
        return BitmapFactory.decodeFile(path, opts);
    }

    private static Bitmap makeSquareThumb(Bitmap src, int size) {
        int w = src.getWidth(), h = src.getHeight();
        int side = Math.min(w, h);
        int x0 = (w - side) / 2;
        int y0 = (h - side) / 2;
        Bitmap crop = Bitmap.createBitmap(src, x0, y0, side, side);
        Bitmap scaled = Bitmap.createScaledBitmap(crop, size, size, true);
        if (crop != src) crop.recycle();
        return scaled;
    }

    private static void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) deleteRec(k);
            }
        }
        f.delete();
    }

    private static String readFile(File f) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
        }
        return sb.toString();
    }
}
