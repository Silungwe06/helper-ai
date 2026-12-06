package com.silungwe.helperai.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.core.content.ContextCompat;

import com.silungwe.helperai.R;

/**
 * Circular animated indicator drawn behind the microphone button.
 * IDLE: soft breathing glow. LISTENING: pulse rings that react to voice volume.
 * THINKING: rotating arcs. SPEAKING: rippling concentric rings.
 */
public class ListeningIndicatorView extends View {

    public enum State { IDLE, LISTENING, THINKING, SPEAKING }

    private static final float TWO_PI = (float) (Math.PI * 2);

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();

    private final float density;
    private final int accent;
    private final int cyan;

    private State state = State.IDLE;
    private ValueAnimator animator;
    private float phase;
    private float level;
    private float smoothedLevel;

    public ListeningIndicatorView(Context context) {
        this(context, null);
    }

    public ListeningIndicatorView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ListeningIndicatorView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = context.getResources().getDisplayMetrics().density;
        accent = ContextCompat.getColor(context, R.color.accent_light);
        cyan = ContextCompat.getColor(context, R.color.cyan);

        fillPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(1.5f * density);
        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeWidth(3.5f * density);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setState(State newState) {
        if (newState == state) return;
        state = newState;
        if (state != State.LISTENING) {
            level = 0f;
            smoothedLevel = 0f;
        }
        invalidate();
    }

    /** Voice volume 0..1, only used while LISTENING. */
    public void setLevel(float value) {
        level = Math.max(0f, Math.min(1f, value));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startAnimator();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimator();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) startAnimator();
        else stopAnimator();
    }

    private void startAnimator() {
        if (animator == null) {
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(2400);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator a) {
                    phase = (float) a.getAnimatedValue();
                    smoothedLevel += (level - smoothedLevel) * 0.2f;
                    invalidate();
                }
            });
        }
        if (!animator.isStarted()) animator.start();
    }

    private void stopAnimator() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float core = 36f * density;
        float maxR = Math.min(getWidth(), getHeight()) / 2f - 2f * density;

        switch (state) {
            case LISTENING:
                drawListening(canvas, cx, cy, core, maxR);
                break;
            case THINKING:
                drawThinking(canvas, cx, cy, core);
                break;
            case SPEAKING:
                drawSpeaking(canvas, cx, cy, core);
                break;
            default:
                drawIdle(canvas, cx, cy, core);
        }
    }

    private void ring(Canvas canvas, float cx, float cy, float r, int color, int fillAlpha, int strokeAlpha) {
        if (fillAlpha > 0) {
            fillPaint.setColor(color);
            fillPaint.setAlpha(fillAlpha);
            canvas.drawCircle(cx, cy, r, fillPaint);
        }
        if (strokeAlpha > 0) {
            strokePaint.setColor(color);
            strokePaint.setAlpha(strokeAlpha);
            canvas.drawCircle(cx, cy, r, strokePaint);
        }
    }

    private void drawIdle(Canvas canvas, float cx, float cy, float core) {
        float breathe = 0.5f + 0.5f * (float) Math.sin(phase * TWO_PI);
        ring(canvas, cx, cy, core + (8f + 5f * breathe) * density, accent, 28, 70);
    }

    private void drawListening(Canvas canvas, float cx, float cy, float core, float maxR) {
        float reach = 0.55f + 0.45f * smoothedLevel;
        for (int i = 0; i < 3; i++) {
            float p = (phase + i / 3f) % 1f;
            float r = core + (maxR - core) * p * reach;
            float fade = 1f - p;
            ring(canvas, cx, cy, r, accent, (int) (70 * fade * (0.5f + 0.5f * smoothedLevel)), (int) (170 * fade));
        }
        ring(canvas, cx, cy, core + (6f + 12f * smoothedLevel) * density, cyan, 30, 120);
    }

    private void drawThinking(Canvas canvas, float cx, float cy, float core) {
        float r = core + 9f * density;
        ring(canvas, cx, cy, r, accent, 0, 50);
        arcRect.set(cx - r, cy - r, cx + r, cy + r);
        float angle = phase * 720f;
        arcPaint.setColor(accent);
        arcPaint.setAlpha(255);
        canvas.drawArc(arcRect, angle, 110f, false, arcPaint);
        arcPaint.setColor(cyan);
        arcPaint.setAlpha(170);
        canvas.drawArc(arcRect, angle + 180f, 60f, false, arcPaint);
    }

    private void drawSpeaking(Canvas canvas, float cx, float cy, float core) {
        for (int i = 0; i < 3; i++) {
            float wave = (float) Math.sin(phase * TWO_PI * 2f + i * 1.3f);
            float r = core + (9f + i * 10f + 5f * wave) * density;
            ring(canvas, cx, cy, r, accent, 34 - i * 8, 190 - i * 50);
        }
    }
}
