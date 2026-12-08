package ai.muse.app.notify;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import androidx.annotation.Nullable;
import ai.muse.app.cache.MuseAssetCache;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;

/**
 * Coordinates sending messages typed in Android notification Direct Reply directly into the
 * Muse WebView composer (both in foreground and headlessly via MuseBackgroundService), with
 * retries during hydration and safe tap-to-send fallback when unauthenticated or offline.
 */
public final class MuseMessageDispatcher {

    public static final String EXTRA_PENDING_REPLY = "ai.muse.app.EXTRA_PENDING_REPLY";
    public static final String REPLY_BRIDGE_NAME = "MuseReplyBridge";

    private static final int MAX_COMPOSER_RETRIES = 10;
    private static final long RETRY_DELAY_MS = 1000L;
    private static final long HEADLESS_BOOT_TIMEOUT_MS = 15_000L;
    private static final long JS_CALLBACK_TIMEOUT_MS = 4_000L;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final AtomicInteger REQUEST_SEQ = new AtomicInteger(1);
    private static final Map<String, ReplyCallback> PENDING_CALLBACKS = new HashMap<>();
    private static final Queue<PendingReplyItem> REPLY_QUEUE = new ArrayDeque<>();

    private static WeakReference<WebView> activeWebViewRef = new WeakReference<>(null);
    private static boolean authenticated = false;
    private static boolean dispatchInFlight = false;
    private static Runnable headlessTimeoutRunnable;
    private static Context appContext;

    private static final class PendingReplyItem {
        final String text;
        final int notificationId;

        PendingReplyItem(String text, int notificationId) {
            this.text = text;
            this.notificationId = notificationId;
        }
    }

    private MuseMessageDispatcher() {
    }

    public static void attachReplyBridge(WebView webView, Context context) {
        appContext = context.getApplicationContext();
        webView.addJavascriptInterface(new ReplyBridge(), REPLY_BRIDGE_NAME);
    }

    public static synchronized void updateWebViewState(
            @Nullable WebView webView, boolean isAuthenticated) {
        activeWebViewRef = new WeakReference<>(webView);
        authenticated = isAuthenticated;
        if (webView != null && isAuthenticated && !REPLY_QUEUE.isEmpty() && !dispatchInFlight) {
            final PendingReplyItem next = REPLY_QUEUE.poll();
            if (next != null) {
                dispatchInFlight = true;
                cancelHeadlessTimeout();
                final Context ctx = appContext != null ? appContext : webView.getContext().getApplicationContext();
                MAIN_HANDLER.post(() -> attemptDispatch(ctx, webView, next.text, next.notificationId, 0));
            }
        }
    }

    public static synchronized void queuePendingReply(@Nullable String text) {
        if (text != null && !text.trim().isEmpty()) {
            REPLY_QUEUE.offer(new PendingReplyItem(text.trim(), 1001));
        }
    }

    public static void dispatchReply(Context context, String text, int notificationId) {
        if (text == null || text.trim().isEmpty()) {
            return;
        }
        final Context ctx = context.getApplicationContext();
        appContext = ctx;
        final String cleanText = text.trim();

        MAIN_HANDLER.post(() -> {
            WebView webView;
            boolean isAuth;
            PendingReplyItem immediate = null;
            PendingReplyItem item = new PendingReplyItem(cleanText, notificationId);
            synchronized (MuseMessageDispatcher.class) {
                webView = activeWebViewRef.get();
                isAuth = authenticated;
                if (webView != null && isAuth && !dispatchInFlight) {
                    dispatchInFlight = true;
                    immediate = item;
                } else {
                    REPLY_QUEUE.offer(item);
                }
            }

            if (immediate != null) {
                cancelHeadlessTimeout();
                attemptDispatch(ctx, webView, immediate.text, immediate.notificationId, 0);
            } else if (dispatchInFlight) {
                // Already dispatching an earlier reply; queued item drains automatically next.
            } else if (MuseAssetCache.hasAuthenticatedSession(ctx)) {
                scheduleHeadlessTimeout(ctx, item);
                MuseBackgroundService.startForPendingReply(ctx);
            } else {
                synchronized (MuseMessageDispatcher.class) {
                    REPLY_QUEUE.remove(item);
                    dispatchInFlight = false;
                }
                MuseNotificationHelper.updateNotificationReplyTapToSend(
                        ctx, notificationId, cleanText);
            }
        });
    }

