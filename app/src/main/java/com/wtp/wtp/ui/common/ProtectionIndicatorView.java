package com.wtp.wtp.ui.common;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;

import androidx.annotation.Nullable;

/**
 * Clean circular status ring surrounding the Protection ON/OFF toggle button.
 * Uses calm soft-blue/emerald/amber styling without neon or radar effects.
 */
public class ProtectionIndicatorView extends View {

    public enum IndicatorMode {
        OFF,
        MONITORING,
        UNATTENDED,
        PENDING_VERIFICATION
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activeRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF ringRect = new RectF();

    private IndicatorMode mode = IndicatorMode.OFF;
    private float pulsePhase = 0f;
    private ValueAnimator pulseAnimator;

    public ProtectionIndicatorView(Context context) {
        super(context);
        init();
    }

    public ProtectionIndicatorView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public ProtectionIndicatorView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(dp(3.0f));
        trackPaint.setColor(0x3D93C5FD);

        activeRingPaint.setStyle(Paint.Style.STROKE);
        activeRingPaint.setStrokeCap(Paint.Cap.ROUND);
        activeRingPaint.setStrokeWidth(dp(4.0f));

        haloPaint.setStyle(Paint.Style.FILL);
        updateModeColors();
    }

    public void setMode(IndicatorMode newMode) {
        if (this.mode == newMode) {
            return;
        }
        this.mode = newMode;
        updateModeColors();
        if (newMode == IndicatorMode.OFF) {
            stopAnimation();
        } else {
            startAnimation();
        }
        invalidate();
    }

    private void updateModeColors() {
        if (mode == IndicatorMode.UNATTENDED) {
            activeRingPaint.setColor(0xFF34D399);
            haloPaint.setColor(0x2234D399);
        } else if (mode == IndicatorMode.PENDING_VERIFICATION) {
            activeRingPaint.setColor(0xFFFBBF24);
            haloPaint.setColor(0x28FBBF24);
        } else if (mode == IndicatorMode.MONITORING) {
            activeRingPaint.setColor(0xFF60A5FA);
            haloPaint.setColor(0x2460A5FA);
        } else {
            activeRingPaint.setColor(0x6693C5FD);
            haloPaint.setColor(0x00000000);
        }
    }

    private void startAnimation() {
        if (pulseAnimator != null && pulseAnimator.isRunning()) {
            return;
        }
        pulseAnimator = ValueAnimator.ofFloat(0f, 1f);
        pulseAnimator.setDuration(2200L);
        pulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
        pulseAnimator.setRepeatMode(ValueAnimator.REVERSE);
        pulseAnimator.setInterpolator(new AccelerateDecelerateInterpolator());
        pulseAnimator.addUpdateListener(anim -> {
            pulsePhase = (float) anim.getAnimatedValue();
            invalidate();
        });
        pulseAnimator.start();
    }

    private void stopAnimation() {
        if (pulseAnimator != null) {
            pulseAnimator.cancel();
            pulseAnimator = null;
        }
        pulsePhase = 0f;
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (mode != IndicatorMode.OFF) {
            startAnimation();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimation();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        float cx = w / 2f;
        float cy = h / 2f;
        float baseRadius = Math.min(w, h) / 2f - dp(12f);

        if (mode != IndicatorMode.OFF) {
            float haloR = baseRadius + dp(4f) * pulsePhase;
            int alpha = Math.round(18 + 16 * (1f - pulsePhase));
            haloPaint.setAlpha(alpha);
            canvas.drawCircle(cx, cy, haloR, haloPaint);
        }

        canvas.drawCircle(cx, cy, baseRadius, trackPaint);

        if (mode != IndicatorMode.OFF) {
            ringRect.set(cx - baseRadius, cy - baseRadius, cx + baseRadius, cy + baseRadius);
            activeRingPaint.setAlpha(Math.round(215 + 40 * pulsePhase));
            canvas.drawArc(ringRect, -90f, 360f, false, activeRingPaint);
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
