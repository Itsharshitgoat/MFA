package ai.muse.app.cache;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.net.Uri;
import androidx.annotation.Nullable;
import ai.muse.app.web.MuseUrls;

/**
 * Persists the last safe authenticated route and theme preference across cold restarts.
 */
public final class SnapshotManager {

    private static final String PREFS_NAME = "muse_state_prefs";
    private static final String KEY_LAST_URL = "last_safe_url";
    private static final String KEY_DARK_THEME = "last_dark_theme";

    private SnapshotManager() {
    }

    public static String getStartUrl(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String saved = prefs.getString(KEY_LAST_URL, null);
        if (saved != null) {
            Uri uri = Uri.parse(saved);
            if (MuseUrls.isHttpOrHttps(uri)
                    && MuseUrls.isMuseHost(uri)
                    && !MuseUrls.isLoginOrAuthPage(uri)) {
                return saved;
            }
        }
        return MuseUrls.BASE_URL;
    }

    public static void saveLastUrl(Context context, @Nullable String url, boolean authenticated) {
        if (url == null) {
            return;
        }
        Uri uri = Uri.parse(url);
        if (!authenticated
                || !MuseUrls.isHttpOrHttps(uri)
                || !MuseUrls.isMuseHost(uri)
                || MuseUrls.isLoginOrAuthPage(uri)) {
            return;
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LAST_URL, url)
                .apply();
    }

    public static void saveThemeDark(Context context, boolean dark) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_DARK_THEME, dark)
                .apply();
    }

    public static boolean isLastThemeDark(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (prefs.contains(KEY_DARK_THEME)) {
            return prefs.getBoolean(KEY_DARK_THEME, false);
        }
        int uiMode = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return uiMode == Configuration.UI_MODE_NIGHT_YES;
    }

    public static void clearState(Context context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_LAST_URL)
                .apply();
    }
}