    private static void scheduleHeadlessTimeout(Context ctx, PendingReplyItem item) {
        cancelHeadlessTimeout();
        headlessTimeoutRunnable = () -> {
            boolean shouldFallback;
            synchronized (MuseMessageDispatcher.class) {
                shouldFallback = !dispatchInFlight && REPLY_QUEUE.remove(item);
            }
            if (shouldFallback) {
                MuseNotificationHelper.updateNotificationReplyTapToSend(
                        ctx, item.notificationId, item.text);
            }
        };
        MAIN_HANDLER.postDelayed(headlessTimeoutRunnable, HEADLESS_BOOT_TIMEOUT_MS);
    }

    private static void cancelHeadlessTimeout() {
        if (headlessTimeoutRunnable != null) {
            MAIN_HANDLER.removeCallbacks(headlessTimeoutRunnable);
            headlessTimeoutRunnable = null;
        }
    }

    private static void attemptDispatch(
            Context ctx, WebView webView, String text, int notificationId, int attempt) {
        injectAndSend(webView, text, (sent, reason) -> {
            if (sent) {
                cancelHeadlessTimeout();
                if (notificationId > 0) {
                    MuseNotificationHelper.updateNotificationReplied(ctx, notificationId, text);
                }
                drainNextOrFinish(ctx);
                return;
            }

            boolean shouldRetry = (attempt < MAX_COMPOSER_RETRIES
                    && ("no_composer".equals(reason) || "timeout".equals(reason)))
                    || (attempt < 2 && "submit_failed".equals(reason));
            if (shouldRetry) {
                MAIN_HANDLER.postDelayed(() -> {
                    WebView currentWv;
                    boolean currentAuth;
                    synchronized (MuseMessageDispatcher.class) {
                        currentWv = activeWebViewRef.get();
                        currentAuth = authenticated;
                    }
                    if (currentWv != null && currentAuth) {
                        attemptDispatch(ctx, currentWv, text, notificationId, attempt + 1);
                    } else {
                        finishFailedDispatch(ctx, text, notificationId);
                    }
                }, RETRY_DELAY_MS);
                return;
            }

            finishFailedDispatch(ctx, text, notificationId);
        });
    }

    private static void finishFailedDispatch(Context ctx, String text, int notificationId) {
        if (notificationId > 0) {
            MuseNotificationHelper.updateNotificationReplyTapToSend(ctx, notificationId, text);
        }
        drainNextOrFinish(ctx);
    }

    private static void drainNextOrFinish(Context ctx) {
        WebView nextWv = null;
        PendingReplyItem nextItem = null;
        synchronized (MuseMessageDispatcher.class) {
            WebView wv = activeWebViewRef.get();
            if (wv != null && authenticated && !REPLY_QUEUE.isEmpty()) {
                nextItem = REPLY_QUEUE.poll();
                nextWv = wv;
            } else {
                dispatchInFlight = false;
            }
        }
        if (nextWv != null && nextItem != null) {
            final WebView targetWv = nextWv;
            final PendingReplyItem item = nextItem;
            MAIN_HANDLER.post(() -> attemptDispatch(ctx, targetWv, item.text, item.notificationId, 0));
        }
    }

    private interface ReplyCallback {
        void onComplete(boolean sent, String reason);
    }

