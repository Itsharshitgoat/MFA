package ai.muse.app.web;

import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.annotation.Nullable;
import ai.muse.app.cache.MuseAssetCache;
import ai.muse.app.util.IntentRouter;

/**
 * Primary WebViewClient handling persistent page/asset cache interception,
 * in-app vs external routing, cookie flushing, and crash recovery.
 */
public class MuseWebViewClient extends WebViewClient {

    public interface Listener {
        void onPageStarted(String url);

        void onFirstVisualCommit(WebView view, String url);

        void onPageFinished(WebView view, String url);

        void onMainFrameError(int errorCode, String failingUrl);

        void onRenderProcessGone();
    }

    private final Context context;
    private final Listener listener;
    private volatile boolean forceNetworkNextMainFrame = false;

    public MuseWebViewClient(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
    }

    public void setForceNetworkNextMainFrame(boolean force) {
        this.forceNetworkNextMainFrame = force;
    }

    @Nullable
    @Override
    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
        boolean force = false;
        if (request != null && request.isForMainFrame() && forceNetworkNextMainFrame) {
            force = true;
            forceNetworkNextMainFrame = false;
        }
        WebResourceResponse cached = MuseAssetCache.interceptIfCacheable(context, request, force);
        return cached != null ? cached : super.shouldInterceptRequest(view, request);
    }

    @Override
    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        Uri uri = request.getUrl();
        String scheme = uri.getScheme();
        if ("about".equalsIgnoreCase(scheme)
                || "data".equalsIgnoreCase(scheme)
                || "blob".equalsIgnoreCase(scheme)) {
            return false;
        }
        if (MuseUrls.isInAppHost(uri)) {
            return false;
        }
        return IntentRouter.handleExternalUri(context, uri);
    }

    @Override
    public void onPageStarted(WebView view, String url, Bitmap favicon) {
        super.onPageStarted(view, url, favicon);
        if (view != null) {
            MuseWebViewFactory.updateCacheModeForNetwork(view, url);
        }
        if (listener != null) {
            listener.onPageStarted(url);
        }
    }

    @Override
    public void onPageCommitVisible(WebView view, String url) {
        super.onPageCommitVisible(view, url);
        if (listener != null) {
            listener.onFirstVisualCommit(view, url);
        }
    }

    @Override
    public void onPageFinished(WebView view, String url) {
        super.onPageFinished(view, url);
        forceNetworkNextMainFrame = false;
        MuseAssetCache.flushCookiesAsync();
        if (listener != null) {
            listener.onPageFinished(view, url);
        }
    }

    @Override
    public void onReceivedError(
            WebView view, WebResourceRequest request, WebResourceError error) {
        super.onReceivedError(view, request, error);
        if (!request.isForMainFrame()) {
            return;
        }
        forceNetworkNextMainFrame = false;
        int code = error.getErrorCode();
        if (code == ERROR_UNSUPPORTED_SCHEME) {
            return;
        }
        if (listener != null) {
            listener.onMainFrameError(code, request.getUrl().toString());
        }
    }

    @Override
    public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
        if (listener != null) {
            listener.onRenderProcessGone();
        }
        return true;
    }
}
