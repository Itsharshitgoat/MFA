package ai.muse.app.ui;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import ai.muse.app.MuseApplication;
import ai.muse.app.R;
import ai.muse.app.cache.BlobDownloadHelper;
import ai.muse.app.cache.MuseAssetCache;
import ai.muse.app.cache.SnapshotManager;
import ai.muse.app.notify.MuseMessageDispatcher;
import ai.muse.app.notify.MuseNotificationHelper;
import ai.muse.app.preload.BackgroundPreloadCoordinator;
import ai.muse.app.util.PermissionCoordinator;
import ai.muse.app.web.MuseUrls;
import ai.muse.app.web.MuseWebChromeClient;
import ai.muse.app.web.MuseWebViewClient;
import ai.muse.app.web.MuseWebViewFactory;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Full-screen edge-to-edge host keeping Muse below the status bar, persisting all pages and
 * assets until manual refresh, animating cold-start launch until hydration finishes, and adding
 * native left/right thumb swipe gestures for Side Chats.
 */
public class MainActivity extends AppCompatActivity
        implements MuseWebViewClient.Listener, MuseSwipeRefreshLayout.HorizontalSwipeListener {

    private static final long MIN_SPLASH_MS = 680L;
    private static final long SPLASH_MAX_TIMEOUT_MS = 4800L;
    private static final long HYDRATION_POLL_INTERVAL_MS = 160L;
    private static final long REFRESH_TIMEOUT_MS = 8000L;
    private static final String SCROLL_BRIDGE_NAME = "MuseScrollBridge";
    private static final String NOTIFICATION_BRIDGE_NAME = "MuseNotificationBridge";
    private static final String PREFS_UI = "muse_ui_prefs";
    private static final String KEY_ASKED_NOTIFICATIONS = "asked_post_notifications";

    private static final Pattern URL_PATTERN =
            Pattern.compile("https?://[^\\s]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern RGB_PATTERN =
            Pattern.compile("rgba?\\(\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*(\\d+)");

    private static final String JS_CHECK_HYDRATION_READY =
            "(function(){"
                    + "try{"
                    + "if(document.readyState!=='complete')return 'loading';"
                    + "var txt=(document.body.innerText||'').trim();"
                    + "if(txt.length<20)return 'empty';"
                    + "if(document.querySelector('.landing-hero-login,input[type=\"password\"],input[type=\"email\"],form[action*=\"oidc\"]'))return 'ready';"
                    + "var main=document.querySelector('main')||document.body;"
                    + "var skel=main.querySelectorAll('[aria-busy=\"true\"],[data-loading=\"true\"],.animate-pulse,.animate-shimmer,[class*=\"skeleton\"]');"
                    + "for(var i=0;i<skel.length;i++){"
                    + "var r=skel[i].getBoundingClientRect();"
                    + "if(r.width>12&&r.height>8)return 'skeleton';"
                    + "}"
                    + "var mainTxt=(main.innerText||'').trim();"
                    + "if(mainTxt.length<16)return 'empty_main';"
                    + "return 'ready';"
                    + "}catch(e){return 'ready';}"
                    + "})();";

    private static final String JS_INSTALL_NATIVE_POLISH =
            "(function(){"
                    + "try{"
                    + "if(!document.getElementById('muse-native-css')){"
                    + "var st=document.createElement('style');"
                    + "st.id='muse-native-css';"
                    + "st.textContent='html,body{overscroll-behavior:none;-webkit-tap-highlight-color:transparent;}button,a,nav,[role=\"button\"],[role=\"tab\"],[role=\"tablist\"]{-webkit-tap-highlight-color:transparent;user-select:none;-webkit-user-select:none;}';"
                    + "(document.head||document.documentElement).appendChild(st);"
                    + "}"
                    + "}catch(_){}"
                    + "})();";

    private static final String JS_INSTALL_DRAWER_HELPERS =
            "(function(){"
                    + "if(window.__museDrawerHelpers)return;"
                    + "window.__museDrawerHelpers=true;"
                    + "function triggerTap(el){"
                    + "try{el.dispatchEvent(new PointerEvent('pointerdown',{bubbles:true,cancelable:true,button:0,pointerType:'mouse'}));}catch(_){}"
                    + "try{el.dispatchEvent(new MouseEvent('mousedown',{bubbles:true,cancelable:true,button:0}));}catch(_){}"
                    + "try{el.dispatchEvent(new PointerEvent('pointerup',{bubbles:true,cancelable:true,button:0,pointerType:'mouse'}));}catch(_){}"
                    + "try{el.click();}catch(_){}"
                    + "}"
                    + "window.__museFindDrawerNode=function(){"
                    + "var sel='[role=\"dialog\"][data-state=\"open\"],[role=\"menu\"][data-state=\"open\"],[data-slot=\"dialog-content\"][data-state=\"open\"],[data-slot=\"sheet-content\"][data-state=\"open\"],[data-slot=\"drawer-content\"][data-state=\"open\"],[aria-modal=\"true\"]';"
                    + "var d=document.querySelector(sel);"
                    + "if(d){var dr=d.getBoundingClientRect();if(dr.width>80&&dr.height>100)return d;}"
                    + "var asides=document.querySelectorAll('aside,[data-sidebar],[data-slot=\"sidebar\"]');"
                    + "for(var i=0;i<asides.length;i++){"
                    + "var r=asides[i].getBoundingClientRect();"
                    + "if(r.width>120&&r.right>60&&r.left>-40&&r.height>window.innerHeight*0.45)return asides[i];"
                    + "}"
                    + "return null;"
                    + "};"
                    + "window.__museIsDrawerOpen=function(){"
                    + "return !!window.__museFindDrawerNode()||!!document.querySelector('[data-slot=\"dialog-overlay\"],[data-slot=\"sheet-overlay\"],[data-slot=\"drawer-overlay\"],[aria-expanded=\"true\"][aria-controls]');"
                    + "};"
                    + "window.__museOpenSideChats=function(){"
                    + "if(window.__museIsDrawerOpen())return 'already_open';"
                    + "var btns=document.querySelectorAll('button,[role=\"button\"],header a');"
                    + "var best=null,bestScore=-1;"
                    + "var maxX=window.innerWidth*0.36;"
                    + "for(var i=0;i<btns.length;i++){"
                    + "var b=btns[i];"
                    + "if(b.disabled)continue;"
                    + "var r=b.getBoundingClientRect();"
                    + "if(r.width<16||r.height<16||r.top<-4||r.top>160||r.left<-4||r.left>maxX)continue;"
                    + "var meta=((b.getAttribute('aria-label')||'')+' '+(b.getAttribute('title')||'')+' '+(b.getAttribute('data-testid')||'')+' '+(b.textContent||'')).toLowerCase();"
                    + "if(/close|dismiss|back|search/.test(meta))continue;"
                    + "var score=100-r.left;"
                    + "if(/side|chat|menu|sidebar|drawer|nav|toggle/.test(meta))score+=100;"
                    + "if(b.closest('header')||r.top<90)score+=40;"
                    + "if(score>bestScore){bestScore=score;best=b;}"
                    + "}"
                    + "if(!best)return 'no_button';"
                    + "triggerTap(best);"
                    + "requestAnimationFrame(function(){"
                    + "var panel=window.__museFindDrawerNode();"
                    + "if(panel&&getComputedStyle(panel).transitionDuration==='0s'){"
                    + "panel.animate([{transform:'translateX(-36px)',opacity:0.75},{transform:'translateX(0)',opacity:1}],{duration:220,easing:'cubic-bezier(0.22,1,0.36,1)'});"
                    + "}"
                    + "});"
                    + "return 'opened';"
                    + "};"
                    + "window.__museCloseSideChats=function(){"
                    + "var ov=document.querySelector('[data-slot=\"dialog-overlay\"],[data-slot=\"sheet-overlay\"],[data-slot=\"drawer-overlay\"]');"
                    + "var panel=window.__museFindDrawerNode();"
                    + "if(panel){"
                    + "var closeBtn=panel.querySelector('button[aria-label*=\"close\" i],[data-close-button]');"
                    + "if(closeBtn){triggerTap(closeBtn);return 'closed_btn';}"
                    + "}"
                    + "if(ov){triggerTap(ov);return 'closed_overlay';}"
                    + "var exp=document.querySelector('button[aria-expanded=\"true\"]');"
                    + "if(exp){var er=exp.getBoundingClientRect();if(er.left<window.innerWidth*0.36&&er.top<160){triggerTap(exp);return 'closed_toggle';}}"
                    + "document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',code:'Escape',keyCode:27,which:27,bubbles:true,cancelable:true}));"
                    + "return 'closed_esc';"
                    + "};"
                    + "})();";

    private static final String JS_INSTALL_SCROLL_PROBE =
            "(function(){"
                    + "if(window.__museScrollHooked)return;"
                    + "window.__museScrollHooked=true;"
                    + "var lastSent=null,lastHoriz=null,debTimer=null;"
                    + "function isElementScrolledFromTop(el){"
                    + "if(!el||el===document||el===document.body||el===document.documentElement)return false;"
                    + "var sh=el.scrollHeight,ch=el.clientHeight;"
                    + "if(sh<=ch+2)return false;"
                    + "var st=el.scrollTop;"
                    + "var cs=getComputedStyle(el);"
                    + "if(cs.overflowY!=='auto'&&cs.overflowY!=='scroll'&&cs.overflowY!=='overlay')return false;"
                    + "if(cs.flexDirection==='column-reverse'){return st>-(sh-ch)+2;}"
                    + "return st>1;"
                    + "}"
                    + "function hasHorizontalScroller(target){"
                    + "var el=target;"
                    + "while(el&&el!==document&&el!==document.body&&el!==document.documentElement){"
                    + "if(el.scrollWidth>el.clientWidth+6){"
                    + "var cs=getComputedStyle(el);"
                    + "if(cs.overflowX==='auto'||cs.overflowX==='scroll')return true;"
                    + "}"
                    + "el=el.parentElement;"
                    + "}"
                    + "return false;"
                    + "}"
                    + "function checkUp(target){"
                    + "try{"
                    + "var up=(window.scrollY||window.pageYOffset||0)>1;"
                    + "if(!up&&target){"
                    + "var el=target;"
                    + "while(el&&el!==document){if(isElementScrolledFromTop(el)){up=true;break;}el=el.parentElement;}"
                    + "}"
                    + "if(!up){"
                    + "var scrollers=document.querySelectorAll('main div,main section,[role=\"log\"],[role=\"list\"]');"
                    + "for(var i=0;i<scrollers.length&&i<30;i++){if(isElementScrolledFromTop(scrollers[i])){up=true;break;}}"
                    + "}"
                    + "if(up!==lastSent&&window." + SCROLL_BRIDGE_NAME + "){lastSent=up;window." + SCROLL_BRIDGE_NAME + ".setCanScrollUp(up);}"
                    + "}catch(_){}"
                    + "}"
                    + "function scheduleSync(target){"
                    + "if(debTimer)clearTimeout(debTimer);"
                    + "debTimer=setTimeout(function(){checkUp(target);},120);"
                    + "}"
                    + "document.addEventListener('touchstart',function(e){"
                    + "var horiz=hasHorizontalScroller(e.target);"
                    + "if(horiz!==lastHoriz&&window." + SCROLL_BRIDGE_NAME + "){lastHoriz=horiz;window." + SCROLL_BRIDGE_NAME + ".setHorizontalBlocked(horiz);}"
                    + "if(window.__museIsDrawerOpen&&window." + SCROLL_BRIDGE_NAME + "){window." + SCROLL_BRIDGE_NAME + ".setDrawerOpen(!!window.__museIsDrawerOpen());}"
                    + "var t=e.touches&&e.touches[0];"
                    + "if(!t||t.clientY>window.innerHeight*0.28){"
                    + "if(lastSent!==true&&window." + SCROLL_BRIDGE_NAME + "){lastSent=true;window." + SCROLL_BRIDGE_NAME + ".setCanScrollUp(true);}"
                    + "return;"
                    + "}"
                    + "checkUp(e.target);"
                    + "},{passive:true,capture:true});"
                    + "document.addEventListener('scroll',function(e){scheduleSync(e.target);},{passive:true,capture:true});"
                    + "document.addEventListener('touchend',function(e){scheduleSync(e.target);},{passive:true,capture:true});"
                    + "})();";

    private static final String JS_INSTALL_AUTO_HIDE_IME =
            "(function(){"
                    + "if(window.__museAutoHideIme)return;"
                    + "window.__museAutoHideIme=true;"
                    + "function txt(el){return el?('value'in el?el.value:el.innerText||el.textContent||'').trim():'';}"
                    + "function isComposer(el){return !!el&&(el.tagName==='TEXTAREA'||(el.getAttribute&&el.getAttribute('contenteditable')==='true'));}"
                    + "function findComposer(btn){"
                    + "var r=btn.closest('form')||btn.parentElement;"
                    + "for(var i=0;i<4&&r&&r!==document.body;i++){"
                    + "var c=r.querySelector('textarea,[contenteditable=\"true\"]');"
                    + "if(c)return c;r=r.parentElement;"
                    + "}"
                    + "return null;"
                    + "}"
                    + "function focusChatBottom(){"
                    + "try{"
                    + "var sc=document.querySelectorAll('main div,main section,[role=\"log\"],[role=\"list\"]');"
                    + "for(var i=0;i<sc.length&&i<30;i++){"
                    + "var el=sc[i];if(el.scrollHeight<=el.clientHeight+4)continue;"
                    + "var cs=getComputedStyle(el);"
                    + "if(cs.overflowY!=='auto'&&cs.overflowY!=='scroll'&&cs.overflowY!=='overlay')continue;"
                    + "if(cs.flexDirection==='column-reverse'){el.scrollTop=0;}"
                    + "else if(el.scrollHeight-el.scrollTop-el.clientHeight<1100){el.scrollTop=el.scrollHeight;}"
                    + "}"
                    + "}catch(_){}"
                    + "}"
                    + "function dismissIme(){"
                    + "setTimeout(function(){"
                    + "try{"
                    + "var ae=document.activeElement;"
                    + "if(ae&&ae.blur&&isComposer(ae))ae.blur();"
                    + "if(window." + SCROLL_BRIDGE_NAME + "&&window." + SCROLL_BRIDGE_NAME + ".hideKeyboard){"
                    + "window." + SCROLL_BRIDGE_NAME + ".hideKeyboard();"
                    + "}"
                    + "setTimeout(focusChatBottom,200);"
                    + "}catch(_){}"
                    + "},60);"
                    + "}"
                    + "document.addEventListener('keydown',function(e){"
                    + "if(e.key==='Enter'&&!e.shiftKey&&!e.isComposing){"
                    + "var ae=document.activeElement;"
                    + "if(isComposer(ae)&&txt(ae).length>0)dismissIme();"
                    + "}"
                    + "},{passive:true,capture:true});"
                    + "document.addEventListener('submit',function(e){"
                    + "var f=e.target;"
                    + "if(f&&f.querySelector&&f.querySelector('textarea,[contenteditable=\"true\"]'))dismissIme();"
                    + "},{passive:true,capture:true});"
                    + "document.addEventListener('click',function(e){"
                    + "var t=e.target&&e.target.closest?e.target.closest('button,[role=\"button\"]'):null;"
                    + "if(!t||t.disabled)return;"
                    + "var meta=((t.getAttribute('aria-label')||'')+' '+(t.getAttribute('title')||'')+' '+(t.getAttribute('data-testid')||'')+' '+(t.type||'')).toLowerCase();"
                    + "if(/stop|cancel|attach|upload|mic|voice|record|emoji|menu|close|copy|edit/.test(meta))return;"
                    + "var comp=findComposer(t);"
                    + "if(!comp)return;"
                    + "var hadText=txt(comp).length>0;"
                    + "if(t.type==='submit'||/send|submit/.test(meta)){if(hadText)dismissIme();return;}"
                    + "if(hadText){setTimeout(function(){if(txt(comp).length===0)dismissIme();},140);}"
                    + "},{passive:true,capture:true});"
                    + "})();";

    private static final String JS_INSTALL_NOTIFICATION_BRIDGE =
            "(function(){"
                    + "var br=window." + NOTIFICATION_BRIDGE_NAME + ";"
                    + "if(!br)return;"
                    + "if(!window.__museNotifBridged){"
                    + "window.__museNotifBridged=true;"
                    + "function MuseNotification(title,opts){"
                    + "opts=opts||{};"
                    + "br.notify(String(title||'Muse'),String(opts.body||''),String(opts.tag||'muse-web'));"
                    + "this.title=title;this.body=opts.body||'';this.tag=opts.tag||'';"
                    + "}"
                    + "MuseNotification.prototype.close=function(){};"
                    + "Object.defineProperty(MuseNotification,'permission',{get:function(){"
                    + "return br.isNotificationsGranted()?'granted':'default';"
                    + "}});"
                    + "MuseNotification.requestPermission=function(cb){"
                    + "br.requestNotificationPermission();"
                    + "var res=br.isNotificationsGranted()?'granted':'default';"
                    + "if(typeof cb==='function')try{cb(res);}catch(_){}"
                    + "return Promise.resolve(res);"
                    + "};"
                    + "try{window.Notification=MuseNotification;}catch(_){}"
                    + "}"
                    + "if(window.__museBgObserverInstalled)return;"
                    + "window.__museBgObserverInstalled=true;"
                    + "window.__museExtractLatest=function(){"
                    + "try{"
                    + "var toasts=document.querySelectorAll('[role=\"status\"],[role=\"alert\"],[data-sonner-toast]');"
                    + "if(toasts.length){var tt=(toasts[toasts.length-1].innerText||'').trim();if(tt.length>=4)return tt.slice(0,220);}"
                    + "var msgs=document.querySelectorAll('main article,main [role=\"article\"],main [data-message-author-role=\"assistant\"],main [class*=\"message\"],main [role=\"listitem\"]');"
                    + "for(var i=msgs.length-1;i>=0;i--){var tx=(msgs[i].innerText||'').trim();if(tx.length>=4)return tx.slice(0,220);}"
                    + "}catch(_){}"
                    + "return '';"
                    + "};"
                    + "window.__museLastBgText='';window.__museLastNotified='';window.__museLastTitle=document.title||'';"
                    + "var timer=null,obs=null;"
                    + "function scheduleCheck(){"
                    + "if(!window.__museInBackground)return;"
                    + "if(timer)clearTimeout(timer);"
                    + "timer=setTimeout(function(){"
                    + "if(!window.__museInBackground)return;"
                    + "var latest=window.__museExtractLatest();"
                    + "var titleChanged=(document.title&&document.title!==window.__museLastTitle);"
                    + "if(latest&&latest!==window.__museLastBgText&&latest!==window.__museLastNotified){"
                    + "window.__museLastNotified=latest;window.__museLastBgText=latest;br.notify('Muse',latest,'muse-bg-msg');"
                    + "}else if(titleChanged){"
                    + "window.__museLastTitle=document.title;br.notify(document.title,'New update in Muse','muse-bg-title');"
                    + "}"
                    + "},1200);"
                    + "}"
                    + "window.__museStartBgObserver=function(){"
                    + "var root=document.body||document.documentElement;"
                    + "if(!root)return;"
                    + "if(!obs){obs=new MutationObserver(scheduleCheck);}"
                    + "try{obs.observe(root,{childList:true,subtree:true,characterData:true});}catch(_){}"
                    + "};"
                    + "window.__museStopBgObserver=function(){"
                    + "if(timer){clearTimeout(timer);timer=null;}"
                    + "if(obs){try{obs.disconnect();}catch(_){}}"
                    + "};"
                    + "})();";

    private static final String JS_INSPECT_PAGE_STATE =
            "(function(){"
                    + "try{"
                    + "var html=document.documentElement;"
                    + "var policy=html.getAttribute('data-hatch-initial-trace-policy');"
                    + "var isLogin=policy==='hatch.login'||!!document.querySelector('.landing-hero-login,[data-testid=\"native-auth-terms-footer\"],input[type=\"password\"],form[action*=\"oidc\"],form[action*=\"login\"],form[action*=\"auth\"]');"
                    + "function solidBg(el){"
                    + "if(!el)return '';"
                    + "var c=getComputedStyle(el).backgroundColor||'';"
                    + "var m=c.match(/rgba?\\((\\d+),\\s*(\\d+),\\s*(\\d+)(?:,\\s*([0-9.]+))?\\)/);"
                    + "if(!m)return '';"
                    + "if(m[4]!==undefined&&Number(m[4])===0)return '';"
                    + "return c;"
                    + "}"
                    + "var bg=solidBg(document.body)||solidBg(html)||'';"
                    + "var isLight=!html.classList.contains('dark');"
                    + "var m=bg.match(/rgba?\\((\\d+),\\s*(\\d+),\\s*(\\d+)/);"
                    + "if(m){"
                    + "var lum=0.299*Number(m[1])+0.587*Number(m[2])+0.114*Number(m[3]);"
                    + "isLight=lum>140;"
                    + "}else{bg=isLight?'rgb(255,255,255)':'rgb(15,17,21)';}"
                    + "return JSON.stringify({auth:!isLogin,light:isLight,bg:bg});"
                    + "}catch(e){return '{\"auth\":false,\"light\":true,\"bg\":\"rgb(255,255,255)\"}';}"
                    + "})();";

    private View rootContainer;
    private MuseSwipeRefreshLayout swipeRefreshLayout;
    private EdgeSwipeOverlayView edgeSwipeOverlay;
    private LaunchSplashView launchSplash;
    private FrameLayout webViewContainer;
    private FrameLayout preloadContainer;
    private LinearLayout offlineBanner;

    private WebView mainWebView;
    private MuseWebViewClient webViewClient;
    private PermissionCoordinator permissionCoordinator;
    private BlobDownloadHelper downloadHelper;
    private MuseWebChromeClient chromeClient;
    private BackgroundPreloadCoordinator preloadCoordinator;

    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Runnable splashTimeoutRunnable;
    private Runnable hydrationPollRunnable;
    private Runnable refreshTimeoutRunnable;
    private long launchStartTimeMs = 0L;
    private boolean splashDismissed = false;
    private boolean hasMainFrameError = false;
    private boolean isAuthenticatedDom = false;
    private volatile boolean jsCanScrollUp = false;
    private volatile boolean jsHorizontalBlocked = false;
    private volatile boolean jsDrawerOpen = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureEdgeToEdgeWindow();
        setContentView(R.layout.activity_main);
        MuseNotificationHelper.ensureChannel(this);

        rootContainer = findViewById(R.id.root_container);
        swipeRefreshLayout = findViewById(R.id.swipe_refresh);
        edgeSwipeOverlay = findViewById(R.id.edge_swipe_overlay);
        launchSplash = findViewById(R.id.launch_splash);
        webViewContainer = findViewById(R.id.webview_container);
        preloadContainer = findViewById(R.id.preload_container);
        offlineBanner = findViewById(R.id.offline_banner);

        boolean lastDark = SnapshotManager.isLastThemeDark(this);
        updateSystemBarAppearance(
                !lastDark,
                ContextCompat.getColor(this, lastDark ? R.color.surface_dark : R.color.surface_background)
        );
        if (edgeSwipeOverlay != null) {
            edgeSwipeOverlay.setDarkTheme(lastDark);
        }

        setupInsets(rootContainer);
        setupPullToRefresh();
        swipeRefreshLayout.setHorizontalSwipeListener(this);
        setupOfflineBanner();
        setupBackNavigation();

        permissionCoordinator = new PermissionCoordinator(this);
        downloadHelper = new BlobDownloadHelper(this, permissionCoordinator);
        chromeClient = new MuseWebChromeClient(this, permissionCoordinator, this::onWebProgress);
        preloadCoordinator = new BackgroundPreloadCoordinator(this, preloadContainer);

        handlePendingNotificationReplyIntent(getIntent());
        attachMainWebView(extractIncomingTargetUrl(getIntent()), lastDark);
        registerConnectivityObserver();
    }

    private void configureEdgeToEdgeWindow() {
        Window window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handlePendingNotificationReplyIntent(intent);
        String targetUrl = extractIncomingTargetUrl(intent);
        if (targetUrl != null && mainWebView != null) {
            mainWebView.loadUrl(targetUrl);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (mainWebView != null) {
            mainWebView.onResume();
            mainWebView.evaluateJavascript(
                    "window.__museInBackground=false;if(window.__museStopBgObserver)window.__museStopBgObserver();",
                    null
            );
        }
        if (preloadCoordinator != null) {
            preloadCoordinator.resume();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
        if (mainWebView != null) {
            SnapshotManager.saveLastUrl(this, mainWebView.getUrl(), isAuthenticatedDom);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (preloadCoordinator != null) {
            preloadCoordinator.pause();
        }
        if (mainWebView != null) {
            if (isAuthenticatedDom) {
                mainWebView.evaluateJavascript(
                        "window.__museInBackground=true;"
                                + "if(window.__museExtractLatest){window.__museLastBgText=window.__museExtractLatest();}"
                                + "window.__museLastTitle=document.title||'';"
                                + "if(window.__museStartBgObserver)window.__museStartBgObserver();",
                        null
                );
            } else {
                mainWebView.onPause();
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        unregisterConnectivityObserver();
        MuseMessageDispatcher.updateWebViewState(null, false);
        if (chromeClient != null) {
            chromeClient.clearPendingFileCallback();
        }
        if (preloadCoordinator != null) {
            preloadCoordinator.destroy();
        }
        ((MuseApplication) getApplication()).detachMainWebView();
    }

    private void attachMainWebView(String overrideUrl, boolean lastDark) {
        MuseApplication app = (MuseApplication) getApplication();
        mainWebView = app.acquireMainWebView(this);
        webViewClient = new MuseWebViewClient(this, this);
        mainWebView.setWebViewClient(webViewClient);
        mainWebView.setWebChromeClient(chromeClient);
        mainWebView.addJavascriptInterface(new ScrollBridge(), SCROLL_BRIDGE_NAME);
        mainWebView.addJavascriptInterface(new NotificationBridge(), NOTIFICATION_BRIDGE_NAME);
        downloadHelper.attachBridge(mainWebView);
        mainWebView.setDownloadListener((url, userAgent, contentDisposition, mimeType, length) ->
                downloadHelper.handleDownload(mainWebView, url, userAgent, contentDisposition, mimeType)
        );

        webViewContainer.removeAllViews();
        webViewContainer.addView(
                mainWebView,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                )
        );

        MuseMessageDispatcher.updateWebViewState(mainWebView, isAuthenticatedDom);

        if (overrideUrl != null) {
            startLaunchSplash(lastDark);
            mainWebView.loadUrl(overrideUrl);
        } else if (mainWebView.getUrl() == null || mainWebView.getUrl().isEmpty()) {
            startLaunchSplash(lastDark);
            mainWebView.loadUrl(SnapshotManager.getStartUrl(this));
        } else {
            splashDismissed = true;
            launchSplash.setVisibility(View.GONE);
            inspectPageAuthAndTheme(mainWebView, mainWebView.getUrl());
        }
    }

    private void startLaunchSplash(boolean darkTheme) {
        splashDismissed = false;
        launchStartTimeMs = SystemClock.elapsedRealtime();
        launchSplash.applyDarkTheme(darkTheme);
        launchSplash.startAnimation();

        if (splashTimeoutRunnable != null) {
            mainHandler.removeCallbacks(splashTimeoutRunnable);
        }
        splashTimeoutRunnable = this::dismissLaunchSplash;
        mainHandler.postDelayed(splashTimeoutRunnable, SPLASH_MAX_TIMEOUT_MS);
    }

    private void scheduleHydrationProbe(WebView view) {
        if (splashDismissed || view == null) {
            return;
        }
        if (hydrationPollRunnable != null) {
            mainHandler.removeCallbacks(hydrationPollRunnable);
        }
        hydrationPollRunnable = () -> {
            if (splashDismissed || mainWebView == null) {
                return;
            }
            mainWebView.evaluateJavascript(JS_CHECK_HYDRATION_READY, res -> {
                if (splashDismissed) {
                    return;
                }
                if (res != null && res.contains("ready")) {
                    long elapsed = SystemClock.elapsedRealtime() - launchStartTimeMs;
                    long remaining = Math.max(0L, MIN_SPLASH_MS - elapsed);
                    mainHandler.postDelayed(this::dismissLaunchSplash, remaining);
                } else {
                    mainHandler.postDelayed(() -> scheduleHydrationProbe(mainWebView), HYDRATION_POLL_INTERVAL_MS);
                }
            });
        };
        mainHandler.postDelayed(hydrationPollRunnable, 80L);
    }

    private void dismissLaunchSplash() {
        if (splashDismissed) {
            return;
        }
        splashDismissed = true;
        if (splashTimeoutRunnable != null) {
            mainHandler.removeCallbacks(splashTimeoutRunnable);
            splashTimeoutRunnable = null;
        }
        if (hydrationPollRunnable != null) {
            mainHandler.removeCallbacks(hydrationPollRunnable);
            hydrationPollRunnable = null;
        }
        launchSplash.dismissAnimated(null);
    }

    private void setupInsets(View root) {
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets sys = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());

            swipeRefreshLayout.setPadding(sys.left, sys.top, sys.right, ime.bottom);
            edgeSwipeOverlay.setPadding(sys.left, sys.top, sys.right, 0);
            launchSplash.setPadding(sys.left, sys.top, sys.right, sys.bottom);
            swipeRefreshLayout.setProgressViewOffset(false, dpToPx(8), dpToPx(56));
            offlineBanner.setPadding(
                    offlineBanner.getPaddingLeft(),
                    sys.top + dpToPx(10),
                    offlineBanner.getPaddingRight(),
                    dpToPx(10)
            );

            return new WindowInsetsCompat.Builder(insets)
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.NONE)
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.NONE)
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                    .build();
        });
    }

    private void setupPullToRefresh() {
        swipeRefreshLayout.setColorSchemeResources(R.color.muse_blue);
        swipeRefreshLayout.setOnChildScrollUpCallback((parent, child) ->
                mainWebView != null && (mainWebView.canScrollVertically(-1) || jsCanScrollUp)
        );
        swipeRefreshLayout.setOnRefreshListener(this::performManualRefresh);
    }

    private void performManualRefresh() {
        if (mainWebView == null) {
            swipeRefreshLayout.setRefreshing(false);
            return;
        }
        String url = mainWebView.getUrl();
        if (webViewClient != null) {
            webViewClient.setForceNetworkNextMainFrame(true);
        }
        MuseAssetCache.invalidatePageEntry(this, url);
        mainWebView.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
        hasMainFrameError = false;
        offlineBanner.setVisibility(View.GONE);
        scheduleRefreshTimeout();
        if (url != null && !url.isEmpty()) {
            mainWebView.reload();
        } else {
            mainWebView.loadUrl(SnapshotManager.getStartUrl(this));
        }
    }

    private void scheduleRefreshTimeout() {
        if (refreshTimeoutRunnable != null) {
            mainHandler.removeCallbacks(refreshTimeoutRunnable);
        }
        refreshTimeoutRunnable = () -> swipeRefreshLayout.setRefreshing(false);
        mainHandler.postDelayed(refreshTimeoutRunnable, REFRESH_TIMEOUT_MS);
    }

    private void stopRefreshingIndicator() {
        if (refreshTimeoutRunnable != null) {
            mainHandler.removeCallbacks(refreshTimeoutRunnable);
            refreshTimeoutRunnable = null;
        }
        if (swipeRefreshLayout.isRefreshing()) {
            swipeRefreshLayout.setRefreshing(false);
        }
    }

    private void setupOfflineBanner() {
        offlineBanner.setOnClickListener(v -> performManualRefresh());
        View retryBtn = findViewById(R.id.offline_retry);
        if (retryBtn != null) {
            retryBtn.setOnClickListener(v -> performManualRefresh());
        }
    }

    private void setupBackNavigation() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (mainWebView != null && jsDrawerOpen) {
                    mainWebView.evaluateJavascript("if(window.__museCloseSideChats)window.__museCloseSideChats();", null);
                    jsDrawerOpen = false;
                    return;
                }
                if (mainWebView != null && mainWebView.canGoBack()) {
                    mainWebView.goBack();
                } else {
                    moveTaskToBack(true);
                }
            }
        });
    }

    @Override
    public boolean canStartHorizontalSwipe(boolean rightward) {
        if (!isAuthenticatedDom || !splashDismissed || mainWebView == null || jsHorizontalBlocked) {
            return false;
        }
        return rightward ? !jsDrawerOpen : jsDrawerOpen;
    }

    @Override
    public void onHorizontalSwipeProgress(float progress, boolean rightward, boolean armed) {
        if (edgeSwipeOverlay != null) {
            edgeSwipeOverlay.updateSwipe(progress, rightward, armed);
        }
        if (mainWebView != null) {
            float shiftPx = progress * dpToPx(16) * (rightward ? 1f : -1f);
            mainWebView.setTranslationX(shiftPx);
        }
    }

    @Override
    public void onHorizontalSwipeEnded(boolean triggered, boolean rightward) {
        if (edgeSwipeOverlay != null) {
            edgeSwipeOverlay.reset();
        }
        if (mainWebView != null) {
            mainWebView.animate()
                    .translationX(0f)
                    .setDuration(190L)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
            if (triggered) {
                if (rightward) {
                    mainWebView.evaluateJavascript(
                            "if(window.__museOpenSideChats)window.__museOpenSideChats();",
                            res -> jsDrawerOpen = res != null
                                    && (res.contains("opened") || res.contains("already_open"))
                    );
                } else {
                    mainWebView.evaluateJavascript(
                            "if(window.__museCloseSideChats)window.__museCloseSideChats();",
                            res -> jsDrawerOpen = false
                    );
                }
            }
        }
    }

    private void onWebProgress(int progress) {
        if (progress >= 95 && !splashDismissed && mainWebView != null) {
            scheduleHydrationProbe(mainWebView);
        }
    }

    @Override
    public void onPageStarted(String url) {
        hasMainFrameError = false;
        jsCanScrollUp = false;
        jsHorizontalBlocked = false;
        jsDrawerOpen = false;
        if (url != null && MuseUrls.isLoginOrAuthPage(Uri.parse(url))) {
            isAuthenticatedDom = false;
            MuseMessageDispatcher.updateWebViewState(mainWebView, false);
            if (preloadCoordinator != null) {
                preloadCoordinator.pause();
            }
            if (url.contains("/logout") || url.contains("/signout") || url.contains("/oidc/logged-out")) {
                SnapshotManager.clearState(this);
                MuseAssetCache.setAuthenticatedSession(this, false);
                MuseAssetCache.clearPageCache(this);
            }
        }
        if (MuseWebViewFactory.isNetworkAvailable(this)) {
            offlineBanner.setVisibility(View.GONE);
        }
    }

    @Override
    public void onFirstVisualCommit(WebView view, String url) {
        injectPageHelpers(view);
    }

    @Override
    public void onPageFinished(WebView view, String url) {
        stopRefreshingIndicator();
        if (!hasMainFrameError) {
            offlineBanner.setVisibility(View.GONE);
        }

        injectPageHelpers(view);
        inspectPageAuthAndTheme(view, url);
        if (!splashDismissed) {
            scheduleHydrationProbe(view);
        }
    }

    private void injectPageHelpers(WebView view) {
        view.evaluateJavascript(JS_INSTALL_NATIVE_POLISH, null);
        view.evaluateJavascript(JS_INSTALL_DRAWER_HELPERS, null);
        view.evaluateJavascript(JS_INSTALL_SCROLL_PROBE, null);
        view.evaluateJavascript(JS_INSTALL_AUTO_HIDE_IME, null);
        view.evaluateJavascript(JS_INSTALL_NOTIFICATION_BRIDGE, null);
    }

    private void inspectPageAuthAndTheme(WebView view, String url) {
        view.evaluateJavascript(JS_INSPECT_PAGE_STATE, result -> {
            boolean auth = false;
            boolean light = true;
            String bgCss = null;
            if (result != null && !"null".equals(result)) {
                try {
                    String jsonStr = new JSONArray("[" + result + "]").getString(0);
                    JSONObject obj = new JSONObject(jsonStr);
                    auth = obj.optBoolean("auth", false);
                    light = obj.optBoolean("light", true);
                    bgCss = obj.optString("bg", null);
                } catch (Throwable ignored) {
                }
            }

            Uri uri = url != null ? Uri.parse(url) : null;
            if (uri == null || !MuseUrls.isMuseHost(uri) || MuseUrls.isLoginOrAuthPage(uri)) {
                auth = false;
            }
            isAuthenticatedDom = auth;
            SnapshotManager.saveThemeDark(this, !light);
            updateSystemBarAppearance(light, parseCssRgb(bgCss, light));
            if (edgeSwipeOverlay != null) {
                edgeSwipeOverlay.setDarkTheme(!light);
            }
            MuseMessageDispatcher.updateWebViewState(mainWebView, auth);

            if (auth) {
                MuseAssetCache.setAuthenticatedSession(this, true);
                SnapshotManager.saveLastUrl(this, url, true);
                if (!MuseAssetCache.hasCachedPage(this, url)) {
                    MuseAssetCache.warmPageHtmlAsync(
                            this, url, view.getSettings().getUserAgentString()
                    );
                }
                requestNotificationsOnceAfterLogin();
                if (preloadCoordinator != null) {
                    preloadCoordinator.resume();
                    preloadCoordinator.onPrimaryPageReady(view, url, true);
                }
            } else if (uri != null && MuseUrls.isMuseHost(uri)) {
                if (MuseUrls.isLoginOrAuthPage(uri)) {
                    MuseAssetCache.setAuthenticatedSession(this, false);
                    MuseAssetCache.clearPageCache(this);
                }
                if (preloadCoordinator != null) {
                    preloadCoordinator.resume();
                    preloadCoordinator.onPrimaryPageReady(view, url, false);
                }
            } else {
                if (preloadCoordinator != null) {
                    preloadCoordinator.pause();
                }
            }
        });
    }

    private void requestNotificationsOnceAfterLogin() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return;
        }
        if (MuseNotificationHelper.hasNotificationPermission(this)) {
            return;
        }
        SharedPreferences prefs = getSharedPreferences(PREFS_UI, MODE_PRIVATE);
        if (prefs.getBoolean(KEY_ASKED_NOTIFICATIONS, false)) {
            return;
        }
        prefs.edit().putBoolean(KEY_ASKED_NOTIFICATIONS, true).apply();
        permissionCoordinator.requestIfNeeded(
                new String[]{Manifest.permission.POST_NOTIFICATIONS},
                granted -> { }
        );
    }

    private int parseCssRgb(String css, boolean lightFallback) {
        if (css != null) {
            Matcher m = RGB_PATTERN.matcher(css);
            if (m.find()) {
                try {
                    int r = Integer.parseInt(m.group(1));
                    int g = Integer.parseInt(m.group(2));
                    int b = Integer.parseInt(m.group(3));
                    return Color.rgb(
                            Math.max(0, Math.min(255, r)),
                            Math.max(0, Math.min(255, g)),
                            Math.max(0, Math.min(255, b))
                    );
                } catch (Throwable ignored) {
                }
            }
        }
        return ContextCompat.getColor(
                this,
                lightFallback ? R.color.surface_background : R.color.surface_dark
        );
    }

    private void updateSystemBarAppearance(boolean lightBackground, int statusBarBgColor) {
        if (rootContainer != null) {
            rootContainer.setBackgroundColor(statusBarBgColor);
        }
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (controller != null) {
            controller.setAppearanceLightStatusBars(lightBackground);
            controller.setAppearanceLightNavigationBars(lightBackground);
        }
    }

    @Override
    public void onMainFrameError(int errorCode, String failingUrl) {
        hasMainFrameError = true;
        dismissLaunchSplash();
        stopRefreshingIndicator();
        if (!MuseWebViewFactory.isNetworkAvailable(this)) {
            offlineBanner.setVisibility(View.VISIBLE);
        }
    }

    @Override
    public void onRenderProcessGone() {
        stopRefreshingIndicator();
        MuseMessageDispatcher.updateWebViewState(null, false);
        MuseApplication app = (MuseApplication) getApplication();
        app.resetMainWebViewAfterCrash();
        attachMainWebView(SnapshotManager.getStartUrl(this), SnapshotManager.isLastThemeDark(this));
    }

    private void registerConnectivityObserver() {
        connectivityManager = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (connectivityManager == null) {
            return;
        }
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                mainHandler.post(() -> {
                    if (mainWebView != null) {
                        MuseWebViewFactory.updateCacheModeForNetwork(mainWebView);
                        offlineBanner.setVisibility(View.GONE);
                        if (hasMainFrameError && mainWebView.getContentHeight() <= 0) {
                            performManualRefresh();
                        }
                    }
                });
            }

            @Override
            public void onLost(@NonNull Network network) {
                mainHandler.post(() -> {
                    if (mainWebView != null) {
                        MuseWebViewFactory.updateCacheModeForNetwork(mainWebView);
                    }
                    if (!MuseWebViewFactory.isNetworkAvailable(MainActivity.this)) {
                        offlineBanner.setVisibility(View.VISIBLE);
                    }
                });
            }
        };
        try {
            connectivityManager.registerNetworkCallback(new NetworkRequest.Builder().build(), networkCallback);
        } catch (Throwable ignored) {
            networkCallback = null;
        }
    }

    private void unregisterConnectivityObserver() {
        if (connectivityManager != null && networkCallback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (Throwable ignored) {
            }
            networkCallback = null;
        }
    }

    private void handlePendingNotificationReplyIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String reply = intent.getStringExtra(MuseMessageDispatcher.EXTRA_PENDING_REPLY);
        if (reply != null && !reply.trim().isEmpty()) {
            intent.removeExtra(MuseMessageDispatcher.EXTRA_PENDING_REPLY);
            MuseMessageDispatcher.queuePendingReply(reply);
            if (mainWebView != null && isAuthenticatedDom) {
                MuseMessageDispatcher.updateWebViewState(mainWebView, true);
            }
        }
    }

    private String extractIncomingTargetUrl(Intent intent) {
        if (intent == null) {
            return null;
        }
        String action = intent.getAction();
        if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
            Uri uri = intent.getData();
            if (MuseUrls.isMuseHost(uri)) {
                return uri.toString();
            }
        } else if (Intent.ACTION_SEND.equals(action)) {
            String sharedText = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (sharedText != null && !sharedText.trim().isEmpty()) {
                Matcher matcher = URL_PATTERN.matcher(sharedText);
                if (matcher.find()) {
                    String foundUrl = matcher.group();
                    if (MuseUrls.isMuseHost(Uri.parse(foundUrl))) {
                        return foundUrl;
                    }
                }
                ClipboardManager clipboard =
                        (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(ClipData.newPlainText("Shared text", sharedText));
                    Toast.makeText(this, "Copied shared text for Muse", Toast.LENGTH_SHORT).show();
                }
                return MuseUrls.BASE_URL;
            }
        }
        return null;
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private void hideSoftKeyboard() {
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (controller != null) {
            controller.hide(WindowInsetsCompat.Type.ime());
        }
        InputMethodManager imm =
                (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && mainWebView != null) {
            imm.hideSoftInputFromWindow(mainWebView.getWindowToken(), 0);
        }
    }

    private final class ScrollBridge {
        @JavascriptInterface
        public void setCanScrollUp(boolean canScrollUp) {
            jsCanScrollUp = canScrollUp;
        }

        @JavascriptInterface
        public void setHorizontalBlocked(boolean blocked) {
            jsHorizontalBlocked = blocked;
        }

        @JavascriptInterface
        public void setDrawerOpen(boolean open) {
            jsDrawerOpen = open;
        }

        @JavascriptInterface
        public void hideKeyboard() {
            mainHandler.post(MainActivity.this::hideSoftKeyboard);
        }
    }

    private final class NotificationBridge {
        @JavascriptInterface
        public void notify(String title, String body, String tag) {
            mainHandler.post(() ->
                    MuseNotificationHelper.showNotification(MainActivity.this, title, body, tag)
            );
        }

        @JavascriptInterface
        public boolean isNotificationsGranted() {
            return MuseNotificationHelper.hasNotificationPermission(MainActivity.this);
        }

        @JavascriptInterface
        public void requestNotificationPermission() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                mainHandler.post(() -> permissionCoordinator.requestIfNeeded(
                        new String[]{Manifest.permission.POST_NOTIFICATIONS},
                        granted -> { }
                ));
            }
        }
    }
}
