package ai.muse.app.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import ai.muse.app.R;

/**
 * Animated cold-start Muse splash view displaying pulsing Muse-blue aura rings and a breathing
 * animated Muse icon while content hydrates underneath.
 */
public class LaunchSplashView extends FrameLayout {

    private static final long LOOP_DURATION_MS = 1800L;
    private static final long EXIT_DURATION_MS = 260L;

    private final AuraCanvasView auraCanvas;
    private final ImageView logoView;
    private ValueAnimator loopAnimator;
    private boolean isDismissing = false;

    public LaunchSplashView(@NonNull Context context) {
        this(context, null);
    }

    public LaunchSplashView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setClickable(true);
        setFocusable(true);

        auraCanvas = new AuraCanvasView(context);
        addView(auraCanvas, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        int logoPx = Math.round(124f * getResources().getDisplayMetrics().density);
        logoView = new ImageView(context);
        logoView.setImageResource(R.mipmap.ic_launcher_foreground);
        logoView.setContentDescription(context.getString(R.string.app_name));
        addView(logoView, new LayoutParams(logoPx, logoPx, Gravity.CENTER));

        applyDarkTheme(false);
    }

    public void applyDarkTheme(boolean dark) {
        int bg = ContextCompat.getColor(
                getContext(),
                dark ? R.color.surface_dark : R.color.surface_background
        );
        setBackgroundColor(bg);
        auraCanvas.setDarkTheme(dark);
    }

    public void startAnimation() {
        isDismissing = false;
        setVisibility(VISIBLE);
        setAlpha(1f);
        logoView.setScaleX(0.92f);
        logoView.setScaleY(0.92f);
        logoView.setAlpha(0f);
        logoView.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(260L)
                .setInterpolator(new PathInterpolator(0.4f, 0f, 0.2f, 1f))
                .start();

        if (loopAnimator != null) {
            loopAnimator.cancel();
        }
        loopAnimator = ValueAnimator.ofFloat(0f, 1f);
        loopAnimator.setDuration(LOOP_DURATION_MS);
        loopAnimator.setRepeatCount(ValueAnimator.INFINITE);
        loopAnimator.setInterpolator(new LinearInterpolator());
        loopAnimator.addUpdateListener(anim -> {
            float t = (float) anim.getAnimatedValue();
            double rad = t * Math.PI * 2.0;
            float breath = 1f + 0.045f * (float) Math.sin(rad);
            float floatY = -3.5f * getResources().getDisplayMetrics().density * (float) Math.sin(rad);
            logoView.setScaleX(breath);
            logoView.setScaleY(breath);
            logoView.setTranslationY(floatY);
            auraCanvas.setPhase(t);
        });
        loopAnimator.start();
    }

    public void dismissAnimated(@Nullable Runnable onDone) {
        if (isDismissing || getVisibility() != VISIBLE) {
            if (onDone != null) {
                onDone.run();
            }
            return;
        }
        isDismissing = true;
        if (loopAnimator != null) {
            loopAnimator.cancel();
            loopAnimator = null;
        }
        logoView.animate()
                .scaleX(1.14f)
                .scaleY(1.14f)
                .setDuration(EXIT_DURATION_MS)
                .setInterpolator(new PathInterpolator(0.4f, 0f, 0.2f, 1f))
                .start();

        animate()
                .alpha(0f)
                .setDuration(EXIT_DURATION_MS)
                .setInterpolator(new AccelerateDecelerateInterpolator())
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        setVisibility(GONE);
                        animate().setListener(null);
                        if (onDone != null) {
                            onDone.run();
                        }
                    }
                })
                .start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (loopAnimator != null) {
            loopAnimator.cancel();
            loopAnimator = null;
        }
        super.onDetachedFromWindow();
    }

    private static final class AuraCanvasView extends View {

        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;
        private float phase = 0f;
        private boolean darkTheme = false;

        AuraCanvasView(Context context) {
            super(context);
            density = context.getResources().getDisplayMetrics().density;
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(2f * density);
            ringPaint.setColor(ContextCompat.getColor(context, R.color.muse_blue));
        }

        void setDarkTheme(boolean dark) {
            darkTheme = dark;
            invalidate();
        }

        void setPhase(float p) {
            phase = p;
            invalidate();
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }

            float cx = w * 0.5f;
            float cy = h * 0.5f;

            drawPulseRing(canvas, cx, cy, phase);
            drawPulseRing(canvas, cx, cy, (phase + 0.5f) % 1f);
        }

        private void drawPulseRing(Canvas canvas, float cx, float cy, float p) {
            float minR = 46f * density;
            float maxR = 104f * density;
            float radius = minR + (maxR - minR) * p;
            int maxAlpha = darkTheme ? 72 : 52;
            int alpha = Math.round(maxAlpha * (1f - p) * (1f - p));
            ringPaint.setAlpha(alpha);
            canvas.drawCircle(cx, cy, radius, ringPaint);
        }
    }
}
