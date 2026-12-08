package ai.muse.app.notify;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import androidx.annotation.Nullable;
import ai.muse.app.util.PermissionCoordinator;
import java.lang.ref.WeakReference;

/**
 * Application-scoped JavascriptInterface bridging web Notification API, Service Worker
 * showNotification, and background DOM message/task/question detection into Android notifications.
 */
public class MuseNotificationBridge {

    public static final String BRIDGE_NAME = "MuseNotificationBridge";
    private static final String PREFS_SEEN = "muse_notif_seen_prefs";

    public static final String JS_INSTALL_NOTIFICATION_BRIDGE =
            "(function(){"
                    + "var br=window." + BRIDGE_NAME + ";"
                    + "if(!br)return;"
                    + "if(!window.__museNotifBridged){"
                    + "window.__museNotifBridged=true;"
                    + "function MuseNotification(title,opts){"
                    + "opts=opts||{};"
                    + "br.notify(String(title||'Muse'),String(opts.body||''),String(opts.tag||'muse-web'));"
                    + "this.title=title;this.body=opts.body||'';this.tag=opts.tag||'';"
                    + "this.onclick=null;this.onshow=null;this.onclose=null;this.onerror=null;"
                    + "}"
                    + "MuseNotification.prototype.close=function(){};"
                    + "MuseNotification.prototype.addEventListener=function(){};"
                    + "MuseNotification.prototype.removeEventListener=function(){};"
                    + "MuseNotification.maxActions=2;"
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
                    + "try{"
                    + "if(window.ServiceWorkerRegistration&&ServiceWorkerRegistration.prototype){"
                    + "var origShow=ServiceWorkerRegistration.prototype.showNotification;"
                    + "ServiceWorkerRegistration.prototype.showNotification=function(title,opts){"
                    + "opts=opts||{};"
                    + "try{br.notify(String(title||'Muse'),String(opts.body||''),String(opts.tag||'muse-sw'));}catch(_){}"
                    + "if(origShow){try{return origShow.call(this,title,opts);}catch(_){}}"
                    + "return Promise.resolve();"
                    + "};"
                    + "}"
                    + "}catch(_){}"
                    + "}"
                    + "if(window.__museBgObserverInstalled)return;"
                    + "window.__museBgObserverInstalled=true;"
                    + "function formatPreview(tx){"
                    + "if(!tx)return '';"
                    + "if(tx.length<=220)return tx;"
                    + "return tx.slice(0,95)+'… '+tx.slice(-120);"
                    + "}"
                    + "function extractAssistantState(){"
                    + "var out={sig:'',text:'',count:0};"
                    + "try{"
                    + "var root=document.querySelector('main')||document.body;"
                    + "if(!root)return out;"
                    + "var raw=root.querySelectorAll('.hatch-chat-groupable-bubble');"
                    + "var list=[];"
                    + "for(var i=0;i<raw.length;i++){"
                    + "var b=raw[i];"
                    + "if(b.classList.contains('bg-chat-user-bubble')||b.querySelector('.bg-chat-user-bubble'))continue;"
                    + "if(b.parentElement&&b.parentElement.closest('.hatch-chat-groupable-bubble'))continue;"
                    + "list.push(b);"
                    + "}"
                    + "if(list.length===0){"
                    + "list=root.querySelectorAll('article,[role=\"article\"],[data-message-author-role=\"assistant\"],[role=\"listitem\"]');"
                    + "}"
                    + "out.count=list.length;"
                    + "for(var j=list.length-1;j>=0;j--){"
                    + "var tx=(list[j].innerText||'').trim();"
                    + "if(tx.length>=2){out.sig=list.length+':'+tx.length+':'+tx.slice(-120);out.text=formatPreview(tx);break;}"
                    + "}"
                    + "}catch(_){}"
                    + "return out;"
                    + "}"
                    + "function extractAlertText(){"
                    + "try{"
                    + "var approvals=document.querySelectorAll('[data-hatch-approval-surface]');"
                    + "if(approvals.length){var ap=(approvals[approvals.length-1].innerText||'').trim();if(ap.length>=4)return formatPreview(ap);}"
                    + "var toasts=document.querySelectorAll('[role=\"status\"],[role=\"alert\"],[data-sonner-toast]');"
                    + "for(var i=toasts.length-1;i>=0;i--){"
                    + "var tt=(toasts[i].innerText||'').trim();"
                    + "if(tt.length>=4)return formatPreview(tt);"
                    + "}"
                    + "}catch(_){}"
                    + "return '';"
                    + "}"
                    + "window.__museExtractLatest=function(){"
                    + "var a=extractAlertText();"
                    + "if(a)return a;"
                    + "return extractAssistantState().text;"
                    + "};"
                    + "window.__museInitBgBaseline=function(record){"
                    + "var st=extractAssistantState();"
                    + "window.__museLastBgSig=st.sig;"
                    + "window.__museLastNotifiedSig=st.sig;"
                    + "window.__museLastBgAlert=extractAlertText();"
                    + "window.__museLastNotifiedAlert=window.__museLastBgAlert;"
                    + "window.__museLastTitle=document.title||'';"
                    + "window.__museFirstMutMs=0;"
                    + "if(record&&st.sig){try{br.recordSeenMessage(location.href,st.sig);}catch(_){}}"
                    + "};"
                    + "window.__museInitBgBaseline(false);"
                    + "var timer=null,obs=null;"
                    + "function evaluateBgUpdates(){"
                    + "if(!window.__museInBackground)return;"
                    + "window.__museFirstMutMs=0;"
                    + "var alertTxt=extractAlertText();"
                    + "if(alertTxt&&alertTxt!==window.__museLastBgAlert&&alertTxt!==window.__museLastNotifiedAlert){"
                    + "window.__museLastBgAlert=alertTxt;window.__museLastNotifiedAlert=alertTxt;"
                    + "br.notify('Muse',alertTxt,'muse-bg-alert');"
                    + "}"
                    + "var st=extractAssistantState();"
                    + "if(st.sig&&st.sig!==window.__museLastBgSig&&st.sig!==window.__museLastNotifiedSig&&st.text){"
                    + "window.__museLastBgSig=st.sig;window.__museLastNotifiedSig=st.sig;"
                    + "var seen=false;"
                    + "try{seen=br.isAlreadySeenMessage(location.href,st.sig);}catch(_){}"
                    + "if(!seen){"
                    + "try{br.recordSeenMessage(location.href,st.sig);}catch(_){}"
                    + "br.notify('Muse',st.text,'muse-bg-msg-'+st.count);"
                    + "}"
                    + "return;"
                    + "}"
                    + "var t=document.title||'';"
                    + "if(t&&t!==window.__museLastTitle){"
                    + "window.__museLastTitle=t;br.notify(t,'New update in Muse','muse-bg-title');"
                    + "}"
                    + "}"
                    + "function scheduleCheck(){"
                    + "if(!window.__museInBackground)return;"
                    + "var now=Date.now();"
                    + "if(!window.__museFirstMutMs)window.__museFirstMutMs=now;"
                    + "if(timer)clearTimeout(timer);"
                    + "var delay=(now-window.__museFirstMutMs>=7500)?80:1400;"
                    + "timer=setTimeout(evaluateBgUpdates,delay);"
                    + "}"
                    + "window.__museCheckBgUpdates=evaluateBgUpdates;"
                    + "window.__museStartBgObserver=function(preserveBaseline){"
                    + "var root=document.body||document.documentElement;"
                    + "if(!root)return;"
                    + "if(window.__museBgObsActive)return;"
                    + "window.__museBgObsActive=true;"
                    + "if(!preserveBaseline){window.__museInitBgBaseline(true);}"
                    + "else{window.__museLastBgSig='';window.__museLastNotifiedSig='';window.__museLastBgAlert='';window.__museLastNotifiedAlert='';window.__museLastTitle=document.title||'';window.__museFirstMutMs=0;}"
                    + "if(!obs){obs=new MutationObserver(scheduleCheck);}"
                    + "try{obs.observe(root,{childList:true,subtree:true,characterData:true});}catch(_){}"
                    + "};"
                    + "window.__museStopBgObserver=function(){"
                    + "window.__museBgObsActive=false;"
                    + "if(timer){clearTimeout(timer);timer=null;}"
                    + "window.__museFirstMutMs=0;"
                    + "var st=extractAssistantState();"
                    + "if(st.sig){try{br.recordSeenMessage(location.href,st.sig);}catch(_){}}"
                    + "if(obs){try{obs.disconnect();}catch(_){}}"
                    + "};"
                    + "})();";

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WeakReference<PermissionCoordinator> permissionCoordinatorRef = new WeakReference<>(null);
    private Runnable onPermissionGrantedAction;

