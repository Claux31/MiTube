package com.liskovsoft.smartyoutubetv2.mobile;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Arco rojo grueso que gira y se estira/encoge sin parar (estilo indicador circular de Material).
 * Se dibuja a mano con un solo ValueAnimator en vez del ProgressBar legacy, que en algunos móviles no animaba.
 * La animación solo corre mientras la vista está en pantalla y visible.
 */
public class UpdateSpinnerView extends View {
    private static final int COLOR = 0xFFE11D2A;
    private static final float MIN_SWEEP = 20f;
    private static final float MAX_SWEEP = 280f;
    private static final long PERIOD_MS = 1400;

    private final Paint mArc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTrack = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private ValueAnimator mAnimator;
    private float mStart;
    private float mSweep = MIN_SWEEP;

    public UpdateSpinnerView(Context context) {
        this(context, null);
    }

    public UpdateSpinnerView(Context context, AttributeSet attrs) {
        super(context, attrs);
        float stroke = 14 * getResources().getDisplayMetrics().density;
        for (Paint p : new Paint[]{mArc, mTrack}) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(stroke);
            p.setColor(COLOR);
        }
        mArc.setStrokeCap(Paint.Cap.ROUND);
        mTrack.setAlpha(40);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        float half = mArc.getStrokeWidth() / 2f;
        mRect.set(half, half, w - half, h - half);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawOval(mRect, mTrack);
        canvas.drawArc(mRect, mStart, mSweep, false, mArc);
    }

    private void startAnim() {
        if (mAnimator != null) {
            return;
        }
        mAnimator = ValueAnimator.ofFloat(0f, 1f);
        mAnimator.setDuration(PERIOD_MS);
        mAnimator.setInterpolator(new LinearInterpolator());
        mAnimator.setRepeatCount(ValueAnimator.INFINITE);
        mAnimator.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            // Giro continuo de 2 vueltas por ciclo; el barrido sube y baja (triángulo) para estirar y encoger
            float tri = t < 0.5f ? t * 2f : (1f - t) * 2f;
            mSweep = MIN_SWEEP + (MAX_SWEEP - MIN_SWEEP) * tri;
            mStart = (t * 720f) % 360f - 90f;
            invalidate();
        });
        mAnimator.start();
    }

    private void stopAnim() {
        if (mAnimator != null) {
            mAnimator.cancel();
            mAnimator = null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (getVisibility() == VISIBLE) {
            startAnim();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnim();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE && isAttachedToWindow()) {
            startAnim();
        } else {
            stopAnim();
        }
    }
}
