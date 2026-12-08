package ai.muse.app.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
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
    private static final long EXIT_DURATION_MS = 320L;

    private final AuraCanvasView auraCanvas;
    private final ImageView logoView;
    private final TextView creditView;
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

        float density = getResources().getDisplayMetrics().density;
        int logoPx = Math.round(124f * density);
        logoView = new ImageView(context);
        logoView.setImageResource(R.mipmap.ic_launcher_foreground);
        logoView.setContentDescription(context.getString(R.string.app_name));
        addView(logoView, new LayoutParams(logoPx, logoPx, Gravity.CENTER));

        creditView = new TextView(context);
        creditView.setText(R.string.splash_footer_credit);
        creditView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        creditView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        creditView.setLetterSpacing(0.015f);
        creditView.setGravity(Gravity.CENTER);
        int horizPadPx = Math.round(24f * density);
        creditView.setPadding(horizPadPx, 0, horizPadPx, 0);
        LayoutParams creditLp = new LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL
        );
        creditLp.bottomMargin = Math.round(28f * density);
        addView(creditView, creditLp);

        applyDarkTheme(false);
    }

    public void applyDarkTheme(boolean dark) {
        int bg = ContextCompat.getColor(
                getContext(),
                dark ? R.color.surface_dark : R.color.surface_background
        );
        setBackgroundColor(bg);
        auraCanvas.setDarkTheme(dark);
        creditView.setTextColor(ContextCompat.getColor(
                getContext(),
                dark ? R.color.splash_credit_dark : R.color.splash_credit_light
        ));
    }

    public void startAnimation() {
        isDismissing = false;
        setVisibility(VISIBLE);
        setAlpha(1f);
        setScaleX(1f);
        setScaleY(1f);
        PathInterpolator easeOut = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
        logoView.animate().cancel();
        logoView.setScaleX(0.86f);
        logoView.setScaleY(0.86f);
        logoView.setAlpha(0f);
        logoView.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(320L)
                .setInterpolator(new OvershootInterpolator(1.1f))
                .withLayer()
                .start();

        creditView.animate().cancel();
        creditView.setAlpha(0f);
        creditView.setTranslationY(10f * getResources().getDisplayMetrics().density);
        creditView.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(60L)
                .setDuration(300L)
                .setInterpolator(easeOut)
                .withLayer()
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
        PathInterpolator exitEase = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
        logoView.animate()
                .scaleX(1.10f)
                .scaleY(1.10f)
                .alpha(0f)
                .setDuration(EXIT_DURATION_MS)
                .setInterpolator(exitEase)
                .withLayer()
                .start();

        creditView.animate()
                .alpha(0f)
                .translationY(-4f * getResources().getDisplayMetrics().density)
                .setDuration(200L)
                .setInterpolator(exitEase)
                .withLayer()
                .start();

        animate()
                .alpha(0f)
                .scaleX(1.03f)
                .scaleY(1.03f)
                .setDuration(EXIT_DURATION_MS)
                .setInterpolator(exitEase)
                .withLayer()
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        setVisibility(GONE);
                        setScaleX(1f);
                        setScaleY(1f);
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
        animate().cancel();
        logoView.animate().cancel();
        creditView.animate().cancel();
        if (loopAnimator != null) {
            loopAnimator.cancel();
            loopAnimator = null;
        }
        super.onDetachedFromWindow();
    }

    private static final class AuraCanvasView extends View {

        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;
        private float phase = 0f;
        private boolean darkTheme = false;

        AuraCanvasView(Context context) {
            super(context);
            density = context.getResources().getDisplayMetrics().density;
            int museBlue = ContextCompat.getColor(context, R.color.muse_blue);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(2f * density);
            ringPaint.setColor(museBlue);
            glowPaint.setStyle(Paint.Style.FILL);
            glowPaint.setColor(museBlue);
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
            float wave = 0.5f + 0.5f * (float) Math.sin(phase * Math.PI * 2.0);
            glowPaint.setAlpha(Math.round((darkTheme ? 20 : 12) * (0.6f + 0.4f * wave)));
            canvas.drawCircle(cx, cy, (56f + 8f * wave) * density, glowPaint);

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
