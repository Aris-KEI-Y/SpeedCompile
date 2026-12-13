package com.watch.speedcompile;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;

/**
 * 圆屏自适应纵向布局：按圆形几何为每个子视图计算其所在高度带的可用宽度，
 * 并将子视图水平居中，避免内容被圆形表盘裁切。
 */
public class RoundLinearLayout extends LinearLayout {

    private final int safetyPx;
    private final int minWPx;

    /** 表冠滚动接管：在视图树最外层先吃掉 ACTION_SCROLL，避免被子视图按光标位置截走 */
    public interface CrownSink {
        boolean onCrownScroll(MotionEvent ev);
    }

    private CrownSink crownSink;

    public void setCrownSink(CrownSink s) {
        crownSink = s;
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (crownSink != null && ev.getActionMasked() == MotionEvent.ACTION_SCROLL
                && crownSink.onCrownScroll(ev)) {
            return true;
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    public RoundLinearLayout(Context context) {
        super(context);
        setOrientation(VERTICAL);
        float d = context.getResources().getDisplayMetrics().density;
        safetyPx = (int) (4 * d);
        minWPx = (int) (56 * d);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        int W = getMeasuredWidth();
        int H = getMeasuredHeight();
        float R = Math.min(W, H) / 2f;
        float cy = H / 2f;

        float y = getPaddingTop();
        for (int i = 0; i < getChildCount(); i++) {
            View ch = getChildAt(i);
            if (ch.getVisibility() == GONE) continue;
            LayoutParams lp = (LayoutParams) ch.getLayoutParams();
            y += lp.topMargin;
            int h = ch.getMeasuredHeight();
            float dy = Math.max(Math.abs(y - cy), Math.abs(y + h - cy));
            float half = dy >= R ? 0f : (float) Math.sqrt(R * R - dy * dy);
            int avail = (int) (2 * half) - safetyPx;
            if (avail < minWPx) avail = minWPx;
            if (avail > W) avail = W;
            ch.measure(
                    MeasureSpec.makeMeasureSpec(avail, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            y += h + lp.bottomMargin;
        }
        setMeasuredDimension(W, H);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int W = getWidth();
        float y = getPaddingTop();
        for (int i = 0; i < getChildCount(); i++) {
            View ch = getChildAt(i);
            if (ch.getVisibility() == GONE) continue;
            LayoutParams lp = (LayoutParams) ch.getLayoutParams();
            y += lp.topMargin;
            int w = ch.getMeasuredWidth();
            int h = ch.getMeasuredHeight();
            int left = (W - w) / 2;
            ch.layout(left, (int) y, left + w, (int) y + h);
            y += h + lp.bottomMargin;
        }
    }
}