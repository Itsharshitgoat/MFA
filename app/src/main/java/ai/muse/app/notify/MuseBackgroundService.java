package ai.muse.app.notify;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import androidx.annotation.Nullable;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import ai.muse.app.MuseApplication;
import ai.muse.app.cache.MuseAssetCache;

/**
 * Sticky foreground service (remoteMessaging) that keeps Muse's WebView session, WebSocket
 * connections, background notification observer, and Direct Reply dispatcher alive even when
 * MainActivity is closed or cleared from Recents.
 */
public class MuseBackgroundService extends Service {

    public static final String ACTION_START = "ai.muse.app.action.START_BG";
    public static final String ACTION_PENDING_REPLY = "ai.muse.app.action.PENDING_REPLY";
    private static final int BG_NOTIFICATION_ID = 2001;
    private static final long HEARTBEAT_INTERVAL_MS = 20_000L;
    private static volatile boolean isRunning = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable heartbeatRunnable = new Runnable() {
        @Override
        public void run() {
            if (!MuseAssetCache.hasAuthenticatedSession(MuseBackgroundService.this)) {
                isRunning = false;
                stopSelf();
                return;
            }
            MuseApplication app = (MuseApplication) getApplication();
            app.triggerBackgroundCheck();
            handler.postDelayed(this, HEARTBEAT_INTERVAL_MS);
        }
    };

    public static void startIfAuthenticated(Context context) {
        if (isRunning) {
            return;
        }
        Context appCtx = context.getApplicationContext();
        if (!MuseAssetCache.hasAuthenticatedSession(appCtx)) {
            return;
        }
        if (!MuseNotificationHelper.hasNotificationPermission(appCtx)) {
            return;
        }
        startInternal(appCtx, ACTION_START);
    }

    public static void startForPendingReply(Context context) {
        Context appCtx = context.getApplicationContext();
        if (!MuseAssetCache.hasAuthenticatedSession(appCtx)) {
            return;
        }
        startInternal(appCtx, ACTION_PENDING_REPLY);
    }

    public static void stop(Context context) {
        isRunning = false;
        try {
            context.getApplicationContext().stopService(
                    new Intent(context.getApplicationContext(), MuseBackgroundService.class)
            );
        } catch (Throwable ignored) {
        }
    }

    private static void startInternal(Context appCtx, String action) {
        try {
            Intent intent = new Intent(appCtx, MuseBackgroundService.class);
            intent.setAction(action);
            ContextCompat.startForegroundService(appCtx, intent);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        if (!MuseAssetCache.hasAuthenticatedSession(this)) {
            isRunning = false;
            stopSelf();
            return START_NOT_STICKY;
        }

        try {
            int fgsType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                    ? ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
                    : 0;
            ServiceCompat.startForeground(
                    this,
                    BG_NOTIFICATION_ID,
                    MuseNotificationHelper.buildBackgroundServiceNotification(this),
                    fgsType
            );
            isRunning = true;
        } catch (Throwable ignored) {
            isRunning = false;
            stopSelf();
            return START_NOT_STICKY;
        }

        MuseApplication app = (MuseApplication) getApplication();
        app.ensureBackgroundWebViewMonitoring();

        handler.removeCallbacks(heartbeatRunnable);
        handler.postDelayed(heartbeatRunnable, HEARTBEAT_INTERVAL_MS);
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        if (MuseAssetCache.hasAuthenticatedSession(this)) {
            MuseApplication app = (MuseApplication) getApplication();
            app.ensureBackgroundWebViewMonitoring();
        }
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
