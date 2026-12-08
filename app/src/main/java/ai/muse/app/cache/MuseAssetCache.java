package ai.muse.app.cache;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.LruCache;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import androidx.annotation.Nullable;
import ai.muse.app.web.MuseUrls;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Persistent RAM + disk cache for muse.ai immutable static assets, CDN media,
 * and authenticated HTML shells so reopening the app restores cleanly without network reloads
 * unless the user manually triggers a refresh.
 */
public final class MuseAssetCache {

    private static final int MEMORY_CACHE_BYTES = 16 * 1024 * 1024;
    private static final long MAX_DISK_CACHE_BYTES = 128L * 1024L * 1024L;
    private static final long MAX_PAGE_DISK_CACHE_BYTES = 32L * 1024L * 1024L;
    private static final int MAX_SINGLE_ASSET_BYTES = 10 * 1024 * 1024;
    private static final String ASSET_CACHE_DIR = "muse_immutable_assets_v1";
    private static final String PAGE_CACHE_DIR = "muse_html_pages_v1";
    private static final String PREFS_AUTH_CACHE = "muse_auth_cache_prefs";
    private static final String KEY_HAS_AUTH_SESSION = "has_auth_session";

    private static final LruCache<String, CachedAsset> MEMORY_CACHE =
            new LruCache<String, CachedAsset>(MEMORY_CACHE_BYTES) {
                @Override
                protected int sizeOf(String key, CachedAsset value) {
                    return value.data.length;
                }
            };

    private static final Set<String> IN_FLIGHT_PREFETCH = ConcurrentHashMap.newKeySet();
    private static final ExecutorService DISK_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final ExecutorService PREFETCH_EXECUTOR = Executors.newFixedThreadPool(3);
    private static final AtomicInteger DISK_WRITE_COUNT = new AtomicInteger(0);

    private MuseAssetCache() {
    }

    /**
     * Flushes Chromium WebView cookies asynchronously so UI and page commits do not stall.
     */
    public static void flushCookiesAsync() {
        DISK_EXECUTOR.execute(() -> {
            try {
                CookieManager.getInstance().flush();
            } catch (Throwable ignored) {
            }
        });
    }

    public static void setAuthenticatedSession(Context context, boolean authenticated) {
        context.getSharedPreferences(PREFS_AUTH_CACHE, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_HAS_AUTH_SESSION, authenticated)
                .apply();
    }

    public static boolean hasAuthenticatedSession(Context context) {
        return context.getSharedPreferences(PREFS_AUTH_CACHE, Context.MODE_PRIVATE)
                .getBoolean(KEY_HAS_AUTH_SESSION, false);
    }

    public static void clearPageCache(Context context) {
        for (String key : MEMORY_CACHE.snapshot().keySet()) {
            if (key.startsWith("page:")) {
                MEMORY_CACHE.remove(key);
            }
        }
        final Context appCtx = context.getApplicationContext();
        DISK_EXECUTOR.execute(() -> {
            File dir = new File(appCtx.getCacheDir(), PAGE_CACHE_DIR);
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        });
    }

    public static void invalidatePageEntry(Context context, @Nullable String url) {
        if (url == null) {
            return;
        }
        String key = stripFragment(url);
        MEMORY_CACHE.remove("page:" + key);
        final Context appCtx = context.getApplicationContext();
        DISK_EXECUTOR.execute(() -> {
            File file = getPageCacheFile(appCtx, key);
            if (file.exists()) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        });
    }

    public static boolean hasCachedPage(Context context, @Nullable String url) {
        if (url == null) {
            return false;
        }
        String key = stripFragment(url);
        return MEMORY_CACHE.get("page:" + key) != null || getPageCacheFile(context, key).exists();
    }

