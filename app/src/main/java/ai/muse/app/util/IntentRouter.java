package ai.muse.app.util;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;
import androidx.browser.customtabs.CustomTabsIntent;
import ai.muse.app.R;
import java.util.Locale;

/**
 * Routes external URLs, intent:// deep links, and mailto/tel/sms schemes cleanly.
 */
public final class IntentRouter {

    private IntentRouter() {
    }

    public static boolean handleExternalUri(Context context, Uri uri) {
        if (uri == null) {
            return false;
        }
        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.US) : "";

        if ("intent".equals(scheme)) {
            return handleIntentScheme(context, uri.toString());
        }

        if ("mailto".equals(scheme) || "tel".equals(scheme) || "sms".equals(scheme)) {
            return startViewIntent(context, uri);
        }

        if ("http".equals(scheme) || "https".equals(scheme)) {
            return openCustomTabOrBrowser(context, uri);
        }

        return startViewIntent(context, uri);
    }

    private static boolean handleIntentScheme(Context context, String rawUrl) {
        try {
            Intent intent = Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME);
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            intent.setComponent(null);
            intent.setSelector(null);
            if (!(context instanceof Activity)) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            if (intent.resolveActivity(context.getPackageManager()) != null) {
                context.startActivity(intent);
                return true;
            }
            String fallback = intent.getStringExtra("browser_fallback_url");
            if (fallback != null && !fallback.isEmpty()) {
                return openCustomTabOrBrowser(context, Uri.parse(fallback));
            }
        } catch (Throwable ignored) {
        }
        Toast.makeText(context, R.string.no_browser_found, Toast.LENGTH_SHORT).show();
        return true;
    }

    private static boolean openCustomTabOrBrowser(Context context, Uri uri) {
        try {
            CustomTabsIntent customTabsIntent = new CustomTabsIntent.Builder()
                    .setShowTitle(true)
                    .build();
            if (!(context instanceof Activity)) {
                customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            customTabsIntent.launchUrl(context, uri);
            return true;
        } catch (Throwable ignored) {
            return startViewIntent(context, uri);
        }
    }

    private static boolean startViewIntent(Context context, Uri uri) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return true;
        } catch (Throwable ignored) {
            Toast.makeText(context, R.string.no_browser_found, Toast.LENGTH_SHORT).show();
            return true;
        }
    }
}
