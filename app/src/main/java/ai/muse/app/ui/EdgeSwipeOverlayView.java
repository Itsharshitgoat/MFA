package ai.muse.app.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import ai.muse.app.R;

/**
 * Draws a smooth native edge-peek curve and chevron indicator while swiping left/right
 * to open or close Muse's side chats menu.
 */
public class EdgeSwipeOverlayView extends View {

    private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path curvePath = new Path();
    private final Path arrowPath = new Path();

    private final float density;
    private final float maxPeekWidthPx;
    private final float curveHeightPx;
    private final int museBlue;

    private LinearGradient leftScrimShader;
    private LinearGradient rightScrimShader;
    private float progress = 0f; // 0..1
    private boolean fromLeftEdge = true;
    private boolean readyToTrigger = false;
    private boolean darkTheme = false;

    public EdgeSwipeOverlayView(@NonNull Context context) {
        this(context, null);
    }

    public EdgeSwipeOverlayView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        density = context.getResources().getDisplayMetrics().density;
        maxPeekWidthPx = 44f * density;
        curveHeightPx = 156f * density;
        museBlue = ContextCompat.getColor(context, R.color.muse_blue);

        pillPaint.setStyle(Paint.Style.FILL);
        arrowPaint.setStyle(Paint.Style.STROKE);
        arrowPaint.setStrokeWidth(2.4f * density);
        arrowPaint.setStrokeCap(Paint.Cap.ROUND);
        arrowPaint.setStrokeJoin(Paint.Join.ROUND);
        setVisibility(GONE);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0) {
            float maxScrimW = w * 0.25f;
            leftScrimShader = new LinearGradient(
                    0f, 0f, maxScrimW, 0f, 0x26000000, 0x00000000, Shader.TileMode.CLAMP
            );
            rightScrimShader = new LinearGradient(
                    w, 0f, w - maxScrimW, 0f, 0x26000000, 0x00000000, Shader.TileMode.CLAMP
            );
        }
    }

    public void setDarkTheme(boolean dark) {
        darkTheme = dark;
        invalidate();
    }

    public void updateSwipe(float normalizedProgress, boolean leftEdge, boolean armed) {
        progress = Math.max(0f, Math.min(1f, normalizedProgress));
        fromLeftEdge = leftEdge;
        readyToTrigger = armed;
        if (progress > 0.01f) {
            if (getVisibility() != VISIBLE) {
                setVisibility(VISIBLE);
            }
            invalidate();
        } else {
            reset();
        }
    }

    public void reset() {
        progress = 0f;
        readyToTrigger = false;
        setVisibility(GONE);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (progress <= 0.01f) {
            return;
        }
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        // Subtle edge shadow scrim (allocation-free shader reuse)
        float scrimWidth = w * 0.25f * progress;
        scrimPaint.setAlpha(Math.round(255 * progress));
        if (fromLeftEdge && leftScrimShader != null) {
            scrimPaint.setShader(leftScrimShader);
            canvas.drawRect(0f, 0f, scrimWidth, h, scrimPaint);
        } else if (!fromLeftEdge && rightScrimShader != null) {
            scrimPaint.setShader(rightScrimShader);
            canvas.drawRect(w - scrimWidth, 0f, w, h, scrimPaint);
        }

        float peekW = maxPeekWidthPx * progress;
        float cy = h * 0.5f;
        float halfH = curveHeightPx * 0.5f;

        curvePath.reset();
        if (fromLeftEdge) {
            curvePath.moveTo(0f, cy - halfH);
            curvePath.cubicTo(
                    0f, cy - halfH * 0.55f,
                    peekW, cy - halfH * 0.42f,
                    peekW, cy
            );
            curvePath.cubicTo(
                    peekW, cy + halfH * 0.42f,
                    0f, cy + halfH * 0.55f,
                    0f, cy + halfH
            );
        } else {
            curvePath.moveTo(w, cy - halfH);
            curvePath.cubicTo(
                    w, cy - halfH * 0.55f,
                    w - peekW, cy - halfH * 0.42f,
                    w - peekW, cy
            );
            curvePath.cubicTo(
                    w - peekW, cy + halfH * 0.42f,
                    w, cy + halfH * 0.55f,
                    w, cy + halfH
            );
        }
        curvePath.close();

        if (readyToTrigger) {
            pillPaint.setColor(museBlue);
            pillPaint.setAlpha(Math.round(235 * progress));
            arrowPaint.setColor(0xFFFFFFFF);
        } else {
            pillPaint.setColor(darkTheme ? 0xFF232936 : 0xFF1F2430);
            pillPaint.setAlpha(Math.round(185 * progress));
            arrowPaint.setColor(0xFFFFFFFF);
        }
        canvas.drawPath(curvePath, pillPaint);

        if (progress > 0.25f) {
            float arrowSize = 6f * density * progress;
            float ax = fromLeftEdge ? (peekW * 0.44f) : (w - peekW * 0.44f);
            arrowPath.reset();
            if (fromLeftEdge) {
                arrowPath.moveTo(ax - arrowSize * 0.45f, cy - arrowSize);
                arrowPath.lineTo(ax + arrowSize * 0.55f, cy);
                arrowPath.lineTo(ax - arrowSize * 0.45f, cy + arrowSize);
            } else {
                arrowPath.moveTo(ax + arrowSize * 0.45f, cy - arrowSize);
                arrowPath.lineTo(ax - arrowSize * 0.55f, cy);
                arrowPath.lineTo(ax + arrowSize * 0.45f, cy + arrowSize);
            }
            arrowPaint.setAlpha(Math.round(255 * Math.min(1f, (progress - 0.2f) * 1.4f)));
            canvas.drawPath(arrowPath, arrowPaint);
        }
    }
}
