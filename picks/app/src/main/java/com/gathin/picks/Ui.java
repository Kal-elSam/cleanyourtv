package com.gathin.picks;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.widget.TextView;

/**
 * Shared look: the launcher's dark palette and Outfit font. Sizes are written for a 1440x810 unit screen (a 1080p
 * TV at tvdpi) and scale with the real display, so the layout does not depend on the TV's reported density.
 */
final class Ui {
    static final int BG = 0xFF060406, TILE = 0xFF1C1C1E, TILE_RAISED = 0xFF2C2C2E;
    // Near-white only: nothing gray over artwork, and body text never below 20 units.
    static final int TEXT = 0xFFFFFFFF, TEXT_DIM = 0xF0FFFFFF, TEXT_FAINT = 0xD9FFFFFF;
    static final int ACCENT = 0xFF1FA383;
    /** Focus border, at least 4 dp at any display size. */
    static final float FOCUS_BORDER = 5f;
    static final float MIN_TEXT = 20f;
    static final int GREEN = 0xFF34C759, AMBER = 0xFFFFB020;
    /** Calm focus scale; ViewPropertyAnimator and ValueAnimator both follow the system animator scale. */
    static final float FOCUS_SCALE = 1.06f;

    final Context context;
    final float unit;
    final Typeface regular, medium, light;

    Ui(Context context) {
        this.context = context;
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        unit = Math.min(metrics.widthPixels / 1440f, metrics.heightPixels / 810f);
        regular = context.getResources().getFont(R.font.outfit_regular);
        medium = context.getResources().getFont(R.font.outfit_medium);
        light = context.getResources().getFont(R.font.outfit_light);
    }

    int dp(float value) { return Math.round(value * unit); }

    TextView text(String value, float size, int color, Typeface face) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * unit);
        view.setTextColor(color);
        view.setTypeface(face);
        view.setIncludeFontPadding(false);
        return view;
    }

    GradientDrawable rounded(int fill, float radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    GradientDrawable rounded(int fill, float radius, int stroke, float strokeWidth) {
        GradientDrawable shape = rounded(fill, radius);
        shape.setStroke(dp(strokeWidth), stroke);
        return shape;
    }

    GradientDrawable dot(int color, float size) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(color);
        shape.setSize(dp(size), dp(size));
        return shape;
    }

    /** White glow under a focused view (API 28+ coloured shadow) by raising it; the border is drawn by the caller. */
    void prepareGlow(android.view.View view) {
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            view.setOutlineSpotShadowColor(0xFFFFFFFF);
            view.setOutlineAmbientShadowColor(0xFFFFFFFF);
        }
    }

    void focusMotion(android.view.View view, boolean focused, float scale) {
        view.animate().scaleX(focused ? scale : 1f).scaleY(focused ? scale : 1f)
            .translationZ(focused ? dp(12) : 0).setDuration(150).start();
    }

    static int darken(int color, float keep) {
        return Color.rgb(Math.round(Color.red(color) * keep), Math.round(Color.green(color) * keep), Math.round(Color.blue(color) * keep));
    }

    static int withAlpha(int color, int alpha) { return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color)); }
}
