package ai.muse.app;

import android.app.Application;
import android.content.Context;
import android.content.MutableContextWrapper;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebStorage;
import android.webkit.WebView;
import androidx.annotation.Nullable;
import ai.muse.app.cache.MuseAssetCache;
import ai.muse.app.cache.SnapshotManager;
import ai.muse.app.notify.MuseMessageDispatcher;
import ai.muse.app.notify.MuseNotificationBridge;
import ai.muse.app.util.PermissionCoordinator;
import ai.muse.app.web.MuseUrls;
import ai.muse.app.web.MuseWebViewClient;
import ai.muse.app.web.MuseWebViewFactory;

/**
 * Pre-warms Chromium WebView engine and persistent cookie/storage subsystems at process start,
 * owning application-scoped notification/reply bridges so background monitoring and Direct Reply
 * keep running even after MainActivity closes.
 */
public class MuseApplication extends Application {

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private MutableContextWrapper mainWebViewContext;
    private WebView mainWebView;
    private MuseNotificationBridge notificationBridge;
    private volatile boolean uiInForeground = false;
    private boolean headlessClientsAttached = false;
    private int headlessLoadGeneration = 0;

    @Override
    public void onCreate() {
        super.onCreate();
        CookieManager.getInstance().setAcceptCookie(true);
        WebStorage.getInstance();
        notificationBridge = new MuseNotificationBridge(this);
        prewarmWebViewEngine();
    }

    private void prewarmWebViewEngine() {
        if (mainWebView != null) {
            return;
        }
        try {
            createMainWebView(this);

            SharedPreferences prefs = getSharedPreferences("muse_app_meta", MODE_PRIVATE);
            int lastVersion = prefs.getInt("version_code", 0);
            if (lastVersion < 2) {
                SnapshotManager.clearState(this);
            }
            if (lastVersion != BuildConfig.VERSION_CODE) {
                prefs.edit().putInt("version_code", BuildConfig.VERSION_CODE).apply();
            }
        } catch (Throwable ignored) {
            mainWebView = null;
            mainWebViewContext = null;
        }
    }

    private void createMainWebView(Context baseContext) {
        mainWebViewContext = new MutableContextWrapper(baseContext);
        mainWebView = new WebView(mainWebViewContext);
        MuseWebViewFactory.configure(mainWebView, false);
        if (notificationBridge == null) {
            notificationBridge = new MuseNotificationBridge(this);
        }
        mainWebView.addJavascriptInterface(notificationBridge, MuseNotificationBridge.BRIDGE_NAME);
        MuseMessageDispatcher.attachReplyBridge(mainWebView, this);
    }

    public void setForegroundUiState(
            boolean inForeground,
            @Nullable PermissionCoordinator coordinator,
            @Nullable Runnable onNotificationPermissionGranted) {
        this.uiInForeground = inForeground;
        if (mainWebView != null) {
            MuseWebViewFactory.setForegroundRendererPriority(mainWebView, inForeground);
        }
        if (notificationBridge != null) {
            notificationBridge.attachPermissionCoordinator(
                    inForeground ? coordinator : null,
                    onNotificationPermissionGranted
            );
        }
    }

    public synchronized WebView acquireMainWebView(Context activityContext) {
        if (mainWebView == null) {
            createMainWebView(activityContext);
        } else {
            mainWebViewContext.setBaseContext(activityContext);
            MuseWebViewFactory.updateCacheModeForNetwork(mainWebView);
        }
        MuseWebViewFactory.setForegroundRendererPriority(mainWebView, true);
        headlessClientsAttached = false;

        ViewParent parent = mainWebView.getParent();
        if (parent instanceof ViewGroup) {
            ((ViewGroup) parent).removeView(mainWebView);
        }
        return mainWebView;
    }

    public synchronized void detachMainWebView(boolean keepBackgroundAlive) {
        uiInForeground = false;
        if (notificationBridge != null) {
            notificationBridge.attachPermissionCoordinator(null, null);
        }
        if (mainWebView != null) {
            ViewParent parent = mainWebView.getParent();
            if (parent instanceof ViewGroup) {
                ((ViewGroup) parent).removeView(mainWebView);
            }
            mainWebView.setDownloadListener(null);
            if (mainWebViewContext != null) {
                mainWebViewContext.setBaseContext(this);
            }
            if (keepBackgroundAlive) {
                MuseWebViewFactory.setForegroundRendererPriority(mainWebView, false);
                attachHeadlessClientsLocked(false);
                mainWebView.onResume();
                MuseMessageDispatcher.updateWebViewState(mainWebView, true);
                mainWebView.evaluateJavascript(
                        MuseNotificationBridge.JS_INSTALL_NOTIFICATION_BRIDGE
                                + "window.__museInBackground=true;"
                                + "if(window.__museStartBgObserver)window.__museStartBgObserver(false);",
                        null
                );
            } else {
                headlessClientsAttached = false;
                mainWebView.setWebChromeClient(new HeadlessWebChromeClient());
                mainWebView.setWebViewClient(new android.webkit.WebViewClient());
                mainWebView.onPause();
                MuseMessageDispatcher.updateWebViewState(null, false);
            }
        }
    }

