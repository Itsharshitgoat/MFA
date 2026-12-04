package ai.muse.app.notify;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.RemoteInput;
import androidx.core.content.ContextCompat;
import ai.muse.app.R;
import ai.muse.app.ui.MainActivity;

/**
 * Posts Android notifications for Muse events and supports inline Direct Reply (RemoteInput).
 */
public final class MuseNotificationHelper {

    public static final String CHANNEL_ID = "muse_updates";
    public static final String EXTRA_FROM_NOTIFICATION = "ai.muse.app.EXTRA_FROM_NOTIFICATION";
    private static final int DEFAULT_NOTIFICATION_ID = 1001;

    private MuseNotificationHelper() {
    }

    public static void ensureChannel(Context context) {
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        NotificationChannel existing = manager.getNotificationChannel(CHANNEL_ID);
        if (existing != null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_HIGH
        );
        channel.setDescription(context.getString(R.string.notification_channel_desc));
        channel.enableVibration(true);
        manager.createNotificationChannel(channel);
    }

    public static boolean hasNotificationPermission(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true;
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static void showNotification(
            Context context,
            @Nullable String title,
            @Nullable String body,
            @Nullable String tag) {
        if (!hasNotificationPermission(context)) {
            return;
        }
        ensureChannel(context);

        String resolvedTitle = (title != null && !title.trim().isEmpty())
                ? title.trim()
                : context.getString(R.string.app_name);
        String resolvedBody = body != null ? body.trim() : "";
        int notificationId = computeNotificationId(tag);

        Intent openIntent = new Intent(context, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        openIntent.putExtra(EXTRA_FROM_NOTIFICATION, true);

        PendingIntent contentPendingIntent = PendingIntent.getActivity(
                context,
                notificationId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        RemoteInput remoteInput = new RemoteInput.Builder(NotificationReplyReceiver.KEY_TEXT_REPLY)
                .setLabel(context.getString(R.string.notification_reply_hint))
                .build();

        Intent replyIntent = new Intent(context, NotificationReplyReceiver.class);
        replyIntent.putExtra(NotificationReplyReceiver.EXTRA_NOTIFICATION_ID, notificationId);
        int replyFlags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0);

        PendingIntent replyPendingIntent = PendingIntent.getBroadcast(
                context,
                notificationId,
                replyIntent,
                replyFlags
        );

        NotificationCompat.Action replyAction = new NotificationCompat.Action.Builder(
                R.drawable.ic_stat_muse,
                context.getString(R.string.notification_reply_action),
                replyPendingIntent
        )
                .addRemoteInput(remoteInput)
                .setAllowGeneratedReplies(true)
                .build();

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_muse)
                .setColor(ContextCompat.getColor(context, R.color.muse_blue))
                .setContentTitle(resolvedTitle)
                .setContentText(resolvedBody)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(resolvedBody))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .setContentIntent(contentPendingIntent)
                .addAction(replyAction);

        try {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build());
        } catch (SecurityException ignored) {
        }
    }

    public static void updateNotificationReplied(
            Context context, int notificationId, String replyText) {
        if (!hasNotificationPermission(context)) {
            return;
        }
        ensureChannel(context);

        Intent openIntent = new Intent(context, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentPendingIntent = PendingIntent.getActivity(
                context,
                notificationId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_muse)
                .setColor(ContextCompat.getColor(context, R.color.muse_blue))
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(context.getString(R.string.notification_reply_sent, replyText))
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setTimeoutAfter(4000L)
                .setContentIntent(contentPendingIntent);

        try {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build());
        } catch (SecurityException ignored) {
        }
    }

    private static int computeNotificationId(@Nullable String tag) {
        if (tag == null || tag.trim().isEmpty()) {
            return DEFAULT_NOTIFICATION_ID;
        }
        return DEFAULT_NOTIFICATION_ID + Math.abs(tag.hashCode() % 100);
    }
}
