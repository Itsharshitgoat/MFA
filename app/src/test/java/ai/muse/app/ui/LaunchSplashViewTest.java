package ai.muse.app.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import ai.muse.app.R;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class LaunchSplashViewTest {

    @Test
    public void displaysFooterCreditAtBottomAndAdaptsToTheme() {
        Context context = RuntimeEnvironment.getApplication();
        LaunchSplashView splash = new LaunchSplashView(context);

        TextView creditView = null;
        for (int i = 0; i < splash.getChildCount(); i++) {
            View child = splash.getChildAt(i);
            if (child instanceof TextView) {
                creditView = (TextView) child;
                break;
            }
        }

        assertNotNull(creditView);
        assertEquals("Created with ❤️ by Itsharshitgoat", creditView.getText().toString());

        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) creditView.getLayoutParams();
        assertEquals(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, lp.gravity);

        assertEquals(
                ContextCompat.getColor(context, R.color.splash_credit_light),
                creditView.getCurrentTextColor()
        );

        splash.applyDarkTheme(true);
        assertEquals(
                ContextCompat.getColor(context, R.color.splash_credit_dark),
                creditView.getCurrentTextColor()
        );
    }
}