    private static void injectAndSend(WebView webView, String text, ReplyCallback callback) {
        String reqId = "r" + REQUEST_SEQ.getAndIncrement();
        Runnable timeout = () -> {
            ReplyCallback cb;
            synchronized (PENDING_CALLBACKS) {
                cb = PENDING_CALLBACKS.remove(reqId);
            }
            if (cb != null) {
                cb.onComplete(false, "timeout");
            }
        };

        synchronized (PENDING_CALLBACKS) {
            PENDING_CALLBACKS.put(reqId, (sent, reason) -> {
                MAIN_HANDLER.removeCallbacks(timeout);
                callback.onComplete(sent, reason);
            });
        }
        MAIN_HANDLER.postDelayed(timeout, JS_CALLBACK_TIMEOUT_MS);

        String quotedText = JSONObject.quote(text);
        String quotedReq = JSONObject.quote(reqId);
        String js = "(function(){"
                + "var reqId=" + quotedReq + ";"
                + "var br=window." + REPLY_BRIDGE_NAME + ";"
                + "function done(ok,why){"
                + "if(br&&br.onReplyComplete){try{br.onReplyComplete(reqId,!!ok,String(why||''));}catch(_){}}"
                + "}"
                + "try{"
                + "var text=" + quotedText + ";"
                + "function txt(el){return el?('value'in el?el.value:el.innerText||el.textContent||'').trim():'';}"
                + "var raw=document.querySelectorAll('textarea:not([disabled]),[contenteditable=\"true\"][role=\"textbox\"],[contenteditable=\"true\"][data-lexical-editor=\"true\"],[contenteditable=\"true\"],input[type=\"text\"]:not([disabled])');"
                + "var target=null,bestBottom=-1,fallback=null;"
                + "for(var i=0;i<raw.length;i++){"
                + "var c=raw[i];"
                + "if(c.closest&&c.closest('[role=\"dialog\"],[role=\"menu\"],header,nav'))continue;"
                + "fallback=c;"
                + "var r=c.getBoundingClientRect();"
                + "if(r.width>40&&r.height>15&&r.bottom>bestBottom){bestBottom=r.bottom;target=c;}"
                + "}"
                + "if(!target)target=fallback;"
                + "if(!target){done(false,'no_composer');return;}"
                + "try{target.focus();}catch(_){}"
                + "if(target.tagName==='TEXTAREA'||target.tagName==='INPUT'){"
                + "var proto=target.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;"
                + "var desc=Object.getOwnPropertyDescriptor(proto,'value');"
                + "try{target.dispatchEvent(new InputEvent('beforeinput',{bubbles:true,cancelable:true,inputType:'insertText',data:text}));}catch(_){}"
                + "if(desc&&desc.set){desc.set.call(target,text);}else{target.value=text;}"
                + "target.dispatchEvent(new InputEvent('input',{bubbles:true,cancelable:true,inputType:'insertText',data:text}));"
                + "target.dispatchEvent(new Event('change',{bubbles:true}));"
                + "}else{"
                + "try{"
                + "var sel=window.getSelection();"
                + "var range=document.createRange();"
                + "range.selectNodeContents(target);"
                + "sel.removeAllRanges();sel.addRange(range);"
                + "}catch(_){}"
                + "var ok=false;"
                + "try{ok=document.execCommand('insertText',false,text);}catch(_){}"
                + "if(!ok||txt(target).length===0){"
                + "try{"
                + "var dt=new DataTransfer();"
                + "dt.setData('text/plain',text);"
                + "var pe=new ClipboardEvent('paste',{bubbles:true,cancelable:true,clipboardData:dt});"
                + "target.dispatchEvent(pe);"
                + "}catch(_){}"
                + "}"
                + "if(txt(target).length===0){"
                + "try{target.dispatchEvent(new InputEvent('beforeinput',{bubbles:true,cancelable:true,inputType:'insertText',data:text}));}catch(_){}"
                + "if(txt(target).length===0){target.textContent=text;}"
                + "target.dispatchEvent(new InputEvent('input',{bubbles:true,cancelable:true,inputType:'insertText',data:text}));"
                + "}"
                + "}"
                + "function findBox(el){"
                + "var f=el.closest?el.closest('form'):null;"
                + "if(f)return f;"
                + "var p=el.parentElement;"
                + "for(var d=0;d<5&&p&&p!==document.body;d++){"
                + "if(p.querySelector&&p.querySelector('button,[role=\"button\"]'))return p;"
                + "p=p.parentElement;"
                + "}"
                + "return el.parentElement||document;"
                + "}"
                + "function findSendBtn(){"
                + "var box=findBox(target);"
                + "var btn=box.querySelector('button[type=\"submit\"]:not(:disabled),button[aria-label*=\"send\" i]:not(:disabled),button[aria-label*=\"submit\" i]:not(:disabled),button[data-testid*=\"send\" i]:not(:disabled),button[title*=\"send\" i]:not(:disabled)');"
                + "if(btn&&btn.getAttribute('aria-disabled')!=='true')return btn;"
                + "var all=box.querySelectorAll('button:not(:disabled)');"
                + "for(var j=all.length-1;j>=0;j--){"
                + "var b=all[j];"
                + "if(b.getAttribute('aria-disabled')==='true'||!b.querySelector('svg'))continue;"
                + "var meta=((b.getAttribute('aria-label')||'')+' '+(b.getAttribute('title')||'')+' '+(b.getAttribute('data-testid')||'')+' '+(b.innerText||'')).toLowerCase();"
                + "if(/stop|cancel|attach|upload|plus|add|mic|voice|record|audio|call|emoji|menu|close|copy|edit|search|camera|photo|image/.test(meta))continue;"
                + "return b;"
                + "}"
                + "return null;"
                + "}"
                + "function triggerClick(el){"
                + "try{el.dispatchEvent(new PointerEvent('pointerdown',{bubbles:true,cancelable:true,button:0}));}catch(_){}"
                + "try{el.dispatchEvent(new MouseEvent('mousedown',{bubbles:true,cancelable:true,button:0}));}catch(_){}"
                + "try{el.dispatchEvent(new PointerEvent('pointerup',{bubbles:true,cancelable:true,button:0}));}catch(_){}"
                + "try{el.click();}catch(_){}"
                + "}"
                + "var tries=0;"
                + "function trySubmit(){"
                + "tries++;"
                + "var btn=findSendBtn();"
                + "if(btn){"
                + "triggerClick(btn);"
                + "setTimeout(function(){"
                + "if(txt(target).length===0||btn.disabled){"
                + "try{if(target.blur)target.blur();}catch(_){}"
                + "done(true,'button');"
                + "}else{"
                + "target.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true}));"
                + "target.dispatchEvent(new KeyboardEvent('keyup',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true}));"
                + "setTimeout(function(){"
                + "try{if(target.blur)target.blur();}catch(_){}"
                + "done(txt(target).length===0,'button_or_enter');"
                + "},260);"
                + "}"
                + "},280);"
                + "return;"
                + "}"
                + "if(tries>=6){"
                + "target.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true}));"
                + "target.dispatchEvent(new KeyboardEvent('keypress',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true}));"
                + "target.dispatchEvent(new KeyboardEvent('keyup',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true}));"
                + "setTimeout(function(){"
                + "try{if(target.blur)target.blur();}catch(_){}"
                + "if(txt(target).length===0){done(true,'enter');}"
                + "else{done(false,'submit_failed');}"
                + "},300);"
                + "return;"
                + "}"
                + "setTimeout(trySubmit,140);"
                + "}"
                + "setTimeout(trySubmit,80);"
                + "}catch(e){done(false,'error');}"
                + "})();";

        webView.evaluateJavascript(js, null);
    }

    private static final class ReplyBridge {
        @JavascriptInterface
        public void onReplyComplete(String reqId, boolean sent, String reason) {
            MAIN_HANDLER.post(() -> {
                ReplyCallback cb;
                synchronized (PENDING_CALLBACKS) {
                    cb = PENDING_CALLBACKS.remove(reqId);
                }
                if (cb != null) {
                    cb.onComplete(sent, reason != null ? reason : "");
                }
            });
        }
    }
}
