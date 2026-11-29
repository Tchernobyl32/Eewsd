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
 * Wallpaper sources, in priority order:
 *  1. Your own images, pushed to /sdcard/Android/data/com.eewsd.tvhome/files/wallpapers/
 *     (tv/update-home.sh copies everything in the repo's wallpapers/ folder there).
 *  2. A cache (/sdcard/Android/data/com.eewsd.tvhome/files/downloaded/) of wallpapers downloaded
 *     on the TV from Wallhaven, only these themes: JJK, One Piece, Chainsaw Man, Demon Slayer,
 *     Berserk, Vinland Saga, Batman, Spider-Man, classical statues, dark paintings.
 *     Safe-for-work only, landscape, at least 1920x1080.
 * Downloads happen at most once a day, in the background, and are capped on disk.
 */
final class Wallpapers {

    private static final String TAG = "TVHome";
    private static final String UA = "TVHome/1.0 (personal Android TV launcher)";
    private static final long REFRESH_MS = 24L * 60 * 60 * 1000;
    private static final int MAX_CACHED = 30;
    private static final int PER_REFRESH = 12;
    /** Bump when the sources change: the old downloaded cache is then cleared once. */
    private static final String STYLE = "themes-bw-v3";
    /**
     * Wallhaven searches: {query, categories}. Categories: 010 = anime, 100 = general,
     * 110 = general + anime. Only these themes are downloaded.
     */
    private static final String[][] QUERIES = {
            // {query, categories, look}: look "bw" = shown in black and white, "col" = as is.
            {"Jujutsu%20Kaisen", "010", "bw"},
            {"One%20Piece", "010", "bw"},
            {"Chainsaw%20Man", "010", "bw"},
            {"Kimetsu%20no%20Yaiba", "010", "bw"},   // Demon Slayer
            {"Berserk", "010", "bw"},
            {"Vinland%20Saga", "010", "bw"},
            {"Batman", "110", "bw"},
            {"Spider-Man", "110", "bw"},
            {"statue", "100", "bw"},                 // Greek / classical statues
            {"sculpture", "100", "bw"},
            {"monochrome", "010", "bw"},
            {"selective%20coloring", "100", "col"},  // dark images with one colour accent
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
        if (!STYLE.equals(Apps.prefs(ctx).getString("wp_style", ""))) {
            for (File f : images(dir)) f.delete();
            Apps.prefs(ctx).edit().putString("wp_style", STYLE).apply();
        }
        List<String[]> urls = new ArrayList<>();
        try {
            urls.addAll(wallhaven());
        } catch (Exception e) {
            Log.w(TAG, "wallhaven failed", e);
        }
        Collections.shuffle(urls);
        int saved = 0;
        for (String[] entry : urls) {
            if (saved >= PER_REFRESH) break;
            String u = entry[0];
            File out = new File(dir, "wp_" + entry[1] + "_" + Integer.toHexString(u.hashCode()) + ".jpg");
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

    /** True for downloaded images that should be shown in black and white. */
    static boolean isBlackAndWhite(File f) {
        return f.getName().startsWith("wp_bw_");
    }

    /** Returns {url, look} pairs. */
    private static List<String[]> wallhaven() throws Exception {
        List<String[]> out = new ArrayList<>();
        List<String[]> qs = new ArrayList<>(Arrays.asList(QUERIES));
        Collections.shuffle(qs);
        for (String[] q : qs.subList(0, 4)) {
            // purity=100: safe for work only. sorting=random.
            String api = "https://wallhaven.cc/api/v1/search?q=" + q[0]
                    + "&categories=" + q[1] + "&purity=100&ratios=landscape&atleast=1920x1080&sorting=random";
            JSONObject root = new JSONObject(new String(get(api), "UTF-8"));
            JSONArray data = root.optJSONArray("data");
            if (data == null) continue;
            for (int i = 0; i < data.length() && i < 8; i++) {
                JSONObject w = data.getJSONObject(i);
                String path = w.optString("path", null);
                long size = w.optLong("file_size", 0);
                if (path != null && size > 0 && size < 8_000_000) out.add(new String[]{path, q[2]});
            }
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
