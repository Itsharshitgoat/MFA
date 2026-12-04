package ai.muse.app.preload;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import ai.muse.app.cache.MuseAssetCache;
import ai.muse.app.web.MuseUrls;
import ai.muse.app.web.MuseWebViewFactory;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Sequentially warms secondary authenticated Muse routes/tabs in a muted offscreen WebView
 * sharing CookieManager, WebStorage, Service Worker, and MuseAssetCache, while prefetching
 * static immutable chunks on a background pool.
 */
public class BackgroundPreloadCoordinator {

    private static final int MAX_PRELOAD_ROUTES = 5;
    private static final long DISCOVERY_IDLE_DELAY_MS = 400L;
    private static final long STEP_SETTLE_DELAY_MS = 250L;
    private static final long ROUTE_TIMEOUT_MS = 10_000L;
    private static final long REWARM_TTL_MS = 10L * 60L * 1000L;

    private static final String JS_DISCOVER_ROUTES_AND_ASSETS =
            "(function(){"
                    + "try{"
                    + "var assets=[],aseen={};"
                    + "var res=document.querySelectorAll('script[src],link[href]');"
                    + "for(var j=0;j<res.length;j++){"
                    + "var u=res[j].src||res[j].href;"
                    + "if(u&&(u.indexOf('/_next/static/immutable/')!==-1||u.indexOf('/images/')!==-1)&&!aseen[u]){aseen[u]=1;assets.push(u);}"
                    + "}"
                    + "var policy=document.documentElement.getAttribute('data-hatch-initial-trace-policy');"
                    + "if(policy==='hatch.login'||document.querySelector('.landing-hero-login,[data-testid=\"native-auth-terms-footer\"],input[type=\"password\"],form[action*=\"oidc\"],form[action*=\"login\"],form[action*=\"auth\"]')){"
                    + "return JSON.stringify({routes:[],assets:assets});"
                    + "}"
                    + "var sel='nav a[href],[role=\"navigation\"] a[href],[role=\"tablist\"] a[href],[role=\"tab\"][href],aside a[href]';"
                    + "var nodes=document.querySelectorAll(sel);"
                    + "var routes=[],rseen={};"
                    + "for(var i=0;i<nodes.length&&routes.length<8;i++){"
                    + "var h=nodes[i].href;"
                    + "if(!h||h.indexOf('http')!==0)continue;"
                    + "var clean=h.split('#')[0];"
                    + "if(!rseen[clean]){rseen[clean]=1;routes.push(clean);}"
                    + "}"
                    + "return JSON.stringify({routes:routes,assets:assets});"
                    + "}catch(e){return '{\"routes\":[],\"assets\":[]}';}"
                    + "})();";

    private final Context context;
    private final FrameLayout preloadContainer;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Queue<String> pendingQueue = new ArrayDeque<>();
    private final Set<String> queuedSet = new HashSet<>();
    private final Map<String, Long> warmedTimestamps = new HashMap<>();

    private WebView preloadWebView;
    private boolean isDestroyed = false;
    private boolean isPaused = false;
    private boolean isLoadingRoute = false;
    private Runnable pendingDiscoveryRunnable;
    private Runnable activeTimeoutRunnable;
    private String activePreloadUrl;

    public BackgroundPreloadCoordinator(Context context, FrameLayout preloadContainer) {
        this.context = context;
        this.preloadContainer = preloadContainer;
    }

    public void onPrimaryPageReady(WebView primaryWebView, String currentUrl, boolean authenticated) {
        if (isDestroyed || isPaused || currentUrl == null) {
            return;
        }
        if (!MuseWebViewFactory.isNetworkAvailable(context)) {
            return;
        }
        Uri uri = Uri.parse(currentUrl);
        if (!MuseUrls.isMuseHost(uri)) {
            return;
        }

        if (pendingDiscoveryRunnable != null) {
            mainHandler.removeCallbacks(pendingDiscoveryRunnable);
        }
        pendingDiscoveryRunnable = () -> discoverAndWarm(primaryWebView, currentUrl, authenticated);
        mainHandler.postDelayed(pendingDiscoveryRunnable, DISCOVERY_IDLE_DELAY_MS);
    }

