package ai.muse.app;

import android.app.Application;
import android.content.Context;
import android.content.MutableContextWrapper;
import android.content.SharedPreferences;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;
import ai.muse.app.cache.SnapshotManager;
import ai.muse.app.web.MuseWebViewFactory;

/**
 * Pre-warms Chromium WebView engine and persistent cookie/storage subsystems at process start
 * without dispatching unmonitored page loads before MainActivity attaches its clients.
 */
public class MuseApplication extends Application {

    private MutableContextWrapper mainWebViewContext;
    private WebView mainWebView;

    @Override
    public void onCreate() {
        super.onCreate();
        CookieManager.getInstance().setAcceptCookie(true);
        WebStorage.getInstance();
        prewarmWebViewEngine();
    }

    private void prewarmWebViewEngine() {
        if (mainWebView != null) {
            return;
        }
        try {
            mainWebViewContext = new MutableContextWrapper(this);
            mainWebView = new WebView(mainWebViewContext);
            MuseWebViewFactory.configure(mainWebView, false);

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

    public synchronized WebView acquireMainWebView(Context activityContext) {
        if (mainWebView == null) {
            mainWebViewContext = new MutableContextWrapper(activityContext);
            mainWebView = new WebView(mainWebViewContext);
            MuseWebViewFactory.configure(mainWebView, false);
        } else {
            mainWebViewContext.setBaseContext(activityContext);
            MuseWebViewFactory.updateCacheModeForNetwork(mainWebView);
        }

        ViewParent parent = mainWebView.getParent();
        if (parent instanceof ViewGroup) {
            ((ViewGroup) parent).removeView(mainWebView);
        }
        return mainWebView;
    }

    public synchronized void detachMainWebView() {
        if (mainWebView != null) {
            ViewParent parent = mainWebView.getParent();
            if (parent instanceof ViewGroup) {
                ((ViewGroup) parent).removeView(mainWebView);
            }
            if (mainWebViewContext != null) {
                mainWebViewContext.setBaseContext(this);
            }
        }
    }

    public synchronized void resetMainWebViewAfterCrash() {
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
}
