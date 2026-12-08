package ai.muse.app.cache;

import android.content.Context;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import java.util.Collections;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class MuseAssetCacheTest {

    @Test
    public void immutableChunksAndCdnAssetsAreCacheable() {
        assertTrue(MuseAssetCache.isCacheableImmutableAsset(
                Uri.parse("https://muse.ai/_next/static/immutable/chunks/20uah_b_ipnjn.js")));
        assertTrue(MuseAssetCache.isCacheableImmutableAsset(
                Uri.parse("https://muse.ai/_next/static/immutable/chunks/chunk.mjs")));
        assertTrue(MuseAssetCache.isCacheableImmutableAsset(
                Uri.parse("https://muse.ai/_next/static/immutable/chunks/0omlqpfhzol2_.css")));
        assertTrue(MuseAssetCache.isCacheableImmutableAsset(
                Uri.parse("https://muse.ai/_next/static/immutable/media/OptimisticAI_VF.woff2")));
        assertTrue(MuseAssetCache.isCacheableImmutableAsset(
                Uri.parse("https://muse.ai/images/landing/brand/muse-logo.svg")));
        assertTrue(MuseAssetCache.isCacheableImmutableAsset(
                Uri.parse("https://scontent.xx.fbcdn.net/v/avatar.webp")));
        assertTrue(MuseAssetCache.isCacheableImmutableAsset(
                Uri.parse("https://media.s.metaaiusercontent.com/render/preview.png")));
    }

    @Test
    public void apiAuthAndExternalUrlsAreNeverCachedAsStaticAssets() {
        assertFalse(MuseAssetCache.isCacheableImmutableAsset(Uri.parse("https://muse.ai/")));
        assertFalse(MuseAssetCache.isCacheableImmutableAsset(Uri.parse("https://muse.ai/chat")));
        assertFalse(MuseAssetCache.isCacheableImmutableAsset(Uri.parse("https://muse.ai/api/oidc/start")));
        assertFalse(MuseAssetCache.isCacheableImmutableAsset(Uri.parse("https://muse.ai/oidc/logged-out")));
        assertFalse(MuseAssetCache.isCacheableImmutableAsset(Uri.parse("https://auth.meta.com/app.js")));
        assertFalse(MuseAssetCache.isCacheableImmutableAsset(Uri.parse("http://muse.ai/_next/static/immutable/a.js")));
    }

    @Test
    public void mainFrameHtmlCachingRespectsAuthMethodAndRoutes() {
        Context context = RuntimeEnvironment.getApplication();
        MuseAssetCache.setAuthenticatedSession(context, false);
        assertFalse(MuseAssetCache.isCacheableMainFrameHtml(
                context, mainFrameRequest("https://muse.ai/chat", "GET", true)));

        MuseAssetCache.setAuthenticatedSession(context, true);
        assertTrue(MuseAssetCache.isCacheableMainFrameHtml(
                context, mainFrameRequest("https://muse.ai/chat", "GET", true)));
        assertFalse(MuseAssetCache.isCacheableMainFrameHtml(
                context, mainFrameRequest("https://muse.ai/chat", "POST", true)));
        assertFalse(MuseAssetCache.isCacheableMainFrameHtml(
                context, mainFrameRequest("https://muse.ai/login", "GET", true)));
        assertFalse(MuseAssetCache.isCacheableMainFrameHtml(
                context, mainFrameRequest("https://muse.ai/chat", "GET", false)));
    }

    private static WebResourceRequest mainFrameRequest(String url, String method, boolean mainFrame) {
        return new WebResourceRequest() {
            @Override
            public Uri getUrl() {
                return Uri.parse(url);
            }

            @Override
            public boolean isForMainFrame() {
                return mainFrame;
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
                return method;
            }

            @Override
            public Map<String, String> getRequestHeaders() {
                return Collections.emptyMap();
            }
        };
    }
}