    public void pause() {
        isPaused = true;
        if (pendingDiscoveryRunnable != null) {
            mainHandler.removeCallbacks(pendingDiscoveryRunnable);
            pendingDiscoveryRunnable = null;
        }
        cancelRouteTimeout();
        isLoadingRoute = false;
        activePreloadUrl = null;
        if (preloadWebView != null) {
            try {
                preloadWebView.stopLoading();
                preloadWebView.onPause();
            } catch (Throwable ignored) {
            }
        }
    }

    public void resume() {
        if (isDestroyed) {
            return;
        }
        isPaused = false;
        if (preloadWebView != null) {
            try {
                preloadWebView.onResume();
            } catch (Throwable ignored) {
            }
        }
        drainNext();
    }

    public void destroy() {
        isDestroyed = true;
        pause();
        pendingQueue.clear();
        queuedSet.clear();
        if (preloadWebView != null) {
            preloadContainer.removeAllViews();
            try {
                preloadWebView.destroy();
            } catch (Throwable ignored) {
            }
            preloadWebView = null;
        }
    }

    private void discoverAndWarm(
            WebView primaryWebView, String currentUrl, boolean authenticated) {
        if (isDestroyed || isPaused || primaryWebView == null) {
            return;
        }
        primaryWebView.evaluateJavascript(JS_DISCOVER_ROUTES_AND_ASSETS, result -> {
            if (isDestroyed || isPaused) {
                return;
            }
            JSONObject obj = parseJsonObjectResult(result);
            if (obj == null) {
                return;
            }

            // Always safe to warm static immutable chunks (no cookies/auth endpoints touched)
            JSONArray assets = obj.optJSONArray("assets");
            if (assets != null && assets.length() > 0) {
                List<String> assetUrls = new ArrayList<>(assets.length());
                for (int i = 0; i < assets.length(); i++) {
                    String assetUrl = assets.optString(i, null);
                    if (assetUrl != null) {
                        assetUrls.add(assetUrl);
                    }
                }
                MuseAssetCache.prefetchAssetsAsync(context, assetUrls);
            }

            if (!authenticated || MuseUrls.isLoginOrAuthPage(Uri.parse(currentUrl))) {
                return;
            }

            JSONArray array = obj.optJSONArray("routes");
            if (array == null || array.length() == 0) {
                return;
            }

            String normalizedCurrent = stripFragment(currentUrl);
            long now = System.currentTimeMillis();
            int added = 0;

            for (int i = 0; i < array.length() && added < MAX_PRELOAD_ROUTES; i++) {
                String candidate = array.optString(i, null);
                if (candidate == null) {
                    continue;
                }
                String clean = stripFragment(candidate);
                if (clean.equals(normalizedCurrent)) {
                    continue;
                }
                Uri uri = Uri.parse(clean);
                if (!MuseUrls.isSafePreloadUrl(uri)) {
                    continue;
                }
                Long warmedAt = warmedTimestamps.get(clean);
                if (warmedAt != null && (now - warmedAt) < REWARM_TTL_MS) {
                    continue;
                }
                if (queuedSet.add(clean)) {
                    pendingQueue.offer(clean);
                    added++;
                }
            }

            injectPrefetchHints(primaryWebView, array);
            drainNext();
        });
    }

    private void injectPrefetchHints(WebView primaryWebView, JSONArray urls) {
        StringBuilder js = new StringBuilder("(function(){try{var h=document.head;if(!h)return;");
        int count = Math.min(urls.length(), MAX_PRELOAD_ROUTES);
        for (int i = 0; i < count; i++) {
            String raw = urls.optString(i, "");
            Uri uri = Uri.parse(raw);
            if (!MuseUrls.isSafePreloadUrl(uri)) {
                continue;
            }
            String safeLiteral = raw.replace("\\", "\\\\")
                    .replace("'", "\\'")
                    .replace("\"", "%22");
            js.append("if(!document.querySelector('link[rel=\"prefetch\"][href=\"")
                    .append(safeLiteral)
                    .append("\"]')){var l=document.createElement('link');l.rel='prefetch';l.href='")
                    .append(safeLiteral)
                    .append("';h.appendChild(l);}");
        }
        js.append("}catch(e){}})();");
        primaryWebView.evaluateJavascript(js.toString(), null);
    }

