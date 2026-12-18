package com.wtp.wtp.ui.splash;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.Nullable;

/**
 * Clean, minimal animated shield emblem shown on the launch splash screen.
 * Keeps the existing startEyeOpenAnimation API for compatibility.
 */
public class CyberEyeSplashView extends View {

    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shieldFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shieldStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint checkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path shieldPath = new Path();
    private final Path checkPath = new Path();
    private final Path checkSegmentPath = new Path();
    private final PathMeasure checkMeasure = new PathMeasure();

    private float progress = 1f;
    private ValueAnimator revealAnimator;

    public CyberEyeSplashView(Context context) {
        super(context);
        init();
    }

    public CyberEyeSplashView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public CyberEyeSplashView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        haloPaint.setStyle(Paint.Style.FILL);
        haloPaint.setColor(0x22FFFFFF);

        shieldFillPaint.setStyle(Paint.Style.FILL);
        shieldFillPaint.setColor(0xFFFFFFFF);

        shieldStrokePaint.setStyle(Paint.Style.STROKE);
        shieldStrokePaint.setStrokeWidth(dp(2.5f));
        shieldStrokePaint.setStrokeJoin(Paint.Join.ROUND);
        shieldStrokePaint.setColor(0xFF93C5FD);

        checkPaint.setStyle(Paint.Style.STROKE);
        checkPaint.setStrokeCap(Paint.Cap.ROUND);
        checkPaint.setStrokeJoin(Paint.Join.ROUND);
        checkPaint.setStrokeWidth(dp(4.2f));
        checkPaint.setColor(0xFF153466);
    }

    public void startEyeOpenAnimation(long durationMs) {
        if (revealAnimator != null) {
            revealAnimator.cancel();
        }
        progress = 0f;
        revealAnimator = ValueAnimator.ofFloat(0f, 1f);
        revealAnimator.setDuration(durationMs);
        revealAnimator.setInterpolator(new DecelerateInterpolator(1.6f));
        revealAnimator.addUpdateListener(anim -> {
            progress = (float) anim.getAnimatedValue();
            invalidate();
        });
        revealAnimator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (revealAnimator != null) {
            revealAnimator.cancel();
            revealAnimator = null;
        }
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
        float scale = 0.84f + 0.16f * progress;
        int alpha = Math.max(0, Math.min(255, Math.round(255 * Math.min(1f, progress * 1.4f))));

        float haloR = Math.min(w, h) * 0.42f * scale;
        haloPaint.setAlpha(alpha);
        canvas.drawCircle(cx, cy, haloR, haloPaint);

        float shieldW = dp(56f) * scale;
        float shieldH = dp(66f) * scale;
        float top = cy - shieldH * 0.52f;
        float bottom = cy + shieldH * 0.48f;
        float midY = cy - shieldH * 0.04f;

        shieldPath.reset();
        shieldPath.moveTo(cx, top);
        shieldPath.lineTo(cx + shieldW * 0.5f, top + shieldH * 0.18f);
        shieldPath.lineTo(cx + shieldW * 0.5f, midY);
        shieldPath.cubicTo(
                cx + shieldW * 0.5f, cy + shieldH * 0.28f,
                cx + shieldW * 0.22f, bottom - shieldH * 0.08f,
                cx, bottom
        );
        shieldPath.cubicTo(
                cx - shieldW * 0.22f, bottom - shieldH * 0.08f,
                cx - shieldW * 0.5f, cy + shieldH * 0.28f,
                cx - shieldW * 0.5f, midY
        );
        shieldPath.lineTo(cx - shieldW * 0.5f, top + shieldH * 0.18f);
        shieldPath.close();

        shieldFillPaint.setAlpha(alpha);
        shieldStrokePaint.setAlpha(alpha);
        canvas.drawPath(shieldPath, shieldFillPaint);
        canvas.drawPath(shieldPath, shieldStrokePaint);

        checkPath.reset();
        checkPath.moveTo(cx - shieldW * 0.20f, cy + dp(1f));
        checkPath.lineTo(cx - shieldW * 0.04f, cy + shieldH * 0.14f);
        checkPath.lineTo(cx + shieldW * 0.22f, cy - shieldH * 0.14f);

        float checkFraction = Math.max(0f, Math.min(1f, (progress - 0.25f) / 0.65f));
        if (checkFraction > 0f) {
            checkMeasure.setPath(checkPath, false);
            checkSegmentPath.reset();
            checkMeasure.getSegment(0f, checkMeasure.getLength() * checkFraction, checkSegmentPath, true);
            checkPaint.setAlpha(alpha);
            canvas.drawPath(checkSegmentPath, checkPaint);
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
