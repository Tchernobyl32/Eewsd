package com.eewsd.tvhome;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** App discovery, launching and the persisted dock order. */
final class Apps {

    static final class App {
        final String pkg;
        final String label;
        final ActivityInfo activity;

        App(String pkg, String label, ActivityInfo activity) {
            this.pkg = pkg;
            this.label = label;
            this.activity = activity;
        }

        /** Landscape banner if the app ships one (most TV apps do), else null. */
        Drawable banner(PackageManager pm) {
            Drawable d = activity.loadBanner(pm);
            if (d == null) d = activity.applicationInfo.loadBanner(pm);
            return d;
        }

        Drawable icon(PackageManager pm) {
            return activity.loadIcon(pm);
        }

        /** Sharpest available icon, so it stays crisp at dock size on a 4K screen. */
        Drawable hiResIcon(PackageManager pm) {
            try {
                int id = activity.getIconResource();
                if (id != 0) {
                    android.content.res.Resources r = pm.getResourcesForApplication(activity.applicationInfo);
                    Drawable d = r.getDrawableForDensity(id, android.util.DisplayMetrics.DENSITY_XXXHIGH, null);
                    if (d != null) return d;
                }
            } catch (Exception ignored) {
                // fall back below
            }
            return activity.loadIcon(pm);
        }
    }

    /** Default dock: YouTube, Netflix, Prime Video. Only installed ones are shown. */
    static final String DEFAULT_DOCK =
            "com.google.android.youtube.tv,com.netflix.ninja,com.amazon.amazonvideo.livingroom";

    private static final String PREFS = "home";
    private static final String KEY_DOCK = "dock";

    private Apps() {}

    /** Every launchable app, TV (leanback) entries first, sorted by label, excluding this launcher. */
    static List<App> all(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        Map<String, App> byPkg = new LinkedHashMap<>();
        collect(pm, Intent.CATEGORY_LEANBACK_LAUNCHER, byPkg);
        collect(pm, Intent.CATEGORY_LAUNCHER, byPkg);
        byPkg.remove(ctx.getPackageName());
        List<App> list = new ArrayList<>(byPkg.values());
        Collections.sort(list, (a, b) -> a.label.compareToIgnoreCase(b.label));
        return list;
    }

    private static void collect(PackageManager pm, String category, Map<String, App> out) {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(category);
        List<ResolveInfo> infos = pm.queryIntentActivities(i, 0);
        for (ResolveInfo ri : infos) {
            ActivityInfo ai = ri.activityInfo;
            if (ai == null || !ai.enabled || !ai.applicationInfo.enabled) continue;
            if (out.containsKey(ai.packageName)) continue;
            CharSequence label = ri.loadLabel(pm);
            out.put(ai.packageName, new App(ai.packageName,
                    label == null ? ai.packageName : label.toString(), ai));
        }
    }

    static App find(List<App> all, String pkg) {
        for (App a : all) if (a.pkg.equals(pkg)) return a;
        return null;
    }

    static boolean launch(Context ctx, String pkg) {
        PackageManager pm = ctx.getPackageManager();
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = pm.getLaunchIntentForPackage(pkg);
        if (i == null) return false;
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            ctx.startActivity(i);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ---- dock persistence ----

    static List<String> dock(Context ctx) {
        String csv = prefs(ctx).getString(KEY_DOCK, DEFAULT_DOCK);
        List<String> out = new ArrayList<>();
        for (String s : csv.split(",")) {
            s = s.trim();
            if (!s.isEmpty() && !out.contains(s)) out.add(s);
        }
        return out;
    }

    static void setDock(Context ctx, List<String> pkgs) {
        StringBuilder sb = new StringBuilder();
        for (String p : pkgs) {
            if (sb.length() > 0) sb.append(',');
            sb.append(p);
        }
        prefs(ctx).edit().putString(KEY_DOCK, sb.toString()).apply();
    }

    static void setDockCsv(Context ctx, String csv) {
        prefs(ctx).edit().putString(KEY_DOCK, csv).apply();
    }

    /** Adds pkg to the dock, or removes it if already there. Returns true if now docked. */
    static boolean toggleDock(Context ctx, String pkg) {
        List<String> d = dock(ctx);
        boolean added;
        if (d.remove(pkg)) {
            added = false;
        } else {
            d.add(pkg);
            added = true;
        }
        setDock(ctx, d);
        return added;
    }

    static void moveInDock(Context ctx, String pkg, int delta) {
        List<String> d = dock(ctx);
        int i = d.indexOf(pkg);
        int j = i + delta;
        if (i < 0 || j < 0 || j >= d.size()) return;
        Collections.swap(d, i, j);
        setDock(ctx, d);
    }

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
