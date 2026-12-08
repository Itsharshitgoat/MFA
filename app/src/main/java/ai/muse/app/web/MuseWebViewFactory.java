package ai.muse.app.web;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;

/**
 * Configures WebView instances uniformly for hardware acceleration, persistent storage,
 * OAuth compatibility, and background preloading.
 */
public final class MuseWebViewFactory {

    private MuseWebViewFactory() {
    }

    @SuppressLint("SetJavaScriptEnabled")
    public static void configure(WebView webView, boolean isBackgroundPreloader) {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setOffscreenPreRaster(!isBackgroundPreloader);
        settings.setNeedInitialFocus(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        settings.setMediaPlaybackRequiresUserGesture(isBackgroundPreloader);
        settings.setSupportMultipleWindows(!isBackgroundPreloader);
        settings.setJavaScriptCanOpenWindowsAutomatically(!isBackgroundPreloader);

        // Remove "; wv" token so OAuth providers (e.g., Google Sign-In) allow in-app auth.
        String ua = settings.getUserAgentString();
        if (ua != null) {
            String cleanUa = ua.replace("; wv)", ")").replace("; wv;", ";");
            settings.setUserAgentString(cleanUa);
        }

        updateCacheModeForNetwork(webView);

        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        setForegroundRendererPriority(webView, !isBackgroundPreloader);

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);
    }

    /**
     * Prioritizes Chromium renderer scheduling while Muse UI is active in the foreground.
     */
    public static void setForegroundRendererPriority(WebView webView, boolean important) {
        if (webView == null) {
            return;
        }
        try {
            webView.setRendererPriorityPolicy(
                    important ? WebView.RENDERER_PRIORITY_IMPORTANT : WebView.RENDERER_PRIORITY_BOUND,
                    true
            );
        } catch (Throwable ignored) {
        }
    }

    public static void updateCacheModeForNetwork(WebView webView) {
        updateCacheModeForNetwork(webView, webView.getUrl());
    }

    public static void updateCacheModeForNetwork(WebView webView, @androidx.annotation.Nullable String targetUrl) {
        String url = targetUrl != null ? targetUrl : webView.getUrl();
        if (url != null && MuseUrls.isLoginOrAuthPage(Uri.parse(url))) {
            // Never serve stale cached HTML/CSRF tokens during authentication
            webView.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
            return;
        }
        boolean online = isNetworkAvailable(webView.getContext());
        webView.getSettings().setCacheMode(
                online ? WebSettings.LOAD_DEFAULT : WebSettings.LOAD_CACHE_ELSE_NETWORK
        );
    }

    public static boolean isNetworkAvailable(Context context) {
        try {
            ConnectivityManager cm =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return true;
            }
            Network active = cm.getActiveNetwork();
            if (active == null) {
                return false;
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            return caps != null
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Throwable ignored) {
            return true;
        }
    }
}
