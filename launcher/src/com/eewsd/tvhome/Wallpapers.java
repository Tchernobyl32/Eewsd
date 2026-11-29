package com.eewsd.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Nature wallpaper sources, in priority order:
 *  1. Your own photos, pushed to /sdcard/Android/data/com.eewsd.tvhome/files/wallpapers/
 *  2. A cache (/sdcard/Android/data/com.eewsd.tvhome/files/downloaded/) of landscape photos downloaded on the TV from Wikimedia Commons
 *     ("Featured pictures of landscapes"), with Bing's daily photo archive as a fallback.
 * Downloads happen at most once a day, in the background, and are capped on disk.
 */
final class Wallpapers {

    private static final String TAG = "TVHome";
    private static final String UA = "TVHome/1.0 (personal Android TV launcher)";
    private static final long REFRESH_MS = 24L * 60 * 60 * 1000;
    private static final int MAX_CACHED = 30;
    private static final int PER_REFRESH = 12;
    private static final String[] COMMONS_CATEGORIES = {
            "Featured_pictures_of_landscapes",
            "Featured_pictures_of_mountains",
            "Featured_pictures_of_forests",
            "Featured_pictures_of_waterfalls",
    };

    private Wallpapers() {}

    static File userDir(Context ctx) {
        File d = ctx.getExternalFilesDir("wallpapers");
        if (d != null && !d.exists()) d.mkdirs();
        return d;
    }

