package ai.muse.app.notify;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import androidx.core.app.RemoteInput;

/**
 * Receives inline replies submitted from Muse Android notifications and forwards them to Muse.
 */
public class NotificationReplyReceiver extends BroadcastReceiver {

    public static final String ACTION_REPLY = "ai.muse.app.ACTION_REPLY";
    public static final String KEY_TEXT_REPLY = "key_muse_text_reply";
    public static final String EXTRA_NOTIFICATION_ID = "extra_muse_notification_id";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_REPLY.equals(intent.getAction())) {
            return;
        }
        Bundle remoteInput = RemoteInput.getResultsFromIntent(intent);
        if (remoteInput == null) {
            return;
        }
        CharSequence reply = remoteInput.getCharSequence(KEY_TEXT_REPLY);
        if (reply == null || reply.toString().trim().isEmpty()) {
            return;
        }
        String cleanReply = reply.toString().trim();
        int notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 1001);

        MuseNotificationHelper.updateNotificationSending(context, notificationId, cleanReply);
        MuseMessageDispatcher.dispatchReply(context, cleanReply, notificationId);
    }
}