    public static boolean isCacheableImmutableAsset(@Nullable Uri uri) {
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        String host = uri.getHost();
        if (host == null) {
            return false;
        }
        String lowerHost = host.toLowerCase(Locale.US);
        String path = uri.getPath();
        if (path == null) {
            return false;
        }
        if ("muse.ai".equals(lowerHost) || "www.muse.ai".equals(lowerHost)) {
            if (path.startsWith("/_next/static/immutable/")) {
                return true;
            }
            if (path.startsWith("/images/")) {
                return hasStaticAssetExtension(path);
            }
            return false;
        }
        // Cache immutable Meta CDN static media/assets (never API/HTML)
        if (lowerHost.endsWith(".fbcdn.net")
                || lowerHost.endsWith(".cdninstagram.com")
                || lowerHost.endsWith(".metaaiusercontent.com")
                || lowerHost.endsWith(".ecto1usercontent.com")) {
            return hasStaticAssetExtension(path);
        }
        return false;
    }

    private static boolean hasStaticAssetExtension(String path) {
        String lower = path.toLowerCase(Locale.US);
        return lower.endsWith(".svg")
                || lower.endsWith(".png")
                || lower.endsWith(".webp")
                || lower.endsWith(".jpg")
                || lower.endsWith(".jpeg")
                || lower.endsWith(".woff2")
                || lower.endsWith(".woff")
                || lower.endsWith(".css")
                || lower.endsWith(".js")
                || lower.endsWith(".mjs");
    }

    public static boolean isCacheableMainFrameHtml(
            Context context, WebResourceRequest request) {
        if (request == null || !request.isForMainFrame()) {
            return false;
        }
        if (!"GET".equalsIgnoreCase(request.getMethod())) {
            return false;
        }
        if (!hasAuthenticatedSession(context)) {
            return false;
        }
        Uri uri = request.getUrl();
        return MuseUrls.isHttpOrHttps(uri)
                && MuseUrls.isMuseHost(uri)
                && !MuseUrls.isLoginOrAuthPage(uri);
    }

    @Nullable
    public static WebResourceResponse interceptIfCacheable(
            Context context, WebResourceRequest request, boolean forceNetworkRefresh) {
        if (request == null || !"GET".equalsIgnoreCase(request.getMethod())) {
            return null;
        }
        Uri uri = request.getUrl();
        String origin = findHeaderIgnoreCase(request.getRequestHeaders(), "Origin");

        if (isCacheableImmutableAsset(uri)) {
            String url = uri.toString();
            CachedAsset memHit = MEMORY_CACHE.get(url);
            if (memHit != null) {
                return buildAssetResponse(memHit, origin);
            }
            File cacheFile = getAssetCacheFile(context, url);
            CachedAsset diskHit = readFromDisk(cacheFile);
            if (diskHit != null) {
                MEMORY_CACHE.put(url, diskHit);
                return buildAssetResponse(diskHit, origin);
            }
            CachedAsset fetched = fetchAndCacheAsset(context, url);
            return fetched != null ? buildAssetResponse(fetched, origin) : null;
        }

        if (isCacheableMainFrameHtml(context, request)) {
            String key = stripFragment(uri.toString());
            if (!forceNetworkRefresh) {
                CachedAsset memPage = MEMORY_CACHE.get("page:" + key);
                if (memPage != null) {
                    return buildHtmlResponse(memPage);
                }
                CachedAsset diskPage = readFromDisk(getPageCacheFile(context, key));
                if (diskPage != null) {
                    MEMORY_CACHE.put("page:" + key, diskPage);
                    return buildHtmlResponse(diskPage);
                }
            } else {
                invalidatePageEntry(context, key);
            }
        }
        return null;
    }

    public static void warmPageHtmlAsync(
            Context context, @Nullable String url, @Nullable String userAgent) {
        if (url == null || !hasAuthenticatedSession(context)) {
            return;
        }
        Uri uri = Uri.parse(url);
        if (!MuseUrls.isMuseHost(uri) || MuseUrls.isLoginOrAuthPage(uri)) {
            return;
        }
        String key = stripFragment(url);
        if (!IN_FLIGHT_PREFETCH.add("page:" + key)) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        PREFETCH_EXECUTOR.execute(() -> {
            try {
                fetchAndCacheHtml(appContext, key, userAgent);
            } finally {
                IN_FLIGHT_PREFETCH.remove("page:" + key);
            }
        });
    }

