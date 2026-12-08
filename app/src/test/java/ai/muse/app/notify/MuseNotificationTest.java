package ai.muse.app.notify;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class MuseNotificationTest {

    @Test
    public void notificationBridgeTracksSeenMessageSignaturesPerUrl() {
        Context context = RuntimeEnvironment.getApplication();
        MuseNotificationBridge bridge = new MuseNotificationBridge(context);

        assertFalse(bridge.isAlreadySeenMessage("https://muse.ai/chat/123", "5:120:hello"));

        bridge.recordSeenMessage("https://muse.ai/chat/123#bottom", "5:120:hello");

        assertTrue(bridge.isAlreadySeenMessage("https://muse.ai/chat/123", "5:120:hello"));
        assertFalse(bridge.isAlreadySeenMessage("https://muse.ai/chat/123", "6:140:next"));
        assertFalse(bridge.isAlreadySeenMessage("https://muse.ai/chat/456", "5:120:hello"));
    }

    @Test
    public void backgroundServiceChannelAndNotificationAreCreated() {
        Context context = RuntimeEnvironment.getApplication();
        Notification notif = MuseNotificationHelper.buildBackgroundServiceNotification(context);
        assertNotNull(notif);

        NotificationManager nm =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        assertNotNull(nm);
        assertNotNull(nm.getNotificationChannel(MuseNotificationHelper.CHANNEL_ID));
        assertNotNull(nm.getNotificationChannel(MuseNotificationHelper.CHANNEL_BG_ID));
    }

    @Test
    public void recordingManyUrlsPrunesWithoutWipingRecentSignatures() {
        Context context = RuntimeEnvironment.getApplication();
        MuseNotificationBridge bridge = new MuseNotificationBridge(context);

        bridge.recordSeenMessage("https://muse.ai/chat/keep-me", "1:10:alpha");
        for (int i = 0; i < 60; i++) {
            bridge.recordSeenMessage("https://muse.ai/chat/item-" + i, "1:10:msg-" + i);
        }

        assertTrue(bridge.isAlreadySeenMessage("https://muse.ai/chat/item-59", "1:10:msg-59"));
        assertTrue(bridge.isAlreadySeenMessage("https://muse.ai/chat/item-58", "1:10:msg-58"));
    }
}
