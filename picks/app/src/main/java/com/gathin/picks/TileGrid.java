package com.gathin.picks;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/** A fixed number of equal-width columns that wraps onto new lines; every tile in a line shares its height. */
final class TileGrid extends ViewGroup {
    private final int columns, gap;

    TileGrid(Context context, int columns, int gap) {
        super(context);
        this.columns = columns;
        this.gap = gap;
    }

    private int columnWidth(int total) { return (total - gap * (columns - 1)) / columns; }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int inner = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
        int cell = columnWidth(inner), y = getPaddingTop();
        for (int start = 0; start < getChildCount(); start += columns) {
            int end = Math.min(getChildCount(), start + columns), line = 0;
            for (int i = start; i < end; i++) {
                View child = getChildAt(i);
                child.measure(MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED);
                line = Math.max(line, child.getMeasuredHeight());
            }
            for (int i = start; i < end; i++) {
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(line, MeasureSpec.EXACTLY));
            }
            y += line + gap;
        }
        if (getChildCount() > 0) y -= gap;
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), y + getPaddingBottom());
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int inner = r - l - getPaddingLeft() - getPaddingRight();
        int cell = columnWidth(inner), y = getPaddingTop();
        for (int start = 0; start < getChildCount(); start += columns) {
            int end = Math.min(getChildCount(), start + columns), line = 0;
            for (int i = start; i < end; i++) {
                View child = getChildAt(i);
                int x = getPaddingLeft() + (i - start) * (cell + gap);
                child.layout(x, y, x + cell, y + child.getMeasuredHeight());
                line = Math.max(line, child.getMeasuredHeight());
            }
            y += line + gap;
        }
    }
}