    private void drainNext() {
        if (isDestroyed || isPaused || isLoadingRoute) {
            return;
        }
        if (!MuseWebViewFactory.isNetworkAvailable(context)) {
            return;
        }
        String nextUrl = pendingQueue.poll();
        if (nextUrl == null) {
            return;
        }
        queuedSet.remove(nextUrl);

        ensurePreloadWebView();
        if (preloadWebView == null) {
            return;
        }

        isLoadingRoute = true;
        activePreloadUrl = nextUrl;
        scheduleRouteTimeout(nextUrl);
        preloadWebView.loadUrl(nextUrl);
    }

    private void ensurePreloadWebView() {
        if (preloadWebView != null) {
            return;
        }
        WebView wv = new WebView(context);
        MuseWebViewFactory.configure(wv, true);
        wv.setWebViewClient(new PreloadWebViewClient());
        wv.setWebChromeClient(new SilentWebChromeClient());
        preloadContainer.removeAllViews();
        preloadContainer.addView(
                wv,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                )
        );
        preloadWebView = wv;
    }

    private void finishCurrentRoute(String url, boolean markWarmed) {
        cancelRouteTimeout();
        if (markWarmed && url != null) {
            warmedTimestamps.put(stripFragment(url), System.currentTimeMillis());
            CookieManager.getInstance().flush();
        }
        isLoadingRoute = false;
        activePreloadUrl = null;
        mainHandler.postDelayed(this::drainNext, STEP_SETTLE_DELAY_MS);
    }

    private void scheduleRouteTimeout(String url) {
        cancelRouteTimeout();
        activeTimeoutRunnable = () -> {
            if (!isDestroyed && isLoadingRoute && url.equals(activePreloadUrl)) {
                if (preloadWebView != null) {
                    preloadWebView.stopLoading();
                }
                finishCurrentRoute(url, false);
            }
        };
        mainHandler.postDelayed(activeTimeoutRunnable, ROUTE_TIMEOUT_MS);
    }

    private void cancelRouteTimeout() {
        if (activeTimeoutRunnable != null) {
            mainHandler.removeCallbacks(activeTimeoutRunnable);
            activeTimeoutRunnable = null;
        }
    }

    private static String stripFragment(String url) {
        int hash = url.indexOf('#');
        return hash >= 0 ? url.substring(0, hash) : url;
    }

    private static JSONObject parseJsonObjectResult(String result) {
        if (result == null || "null".equals(result)) {
            return null;
        }
        try {
            String unquoted = new JSONArray("[" + result + "]").getString(0);
            return new JSONObject(unquoted);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private final class PreloadWebViewClient extends WebViewClient {
        @Nullable
        @Override
        public WebResourceResponse shouldInterceptRequest(
                WebView view, WebResourceRequest request) {
            WebResourceResponse cached = MuseAssetCache.interceptIfCacheable(context, request, false);
            return cached != null ? cached : super.shouldInterceptRequest(view, request);
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return !MuseUrls.isSafePreloadUrl(request.getUrl());
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (isLoadingRoute) {
                finishCurrentRoute(activePreloadUrl != null ? activePreloadUrl : url, true);
            }
        }

        @Override
        public void onReceivedError(
                WebView view, WebResourceRequest request, WebResourceError error) {
            if (request.isForMainFrame() && isLoadingRoute) {
                finishCurrentRoute(activePreloadUrl, false);
            }
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            cancelRouteTimeout();
            isLoadingRoute = false;
            activePreloadUrl = null;
            preloadContainer.removeAllViews();
            if (preloadWebView != null) {
                try {
                    preloadWebView.destroy();
                } catch (Throwable ignored) {
                }
                preloadWebView = null;
            }
            return true;
        }
    }

    private static final class SilentWebChromeClient extends WebChromeClient {
        @Override
        public boolean onJsAlert(WebView v, String u, String m, JsResult r) {
            r.cancel();
            return true;
        }

        @Override
        public boolean onJsConfirm(WebView v, String u, String m, JsResult r) {
            r.cancel();
            return true;
        }

        @Override
        public boolean onJsPrompt(WebView v, String u, String m, String d, JsPromptResult r) {
            r.cancel();
            return true;
        }

        @Override
        public void onPermissionRequest(@NonNull PermissionRequest request) {
            request.deny();
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(
                String origin, GeolocationPermissions.Callback callback) {
            callback.invoke(origin, false, false);
        }
    }
}
