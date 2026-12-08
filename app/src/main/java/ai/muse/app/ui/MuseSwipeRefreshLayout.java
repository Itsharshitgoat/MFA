package ai.muse.app.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

/**
 * Coordinates top-only pull-to-refresh alongside natural left/right thumb swipe gestures
 * to open and close Muse's side chats drawer smoothly without breaking web scrolling.
 */
public class MuseSwipeRefreshLayout extends SwipeRefreshLayout {

    public interface HorizontalSwipeListener {
        boolean canStartHorizontalSwipe(boolean rightward);

        void onHorizontalSwipeProgress(float progress, boolean rightward, boolean armed);

        void onHorizontalSwipeEnded(boolean triggered, boolean rightward);
    }

    private static final int MAX_TOP_ZONE_DP = 110;
    private static final float MAX_TOP_ZONE_RATIO = 0.16f;
    private static final int TRIGGER_DISTANCE_DP = 128;
    private static final int HORIZONTAL_SLOP_DP = 18;
    private static final int HORIZONTAL_TRIGGER_DP = 68;
    private static final float FLING_VELOCITY_PX_PER_SEC = 700f;

    private final int maxTopZonePx;
    private final int horizontalSlopPx;
    private final int horizontalTriggerPx;

    private HorizontalSwipeListener horizontalListener;
    private VelocityTracker velocityTracker;

    private float downX;
    private float downY;
    private int activePointerId = MotionEvent.INVALID_POINTER_ID;
    private boolean allowPullForGesture = false;
    private boolean horizontalTracking = false;
    private boolean horizontalBlocked = false;
    private boolean hapticFiredForArm = false;

    public MuseSwipeRefreshLayout(@NonNull Context context) {
        this(context, null);
    }

    public MuseSwipeRefreshLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        float density = context.getResources().getDisplayMetrics().density;
        maxTopZonePx = Math.round(MAX_TOP_ZONE_DP * density);
        horizontalSlopPx = Math.round(HORIZONTAL_SLOP_DP * density);
        horizontalTriggerPx = Math.round(HORIZONTAL_TRIGGER_DP * density);
        int triggerPx = Math.round(TRIGGER_DISTANCE_DP * density);
        setDistanceToTriggerSync(triggerPx);
        setSlingshotDistance(Math.round(triggerPx * 1.15f));
    }

    public void setHorizontalSwipeListener(@Nullable HorizontalSwipeListener listener) {
        this.horizontalListener = listener;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            activePointerId = ev.getPointerId(0);
            downX = ev.getX();
            downY = ev.getY();
            horizontalTracking = false;
            horizontalBlocked = false;
            hapticFiredForArm = false;
            resetVelocityTracker();
            velocityTracker = VelocityTracker.obtain();
            velocityTracker.addMovement(ev);

            int limit = Math.min(maxTopZonePx, Math.round(getHeight() * MAX_TOP_ZONE_RATIO));
            allowPullForGesture = downY <= limit;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (velocityTracker != null) {
                velocityTracker.addMovement(ev);
            }
            if (horizontalTracking) {
                return true;
            }
            int idx = ev.findPointerIndex(activePointerId);
            if (idx < 0) {
                return false;
            }
            float dx = ev.getX(idx) - downX;
            float dy = ev.getY(idx) - downY;

            if (!horizontalBlocked
                    && horizontalListener != null
                    && Math.abs(dx) > horizontalSlopPx
                    && Math.abs(dx) > Math.abs(dy) * 1.65f) {
                boolean rightward = dx > 0f;
                if (horizontalListener.canStartHorizontalSwipe(rightward)) {
                    horizontalTracking = true;
                    allowPullForGesture = false;
                    return true;
                }
                horizontalBlocked = true;
            }

            if (Math.abs(dy) > horizontalSlopPx && Math.abs(dy) > Math.abs(dx)) {
                // Committed to vertical movement; do not hijack into horizontal drawer later
                horizontalBlocked = true;
            }

            if (!allowPullForGesture) {
                return false;
            }
            if (Math.abs(dx) > dy) {
                return false;
            }
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            handlePointerUp(ev);
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            resetVelocityTracker();
            horizontalTracking = false;
            activePointerId = MotionEvent.INVALID_POINTER_ID;
        }

        if (!allowPullForGesture) {
            return false;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!horizontalTracking) {
            return super.onTouchEvent(ev);
        }

        if (velocityTracker != null) {
            velocityTracker.addMovement(ev);
        }

        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_POINTER_UP) {
            handlePointerUp(ev);
            return true;
        }

        int idx = ev.findPointerIndex(activePointerId);
        float currentX = idx >= 0 ? ev.getX(idx) : ev.getX();
        float dx = currentX - downX;
        boolean rightward = dx > 0f;
        float effectiveDx = Math.max(0f, Math.abs(dx) - horizontalSlopPx);
        float span = Math.max(1f, (float) (horizontalTriggerPx - horizontalSlopPx));
        float progress = Math.min(1f, effectiveDx / span);
        boolean armed = Math.abs(dx) >= horizontalTriggerPx;

        if (action == MotionEvent.ACTION_MOVE) {
            if (armed && !hapticFiredForArm) {
                hapticFiredForArm = true;
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            } else if (!armed) {
                hapticFiredForArm = false;
            }
            if (horizontalListener != null) {
                horizontalListener.onHorizontalSwipeProgress(progress, rightward, armed);
            }
            return true;
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            handlePointerUp(ev);
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            float vx = 0f;
            if (velocityTracker != null) {
                velocityTracker.computeCurrentVelocity(1000);
                vx = velocityTracker.getXVelocity();
            }
            resetVelocityTracker();
            horizontalTracking = false;
            activePointerId = MotionEvent.INVALID_POINTER_ID;

            boolean fastFling = Math.abs(dx) > horizontalSlopPx * 1.5f
                    && Math.abs(vx) > FLING_VELOCITY_PX_PER_SEC
                    && ((vx > 0 && rightward) || (vx < 0 && !rightward));
            boolean triggered = action == MotionEvent.ACTION_UP && (armed || fastFling);
            if (triggered && !hapticFiredForArm) {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            } else if (action == MotionEvent.ACTION_UP && !triggered && Math.abs(dx) < horizontalSlopPx) {
                performClick();
            }
            if (horizontalListener != null) {
                horizontalListener.onHorizontalSwipeEnded(triggered, rightward);
            }
            return true;
        }
        return true;
    }

    private void handlePointerUp(MotionEvent ev) {
        int pointerIndex = ev.getActionIndex();
        if (ev.getPointerId(pointerIndex) == activePointerId) {
            int newIndex = pointerIndex == 0 ? 1 : 0;
            if (newIndex < ev.getPointerCount()) {
                activePointerId = ev.getPointerId(newIndex);
                downX = ev.getX(newIndex);
                downY = ev.getY(newIndex);
            } else {
                activePointerId = MotionEvent.INVALID_POINTER_ID;
            }
        }
    }

    private void resetVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }
}
