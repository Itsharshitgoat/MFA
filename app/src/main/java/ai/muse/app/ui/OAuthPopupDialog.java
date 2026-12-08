package ai.muse.app.ui;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatDialog;
import ai.muse.app.R;
import ai.muse.app.cache.MuseAssetCache;
import ai.muse.app.util.IntentRouter;
import ai.muse.app.web.MuseUrls;
import ai.muse.app.web.MuseWebViewFactory;

/**
 * In-app modal WebView dialog for OAuth / SSO popups (e.g., Meta, Google, Apple Sign-In),
 * sharing the app's persistent CookieManager with the primary WebView.
 */
public class OAuthPopupDialog extends AppCompatDialog {

    private final Message transportMessage;
    private WebView popupWebView;
    private TextView titleView;

    public OAuthPopupDialog(Context context, Message transportMessage) {
        super(context, R.style.Theme_Muse_Dialog);
        this.transportMessage = transportMessage;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        supportRequestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(R.layout.dialog_oauth);

        Window window = getWindow();
        if (window != null) {
            window.setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            );
        }

        titleView = findViewById(R.id.oauth_title);
        TextView closeButton = findViewById(R.id.oauth_close);
        FrameLayout container = findViewById(R.id.oauth_webview_container);

        if (closeButton != null) {
            closeButton.setOnClickListener(v -> dismiss());
        }

        popupWebView = new WebView(getContext());
        MuseWebViewFactory.configure(popupWebView, false);
        popupWebView.getSettings().setSupportMultipleWindows(false);

        popupWebView.setWebViewClient(new WebViewClient() {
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
                IntentRouter.handleExternalUri(getContext(), uri);
                if (view.getUrl() == null || view.getUrl().isEmpty()) {
                    dismiss();
                }
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                MuseAssetCache.flushCookiesAsync();
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                dismiss();
                return true;
            }
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (popupWebView != null && popupWebView.canGoBack()) {
                    popupWebView.goBack();
                } else {
                    dismiss();
                }
            }
        });

        popupWebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onReceivedTitle(WebView view, String title) {
                if (titleView != null && title != null && !title.trim().isEmpty()) {
                    titleView.setText(title);
                }
            }

            @Override
            public void onCloseWindow(WebView window) {
                MuseAssetCache.flushCookiesAsync();
                dismiss();
            }
        });

        if (container != null) {
            container.addView(
                    popupWebView,
                    new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                    )
            );
        }

        if (transportMessage != null && transportMessage.obj instanceof WebView.WebViewTransport) {
            WebView.WebViewTransport transport = (WebView.WebViewTransport) transportMessage.obj;
            transport.setWebView(popupWebView);
            transportMessage.sendToTarget();
        }
    }

    @Override
    public void dismiss() {
        MuseAssetCache.flushCookiesAsync();
        if (popupWebView != null) {
            try {
                popupWebView.stopLoading();
                popupWebView.destroy();
            } catch (Throwable ignored) {
            }
            popupWebView = null;
        }
        super.dismiss();
    }
}
