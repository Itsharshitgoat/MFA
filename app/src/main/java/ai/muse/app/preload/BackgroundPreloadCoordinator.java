package ai.muse.app.preload;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebView;
import android.widget.FrameLayout;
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
 * Lightly warms secondary authenticated Muse HTML shells and static immutable chunks in
 * MuseAssetCache on background HTTP executors without spawning a competing second WebView
 * renderer that would contend with foreground scroll and animations.
 */
public class BackgroundPreloadCoordinator {

    private static final int MAX_PRELOAD_ROUTES = 5;
    private static final long DISCOVERY_IDLE_DELAY_MS = 2800L;
    private static final long STEP_SETTLE_DELAY_MS = 1100L;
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
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Queue<String> pendingQueue = new ArrayDeque<>();
    private final Set<String> queuedSet = new HashSet<>();
    private final Map<String, Long> warmedTimestamps = new HashMap<>();

    private boolean isDestroyed = false;
    private boolean isPaused = false;
    private boolean drainScheduled = false;
    private Runnable pendingDiscoveryRunnable;
    private Runnable drainRunnable;
    @Nullable private String cachedUserAgent;

    public BackgroundPreloadCoordinator(Context context, @Nullable FrameLayout preloadContainer) {
        this.context = context.getApplicationContext();
    }

    public void onPrimaryPageReady(WebView primaryWebView, String currentUrl, boolean authenticated) {
        if (isDestroyed || isPaused || currentUrl == null || primaryWebView == null) {
            return;
        }
        if (!MuseWebViewFactory.isNetworkAvailable(context)) {
            return;
        }
        Uri uri = Uri.parse(currentUrl);
        if (!MuseUrls.isMuseHost(uri)) {
            return;
        }
        if (cachedUserAgent == null) {
            try {
                cachedUserAgent = primaryWebView.getSettings().getUserAgentString();
            } catch (Throwable ignored) {
            }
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
        if (drainRunnable != null) {
            mainHandler.removeCallbacks(drainRunnable);
            drainRunnable = null;
        }
        drainScheduled = false;
    }

    public void resume() {
        if (isDestroyed) {
            return;
        }
        isPaused = false;
        drainNext();
    }

    public void destroy() {
        isDestroyed = true;
        reset();
    }

    public void reset() {
        pause();
        pendingQueue.clear();
        queuedSet.clear();
        warmedTimestamps.clear();
    }

    private void discoverAndWarm(
            WebView primaryWebView, String currentUrl, boolean authenticated) {
        if (isDestroyed || isPaused || primaryWebView == null) {
            return;
        }
        String liveUrl = primaryWebView.getUrl();
        if (liveUrl != null && !liveUrl.isEmpty() && !MuseUrls.isMuseHost(Uri.parse(liveUrl))) {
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
            String quotedUrl = JSONObject.quote(raw);
            js.append("{var u=").append(quotedUrl).append(",links=h.querySelectorAll('link[rel=\"prefetch\"]'),found=false;")
                    .append("for(var k=0;k<links.length;k++){if(links[k].getAttribute('href')===u){found=true;break;}}")
                    .append("if(!found){var l=document.createElement('link');l.rel='prefetch';l.href=u;h.appendChild(l);}}");
        }
        js.append("}catch(e){}})();");
        primaryWebView.evaluateJavascript(js.toString(), null);
    }

    private void drainNext() {
        if (isDestroyed || isPaused || drainScheduled) {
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
        warmedTimestamps.put(nextUrl, System.currentTimeMillis());
        MuseAssetCache.warmPageHtmlAsync(context, nextUrl, cachedUserAgent);

        if (!pendingQueue.isEmpty()) {
            drainScheduled = true;
            drainRunnable = () -> {
                drainScheduled = false;
                drainNext();
            };
            mainHandler.postDelayed(drainRunnable, STEP_SETTLE_DELAY_MS);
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
}