    public synchronized void ensureBackgroundWebViewMonitoring() {
        if (uiInForeground || !MuseAssetCache.hasAuthenticatedSession(this)) {
            return;
        }
        if (mainWebView == null) {
            createMainWebView(this);
        }
        if (!headlessClientsAttached) {
            attachHeadlessClientsLocked(true);
        }
        mainWebView.onResume();

        String currentUrl = mainWebView.getUrl();
        if (currentUrl == null || currentUrl.isEmpty() || "about:blank".equals(currentUrl)) {
            mainWebView.loadUrl(SnapshotManager.getStartUrl(this));
        } else {
            Uri uri = Uri.parse(currentUrl);
            boolean authUrl = MuseUrls.isMuseHost(uri) && !MuseUrls.isLoginOrAuthPage(uri);
            if (authUrl) {
                MuseMessageDispatcher.updateWebViewState(mainWebView, true);
                mainWebView.evaluateJavascript(
                        MuseNotificationBridge.JS_INSTALL_NOTIFICATION_BRIDGE
                                + "window.__museInBackground=true;"
                                + "if(window.__museStartBgObserver)window.__museStartBgObserver(false);"
                                + "if(window.__museCheckBgUpdates)window.__museCheckBgUpdates();",
                        null
                );
            }
        }
    }

    public synchronized void triggerBackgroundCheck() {
        if (uiInForeground || !MuseAssetCache.hasAuthenticatedSession(this)) {
            return;
        }
        if (mainWebView == null) {
            ensureBackgroundWebViewMonitoring();
            return;
        }
        mainWebView.evaluateJavascript(
                "if(window.__museInBackground&&window.__museCheckBgUpdates)window.__museCheckBgUpdates();",
                null
        );
    }

    public synchronized void resetMainWebViewAfterCrash() {
        headlessClientsAttached = false;
        if (mainWebView != null) {
            ViewParent parent = mainWebView.getParent();
            if (parent instanceof ViewGroup) {
                ((ViewGroup) parent).removeView(mainWebView);
            }
            try {
                mainWebView.destroy();
            } catch (Throwable ignored) {
            }
            mainWebView = null;
            mainWebViewContext = null;
        }
    }

    private void attachHeadlessClientsLocked(boolean preserveBaselineOnLoad) {
        if (mainWebView == null) {
            return;
        }
        headlessClientsAttached = true;
        mainWebView.setWebChromeClient(new HeadlessWebChromeClient());
        mainWebView.setWebViewClient(new MuseWebViewClient(this, new MuseWebViewClient.Listener() {
            @Override
            public void onPageStarted(String url) {
                headlessLoadGeneration++;
                if (url != null && MuseUrls.isLoginOrAuthPage(Uri.parse(url))) {
                    MuseMessageDispatcher.updateWebViewState(mainWebView, false);
                }
            }

            @Override
            public void onFirstVisualCommit(WebView view, String url) {
                view.evaluateJavascript(MuseNotificationBridge.JS_INSTALL_NOTIFICATION_BRIDGE, null);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (uiInForeground || view == null || url == null) {
                    return;
                }
                final int gen = headlessLoadGeneration;
                Uri uri = Uri.parse(url);
                boolean authUrl = MuseUrls.isMuseHost(uri)
                        && !MuseUrls.isLoginOrAuthPage(uri)
                        && MuseAssetCache.hasAuthenticatedSession(MuseApplication.this);
                view.evaluateJavascript(MuseNotificationBridge.JS_INSTALL_NOTIFICATION_BRIDGE, null);
                if (authUrl) {
                    MuseMessageDispatcher.updateWebViewState(view, true);
                    final String preserveArg = preserveBaselineOnLoad ? "true" : "false";
                    mainHandler.postDelayed(() -> {
                        if (!uiInForeground
                                && mainWebView == view
                                && gen == headlessLoadGeneration
                                && MuseAssetCache.hasAuthenticatedSession(MuseApplication.this)) {
                            String liveUrl = view.getUrl();
                            if (liveUrl != null && MuseUrls.isLoginOrAuthPage(Uri.parse(liveUrl))) {
                                return;
                            }
                            view.evaluateJavascript(
                                    "window.__museInBackground=true;"
                                            + "if(window.__museStartBgObserver)window.__museStartBgObserver("
                                            + preserveArg + ");"
                                            + "if(window.__museCheckBgUpdates)window.__museCheckBgUpdates();",
                                    null
                            );
                        }
                    }, preserveBaselineOnLoad ? 1800L : 200L);
                } else {
                    MuseMessageDispatcher.updateWebViewState(view, false);
                }
            }

            @Override
            public void onMainFrameError(int errorCode, String failingUrl) {
            }

            @Override
            public void onRenderProcessGone() {
                MuseMessageDispatcher.updateWebViewState(null, false);
                resetMainWebViewAfterCrash();
            }
        }));
    }

    private static final class HeadlessWebChromeClient extends WebChromeClient {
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
        public void onPermissionRequest(PermissionRequest request) {
            request.deny();
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(
                String origin, GeolocationPermissions.Callback callback) {
            callback.invoke(origin, false, false);
        }
    }
}
