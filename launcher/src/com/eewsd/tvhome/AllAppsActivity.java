package com.eewsd.tvhome;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** Grid of every installed app. OK opens; hold OK (or press Menu) to add/remove from the dock. */
public final class AllAppsActivity extends Activity {

    private static final int COLUMNS = 5;
    private float dp;
    private GridLayout grid;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(14, 18, 22));
        root.setPadding(px(56), px(32), px(56), 0);

        TextView title = new TextView(this);
        title.setText("All Apps");
        title.setTextColor(Color.WHITE);
        title.setTextSize(28);
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText("Hold OK or press Menu to add or remove an app from the dock");
        hint.setTextColor(Color.argb(170, 255, 255, 255));
        hint.setTextSize(14);
        hint.setPadding(0, px(4), 0, px(12));
        root.addView(hint);

        ScrollView sv = new ScrollView(this);
        sv.setClipChildren(false);
        sv.setClipToPadding(false);
        grid = new GridLayout(this);
        grid.setColumnCount(COLUMNS);
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        grid.setPadding(px(12), px(16), px(12), px(48));
        sv.addView(grid);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        build();
    }

    private void build() {
        grid.removeAllViews();
        PackageManager pm = getPackageManager();
        List<Apps.App> apps = Apps.all(this);
        List<String> dock = Apps.dock(this);
        for (Apps.App a : apps) {
            String label = dock.contains(a.pkg) ? "★ " + a.label : a.label;
            Tile t = new Tile(this, a.banner(pm), a.icon(pm), label);
            t.setOnClickListener(v -> {
                if (!Apps.launch(this, a.pkg)) toast("Can't open " + a.label);
            });
            t.setOnLongClickListener(v -> {
                boolean added = Apps.toggleDock(this, a.pkg);
                toast(added ? a.label + " added to dock" : a.label + " removed from dock");
                int idx = grid.indexOfChild(v);
                build();
                if (idx >= 0 && idx < grid.getChildCount()) grid.getChildAt(idx).requestFocus();
                return true;
            });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = px(200);
            lp.height = px(112);
            lp.setMargins(px(12), px(12), px(12), px(12));
            lp.setGravity(Gravity.CENTER);
            grid.addView(t, lp);
        }
        if (grid.getChildCount() > 0 && getCurrentFocus() == null) grid.getChildAt(0).requestFocus();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            View f = getCurrentFocus();
            if (f != null) f.performLongClick();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private int px(int v) {
        return Math.round(v * dp);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
