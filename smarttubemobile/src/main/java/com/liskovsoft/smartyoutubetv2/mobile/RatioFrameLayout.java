package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.FrameLayout;

/**
 * FrameLayout que fija su alto a ancho*9/16 (miniatura de video).
 * Se resuelve en onMeasure, sin pasadas extra de layout.
 */
public class RatioFrameLayout extends FrameLayout {
    public RatioFrameLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        super.onMeasure(widthSpec,
                MeasureSpec.makeMeasureSpec(width * 9 / 16, MeasureSpec.EXACTLY));
    }
}
