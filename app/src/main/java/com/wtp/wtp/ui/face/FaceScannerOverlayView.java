package com.wtp.wtp.ui.face;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.wtp.wtp.R;

/**
 * Clean camera framing overlay drawing a soft translucent scrim and rounded guide frame
 * inside the camera preview card.
 */
public class FaceScannerOverlayView extends View {

    public enum ScanState {
        SCANNING,
        VERIFIED,
        UNKNOWN
    }

    private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path scrimPath = new Path();
    private final RectF frameRect = new RectF();

    private ScanState scanState = ScanState.SCANNING;

    public FaceScannerOverlayView(Context context) {
        super(context);
        init(context);
    }

    public FaceScannerOverlayView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public FaceScannerOverlayView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        scrimPaint.setColor(0x550F172A);
        scrimPaint.setStyle(Paint.Style.FILL);

        framePaint.setStyle(Paint.Style.STROKE);
        framePaint.setStrokeWidth(dp(3.0f));
        framePaint.setColor(ContextCompat.getColor(context, R.color.cyber_blue));
    }

    public void setScanState(ScanState state) {
        this.scanState = state;
        int colorRes;
        if (state == ScanState.VERIFIED) {
            colorRes = R.color.cyber_green;
        } else if (state == ScanState.UNKNOWN) {
            colorRes = R.color.cyber_error;
        } else {
            colorRes = R.color.cyber_blue;
        }
        framePaint.setColor(ContextCompat.getColor(getContext(), colorRes));
        invalidate();
    }

    public void startBeam() {
        invalidate();
    }

    public void stopBeam() {
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        float boxWidth = w * 0.72f;
        float boxHeight = h * 0.74f;
        float left = (w - boxWidth) / 2f;
        float top = (h - boxHeight) / 2f;
        frameRect.set(left, top, left + boxWidth, top + boxHeight);

        float radius = dp(24f);
        scrimPath.reset();
        scrimPath.addRect(0, 0, w, h, Path.Direction.CW);
        scrimPath.addRoundRect(frameRect, radius, radius, Path.Direction.CCW);
        canvas.drawPath(scrimPath, scrimPaint);

        canvas.drawRoundRect(frameRect, radius, radius, framePaint);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
