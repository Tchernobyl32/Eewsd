package com.eewsd.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Minimal home screen: rotating nature wallpaper, a clock, and a dock of favourite apps. */
public final class HomeActivity extends Activity {

    private static final long ROTATE_MS = 45_000;
    private static final long FADE_MS = 1_200;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private float dp;
    private ImageView front, back; // fixed z-order: back below front
    private Bitmap frontBmp, backBmp;
    private static final int DOCK_TILE_W_DP = 184;
    private static final int DOCK_TILE_DP = 104;   // tile height (16:9)
    /** Top edge of the selected tile, measured up from the bottom of the screen. */
    private static final int DOCK_TOP_DP = 170;
    /** The wheel needs at least this many tiles to look round; short docks are repeated. */
    private static final int WHEEL_MIN_TILES = 24;
    private Carousel dock;
    private TextView focusLabel;
    private List<File> wallpapers;
    private int wpIndex;
    private boolean resumed;

    private final Runnable rotate = this::rotateTick;

    private void rotateTick() {
        nextWallpaper();
        main.postDelayed(rotate, ROTATE_MS);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        setContentView(buildLayout());
        applyConfigExtras(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        applyConfigExtras(intent);
        // HOME pressed while already home: return focus to the first dock tile.
        if (dock != null && dock.getChildCount() > 0) {
            dock.setItems(childrenOf(dock), 0);
            dock.requestFocus();
        }
    }

    /**
     * Configuration over ADB, used by the setup script:
     *   am start -n com.eewsd.tvhome/.HomeActivity --es dock "pkg1,pkg2" --ez refresh_wallpapers true
     */
    private void applyConfigExtras(Intent i) {
        if (i == null) return;
        String dock = i.getStringExtra("dock");
        if (dock != null) {
            Apps.setDockCsv(this, dock);
            buildDock();
        }
        if (i.getBooleanExtra("refresh_wallpapers", false)) {
            Apps.prefs(this).edit().putLong("wp_last", 0).apply();
            refreshWallpapersAsync();
        }
    }

    private View buildLayout() {
        FrameLayout root = new FrameLayout(this);
        root.setBackground(fallbackGradient());

        back = wallpaperView();
        front = wallpaperView();
        root.addView(back, match());
        root.addView(front, match());

        // Manga-style film grain and a vignette over every wallpaper.
        View grain = new View(this);
        grain.setBackground(grainTexture());
        root.addView(grain, match());
        View vignette = new View(this);
        GradientDrawable vg = new GradientDrawable();
        vg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        vg.setGradientRadius(getResources().getDisplayMetrics().widthPixels * 0.75f);
        vg.setColors(new int[]{Color.TRANSPARENT, Color.argb(70, 0, 0, 0), Color.argb(170, 0, 0, 0)});
        vignette.setBackground(vg);
        root.addView(vignette, match());

        // Bottom scrim so the dock stays readable over bright images.
        View scrim = new View(this);
        scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{Color.argb(190, 0, 0, 0), Color.argb(60, 0, 0, 0), Color.TRANSPARENT}));
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(380), Gravity.BOTTOM);
        root.addView(scrim, sp);

        // Clock, top right.
        LinearLayout clock = new LinearLayout(this);
        clock.setOrientation(LinearLayout.VERTICAL);
        clock.setGravity(Gravity.END);
        TextClock time = new TextClock(this);
        time.setFormat12Hour("h:mm");
        time.setFormat24Hour("HH:mm");
        time.setTextColor(Color.WHITE);
        time.setTextSize(64);
        time.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
        time.setShadowLayer(12, 0, 2, Color.argb(160, 0, 0, 0));
        TextClock date = new TextClock(this);
        date.setFormat12Hour("EEEE d MMMM");
        date.setFormat24Hour("EEEE d MMMM");
        date.setAllCaps(true);
        date.setLetterSpacing(0.3f);
        date.setTextColor(Color.argb(200, 255, 255, 255));
        date.setTextSize(12);
        date.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        date.setShadowLayer(10, 0, 1, Color.argb(160, 0, 0, 0));
        clock.addView(time);
        clock.addView(date);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        cp.setMargins(0, px(36), px(56), 0);
        root.addView(clock, cp);

        // Dock, bottom centre.
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);


        focusLabel = new TextView(this);
        focusLabel.setTextColor(Color.WHITE);
        focusLabel.setTextSize(13);
        focusLabel.setAllCaps(true);
        focusLabel.setLetterSpacing(0.35f);
        focusLabel.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        focusLabel.setShadowLayer(10, 0, 1, Color.BLACK);
        focusLabel.setGravity(Gravity.CENTER);
        bottom.addView(focusLabel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        // Thin red accent under the name, like the red in the reference art.
        View accent = new View(this);
        accent.setBackgroundColor(ACCENT);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(px(28), px(2));
        ap.gravity = Gravity.CENTER_HORIZONTAL;
        ap.topMargin = px(6);
        bottom.addView(accent, ap);

        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        // Name sits just under the top tile of the wheel.
        bp.bottomMargin = px(Math.max(8, DOCK_TOP_DP - DOCK_TILE_DP - 46));
        root.setClipChildren(false);
        bottom.setClipChildren(false);
        root.addView(bottom, bp);

        // Dock wheel: full-screen layer; its circle's centre is below the screen.
        dock = new Carousel(this, px(DOCK_TILE_W_DP), px(DOCK_TILE_DP), px(DOCK_TOP_DP));
        dock.setListener(i -> {
            View v = dock.selectedView();
            if (v instanceof Tile) focusLabel.setText(((Tile) v).label());
        });
        dock.setClipChildren(false);
        root.addView(dock, match());
        return root;
    }

    private void buildDock() {
        buildDock(dock.index());
    }

    private void buildDock(int keep) {
        PackageManager pm = getPackageManager();
        List<Apps.App> all = Apps.all(this);
        List<View> tiles = new ArrayList<>();
        for (int lap = 0; lap == 0 || tiles.size() < WHEEL_MIN_TILES; lap++) {
        for (String pkg : Apps.dock(this)) {
            Apps.App a = Apps.find(all, pkg);
            if (a == null) continue; // not installed or disabled
            Tile t = new Tile(this, a.banner(pm), a.hiResIcon(pm), a.label);
            t.setOnClickListener(v -> {
                if (!Apps.launch(this, a.pkg)) toast("Can't open " + a.label);
            });
            t.setOnLongClickListener(v -> {
                editDockItem(a);
                return true;
            });
            tiles.add(t);
        }
        Tile allApps = new Tile(this, null, getDrawable(android.R.drawable.ic_dialog_dialer), "All Apps");
        allApps.setOnClickListener(v -> startActivity(new Intent(this, AllAppsActivity.class)));
        tiles.add(allApps);

        Tile settings = new Tile(this, null, getDrawable(android.R.drawable.ic_menu_preferences), "Settings");
        settings.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException e) {
                toast("Settings not available");
            }
        });
        tiles.add(settings);
        }

        dock.setItems(tiles, keep);
        dock.requestFocus();
    }

    private static List<View> childrenOf(ViewGroup g) {
        List<View> out = new ArrayList<>();
        for (int i = 0; i < g.getChildCount(); i++) out.add(g.getChildAt(i));
        return out;
    }

    private void editDockItem(Apps.App a) {
        String[] opts = {"Move left", "Move right", "Remove from dock"};
        new AlertDialog.Builder(this)
                .setTitle(a.label)
                .setItems(opts, (d, which) -> {
                    int at = dock.index();
                    if (which == 0) Apps.moveInDock(this, a.pkg, -1);
                    else if (which == 1) Apps.moveInDock(this, a.pkg, 1);
                    else Apps.toggleDock(this, a.pkg);
                    buildDock(which == 0 ? at - 1 : which == 1 ? at + 1 : at);
                })
                .show();
    }

    // ---- wallpapers ----

    private ImageView wallpaperView() {
        ImageView v = new ImageView(this);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setAlpha(0f);
        return v;
    }

    static final int ACCENT = Color.rgb(225, 6, 0);

    /** Black and white with a little extra contrast, applied while drawing (no extra memory). */
    private static final ColorMatrixColorFilter BW_FILTER;
    static {
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(0f);
        float c = 1.18f, t = (-0.5f * c + 0.5f) * 255f;
        m.postConcat(new ColorMatrix(new float[]{
                c, 0, 0, 0, t,
                0, c, 0, 0, t,
                0, 0, c, 0, t,
                0, 0, 0, 1, 0}));
        BW_FILTER = new ColorMatrixColorFilter(m);
    }

    private GradientDrawable fallbackGradient() {
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(28, 28, 28), Color.rgb(10, 10, 10), Color.rgb(0, 0, 0)});
    }

    /** 128x128 noise tile, repeated: costs one small bitmap, drawn once per frame. */
    private BitmapDrawable grainTexture() {
        int n = 128;
        int[] px = new int[n * n];
        Random r = new Random(7);
        for (int i = 0; i < px.length; i++) {
            int a = r.nextInt(22);
            px[i] = r.nextBoolean() ? Color.argb(a, 255, 255, 255) : Color.argb(a, 0, 0, 0);
        }
        Bitmap b = Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888);
        BitmapDrawable d = new BitmapDrawable(getResources(), b);
        d.setTileModeXY(Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        return d;
    }

    /** Portrait (phone) images are shown whole on black instead of cropped to a thin band. */
    private static ImageView.ScaleType scaleFor(Bitmap b) {
        return b.getWidth() < b.getHeight() * 1.2f ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP;
    }

    private void nextWallpaper() {
        if (wallpapers == null || wallpapers.isEmpty()) wallpapers = Wallpapers.list(this);
        if (wallpapers.isEmpty()) return;
        final File f = wallpapers.get(wpIndex++ % wallpapers.size());
        DisplayMetrics m = getResources().getDisplayMetrics();
        final int w = Math.max(m.widthPixels, m.heightPixels), h = Math.min(m.widthPixels, m.heightPixels);
        io.execute(() -> {
            Bitmap bmp = Wallpapers.decode(f, w, h);
            if (bmp == null) {
                f.delete();
                wallpapers = null;
                return;
            }
            final boolean bw = Wallpapers.isBlackAndWhite(f);
            main.post(() -> showWallpaper(bmp, bw));
        });
    }

    /** Back layer holds the current photo while the new one fades in on the front layer. */
    private void showWallpaper(Bitmap bmp, boolean bw) {
        if (isDestroyed()) {
            bmp.recycle();
            return;
        }
        front.animate().cancel();
        Bitmap stale = backBmp;
        if (frontBmp != null) {
            back.setScaleType(scaleFor(frontBmp));
            back.setColorFilter(front.getColorFilter());
            back.setImageBitmap(frontBmp);
            back.setAlpha(1f);
            backBmp = frontBmp;
        }
        if (stale != null && stale != backBmp) stale.recycle();
        frontBmp = bmp;
        front.setAlpha(0f);
        front.setScaleType(scaleFor(bmp));
        front.setColorFilter(bw ? BW_FILTER : null);
        front.setImageBitmap(bmp);
        front.animate().alpha(1f).setDuration(FADE_MS).withEndAction(() -> {
            back.setAlpha(0f);
            back.setImageDrawable(null);
            Bitmap old = backBmp;
            backBmp = null;
            if (old != null && old != frontBmp) old.recycle();
        }).start();
    }

    private void refreshWallpapersAsync() {
        io.execute(() -> {
            int n = Wallpapers.refresh(this);
            if (n > 0) main.post(() -> {
                boolean first = frontBmp == null;
                wallpapers = null;
                if (first && resumed) nextWallpaper();
            });
        });
    }

    // ---- lifecycle ----

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        buildDock();
        wallpapers = null;
        if (frontBmp == null) nextWallpaper();
        main.removeCallbacks(rotate);
        main.postDelayed(rotate, ROTATE_MS);
        if (Wallpapers.needsRefresh(this)) refreshWallpapersAsync();
    }

    @Override
    protected void onPause() {
        resumed = false;
        main.removeCallbacks(rotate);
        super.onPause();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN && backBmp != null) {
            back.setImageDrawable(null);
            backBmp.recycle();
            backBmp = null;
        }
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        super.onDestroy();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) return true; // home has nowhere to go back to
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            View f = getCurrentFocus();
            if (f != null) f.performLongClick();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public void onBackPressed() {
        // Intentionally empty: stay on the home screen.
    }

    private FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private int px(int dpVal) {
        return Math.round(dpVal * dp);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