    public static void prefetchAssetsAsync(Context context, List<String> urls) {
        if (urls == null || urls.isEmpty()) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        for (String url : urls) {
            if (url == null) {
                continue;
            }
            Uri uri = Uri.parse(url);
            if (!isCacheableImmutableAsset(uri)) {
                continue;
            }
            if (MEMORY_CACHE.get(url) != null || getAssetCacheFile(appContext, url).exists()) {
                continue;
            }
            if (!IN_FLIGHT_PREFETCH.add(url)) {
                continue;
            }
            PREFETCH_EXECUTOR.execute(() -> {
                try {
                    fetchAndCacheAsset(appContext, url);
                } finally {
                    IN_FLIGHT_PREFETCH.remove(url);
                }
            });
        }
    }

    @Nullable
    private static CachedAsset fetchAndCacheAsset(Context context, String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(4500);
            conn.setReadTimeout(7000);
            conn.setInstanceFollowRedirects(true);
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                return null;
            }
            String rawContentType = conn.getContentType();
            if (rawContentType != null && rawContentType.toLowerCase(Locale.US).contains("text/html")) {
                // Reject captive-portal or soft-404 HTML responses for immutable static assets
                return null;
            }
            int contentLen = conn.getContentLength();
            if (contentLen > MAX_SINGLE_ASSET_BYTES) {
                return null;
            }
            byte[] payload = readStreamLimited(conn.getInputStream(), contentLen);
            if (payload == null || payload.length == 0) {
                return null;
            }
            String mime = resolveMimeType(url, conn.getContentType());
            CachedAsset asset = new CachedAsset(mime, null, payload);
            MEMORY_CACHE.put(url, asset);
            writeToDiskAsync(
                    context.getApplicationContext(),
                    getAssetCacheFile(context.getApplicationContext(), url),
                    asset
            );
            return asset;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static void fetchAndCacheHtml(
            Context appContext, String url, @Nullable String userAgent) {
        HttpURLConnection conn = null;
        try {
            String currentUrl = url;
            for (int redirects = 0; redirects < 4; redirects++) {
                if (!hasAuthenticatedSession(appContext)) {
                    return;
                }
                Uri currentUri = Uri.parse(currentUrl);
                if (!MuseUrls.isHttpOrHttps(currentUri)
                        || !MuseUrls.isMuseHost(currentUri)
                        || MuseUrls.isLoginOrAuthPage(currentUri)) {
                    invalidatePageEntry(appContext, url);
                    return;
                }
                String cookies = CookieManager.getInstance().getCookie(currentUrl);
                if (cookies == null || cookies.isEmpty()) {
                    return;
                }
                conn = (HttpURLConnection) new URL(currentUrl).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(4500);
                conn.setReadTimeout(7000);
                conn.setInstanceFollowRedirects(false);
                conn.setRequestProperty("Cookie", cookies);
                if (userAgent != null && !userAgent.isEmpty()) {
                    conn.setRequestProperty("User-Agent", userAgent);
                }
                conn.setRequestProperty("Accept", "text/html,application/xhtml+xml");
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    applySetCookies(conn, currentUrl);
                    String location = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (location == null || location.isEmpty()) {
                        return;
                    }
                    URL resolved = new URL(new URL(currentUrl), location);
                    currentUrl = resolved.toString();
                    continue;
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    return;
                }
                break;
            }
            if (conn == null) {
                return;
            }

            applySetCookies(conn, currentUrl);

            String contentType = conn.getContentType();
            if (contentType == null || !contentType.toLowerCase(Locale.US).contains("text/html")) {
                return;
            }

            byte[] payload = readStreamLimited(conn.getInputStream(), conn.getContentLength());
            if (payload == null || payload.length < 256) {
                return;
            }
            String htmlPreview = new String(
                    payload,
                    0,
                    Math.min(payload.length, 32768),
                    StandardCharsets.UTF_8
            );
            if (htmlPreview.contains("hatch.login") || htmlPreview.contains("landing-hero-login")) {
                invalidatePageEntry(appContext, url);
                return;
            }
            if (!hasAuthenticatedSession(appContext)) {
                return;
            }

            String csp = conn.getHeaderField("Content-Security-Policy");
            CachedAsset page = new CachedAsset("text/html", csp, payload);
            MEMORY_CACHE.put("page:" + url, page);
            writeToDiskAsync(appContext, getPageCacheFile(appContext, url), page);
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static void applySetCookies(HttpURLConnection conn, String targetUrl) {
        List<String> setCookies = conn.getHeaderFields().get("Set-Cookie");
        if (setCookies != null && !setCookies.isEmpty()) {
            CookieManager cm = CookieManager.getInstance();
            for (String sc : setCookies) {
                if (sc != null) {
                    cm.setCookie(targetUrl, sc);
                }
            }
            cm.flush();
        }
    }

    @Nullable
    private static String findHeaderIgnoreCase(
            @Nullable Map<String, String> headers, String targetKey) {
        if (headers == null || headers.isEmpty()) {
            return null;
        }
        String direct = headers.get(targetKey);
        if (direct != null) {
            return direct;
        }
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (targetKey.equalsIgnoreCase(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    @Nullable
    private static byte[] readStreamLimited(InputStream is, int contentLen) throws Exception {
        try (InputStream in = is;
             ByteArrayOutputStream bos = new ByteArrayOutputStream(
                     contentLen > 0 ? Math.min(contentLen, MAX_SINGLE_ASSET_BYTES) : 16384)) {
            byte[] buf = new byte[16384];
            int total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > MAX_SINGLE_ASSET_BYTES) {
                    return null;
                }
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        }
    }

    private static WebResourceResponse buildAssetResponse(
            CachedAsset asset, @Nullable String requestOrigin) {
        String encoding = isTextMime(asset.mimeType) ? "utf-8" : null;
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "public, max-age=31536000, immutable");
        headers.put(
                "Access-Control-Allow-Origin",
                requestOrigin != null && !requestOrigin.isEmpty() ? requestOrigin : "https://muse.ai"
        );
        headers.put("Vary", "Origin");
        return new WebResourceResponse(
                asset.mimeType,
                encoding,
                HttpURLConnection.HTTP_OK,
                "OK",
                headers,
                new ByteArrayInputStream(asset.data)
        );
    }

    private static WebResourceResponse buildHtmlResponse(CachedAsset page) {
        Map<String, String> headers = new HashMap<>();
        if (page.csp != null && !page.csp.isEmpty()) {
            headers.put("Content-Security-Policy", page.csp);
        }
        headers.put("Cache-Control", "private, max-age=0");
        return new WebResourceResponse(
                "text/html",
                "utf-8",
                HttpURLConnection.HTTP_OK,
                "OK",
                headers,
                new ByteArrayInputStream(page.data)
        );
    }

    private static void writeToDiskAsync(Context appContext, File file, CachedAsset asset) {
        DISK_EXECUTOR.execute(() -> {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            File tmp = new File(file.getAbsolutePath() + ".tmp");
            byte[] mimeBytes = asset.mimeType.getBytes(StandardCharsets.UTF_8);
            byte[] cspBytes = asset.csp != null
                    ? asset.csp.getBytes(StandardCharsets.UTF_8)
                    : new byte[0];
            try (DataOutputStream dos = new DataOutputStream(
                    new BufferedOutputStream(new FileOutputStream(tmp), 32768))) {
                dos.writeInt(0x4D555332); // Magic v2
                dos.writeInt(mimeBytes.length);
                dos.write(mimeBytes);
                dos.writeInt(cspBytes.length);
                if (cspBytes.length > 0) {
                    dos.write(cspBytes);
                }
                dos.writeInt(asset.data.length);
                dos.write(asset.data);
                dos.flush();
                //noinspection ResultOfMethodCallIgnored
                tmp.renameTo(file);
            } catch (Throwable ignored) {
            } finally {
                if (tmp.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
            }
            if ((DISK_WRITE_COUNT.incrementAndGet() % 24) == 0) {
                pruneDiskCacheIfNeeded(
                        new File(appContext.getCacheDir(), ASSET_CACHE_DIR),
                        MAX_DISK_CACHE_BYTES
                );
                pruneDiskCacheIfNeeded(
                        new File(appContext.getCacheDir(), PAGE_CACHE_DIR),
                        MAX_PAGE_DISK_CACHE_BYTES
                );
            }
        });
    }

    @Nullable
    private static CachedAsset readFromDisk(File file) {
        if (!file.exists() || file.length() < 16 || file.length() > MAX_SINGLE_ASSET_BYTES + 65536) {
            return null;
        }
        try (DataInputStream dis = new DataInputStream(
                new BufferedInputStream(new FileInputStream(file), 32768))) {
            int magic = dis.readInt();
            if (magic != 0x4D555332) {
                return null;
            }
            int mimeLen = dis.readInt();
            if (mimeLen <= 0 || mimeLen > 255) {
                return null;
            }
            byte[] mimeBuf = new byte[mimeLen];
            dis.readFully(mimeBuf);
            int cspLen = dis.readInt();
            if (cspLen < 0 || cspLen > 65536) {
                return null;
            }
            String csp = null;
            if (cspLen > 0) {
                byte[] cspBuf = new byte[cspLen];
                dis.readFully(cspBuf);
                csp = new String(cspBuf, StandardCharsets.UTF_8);
            }
            int dataLen = dis.readInt();
            if (dataLen <= 0 || dataLen > MAX_SINGLE_ASSET_BYTES) {
                return null;
            }
            byte[] payload = new byte[dataLen];
            dis.readFully(payload);
            return new CachedAsset(new String(mimeBuf, StandardCharsets.UTF_8), csp, payload);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void pruneDiskCacheIfNeeded(@Nullable File dir, long maxBytes) {
        if (dir == null || !dir.exists()) {
            return;
        }
        File[] files = dir.listFiles((d, name) -> !name.endsWith(".tmp"));
        if (files == null || files.length == 0) {
            return;
        }
        long total = 0L;
        for (File f : files) {
            total += f.length();
        }
        if (total <= maxBytes) {
            return;
        }
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (File f : files) {
            long len = f.length();
            if (f.delete()) {
                total -= len;
            }
            if (total <= (maxBytes * 3L) / 4L) {
                break;
            }
        }
    }

    private static File getAssetCacheFile(Context context, String url) {
        File dir = new File(context.getCacheDir(), ASSET_CACHE_DIR);
        return new File(dir, sha256Hex(url));
    }

    private static File getPageCacheFile(Context context, String url) {
        File dir = new File(context.getCacheDir(), PAGE_CACHE_DIR);
        return new File(dir, sha256Hex(url));
    }

    private static String stripFragment(String url) {
        int hash = url.indexOf('#');
        return hash >= 0 ? url.substring(0, hash) : url;
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Throwable e) {
            return Integer.toHexString(input.hashCode());
        }
    }

    private static String resolveMimeType(String url, @Nullable String headerContentType) {
        String lower = url.toLowerCase(Locale.US);
        int q = lower.indexOf('?');
        if (q >= 0) {
            lower = lower.substring(0, q);
        }
        if (lower.endsWith(".js") || lower.endsWith(".mjs")) {
            return "application/javascript";
        }
        if (lower.endsWith(".css")) {
            return "text/css";
        }
        if (lower.endsWith(".woff2")) {
            return "font/woff2";
        }
        if (lower.endsWith(".woff")) {
            return "font/woff";
        }
        if (lower.endsWith(".svg")) {
            return "image/svg+xml";
        }
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".webp")) {
            return "image/webp";
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".json")) {
            return "application/json";
        }
        if (headerContentType != null && !headerContentType.isEmpty()) {
            int semi = headerContentType.indexOf(';');
            return (semi >= 0 ? headerContentType.substring(0, semi) : headerContentType).trim();
        }
        return "application/octet-stream";
    }

    private static boolean isTextMime(String mime) {
        return mime.startsWith("text/")
                || "application/javascript".equals(mime)
                || "application/json".equals(mime)
                || "image/svg+xml".equals(mime);
    }

    private static final class CachedAsset {
        final String mimeType;
        @Nullable final String csp;
        final byte[] data;

        CachedAsset(String mimeType, @Nullable String csp, byte[] data) {
            this.mimeType = mimeType;
            this.csp = csp;
            this.data = data;
        }
    }
}
