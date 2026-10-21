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
    static final int TEXT = 0xFFFFFFFF, TEXT_DIM = 0xBFFFFFFF, TEXT_FAINT = 0x80FFFFFF;
    static final int GREEN = 0xFF34C759, AMBER = 0xFFFFB020;
    /** The launcher's tile focus scale is subtle; cards here are bigger so they use the spec's 1.08. */
    static final float FOCUS_SCALE = 1.08f;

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

    static int withAlpha(int color, int alpha) { return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color)); }
}
