# Muse Android Application (`app.md`)

## 1. Overview
A native-feeling Android application written in **Java** dedicated to **`https://muse.ai/`**.

- **100% `muse.ai` Web UI:** Uses `muse.ai`'s own built-in interface and bottom navigation tabs automatically—no custom Android bottom tab bar is added on top.
- **Native Speed & Continuity:** Eliminates cold-start white flashes, repeated logins, and visible loading spinners by combining persistent WebView state, instant last-screen visual continuity, smart background preloading, and hardware-accelerated rendering.
- **App Icon:** Uses the provided [icon.png](icon.png) across all Android launcher icon densities and adaptive icon layers.

---

## 2. Core Capabilities & User Experience

### 2.1 Persistent Login & Session State
- **Sign in once:** On first launch, the user signs in directly on `muse.ai` (including standard login screens and third-party OAuth/SSO popups such as Meta or Google).
- **Always remembered:** Cookies (`CookieManager`), DOM `localStorage`, `sessionStorage`, IndexedDB, Service Workers, and HTTP caches are persisted and flushed automatically on navigation, page completion, and app backgrounding.
- **No forced re-login:** Reopening the app restores the authenticated session immediately until the user explicitly logs out inside `muse.ai`.

### 2.2 Instant Open & Zero-Lag Continuity
- **WebView Engine Pre-Warming (`MuseApplication`):** Initializes `CookieManager`, `WebStorage`, and the WebView process immediately when the app process starts.
- **Keep-Alive on Back / Minimize:** Pressing Back at the root screen (or switching apps) moves the task to the background (`moveTaskToBack`) instead of tearing down the live `WebView`, making resume instantaneous (`0ms` reload).
- **Cold-Start Snapshot Continuity (`SnapshotManager`):**
  - When the app is paused/backgrounded, a lightweight viewport snapshot of the active screen (plus the last URL) is saved to app-private cache.
  - If Android kills the process and the user later cold-starts the app, the snapshot is shown immediately instead of a blank screen or spinner, then crossfades smoothly as soon as the live `WebView` finishes its first visual commit (`onPageCommitVisible`).
- **Network Resilience:** Monitors connectivity via `ConnectivityManager.NetworkCallback`. When offline, serves cached resources (`LOAD_CACHE_ELSE_NETWORK` fallback) and quietly refreshes once back online without breaking user flow.

### 2.3 Staged Sequential Background Preloading
To make switching between sections/tabs inside `muse.ai` feel instant without overwhelming CPU, memory, or bandwidth:
1. **Priority 1 — Active Tab First:** On startup, the primary visible `WebView` gets 100% priority so the landing view becomes interactive immediately.
2. **Auth Gate:** Background preloading remains idle while on login/authentication pages and only activates after the user is signed in.
3. **Sequential Background Queue (`BackgroundPreloadCoordinator`):**
   - Once the active page settles, a lightweight JS inspection reads the navigation links/tabs rendered inside `muse.ai` (plus common `muse.ai` paths discovered during navigation).
   - Routes/tabs **2 -> 3 -> 4 -> 5** are preloaded **one at a time sequentially** (never all simultaneously) in a muted, offscreen background `WebView` that shares the exact same `CookieManager`, `WebStorage`, Service Worker, and HTTP cache.
   - Preloaded routes warm JS chunks, CSS, fonts, images, and read-only view data in the shared browser cache and can keep warm state ready so tapping tabs inside `muse.ai` renders instantaneously.
4. **Navigation Auto-Preloading:** As the user navigates within `muse.ai`, newly discovered safe in-app routes are queued at low/idle priority in the background.
5. **Safety Guardrails:** Background preloading never triggers state-changing/POST actions, pauses automatically on low battery or metered constraints if configured, and respects Android lifecycle limits.

### 2.4 Smooth Rendering & Native Polish
- Full hardware acceleration (`android:hardwareAccelerated="true"`), `WebSettings.setOffscreenPreRaster(true)` (API 23+) for smooth scroll, and edge-to-edge layout.
- Proper `WindowInsetsCompat` + `IME` (`adjustResize`) handling so Android status/navigation bars and the soft keyboard never overlap `muse.ai`'s bottom navigation bar or chat input field.
- Overscroll/tap polish and zero interfering wrapper UI (no URL bar, no browser chrome, no clunky pull-to-refresh conflicting with vertical chat scrolling).

---

## 3. Permissions & Android Intents

