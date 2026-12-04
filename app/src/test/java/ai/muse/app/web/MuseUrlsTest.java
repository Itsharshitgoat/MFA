package ai.muse.app.web;

import android.net.Uri;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class MuseUrlsTest {

    @Test
    public void museAndMetaAuthHostsStayInApp() {
        assertTrue(MuseUrls.isInAppHost(Uri.parse("https://muse.ai/")));
        assertTrue(MuseUrls.isInAppHost(Uri.parse("https://www.muse.ai/spaces")));
        assertTrue(MuseUrls.isInAppHost(Uri.parse("https://agent.meta.ai/oidc/start")));
        assertTrue(MuseUrls.isInAppHost(Uri.parse("https://auth.meta.com/oidc")));
        assertTrue(MuseUrls.isInAppHost(Uri.parse("https://19698.od.auth.meta.com/login")));
        assertTrue(MuseUrls.isInAppHost(Uri.parse("https://accountscenter.meta.com/")));
        assertTrue(MuseUrls.isInAppHost(Uri.parse("https://www.facebook.com/oidc/")));
        assertTrue(MuseUrls.isInAppHost(Uri.parse("https://www.instagram.com/oauth/oidc/")));
        assertTrue(MuseUrls.isInAppHost(Uri.parse("https://accounts.google.com/o/oauth2/v2/auth")));

        assertFalse(MuseUrls.isInAppHost(Uri.parse("https://example.com/")));
        assertFalse(MuseUrls.isInAppHost(Uri.parse("https://notmuse.ai/")));
    }

    @Test
    public void authAndLoggedOutPathsAreBlockedFromPreloading() {
        assertFalse(MuseUrls.isSafePreloadUrl(Uri.parse("https://muse.ai/")));
        assertFalse(MuseUrls.isSafePreloadUrl(Uri.parse("https://muse.ai/oidc/logged-out")));
        assertFalse(MuseUrls.isSafePreloadUrl(Uri.parse("https://muse.ai/api/oidc/start")));
        assertFalse(MuseUrls.isSafePreloadUrl(Uri.parse("https://muse.ai/login")));
        assertFalse(MuseUrls.isSafePreloadUrl(Uri.parse("https://muse.ai/logout")));
        assertFalse(MuseUrls.isSafePreloadUrl(Uri.parse("https://muse.ai/business")));
        assertFalse(MuseUrls.isSafePreloadUrl(Uri.parse("https://agent.meta.ai/oidc/start")));
        assertFalse(MuseUrls.isSafePreloadUrl(Uri.parse("https://auth.meta.com/oidc")));
    }

    @Test
    public void safePreloadAllowsAuthenticatedAppRoutesOnly() {
        assertTrue(MuseUrls.isSafePreloadUrl(Uri.parse("https://muse.ai/chat")));
        assertTrue(MuseUrls.isSafePreloadUrl(Uri.parse("https://muse.ai/library")));
        assertTrue(MuseUrls.isSafePreloadUrl(Uri.parse("https://muse.ai/spaces")));
        assertFalse(MuseUrls.isSafePreloadUrl(Uri.parse("https://muse.ai/account/delete")));
        assertFalse(MuseUrls.isSafePreloadUrl(Uri.parse("https://external.example.org/docs")));
    }
}
