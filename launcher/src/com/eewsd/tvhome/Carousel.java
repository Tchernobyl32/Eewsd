package com.eewsd.tvhome;

import android.animation.ValueAnimator;
import android.content.Context;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import java.util.List;

/**
 * Dock as a wheel: the tiles sit evenly around a circle whose centre is below the screen,
 * so only the top half shows. Left/Right turn the wheel; it loops forever, and tiles go
 * round the hidden lower half to come back on the other side. The selected tile sits at
 * the top, upright and full size; the others tilt along the rim, shrink and fade.
 * The carousel takes the D-pad itself (its tiles are not focusable): OK opens, hold OK
 * or press Menu for the tile's options.
 */
final class Carousel extends FrameLayout {

    interface Listener {
        void onSelected(int index);
    }

    private final int tileW, tileH;
    /** 1 = round wheel; smaller = flatter arc with less tilt. */
    private static final float FLATNESS = 0.45f;
    private final int topFromBottom;   // distance from the view's bottom to the top tile's top edge
    private final ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
    private float pos;      // animated position, in tiles
    private int index;      // target tile
    private Listener listener;

    Carousel(Context ctx, int tileWidthPx, int tileHeightPx, int topFromBottomPx) {
        super(ctx);
        tileW = tileWidthPx;
        tileH = tileHeightPx;
        topFromBottom = topFromBottomPx;
        setFocusable(true);
        setFocusableInTouchMode(true);
        setClipChildren(false);
        setClipToPadding(false);
        anim.setInterpolator(new DecelerateInterpolator(2f));
        anim.setDuration(320);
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

    /** Tiles should already be repeated enough to fill the wheel (see HomeActivity). */
    void setItems(List<View> tiles, int keepIndex) {
        anim.cancel();
        removeAllViews();
        for (View t : tiles) {
            t.setFocusable(false);
            addView(t, new LayoutParams(tileW, tileH));
        }
        index = tiles.isEmpty() ? 0 : mod(keepIndex, tiles.size());
        pos = index;
        markSelected();
        requestLayout();
        post(this::place);
        if (listener != null && !tiles.isEmpty()) listener.onSelected(index);
    }

    /** Turns the wheel one step (delta = -1 or +1). Loops forever. */
    private void step(int delta) {
        int n = getChildCount();
        if (n < 2) return;
        index = mod(index + delta, n);
        markSelected();
        if (listener != null) listener.onSelected(index);
        // Animate from where the wheel is now to the nearest copy of the target position.
        final float from = pos;
        float t = index;
        while (t - from > n / 2f) t -= n;
        while (from - t > n / 2f) t += n;
        final float to = t;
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

    /** Places every tile on the wheel for the current (animated) position. */
    private void place() {
        int n = getChildCount();
        if (n == 0 || getWidth() == 0) return;
        double stepRad = 2 * Math.PI / n;
        // Radius: wide enough that neighbours don't touch, and at least a third of the screen.
        float r = (float) Math.max(1.15 * tileW / stepRad, getWidth() * 0.40);
        float cx = getWidth() / 2f;
        float topY = getHeight() - topFromBottom + tileH / 2f;  // centre of the top tile
        float flat = FLATNESS;
        for (int i = 0; i < n; i++) {
            View c = getChildAt(i);
            float d = i - pos;
            d -= n * (float) Math.floor(d / n + 0.5f);          // wrap to [-n/2, n/2)
            double th = d * stepRad;                            // 0 = top of the wheel
            double cos = Math.cos(th);
            float x = cx + (float) (r * Math.sin(th));
            // Flattened circle (ellipse): tiles drop and tilt less than on a round wheel.
            float y = topY + flat * (float) (r * (1 - cos));
            float ad = Math.abs(d);
            float scale = 1f - 0.14f * Math.min(ad, 1f) - 0.08f * clamp(ad - 1f) - 0.06f * clamp(ad - 2f);
            c.setPivotX(tileW / 2f);
            c.setPivotY(tileH / 2f);
            c.setScaleX(scale);
            c.setScaleY(scale);
            c.setRotation((float) Math.toDegrees(Math.atan2(flat * Math.sin(th), cos)));
            c.setTranslationX(x - tileW / 2f);
            c.setTranslationY(y - tileH / 2f);
            // Lower half of the wheel is never seen: fade out before the tiles get there.
            c.setAlpha((float) clamp((float) ((cos - 0.05) / 0.45)));
            c.setVisibility(cos > 0.05 ? VISIBLE : INVISIBLE);
            c.setTranslationZ(Math.abs(d) < 0.5f ? 12f : 0f);
        }
    }

    private static int mod(int a, int n) {
        return ((a % n) + n) % n;
    }

    private static float clamp(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent e) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                step(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                step(1);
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