### 3.1 Dynamic Runtime Permissions (Asked Only When Needed)
Permissions are **not** requested all at startup; each permission is requested dynamically via `ActivityResultLauncher` only when `muse.ai` triggers the feature:
- **Microphone (`RECORD_AUDIO`):** Requested when voice input/recording is triggered in `muse.ai`.
- **Camera (`CAMERA`):** Requested when `muse.ai` requests live camera access or when the user chooses "Take Photo" in a file upload prompt.
- **Media / Storage (`READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `READ_EXTERNAL_STORAGE` on older Android):** Used when needed alongside Android's native Photo Picker / `ACTION_GET_CONTENT` for file uploads and downloads.
- **Notifications (`POST_NOTIFICATIONS` on Android 13+):** Requested when download notifications or web notifications are triggered.
- **Location (`ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION`):** Requested only if `muse.ai` prompts for geolocation.

### 3.2 Native Intents & System Integration
- **File Uploads (`onShowFileChooser`):** Launches Android's system file/media chooser (`ACTION_GET_CONTENT` with multi-select support) plus optional Camera capture (`MediaStore.ACTION_IMAGE_CAPTURE`).
- **File Downloads (`DownloadListener` + `BlobDownloadHelper`):** Downloads standard URLs through Android's `DownloadManager` and handles JavaScript `blob:` / `data:` downloads cleanly to the device `Downloads` folder.
- **OAuth Popups (`onCreateWindow`):** Opens sign-in popups (e.g., Meta, Google, Apple auth) inside a seamless in-app modal `WebView` sharing cookies with the main session, closing automatically upon auth completion.
- **Smart Link Routing (`IntentRouter`):**
  - Keeps `muse.ai` links and auth provider flows inside the app.
  - Opens external third-party links via Chrome Custom Tabs (or system browser fallback via `Intent.ACTION_VIEW`).
  - Handles `mailto:`, `tel:`, `sms:`, and `intent://` schemes natively.
- **Deep Links & Share Support:**
  - `VIEW` intent filter for `https://muse.ai/*` and `http://muse.ai/*` so tapping Muse links can open straight into the app.
  - Optional `ACTION_SEND` support to share text/links/files directly into Muse.

---

## 4. Planned Technical Architecture (Java)

### 4.1 Project Configuration
- **Language:** Java (Java 17 source/target compatibility for Android Gradle Plugin)
- **Target SDKs:** `minSdk 26` (Android 8.0+) / `compileSdk 35` / `targetSdk 35`
- **Dependencies:** Minimal, standard AndroidX libraries only (`appcompat`, `webkit`, `browser` for Custom Tabs, `activity`, `core`) to keep the APK lightweight and fast.

### 4.2 Module / Package Layout
```text
app/src/main/java/ai/muse/app/
├── MuseApplication.java                 # Process-level WebView & CookieManager pre-warm
├── ui/
│   ├── MainActivity.java                # Edge-to-edge host, insets, back handling, snapshot fade, permissions
│   └── OAuthPopupDialog.java            # Seamless in-app modal WebView for OAuth/window.open popups
├── web/
│   ├── MuseWebViewFactory.java          # Hardware, cache, storage, UA, and security settings
│   ├── MuseWebViewClient.java           # Auth detection, cookie flush, route/intent handling, offline fallback
│   └── MuseWebChromeClient.java         # File chooser, camera intent, runtime WebRTC/media permissions, progress
├── preload/
│   └── BackgroundPreloadCoordinator.java# Sequential idle route preloader (Tab 2 -> 3 -> 4 -> 5) & nav pre-warmer
├── cache/
│   ├── SnapshotManager.java             # Instant cold-start viewport capture & restore
│   └── BlobDownloadHelper.java          # Standard & blob:/data: download support
└── util/
    ├── IntentRouter.java                # External links (Custom Tabs), mailto/tel/intent://, deep links
    └── PermissionCoordinator.java       # On-demand runtime permission requests via ActivityResultLauncher
```

### 4.3 Resources & Launcher Assets
- Generate Android adaptive & legacy launcher icons (`mipmap-mdpi` through `mipmap-xxxhdpi` + `mipmap-anydpi-v26`) from `icon.png`.
- Clean white splash/window background (`#FFFFFF`) matching the icon so there is zero dark/flash mismatch during launch.

---

## 5. CLI-Only Build Plan (Zero Android Studio)
- **No Android Studio:** Android Studio will **not** be installed on this computer at all.
- **Lightweight CLI Toolchain Only:** To compile and output the `.apk` directly from the terminal, the build uses only CLI tools:
  1. **JDK (17 or 21):** Android Gradle Plugin requires JDK 17/21 (can be installed via Homebrew alongside the existing `openjdk 27` without touching it).
  2. **Android SDK Command-Line Tools (`sdkmanager`):** Lightweight CLI-only Android SDK (`platform-tools`, `build-tools`, and `platforms;android-35`)—no IDE.
  3. **Gradle Wrapper (`./gradlew`):** Builds both debug (`assembleDebug`) and release (`assembleRelease`) APKs directly in the workspace (`app/build/outputs/apk/...`).
