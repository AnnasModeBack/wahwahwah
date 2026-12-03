package com.annas.stealth;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.util.AttributeSet;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;

public class RunningBorderView extends FrameLayout {

    private final Paint baseBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint runningBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rectF = new RectF();
    private final Matrix shaderMatrix = new Matrix();
    private float angle = 0f;
    private float cornerRadiusDp = 18f;
    private ValueAnimator animator;

    public RunningBorderView(Context context) {
        super(context);
        init();
    }

    public RunningBorderView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public RunningBorderView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    public void setCornerRadiusDp(float dp) {
        this.cornerRadiusDp = dp;
        invalidate();
    }

    private void init() {
        setWillNotDraw(false);
        float density = getResources().getDisplayMetrics().density;

        baseBorderPaint.setStyle(Paint.Style.STROKE);
        baseBorderPaint.setStrokeWidth(1.1f * density);
        baseBorderPaint.setColor(Color.parseColor("#E2E8F0"));

        runningBorderPaint.setStyle(Paint.Style.STROKE);
        runningBorderPaint.setStrokeWidth(2.0f * density);
        runningBorderPaint.setStrokeCap(Paint.Cap.ROUND);

        animator = ValueAnimator.ofFloat(0f, 360f);
        animator.setDuration(3200);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(anim -> {
            angle = (float) anim.getAnimatedValue();
            invalidate();
        });
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (animator != null && !animator.isRunning()) {
            animator.start();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float density = getResources().getDisplayMetrics().density;
        float pad = 1.1f * density;
        rectF.set(pad, pad, w - pad, h - pad);

        float radius = (cornerRadiusDp < 0)
                ? (Math.min(w, h) / 2f)
                : (cornerRadiusDp * density);

        canvas.drawRoundRect(rectF, radius, radius, baseBorderPaint);

        int[] colors = new int[]{
                Color.parseColor("#00A7F3D0"),
                Color.parseColor("#6610B981"),
                Color.parseColor("#FF059669"),
                Color.parseColor("#6610B981"),
                Color.parseColor("#00A7F3D0")
        };
        float[] positions = new float[]{0f, 0.35f, 0.5f, 0.65f, 1f};

        SweepGradient sweep = new SweepGradient(w / 2f, h / 2f, colors, positions);
        shaderMatrix.reset();
        shaderMatrix.postRotate(angle, w / 2f, h / 2f);
        sweep.setLocalMatrix(shaderMatrix);
        runningBorderPaint.setShader(sweep);

        canvas.drawRoundRect(rectF, radius, radius, runningBorderPaint);
    }
}
