package org.hologram.messenger.adapter;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.LinearLayout;

/**
 * Vertical column that measures its first child (the message bubble) normally and then
 * constrains every following child (the inline bot keyboard) to exactly the bubble width.
 * This keeps inline keyboards attached to the bubble when a bot edits its message.
 */
public final class BubbleColumn extends LinearLayout {

    public BubbleColumn(Context context) {
        super(context);
        setOrientation(VERTICAL);
    }

    public BubbleColumn(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOrientation(VERTICAL);
    }

    public BubbleColumn(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        setOrientation(VERTICAL);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int count = getChildCount();
        if (count == 0) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }
        View bubble = getChildAt(0);
        measureChild(bubble, widthMeasureSpec, heightMeasureSpec);
        int width = bubble.getMeasuredWidth();
        int totalHeight = bubble.getMeasuredHeight();
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        if (width == 0 && widthMode != MeasureSpec.UNSPECIFIED && widthSize > 0) {
            width = Math.min(widthSize, getSuggestedMinimumWidth());
        }
        int childWidthSpec = MeasureSpec.makeMeasureSpec(Math.max(0, width), MeasureSpec.EXACTLY);
        for (int i = 1; i < count; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            int childHeightSpec = getChildMeasureSpec(heightMeasureSpec, 0, child.getLayoutParams().height);
            child.measure(childWidthSpec, childHeightSpec);
            totalHeight += child.getMeasuredHeight();
        }
        int finalWidth = Math.max(width, getSuggestedMinimumWidth());
        setMeasuredDimension(resolveSize(finalWidth, widthMeasureSpec), resolveSize(totalHeight, heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int count = getChildCount();
        int y = 0;
        for (int i = 0; i < count; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            int w = child.getMeasuredWidth();
            int h = child.getMeasuredHeight();
            child.layout(0, y, w, y + h);
            y += h;
        }
    }
}
