package ai.muse.app.ui;

import android.content.Context;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class MuseSwipeRefreshLayoutTest {

    @Test
    public void horizontalSwipeStartsSmoothlyFromZeroAndTriggers() {
        Context context = RuntimeEnvironment.getApplication();
        MuseSwipeRefreshLayout layout = new MuseSwipeRefreshLayout(context);
        View child = new View(context);
        layout.addView(child);
        layout.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY)
        );
        layout.layout(0, 0, 1080, 2400);

        List<Float> progressValues = new ArrayList<>();
        boolean[] ended = {false, false};
        layout.setHorizontalSwipeListener(new MuseSwipeRefreshLayout.HorizontalSwipeListener() {
            @Override
            public boolean canStartHorizontalSwipe(boolean rightward) {
                return rightward;
            }

            @Override
            public void onHorizontalSwipeProgress(float progress, boolean rightward, boolean armed) {
                progressValues.add(progress);
            }

            @Override
            public void onHorizontalSwipeEnded(boolean triggered, boolean rightward) {
                ended[0] = true;
                ended[1] = triggered;
            }
        });

        long downTime = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, 100f, 1200f, 0);
        assertFalse(layout.onInterceptTouchEvent(down));

        // Cross horizontal slop (18dp at mdpi=1 -> 18px) slightly to engage tracking.
        MotionEvent moveIntercept = MotionEvent.obtain(
                downTime, downTime + 16, MotionEvent.ACTION_MOVE, 122f, 1200f, 0);
        assertTrue(layout.onInterceptTouchEvent(moveIntercept));

        MotionEvent move1 = MotionEvent.obtain(
                downTime, downTime + 32, MotionEvent.ACTION_MOVE, 124f, 1200f, 0);
        assertTrue(layout.onTouchEvent(move1));

        MotionEvent moveArmed = MotionEvent.obtain(
                downTime, downTime + 48, MotionEvent.ACTION_MOVE, 220f, 1200f, 0);
        assertTrue(layout.onTouchEvent(moveArmed));

        MotionEvent up = MotionEvent.obtain(
                downTime, downTime + 64, MotionEvent.ACTION_UP, 220f, 1200f, 0);
        assertTrue(layout.onTouchEvent(up));

        assertEquals(2, progressValues.size());
        assertTrue("First swipe progress should start smoothly near 0", progressValues.get(0) < 0.15f);
        assertEquals(1f, progressValues.get(1), 0.001f);
        assertTrue(ended[0]);
        assertTrue(ended[1]);
    }

    @Test
    public void verticalScrollCommitmentBlocksSubsequentHorizontalHijack() {
        Context context = RuntimeEnvironment.getApplication();
        MuseSwipeRefreshLayout layout = new MuseSwipeRefreshLayout(context);
        layout.addView(new View(context));
        layout.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY)
        );
        layout.layout(0, 0, 1080, 2400);

        boolean[] queriedHorizontal = {false};
        layout.setHorizontalSwipeListener(new MuseSwipeRefreshLayout.HorizontalSwipeListener() {
            @Override
            public boolean canStartHorizontalSwipe(boolean rightward) {
                queriedHorizontal[0] = true;
                return true;
            }

            @Override
            public void onHorizontalSwipeProgress(float progress, boolean rightward, boolean armed) {
            }

            @Override
            public void onHorizontalSwipeEnded(boolean triggered, boolean rightward) {
            }
        });

        long downTime = SystemClock.uptimeMillis();
        // Start below top pull zone (1200 > 16% of 2400).
        layout.onInterceptTouchEvent(
                MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, 200f, 1200f, 0));
        // Move vertically past slop first to commit vertical scroll.
        assertFalse(layout.onInterceptTouchEvent(
                MotionEvent.obtain(downTime, downTime + 16, MotionEvent.ACTION_MOVE, 205f, 1240f, 0)));
        // Now swiping horizontally should NOT hijack the committed vertical scroll.
        assertFalse(layout.onInterceptTouchEvent(
                MotionEvent.obtain(downTime, downTime + 32, MotionEvent.ACTION_MOVE, 360f, 1240f, 0)));
        assertFalse(queriedHorizontal[0]);
    }
}
