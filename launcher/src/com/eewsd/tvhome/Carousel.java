package com.eewsd.tvhome;

import android.animation.ValueAnimator;
import android.content.Context;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import java.util.List;

/**
 * Dock where the selected app stays in the centre and the row slides under it.
 * Tiles shrink and fade with their distance from the centre. The carousel takes the
 * D-pad itself (its tiles are not focusable): Left/Right move, OK opens, hold OK or
 * press Menu for the tile's options.
 */
final class Carousel extends FrameLayout {

    interface Listener {
        void onSelected(int index);
    }

    private final int size;
    private final ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
    private float pos;      // animated position, in tiles
    private int index;      // target tile
    private Listener listener;

    Carousel(Context ctx, int tileSizePx) {
        super(ctx);
        size = tileSizePx;
        setFocusable(true);
        setFocusableInTouchMode(true);
        setClipChildren(false);
        setClipToPadding(false);
        anim.setInterpolator(new DecelerateInterpolator(2f));
        anim.setDuration(240);
    }

    void setListener(Listener l) {
        listener = l;
    }

    int index() {
        return index;
    }

    View selectedView() {
        return getChildCount() == 0 ? null : getChildAt(index);
    }

    void setItems(List<View> tiles, int keepIndex) {
        anim.cancel();
        removeAllViews();
        for (View t : tiles) {
            t.setFocusable(false);
            addView(t, new LayoutParams(size, size));
        }
        index = Math.max(0, Math.min(keepIndex, tiles.size() - 1));
        pos = index;
        markSelected();
        requestLayout();
        post(this::place);
        if (listener != null && !tiles.isEmpty()) listener.onSelected(index);
    }

    private void moveTo(int target) {
        if (target < 0 || target >= getChildCount() || target == index) return;
        index = target;
        markSelected();
        if (listener != null) listener.onSelected(index);
        final float from = pos, to = target;
        anim.cancel();
        anim.removeAllUpdateListeners();
        anim.addUpdateListener(a -> {
            pos = from + (to - from) * (float) a.getAnimatedValue();
            place();
        });
        anim.start();
    }

    private void markSelected() {
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).setSelected(i == index);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        place();
    }

    /** Distance d (in tiles) from the centre -> horizontal offset, scale and alpha. */
    private void place() {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            float d = i - pos, a = Math.abs(d);
            float scale = 1f - 0.24f * Math.min(a, 1f) - 0.12f * clamp(a - 1f) - 0.08f * clamp(a - 2f);
            float offset = size * (1.02f * Math.min(a, 1f) + 0.78f * clamp(a - 1f)
                    + 0.66f * Math.max(a - 2f, 0f));
            c.setPivotX(size / 2f);
            c.setPivotY(size / 2f);
            c.setScaleX(scale);
            c.setScaleY(scale);
            c.setTranslationX(cx + Math.signum(d) * offset - size / 2f);
            c.setTranslationY(cy - size / 2f);
            c.setAlpha(a <= 3f ? 1f - 0.12f * a : Math.max(0f, 0.64f - 0.4f * (a - 3f)));
            c.setTranslationZ(a < 0.5f ? 12f : 0f);
        }
    }

    private static float clamp(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent e) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                moveTo(index - 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                moveTo(index + 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                e.startTracking();
                return true;
            case KeyEvent.KEYCODE_MENU:
                View v = selectedView();
                if (v != null) v.performLongClick();
                return true;
            default:
                return super.onKeyDown(keyCode, e);
        }
    }

    @Override
    public boolean onKeyLongPress(int keyCode, KeyEvent e) {
        if (isOk(keyCode)) {
            View v = selectedView();
            if (v != null) v.performLongClick();
            return true;
        }
        return super.onKeyLongPress(keyCode, e);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent e) {
        if (isOk(keyCode)) {
            if (e.isTracking() && !e.isCanceled()) {
                View v = selectedView();
                if (v != null) v.performClick();
            }
            return true;
        }
        return super.onKeyUp(keyCode, e);
    }

    private static boolean isOk(int k) {
        return k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }
}
