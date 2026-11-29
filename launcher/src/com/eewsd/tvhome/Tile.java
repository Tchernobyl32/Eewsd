package com.eewsd.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewOutlineProvider;

/**
 * A rounded 16:9 app tile. Draws the app's TV banner, or its icon centred on a
 * tinted card when there is no banner. Grows and lifts when focused.
 */
final class Tile extends View {

    private final Drawable art;
    private final boolean isBanner;
    private final String label;
    private final float radius;
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    Tile(Context ctx, Drawable banner, Drawable icon, String label) {
        super(ctx);
        this.isBanner = banner != null;
        this.art = banner != null ? banner : icon;
        this.label = label;
        float dp = ctx.getResources().getDisplayMetrics().density;
        radius = 10 * dp;
        cardPaint.setColor(Color.argb(190, 12, 12, 12));
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(2 * dp);
        ringPaint.setColor(Color.WHITE);
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(15 * dp);
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setTextAlign(Paint.Align.CENTER);

        setFocusable(true);
        setFocusableInTouchMode(true);
        setClickable(true);
        setContentDescription(label);
        setElevation(2 * dp);
        setClipToOutline(true);
        setOutlineProvider(new RoundOutline(radius));
        setOnFocusChangeListener((v, has) -> {
            v.animate().scaleX(has ? 1.12f : 1f).scaleY(has ? 1.12f : 1f)
                    .translationZ(has ? 18 * dp : 0).setDuration(150).start();
            v.invalidate();
        });
    }

    /** Named (not anonymous) class: build-tools 34 d8 crashes on anonymous classes from JDK 21 javac. */
    private static final class RoundOutline extends ViewOutlineProvider {
        private final float r;

        RoundOutline(float r) {
            this.r = r;
        }

        @Override
        public void getOutline(View v, Outline o) {
            o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r);
        }
    }

    String label() {
        return label;
    }

    /** Black and white when idle, full colour when focused. */
    private static final ColorMatrixColorFilter GREY;
    static {
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(0f);
        GREY = new ColorMatrixColorFilter(m);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (art != null) art.setColorFilter(isFocused() ? null : GREY);
        rect.set(0, 0, w, h);
        if (isBanner && art != null) {
            art.setBounds(0, 0, w, h);
            art.draw(c);
        } else {
            c.drawRoundRect(rect, radius, radius, cardPaint);
            int s = (int) (h * 0.46f);
            int left = (w - s) / 2, top = (int) (h * 0.14f);
            if (art != null) {
                art.setBounds(left, top, left + s, top + s);
                art.draw(c);
            }
            String t = label;
            float max = w * 0.9f;
            while (t.length() > 3 && textPaint.measureText(t) > max) {
                t = t.substring(0, t.length() - 2);
            }
            if (!t.equals(label)) t = t + "…";
            c.drawText(t, w / 2f, h * 0.86f, textPaint);
        }
        if (isFocused()) {
            float half = ringPaint.getStrokeWidth() / 2;
            rect.inset(half, half);
            c.drawRoundRect(rect, radius, radius, ringPaint);
        }
    }
}