    /** External app dir so the setup script can check downloads with `adb shell ls`. */
    static File cacheDir(Context ctx) {
        File d = ctx.getExternalFilesDir("downloaded");
        if (d == null) d = new File(ctx.getFilesDir(), "downloaded");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** All usable image files, user photos first, shuffled within each group. */
    static List<File> list(Context ctx) {
        List<File> user = images(userDir(ctx));
        List<File> cached = images(cacheDir(ctx));
        Collections.shuffle(user);
        Collections.shuffle(cached);
        List<File> all = new ArrayList<>(user);
        all.addAll(cached);
        return all;
    }

    private static List<File> images(File dir) {
        List<File> out = new ArrayList<>();
        if (dir == null) return out;
        File[] fs = dir.listFiles();
        if (fs == null) return out;
        for (File f : fs) {
            String n = f.getName().toLowerCase();
            if (f.isFile() && f.length() > 10_000
                    && (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp"))) {
                out.add(f);
            }
        }
        return out;
    }

    /** Decodes for the screen size in RGB_565 to keep memory low on weak TV hardware. */
    static Bitmap decode(File f, int reqW, int reqH) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int sample = 1;
        while (o.outWidth / (sample * 2) >= reqW && o.outHeight / (sample * 2) >= reqH) sample *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        o.inPreferredConfig = Bitmap.Config.RGB_565;
        try {
            return BitmapFactory.decodeFile(f.getPath(), o);
        } catch (OutOfMemoryError e) {
            return null;
        }
    }

    static boolean needsRefresh(Context ctx) {
        long last = Apps.prefs(ctx).getLong("wp_last", 0);
        return System.currentTimeMillis() - last > REFRESH_MS || images(cacheDir(ctx)).size() < 4;
    }

    /** Blocking. Call from a background thread. Returns number of new images saved. */
    static int refresh(Context ctx) {
        if (!online(ctx)) return 0;
        File dir = cacheDir(ctx);
        List<String> urls = new ArrayList<>();
        try {
            urls.addAll(commons());
        } catch (Exception e) {
            Log.w(TAG, "commons failed", e);
        }
        if (urls.size() < 4) {
            try {
                urls.addAll(bing());
            } catch (Exception e) {
                Log.w(TAG, "bing failed", e);
            }
        }
        Collections.shuffle(urls);
        int saved = 0;
        for (String u : urls) {
            if (saved >= PER_REFRESH) break;
            File out = new File(dir, "wp_" + Integer.toHexString(u.hashCode()) + ".jpg");
            if (out.exists()) continue;
            try {
                File tmp = new File(dir, out.getName() + ".part");
                download(u, tmp);
                if (tmp.length() > 10_000 && tmp.renameTo(out)) saved++;
                else tmp.delete();
            } catch (Exception e) {
                Log.w(TAG, "download failed " + u, e);
            }
        }
        prune(dir);
        Apps.prefs(ctx).edit().putLong("wp_last", System.currentTimeMillis()).apply();
        return saved;
    }

    private static List<String> commons() throws Exception {
        List<String> out = new ArrayList<>();
        List<String> cats = new ArrayList<>(Arrays.asList(COMMONS_CATEGORIES));
        Collections.shuffle(cats);
        for (String cat : cats.subList(0, 2)) {
            String api = "https://commons.wikimedia.org/w/api.php?action=query&format=json"
                    + "&generator=categorymembers&gcmtype=file&gcmlimit=50"
                    + "&gcmtitle=Category:" + cat
                    + "&prop=imageinfo&iiprop=url%7Csize%7Cmime&iiurlwidth=1920";
            JSONObject root = new JSONObject(new String(get(api), "UTF-8"));
            JSONObject q = root.optJSONObject("query");
            if (q == null) continue;
            JSONObject pages = q.optJSONObject("pages");
            if (pages == null) continue;
            JSONArray names = pages.names();
            if (names == null) continue;
            for (int i = 0; i < names.length(); i++) {
                JSONObject p = pages.getJSONObject(names.getString(i));
                JSONArray ii = p.optJSONArray("imageinfo");
                if (ii == null || ii.length() == 0) continue;
                JSONObject info = ii.getJSONObject(0);
                String mime = info.optString("mime");
                int w = info.optInt("width"), h = info.optInt("height");
                String thumb = info.optString("thumburl", null);
                // Landscape-orientation JPEGs only, so they fill a 16:9 screen nicely.
                if (thumb != null && "image/jpeg".equals(mime) && w > h * 1.3 && w >= 1600) {
                    out.add(thumb);
                }
            }
        }
        return out;
    }

    private static List<String> bing() throws Exception {
        List<String> out = new ArrayList<>();
        JSONObject root = new JSONObject(new String(
                get("https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=8"), "UTF-8"));
        JSONArray imgs = root.optJSONArray("images");
        if (imgs == null) return out;
        for (int i = 0; i < imgs.length(); i++) {
            String u = imgs.getJSONObject(i).optString("url", null);
            if (u != null) out.add(u.startsWith("http") ? u : "https://www.bing.com" + u);
        }
        return out;
    }

    private static HttpURLConnection open(String u) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(20_000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", UA);
        return c;
    }

    private static byte[] get(String u) throws Exception {
        HttpURLConnection c = open(u);
        try (InputStream in = c.getInputStream(); ByteArrayOutputStream bo = new ByteArrayOutputStream()) {
            copy(in, bo);
            return bo.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    private static void download(String u, File dest) throws Exception {
        HttpURLConnection c = open(u);
        try (InputStream in = c.getInputStream(); OutputStream os = new FileOutputStream(dest)) {
            if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
            copy(in, os);
        } finally {
            c.disconnect();
        }
    }

    private static void copy(InputStream in, OutputStream os) throws Exception {
        byte[] buf = new byte[16 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
    }

    /** Keeps the newest MAX_CACHED images. */
    private static void prune(File dir) {
        List<File> fs = images(dir);
        if (fs.size() <= MAX_CACHED) return;
        Collections.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (int i = MAX_CACHED; i < fs.size(); i++) fs.get(i).delete();
    }

    @SuppressWarnings("deprecation")
    private static boolean online(Context ctx) {
        ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        NetworkInfo ni = cm.getActiveNetworkInfo();
        return ni != null && ni.isConnected();
    }
}
