package ai.muse.app.notify;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebView;
import androidx.annotation.Nullable;
import ai.muse.app.ui.MainActivity;
import java.lang.ref.WeakReference;
import org.json.JSONObject;

/**
 * Coordinates sending messages typed in Android notification Direct Reply directly into the
 * active Muse WebView composer, or queues them until MainActivity loads if the process was cold.
 */
public final class MuseMessageDispatcher {

    public static final String EXTRA_PENDING_REPLY = "ai.muse.app.EXTRA_PENDING_REPLY";

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static WeakReference<WebView> activeWebViewRef = new WeakReference<>(null);
    private static boolean authenticated = false;
    private static String pendingReply;

    private MuseMessageDispatcher() {
    }

    public static synchronized void updateWebViewState(
            @Nullable WebView webView, boolean isAuthenticated) {
        activeWebViewRef = new WeakReference<>(webView);
        authenticated = isAuthenticated;
        if (webView != null && isAuthenticated && pendingReply != null) {
            String queued = pendingReply;
            pendingReply = null;
            MAIN_HANDLER.post(() -> injectAndSend(webView, queued, null));
        }
    }

    public static synchronized void queuePendingReply(@Nullable String text) {
        if (text != null && !text.trim().isEmpty()) {
            pendingReply = text.trim();
        }
    }

    public static void dispatchReply(Context context, String text) {
        if (text == null || text.trim().isEmpty()) {
            return;
        }
        final String cleanText = text.trim();
        MAIN_HANDLER.post(() -> {
            WebView webView;
            boolean isAuth;
            synchronized (MuseMessageDispatcher.class) {
                webView = activeWebViewRef.get();
                isAuth = authenticated;
            }
            if (webView != null && isAuth) {
                injectAndSend(webView, cleanText, sent -> {
                    if (!sent) {
                        queueAndOpenApp(context, cleanText);
                    }
                });
            } else {
                queueAndOpenApp(context, cleanText);
            }
        });
    }

    private static void queueAndOpenApp(Context context, String text) {
        queuePendingReply(text);
        Intent intent = new Intent(context, MainActivity.class);
        intent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
        );
        intent.putExtra(EXTRA_PENDING_REPLY, text);
        context.startActivity(intent);
    }

    private interface SendCallback {
        void onResult(boolean sent);
    }

    private static void injectAndSend(
            WebView webView, String text, @Nullable SendCallback callback) {
        String quotedText = JSONObject.quote(text);
        String js = "(function(){"
                + "try{"
                + "var text=" + quotedText + ";"
                + "var candidates=document.querySelectorAll('textarea:not([disabled]),[contenteditable=\"true\"][role=\"textbox\"],[contenteditable=\"true\"][data-lexical-editor=\"true\"],[contenteditable=\"true\"],input[type=\"text\"]:not([disabled])');"
                + "var target=null,bestBottom=-1;"
                + "for(var i=0;i<candidates.length;i++){"
                + "var c=candidates[i];"
                + "var r=c.getBoundingClientRect();"
                + "if(r.width>40&&r.height>15&&r.bottom>bestBottom){bestBottom=r.bottom;target=c;}"
                + "}"
                + "if(!target)return 'no_composer';"
                + "target.focus();"
                + "if(target.tagName==='TEXTAREA'||target.tagName==='INPUT'){"
                + "var proto=target.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;"
                + "var desc=Object.getOwnPropertyDescriptor(proto,'value');"
                + "if(desc&&desc.set){desc.set.call(target,text);}else{target.value=text;}"
                + "target.dispatchEvent(new InputEvent('input',{bubbles:true,cancelable:true,inputType:'insertText',data:text}));"
                + "target.dispatchEvent(new Event('change',{bubbles:true}));"
                + "}else{"
                + "var sel=window.getSelection();"
                + "var range=document.createRange();"
                + "range.selectNodeContents(target);"
                + "sel.removeAllRanges();sel.addRange(range);"
                + "var ok=false;try{ok=document.execCommand('insertText',false,text);}catch(_){}"
                + "if(!ok){target.textContent=text;}"
                + "target.dispatchEvent(new InputEvent('input',{bubbles:true,cancelable:true,inputType:'insertText',data:text}));"
                + "}"
                + "setTimeout(function(){"
                + "var form=target.closest('form')||target.parentElement;"
                + "var btn=null;"
                + "if(form){btn=form.querySelector('button[type=\"submit\"]:not(:disabled),button[aria-label*=\"send\" i]:not(:disabled),button[aria-label*=\"submit\" i]:not(:disabled)');}"
                + "if(!btn){"
                + "var all=document.querySelectorAll('button[type=\"submit\"]:not(:disabled),button[aria-label*=\"send\" i]:not(:disabled)');"
                + "if(all.length>0)btn=all[all.length-1];"
                + "}"
                + "if(btn){btn.click();if(target.blur)target.blur();return;}"
                + "target.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true}));"
                + "target.dispatchEvent(new KeyboardEvent('keyup',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true}));"
                + "if(target.blur)target.blur();"
                + "},90);"
                + "return 'sent';"
                + "}catch(e){return 'error';}"
                + "})();";

        webView.evaluateJavascript(js, value -> {
            boolean sent = value != null && value.contains("sent");
            if (callback != null) {
                callback.onResult(sent);
            }
        });
    }
}
