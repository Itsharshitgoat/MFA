package ai.muse.app.web;

import android.content.Context;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import java.util.Collections;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class MuseWebViewClientTest {

    @Test
    public void internalSpecialSchemesStayInWebViewWithoutExternalIntent() {
        Context context = RuntimeEnvironment.getApplication();
        MuseWebViewClient client = new MuseWebViewClient(context, null);
        WebView webView = new WebView(context);

        assertFalse(client.shouldOverrideUrlLoading(webView, fakeRequest("about:blank")));
        assertFalse(client.shouldOverrideUrlLoading(webView, fakeRequest("data:text/plain;base64,SGk=")));
        assertFalse(client.shouldOverrideUrlLoading(webView, fakeRequest("blob:https://muse.ai/1234")));
        assertFalse(client.shouldOverrideUrlLoading(webView, fakeRequest("https://muse.ai/chat")));
    }

    @Test
    public void onPageStartedEnforcesDefaultCacheModeForAuthPages() {
        Context context = RuntimeEnvironment.getApplication();
        MuseWebViewClient client = new MuseWebViewClient(context, null);
        WebView webView = new WebView(context);
        webView.getSettings().setCacheMode(WebSettings.LOAD_CACHE_ELSE_NETWORK);

        client.onPageStarted(webView, "https://muse.ai/login", null);

        assertEquals(WebSettings.LOAD_DEFAULT, webView.getSettings().getCacheMode());
    }

    private static WebResourceRequest fakeRequest(String url) {
        return new WebResourceRequest() {
            @Override
            public Uri getUrl() {
                return Uri.parse(url);
            }

            @Override
            public boolean isForMainFrame() {
                return true;
            }

            @Override
            public boolean isRedirect() {
                return false;
            }

            @Override
            public boolean hasGesture() {
                return false;
            }

            @Override
            public String getMethod() {
                return "GET";
            }

            @Override
            public Map<String, String> getRequestHeaders() {
                return Collections.emptyMap();
            }
        };
    }
}
