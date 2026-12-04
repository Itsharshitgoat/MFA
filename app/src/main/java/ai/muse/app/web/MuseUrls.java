package ai.muse.app.web;

import android.net.Uri;
import androidx.annotation.Nullable;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * URL classification helpers for in-app Muse/Meta OIDC auth routing and safe preloading.
 */
public final class MuseUrls {

    public static final String BASE_URL = "https://muse.ai/";

    private static final List<String> MUSE_HOSTS = Arrays.asList(
            "muse.ai",
            "museai.com",
            "hatch.club",
            "ecto1.ai"
    );

    private static final List<String> OAUTH_HOSTS = Arrays.asList(
            "meta.ai",
            "meta.com",
            "facebook.com",
            "fb.com",
            "instagram.com",
            "threads.net",
            "whatsapp.com",
            "messenger.com",
            "oculus.com",
            "accounts.google.com",
            "accounts.youtube.com",
            "appleid.apple.com",
            "login.microsoftonline.com",
            "login.live.com"
    );

    private static final List<String> AUTH_PATH_MARKERS = Arrays.asList(
            "/oidc",
            "/login",
            "/signin",
            "/sign-in",
            "/signup",
            "/sign-up",
            "/auth",
            "/oauth",
            "/sso",
            "/register",
            "/logout",
            "/signout",
            "/sign-out",
            "/checkpoint",
            "/join",
            "/restart",
            "/api/"
    );

    private MuseUrls() {
    }

    public static boolean isHttpOrHttps(@Nullable Uri uri) {
        if (uri == null || uri.getScheme() == null) {
            return false;
        }
        String scheme = uri.getScheme().toLowerCase(Locale.US);
        return "https".equals(scheme) || "http".equals(scheme);
    }

    public static boolean isMuseHost(@Nullable Uri uri) {
        if (uri == null || uri.getHost() == null) {
            return false;
        }
        String host = uri.getHost().toLowerCase(Locale.US);
        return matchesDomainList(host, MUSE_HOSTS);
    }

    public static boolean isKnownOAuthHost(@Nullable Uri uri) {
        if (uri == null || uri.getHost() == null) {
            return false;
        }
        String host = uri.getHost().toLowerCase(Locale.US);
        return matchesDomainList(host, OAUTH_HOSTS)
                || host.startsWith("auth.")
                || host.startsWith("login.")
                || host.startsWith("sso.")
                || host.startsWith("oauth.");
    }

    public static boolean isInAppHost(@Nullable Uri uri) {
        return isMuseHost(uri) || isKnownOAuthHost(uri);
    }

    public static boolean isLoginOrAuthPage(@Nullable Uri uri) {
        if (uri == null) {
            return false;
        }
        if (isKnownOAuthHost(uri)) {
            return true;
        }
        String path = uri.getPath();
        if (path == null) {
            return false;
        }
        String lower = path.toLowerCase(Locale.US);
        for (String marker : AUTH_PATH_MARKERS) {
            if (lower.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isSafePreloadUrl(@Nullable Uri uri) {
        if (uri == null || !isHttpOrHttps(uri) || !isMuseHost(uri)) {
            return false;
        }
        if (isLoginOrAuthPage(uri)) {
            return false;
        }
        String path = uri.getPath();
        if (path == null || path.isEmpty() || "/".equals(path) || "/business".equals(path)) {
            return false;
        }
        String lower = path.toLowerCase(Locale.US);
        return !lower.contains("delete")
                && !lower.contains("remove")
                && !lower.contains("revoke")
                && !lower.contains("callback")
                && !lower.contains("privacy")
                && !lower.contains("terms");
    }

    private static boolean matchesDomainList(String host, List<String> domains) {
        for (String domain : domains) {
            if (host.equals(domain) || host.endsWith("." + domain)) {
                return true;
            }
        }
        return false;
    }
}
