package com.gathin.picks;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** A rounded placeholder with a light sweep, shown while a row loads. Animates only while attached. */
final class ShimmerView extends View {
    private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG), sweep = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Matrix matrix = new Matrix();
    private final float radius;
    private LinearGradient gradient;
    private ValueAnimator animator;
    private float phase;

    ShimmerView(Context context, float radius) {
        super(context);
        this.radius = radius;
        base.setColor(Ui.TILE);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        gradient = new LinearGradient(0, 0, Math.max(1, w), 0, new int[]{0x00FFFFFF, 0x22FFFFFF, 0x00FFFFFF},
            new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        sweep.setShader(gradient);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(1300);
        animator.setInterpolator(new LinearInterpolator());
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.addUpdateListener(a -> { phase = (float) a.getAnimatedValue(); invalidate(); });
        animator.start();
    }

    @Override protected void onDetachedFromWindow() {
        if (animator != null) animator.cancel();
        animator = null;
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        rect.set(0, 0, getWidth(), getHeight());
        canvas.drawRoundRect(rect, radius, radius, base);
        if (gradient == null) return;
        matrix.setTranslate((phase * 2f - 1f) * getWidth(), 0);
        gradient.setLocalMatrix(matrix);
        canvas.drawRoundRect(rect, radius, radius, sweep);
    }
}
