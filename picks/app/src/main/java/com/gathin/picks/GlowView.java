package com.gathin.picks;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.view.View;

/**
 * The launcher's ambient glow: one small white radial mask stretched over the view and tinted with the focused
 * service's colour, so changing colour never repaints a large gradient.
 */
final class GlowView extends View {
    private final Bitmap mask;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect source;
    private final RectF target = new RectF();
    private ValueAnimator animator;
    private int color;

    GlowView(Context context) {
        super(context);
        int w = 480, h = 270;
        mask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Paint shader = new Paint(Paint.ANTI_ALIAS_FLAG);
        shader.setShader(new RadialGradient(w * 0.74f, h * 0.18f, w * 0.78f,
            new int[]{0xB3FFFFFF, 0x4DFFFFFF, 0x00FFFFFF}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        new Canvas(mask).drawRect(0, 0, w, h, shader);
        source = new Rect(0, 0, w, h);
        setWillNotDraw(false);
    }

    void tintTo(int next) {
        if (animator != null) animator.cancel();
        if (color == 0 || !ValueAnimator.areAnimatorsEnabled()) { color = next; applyColor(); return; }
        // A rapid focus change continues from the colour actually on screen.
        animator = ValueAnimator.ofObject(new ArgbEvaluator(), color, next);
        animator.setDuration(450);
        animator.addUpdateListener(a -> { color = (int) a.getAnimatedValue(); applyColor(); });
        animator.start();
    }

    private void applyColor() {
        paint.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
        invalidate();
    }

    @Override protected void onDetachedFromWindow() {
        if (animator != null) animator.cancel();
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (color == 0) return;
        target.set(0, 0, getWidth(), getHeight());
        canvas.drawBitmap(mask, source, target, paint);
    }
}