    public MuseNotificationBridge(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public void attachPermissionCoordinator(
            @Nullable PermissionCoordinator coordinator,
            @Nullable Runnable onGranted) {
        this.permissionCoordinatorRef = new WeakReference<>(coordinator);
        this.onPermissionGrantedAction = onGranted;
    }

    @JavascriptInterface
    public void notify(String title, String body, String tag) {
        mainHandler.post(() ->
                MuseNotificationHelper.showNotification(appContext, title, body, tag)
        );
    }

    @JavascriptInterface
    public boolean isNotificationsGranted() {
        return MuseNotificationHelper.hasNotificationPermission(appContext);
    }

    @JavascriptInterface
    public void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            mainHandler.post(() -> {
                PermissionCoordinator coordinator = permissionCoordinatorRef.get();
                if (coordinator != null) {
                    coordinator.requestIfNeeded(
                            new String[]{Manifest.permission.POST_NOTIFICATIONS},
                            granted -> {
                                if (granted && onPermissionGrantedAction != null) {
                                    onPermissionGrantedAction.run();
                                }
                            }
                    );
                }
            });
        }
    }

    @JavascriptInterface
    public void recordSeenMessage(String url, String sig) {
        if (url == null || sig == null || sig.isEmpty()) {
            return;
        }
        String key = "seen_" + normalizeUrlKey(url);
        SharedPreferences prefs = appContext.getSharedPreferences(PREFS_SEEN, Context.MODE_PRIVATE);
        java.util.Map<String, ?> all = prefs.getAll();
        SharedPreferences.Editor editor = prefs.edit();
        if (all.size() > 50) {
            int toRemove = all.size() - 30;
            for (String k : all.keySet()) {
                if (toRemove <= 0) {
                    break;
                }
                if (!key.equals(k)) {
                    editor.remove(k);
                    toRemove--;
                }
            }
        }
        editor.putString(key, sig).apply();
    }

    @JavascriptInterface
    public boolean isAlreadySeenMessage(String url, String sig) {
        if (url == null || sig == null || sig.isEmpty()) {
            return false;
        }
        String key = "seen_" + normalizeUrlKey(url);
        SharedPreferences prefs = appContext.getSharedPreferences(PREFS_SEEN, Context.MODE_PRIVATE);
        return sig.equals(prefs.getString(key, null));
    }

    private static String normalizeUrlKey(String url) {
        int hash = url.indexOf('#');
        String clean = hash >= 0 ? url.substring(0, hash) : url;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(clean.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) {
                byte b = digest[i];
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return Integer.toHexString(clean.hashCode());
        }
    }
}
