package ai.muse.app.ui;

import android.Manifest;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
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
import android.view.animation.PathInterpolator;
import android.view.inputmethod.InputMethodManager;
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
import androidx.core.view.WindowInsetsAnimationCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import ai.muse.app.MuseApplication;
import ai.muse.app.R;
import ai.muse.app.cache.BlobDownloadHelper;
import ai.muse.app.cache.MuseAssetCache;
import ai.muse.app.cache.SnapshotManager;
import ai.muse.app.notify.MuseBackgroundService;
import ai.muse.app.notify.MuseMessageDispatcher;
import ai.muse.app.notify.MuseNotificationBridge;
import ai.muse.app.notify.MuseNotificationHelper;
import ai.muse.app.preload.BackgroundPreloadCoordinator;
import ai.muse.app.util.PermissionCoordinator;
import ai.muse.app.web.MuseUrls;
import ai.muse.app.web.MuseWebChromeClient;
import ai.muse.app.web.MuseWebViewClient;
import ai.muse.app.web.MuseWebViewFactory;
import java.util.List;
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
                    + "st.textContent='"
                    + "html,body{overscroll-behavior:none;-webkit-tap-highlight-color:transparent;}"
                    + "button,a,nav,[role=\"button\"],[role=\"tab\"],[role=\"tablist\"]{-webkit-tap-highlight-color:transparent;user-select:none;-webkit-user-select:none;}"
                    + "button,[role=\"button\"],[role=\"tab\"]{transition:scale 110ms cubic-bezier(0.22,1,0.36,1);}"
                    + "button:active,[role=\"button\"]:active,[role=\"tab\"]:active{scale:0.95!important;}"
                    + "@keyframes museFadeSlideUp{from{opacity:0;transform:translate3d(0,10px,0) scale(0.985);}to{opacity:1;transform:translate3d(0,0,0) scale(1);}}"
                    + "@keyframes musePopIn{from{opacity:0;transform:scale(0.95) translate3d(0,6px,0);}to{opacity:1;transform:scale(1) translate3d(0,0,0);}}"
                    + "@keyframes museDrawerSlideIn{from{opacity:0.75;transform:translate3d(-28px,0,0);}to{opacity:1;transform:translate3d(0,0,0);}}"
                    + "@keyframes museDrawerRightIn{from{opacity:0.75;transform:translate3d(28px,0,0);}to{opacity:1;transform:translate3d(0,0,0);}}"
                    + "@keyframes museBottomSheetIn{from{opacity:0.85;transform:translate3d(0,100%,0);}to{opacity:1;transform:translate3d(0,0,0);}}"
                    + "@keyframes museTopSheetIn{from{opacity:0.85;transform:translate3d(0,-100%,0);}to{opacity:1;transform:translate3d(0,0,0);}}"
                    + "@keyframes museCallDockIn{from{opacity:0;transform:translate3d(0,-20px,0) scale(0.985);}to{opacity:1;transform:translate3d(0,0,0) scale(1);}}"
                    + "[data-muse-msg-anim=\"1\"]{animation:museFadeSlideUp 240ms cubic-bezier(0.22,1,0.36,1) both;}"
                    + "[role=\"menu\"],[data-slot=\"popover-content\"][data-state=\"open\"]{animation:musePopIn 200ms cubic-bezier(0.22,1,0.36,1) both;}"
                    + "[data-muse-sheet-anim=\"1\"][data-muse-dir=\"bottom\"]{will-change:transform,opacity;animation:museBottomSheetIn 260ms cubic-bezier(0.22,1,0.36,1) backwards!important;}"
                    + "[data-muse-sheet-anim=\"1\"][data-muse-dir=\"top\"]{will-change:transform,opacity;animation:museTopSheetIn 240ms cubic-bezier(0.22,1,0.36,1) backwards!important;}"
                    + "[data-muse-sheet-anim=\"1\"][data-muse-dir=\"left\"]{will-change:transform,opacity;animation:museDrawerSlideIn 240ms cubic-bezier(0.22,1,0.36,1) backwards!important;}"
                    + "[data-muse-sheet-anim=\"1\"][data-muse-dir=\"right\"]{will-change:transform,opacity;animation:museDrawerRightIn 240ms cubic-bezier(0.22,1,0.36,1) backwards!important;}"
                    + "[data-muse-sheet-anim=\"1\"][data-muse-dir=\"center\"]{will-change:transform,opacity;animation:musePopIn 200ms cubic-bezier(0.22,1,0.36,1) backwards!important;}"
                    + "[data-muse-sheet-anim=\"0\"][data-state=\"open\"]{animation:none!important;}"
                    + "@media (prefers-reduced-motion:reduce){[data-muse-msg-anim=\"1\"],[data-muse-call-entering=\"1\"],[data-muse-sheet-anim=\"1\"],[role=\"menu\"],[data-slot=\"popover-content\"][data-state=\"open\"]{animation:none!important;}button,[role=\"button\"],[role=\"tab\"]{transition:none!important;}}"
                    + "';"
                    + "(document.head||document.documentElement).appendChild(st);"
                    + "}"
                    + "if(!window.__museSheetSpatialInstalled){"
                    + "window.__museSheetSpatialInstalled=true;"
                    + "var SHEET_SEL='[data-slot=\"sheet-content\"],[data-slot=\"drawer-content\"],[data-slot=\"dialog-content\"],[data-vaul-drawer],[role=\"dialog\"]';"
                    + "var animSeq=0;"
                    + "function detectDir(el){"
                    + "var vaul=el.getAttribute('data-vaul-drawer-direction')||el.getAttribute('data-side');"
                    + "if(vaul==='bottom'||vaul==='top'||vaul==='left'||vaul==='right')return vaul;"
                    + "var cls=typeof el.className==='string'?el.className:'';"
                    + "if(/\\bslide-in-from-bottom\\b/.test(cls))return 'bottom';"
                    + "if(/\\bslide-in-from-top\\b/.test(cls))return 'top';"
                    + "if(/\\bslide-in-from-left\\b/.test(cls))return 'left';"
                    + "if(/\\bslide-in-from-right\\b/.test(cls))return 'right';"
                    + "if(/\\bbottom-0\\b/.test(cls)&&!/\\btop-0\\b/.test(cls))return 'bottom';"
                    + "var r=el.getBoundingClientRect();"
                    + "var vw=window.innerWidth||360,vh=window.innerHeight||800;"
                    + "if(r.width>=vw*0.82&&r.top>20&&(r.bottom>=vh-24||r.top>=vh*0.25))return 'bottom';"
                    + "if(r.width>=vw*0.82&&r.top<=24&&r.bottom<vh*0.85)return 'top';"
                    + "if(r.left<=16&&r.height>=vh*0.5&&r.width<vw*0.92)return 'left';"
                    + "if(r.right>=vw-16&&r.height>=vh*0.5&&r.width<vw*0.92&&r.left>20)return 'right';"
                    + "return 'center';"
                    + "}"
                    + "function bindSheet(el){"
                    + "if(!el||el.nodeType!==1||!el.matches||!el.matches(SHEET_SEL))return;"
                    + "var state=el.getAttribute('data-state');"
                    + "if(state==='closed'){el.removeAttribute('data-muse-sheet-anim');return;}"
                    + "if(el.parentElement&&el.parentElement.closest&&el.parentElement.closest('[data-muse-dir]'))return;"
                    + "var inner=el.querySelector('[data-slot=\"sheet-content\"],[data-slot=\"drawer-content\"],[data-slot=\"dialog-content\"]');"
                    + "if(inner&&inner!==el){bindSheet(inner);return;}"
                    + "if(el.getAttribute('data-muse-sheet-anim'))return;"
                    + "var dir=detectDir(el);"
                    + "var gen=String(++animSeq);"
                    + "el.dataset.museAnimGen=gen;"
                    + "el.setAttribute('data-muse-dir',dir);"
                    + "el.setAttribute('data-muse-sheet-anim','1');"
                    + "var clearAnim=function(){"
                    + "if(el.dataset.museAnimGen===gen&&el.getAttribute('data-muse-sheet-anim')==='1'){"
                    + "el.setAttribute('data-muse-sheet-anim','0');"
                    + "}"
                    + "el.removeEventListener('animationend',onAnimEnd);"
                    + "};"
                    + "function onAnimEnd(e){if(e&&e.target===el)clearAnim();}"
                    + "el.addEventListener('animationend',onAnimEnd);"
                    + "el.addEventListener('pointerdown',clearAnim,{once:true,passive:true});"
                    + "el.addEventListener('touchstart',clearAnim,{once:true,passive:true});"
                    + "setTimeout(clearAnim,320);"
                    + "}"
                    + "function scanNode(node){"
                    + "if(!node||node.nodeType!==1)return;"
                    + "if(node.matches&&node.matches(SHEET_SEL))bindSheet(node);"
                    + "if(node.querySelectorAll){"
                    + "var list=node.querySelectorAll(SHEET_SEL);"
                    + "for(var i=0;i<list.length;i++)bindSheet(list[i]);"
                    + "}"
                    + "}"
                    + "var sheetObs=new MutationObserver(function(muts){"
                    + "for(var i=0;i<muts.length;i++){"
                    + "var m=muts[i];"
                    + "if(m.type==='attributes'){"
                    + "var tgt=m.target;"
                    + "if(tgt&&tgt.getAttribute){"
                    + "var st=tgt.getAttribute('data-state');"
                    + "if(st==='open'){tgt.removeAttribute('data-muse-sheet-anim');bindSheet(tgt);}"
                    + "else if(st==='closed'){tgt.removeAttribute('data-muse-sheet-anim');}"
                    + "}"
                    + "}else if(m.addedNodes){"
                    + "for(var j=0;j<m.addedNodes.length;j++)scanNode(m.addedNodes[j]);"
                    + "}"
                    + "}"
                    + "});"
                    + "var obsRoot=document.body||document.documentElement;"
                    + "if(obsRoot){sheetObs.observe(obsRoot,{childList:true,subtree:true,attributes:true,attributeFilter:['data-state']});}"
                    + "scanNode(document.body||document.documentElement);"
                    + "}"
                    + "}catch(_){}"
                    + "})();";

    private static final String JS_INSTALL_MESSAGE_ACTIONS_LAYOUT =
            "(function(){"
                    + "try{"
                    + "if(!document.getElementById('muse-msg-actions-css')){"
                    + "var st=document.createElement('style');"
                    + "st.id='muse-msg-actions-css';"
                    + "st.textContent='"
                    + ".group\\\\/msg{--hatch-message-inline-action-rail-width:86px!important;}"
                    + "[data-muse-msg-row=\"1\"]{display:flex!important;flex-direction:row!important;flex-wrap:nowrap!important;align-items:center!important;justify-content:flex-start!important;gap:6px!important;width:100%!important;max-width:100%!important;}"
                    + "[data-muse-msg-row=\"user\"]{display:flex!important;flex-direction:row!important;flex-wrap:nowrap!important;align-items:center!important;justify-content:flex-end!important;gap:6px!important;width:100%!important;max-width:100%!important;}"
                    + "[data-muse-msg-row=\"1\"]>[data-muse-msg-bubble=\"1\"]{order:1!important;}"
                    + "[data-muse-msg-row=\"1\"]>[data-muse-msg-actions=\"1\"]{order:2!important;}"
                    + "[data-muse-msg-row=\"user\"]>[data-muse-msg-actions=\"1\"]{order:1!important;}"
                    + "[data-muse-msg-row=\"user\"]>[data-muse-msg-bubble=\"1\"]{order:2!important;}"
                    + "[data-muse-msg-row-abs=\"1\"]{position:relative!important;overflow:visible!important;}"
                    + "[data-muse-msg-bubble=\"1\"]{flex:0 1 auto!important;width:auto!important;min-width:0!important;}"
                    + "[data-muse-msg-bubble-wrap=\"1\"],"
                    + "[data-muse-msg-bubble=\"1\"] .hatch-chat-groupable-bubble,"
                    + "[data-muse-msg-bubble=\"1\"] [class*=\"hatch-message-narrow-max-width\"],"
                    + "[data-muse-msg-bubble=\"1\"] [class*=\"hatch-message-inline-action-rail-width\"]{max-width:100%!important;}"
                    + "[data-muse-msg-actions=\"1\"]{display:inline-flex!important;flex-direction:row!important;flex-wrap:nowrap!important;align-items:center!important;justify-content:flex-start!important;align-self:center!important;flex:0 0 auto!important;width:auto!important;min-width:0!important;max-width:none!important;margin:0!important;padding:0!important;gap:2px!important;position:static!important;inset:auto!important;transform:none!important;translate:none!important;}"
                    + "[data-muse-msg-actions-abs=\"1\"]{display:inline-flex!important;flex-direction:row!important;flex-wrap:nowrap!important;align-items:center!important;justify-content:flex-start!important;width:auto!important;min-width:0!important;max-width:none!important;margin:0!important;padding:0!important;gap:2px!important;position:absolute!important;translate:none!important;transform:translateY(-50%)!important;z-index:2!important;}"
                    + "[data-muse-msg-actions-inner=\"1\"]{display:inline-flex!important;flex-direction:row!important;flex-wrap:nowrap!important;align-items:center!important;justify-content:flex-start!important;width:auto!important;min-width:0!important;max-width:none!important;margin:0!important;padding:0!important;gap:2px!important;}"
                    + "[data-muse-msg-actions=\"1\"] button,[data-muse-msg-actions=\"1\"] [role=\"button\"],"
                    + "[data-muse-msg-actions-abs=\"1\"] button,[data-muse-msg-actions-abs=\"1\"] [role=\"button\"]{width:24px!important;min-width:24px!important;height:28px!important;min-height:28px!important;padding:2px!important;margin:0!important;flex:0 0 auto!important;}"
                    + "';"
                    + "(document.head||document.documentElement).appendChild(st);"
                    + "}"
                    + "if(window.__museMsgActionsInstalled){if(window.__museAlignMsgActions)window.__museAlignMsgActions();return;}"
                    + "window.__museMsgActionsInstalled=true;"
                    + "var obs=null,rafId=0,resizeObs=null,lastWinW=String(window.innerWidth);"
                    + "function isVisible(el){"
                    + "if(!el)return false;"
                    + "var cs=getComputedStyle(el);"
                    + "return cs.display!=='none'&&cs.visibility!=='hidden';"
                    + "}"
                    + "function hasVisibleText(root){"
                    + "var w=document.createTreeWalker(root,NodeFilter.SHOW_TEXT,null);"
                    + "var n;"
                    + "while((n=w.nextNode())){"
                    + "if(!n.nodeValue||!n.nodeValue.trim())continue;"
                    + "var p=n.parentElement;"
                    + "if(!p||p.closest('svg,.sr-only,[class*=\"sr-only\"],[aria-hidden=\"true\"]'))continue;"
                    + "var cs=getComputedStyle(p);"
                    + "if(cs.display==='none'||cs.visibility==='hidden')continue;"
                    + "var pr=p.getBoundingClientRect();"
                    + "if(pr.width<=2&&pr.height<=2)continue;"
                    + "return true;"
                    + "}"
                    + "return false;"
                    + "}"
                    + "function isActionIconBtn(btn){"
                    + "if(!btn||!isVisible(btn))return false;"
                    + "if(!btn.querySelector('svg'))return false;"
                    + "if(hasVisibleText(btn))return false;"
                    + "var r=btn.getBoundingClientRect();"
                    + "return r.width>0&&r.width<=54&&r.height>0&&r.height<=54;"
                    + "}"
                    + "function isActionGroup(el){"
                    + "if(!el||!isVisible(el))return false;"
                    + "if(el.closest('header,nav,form,[role=\"navigation\"],[role=\"tablist\"],[role=\"dialog\"],[role=\"menu\"]'))return false;"
                    + "if(el.querySelector('.hatch-chat-groupable-bubble,textarea,input,audio,video,img,h1,h2,h3,p,ul,ol,pre,code,[role=\"listitem\"]'))return false;"
                    + "if(hasVisibleText(el))return false;"
                    + "var btns=el.querySelectorAll('button,[role=\"button\"]');"
                    + "var vis=0;"
                    + "for(var i=0;i<btns.length;i++){"
                    + "if(!isVisible(btns[i]))continue;"
                    + "if(!isActionIconBtn(btns[i]))return false;"
                    + "vis++;"
                    + "}"
                    + "return vis>=1&&vis<=4;"
                    + "}"
                    + "function visibleActionBtnCount(el){"
                    + "var btns=el.querySelectorAll('button,[role=\"button\"]'),c=0;"
                    + "for(var i=0;i<btns.length;i++){"
                    + "var cs=getComputedStyle(btns[i]);"
                    + "if(cs.display!=='none'&&cs.visibility!=='hidden'&&parseFloat(cs.opacity)>0.02)c++;"
                    + "}"
                    + "return c;"
                    + "}"
                    + "function visibleChildren(el){"
                    + "var out=[],ch=el.children;"
                    + "for(var i=0;i<ch.length;i++){"
                    + "var c=ch[i];"
                    + "if(!isVisible(c))continue;"
                    + "var r=c.getBoundingClientRect();"
                    + "if(r.width>0||r.height>0)out.push(c);"
                    + "}"
                    + "return out;"
                    + "}"
                    + "function markActionInner(actionChild){"
                    + "var ch=actionChild.children;"
                    + "for(var i=0;i<ch.length;i++){"
                    + "if(isVisible(ch[i])&&ch[i].querySelector('button,[role=\"button\"]')){"
                    + "if(ch[i].getAttribute('data-muse-msg-actions-inner')!=='1')ch[i].setAttribute('data-muse-msg-actions-inner','1');"
                    + "}"
                    + "}"
                    + "}"
                    + "function findScope(row,root){"
                    + "var refW=Math.min((root&&root.clientWidth)||window.innerWidth,window.innerWidth);"
                    + "var minW=refW*0.65;"
                    + "var p=row.parentElement;"
                    + "while(p&&p!==root&&p.clientWidth<minW){p=p.parentElement;}"
                    + "return p||root||document.body;"
                    + "}"
                    + "function getAvailableWidth(scope,row){"
                    + "var baseW=scope?scope.clientWidth:window.innerWidth;"
                    + "if(scope){"
                    + "var scs=getComputedStyle(scope);"
                    + "baseW-=(parseFloat(scs.paddingLeft)||0)+(parseFloat(scs.paddingRight)||0);"
                    + "}"
                    + "if(row&&row!==scope){"
                    + "var rcs=getComputedStyle(row);"
                    + "baseW-=(parseFloat(rcs.paddingLeft)||0)+(parseFloat(rcs.paddingRight)||0);"
                    + "}"
                    + "return Math.max(120,baseW);"
                    + "}"
                    + "function detectIsUser(bubble,bubbleChild,scope){"
                    + "if(bubble.dataset.museIsUser)return bubble.dataset.museIsUser==='1';"
                    + "var u=bubble.classList.contains('bg-chat-user-bubble')||!!bubble.querySelector('.bg-chat-user-bubble');"
                    + "if(!u&&scope){"
                    + "var sr=scope.getBoundingClientRect(),br=bubbleChild.getBoundingClientRect();"
                    + "if(sr.width>0&&(br.left-sr.left)>44&&(sr.right-br.right)<36)u=true;"
                    + "}"
                    + "bubble.dataset.museIsUser=u?'1':'0';"
                    + "return u;"
                    + "}"
                    + "function alignPair(bubble,row,bubbleChild,actionChild,root){"
                    + "var scope=findScope(row,root);"
                    + "var isUser=detectIsUser(bubble,bubbleChild,scope);"
                    + "var visCount=visibleActionBtnCount(actionChild);"
                    + "var effCount=Math.max(1,visCount);"
                    + "var reservePx=Math.min(112,effCount*24+Math.max(0,effCount-1)*2+8);"
                    + "var availW=getAvailableWidth(scope,row);"
                    + "var maxBubblePx=Math.max(120,Math.floor(availW-reservePx));"
                    + "var visCh=visibleChildren(row);"
                    + "var modeKey=(isUser?'u':'a')+':'+visCount+':'+maxBubblePx+':'+visCh.length;"
                    + "var sameMode=(row.dataset.museRowKey===modeKey&&bubbleChild.getAttribute('data-muse-msg-bubble')==='1');"
                    + "if(!sameMode){"
                    + "row.dataset.museRowKey=modeKey;"
                    + "bubbleChild.setAttribute('data-muse-msg-bubble','1');"
                    + "if(bubbleChild.dataset.museMaxW!==String(maxBubblePx)){"
                    + "bubbleChild.dataset.museMaxW=String(maxBubblePx);"
                    + "bubbleChild.style.setProperty('max-width',maxBubblePx+'px','important');"
                    + "}"
                    + "var w=bubble;"
                    + "while(w&&w!==bubbleChild){"
                    + "if(w.getAttribute('data-muse-msg-bubble-wrap')!=='1')w.setAttribute('data-muse-msg-bubble-wrap','1');"
                    + "w=w.parentElement;"
                    + "}"
                    + "markActionInner(actionChild);"
                    + "}"
                    + "if(visCh.length<=2){"
                    + "if(sameMode&&actionChild.getAttribute('data-muse-msg-actions')==='1')return;"
                    + "row.removeAttribute('data-muse-msg-row-abs');"
                    + "actionChild.removeAttribute('data-muse-msg-actions-abs');"
                    + "actionChild.style.left='';actionChild.style.right='';actionChild.style.top='';"
                    + "delete actionChild.dataset.museAbsPos;"
                    + "row.setAttribute('data-muse-msg-row',isUser?'user':'1');"
                    + "actionChild.setAttribute('data-muse-msg-actions','1');"
                    + "}else{"
                    + "if(!sameMode||actionChild.getAttribute('data-muse-msg-actions-abs')!=='1'){"
                    + "row.removeAttribute('data-muse-msg-row');"
                    + "actionChild.removeAttribute('data-muse-msg-actions');"
                    + "row.setAttribute('data-muse-msg-row-abs','1');"
                    + "actionChild.setAttribute('data-muse-msg-actions-abs','1');"
                    + "}"
                    + "var topPx=Math.round(bubbleChild.offsetTop+(bubbleChild.offsetHeight/2));"
                    + "var sidePx=isUser?Math.round(row.clientWidth-bubbleChild.offsetLeft+6):Math.round(bubbleChild.offsetLeft+bubbleChild.offsetWidth+6);"
                    + "var absKey=topPx+':'+sidePx+':'+(isUser?1:0);"
                    + "if(actionChild.dataset.museAbsPos!==absKey){"
                    + "actionChild.dataset.museAbsPos=absKey;"
                    + "actionChild.style.top=topPx+'px';"
                    + "if(isUser){actionChild.style.right=sidePx+'px';actionChild.style.left='auto';}"
                    + "else{actionChild.style.left=sidePx+'px';actionChild.style.right='auto';}"
                    + "}"
                    + "if(resizeObs&&!bubbleChild.dataset.museObserved){bubbleChild.dataset.museObserved='1';resizeObs.observe(bubbleChild);}"
                    + "}"
                    + "}"
                    + "function alignMsgActions(){"
                    + "if(obs)obs.disconnect();"
                    + "try{"
                    + "var root=document.querySelector('main')||document.body;"
                    + "if(!root)return;"
                    + "var winW=String(window.innerWidth);"
                    + "var bubbles=root.querySelectorAll('.hatch-chat-groupable-bubble');"
                    + "var paired=new Set();"
                    + "var unmarked=0;"
                    + "if(window.__museMsgAnimArmed){"
                    + "for(var ui=0;ui<bubbles.length;ui++){"
                    + "if(!bubbles[ui].dataset.museAnimMarked&&++unmarked>2)break;"
                    + "}"
                    + "}"
                    + "for(var i=0;i<bubbles.length;i++){"
                    + "var b=bubbles[i];"
                    + "if(b.parentElement&&b.parentElement.closest('.hatch-chat-groupable-bubble'))continue;"
                    + "if(b.closest('[role=\"dialog\"],[role=\"menu\"]'))continue;"
                    + "if(!b.dataset.museAnimMarked){"
                    + "b.dataset.museAnimMarked='1';"
                    + "if(window.__museMsgAnimArmed&&unmarked<=2)b.setAttribute('data-muse-msg-anim','1');"
                    + "}"
                    + "if(i<bubbles.length-3&&b.dataset.museDoneW===winW&&b.dataset.museBubCh===String(b.children.length))continue;"
                    + "var cur=b,found=false;"
                    + "for(var depth=0;depth<4&&cur&&cur.parentElement&&cur.parentElement!==root&&!found;depth++){"
                    + "var row=cur.parentElement;"
                    + "var br=cur.getBoundingClientRect();"
                    + "var ch=row.children;"
                    + "for(var j=0;j<ch.length;j++){"
                    + "var cand=ch[j];"
                    + "if(cand===cur||!isActionGroup(cand))continue;"
                    + "var cr=cand.getBoundingClientRect();"
                    + "if(cr.top>=br.top-20&&cr.top<=br.bottom+56){"
                    + "alignPair(b,row,cur,cand,root);paired.add(cand);found=true;break;"
                    + "}"
                    + "}"
                    + "cur=row;"
                    + "}"
                    + "if(found){b.dataset.museDoneW=winW;b.dataset.museBubCh=String(b.children.length);}"
                    + "}"
                    + "lastWinW=winW;"
                    + "var btns=root.querySelectorAll('button[aria-label],button[data-testid],button[title]');"
                    + "for(var k=0;k<btns.length;k++){"
                    + "var btn=btns[k];"
                    + "if(k<btns.length-4&&btn.dataset.museBtnSeenW===winW)continue;"
                    + "btn.dataset.museBtnSeenW=winW;"
                    + "if(btn.closest('.hatch-chat-groupable-bubble,[data-muse-msg-actions],[data-muse-msg-actions-abs],header,nav,form,[role=\"navigation\"],[role=\"tablist\"],[role=\"dialog\"],[role=\"menu\"]'))continue;"
                    + "var meta=((btn.getAttribute('aria-label')||'')+' '+(btn.getAttribute('title')||'')+' '+(btn.getAttribute('data-testid')||'')).toLowerCase();"
                    + "if(!/react|emoji|reply|more|action|option|menu/.test(meta))continue;"
                    + "if(!isActionIconBtn(btn))continue;"
                    + "var ag=btn.parentElement;"
                    + "while(ag&&ag.parentElement&&ag.parentElement!==root&&isActionGroup(ag.parentElement)){ag=ag.parentElement;}"
                    + "if(!ag||paired.has(ag)||!isActionGroup(ag))continue;"
                    + "var row2=ag.parentElement;"
                    + "if(!row2||row2===root)continue;"
                    + "var prev=ag.previousElementSibling;"
                    + "if(prev&&isVisible(prev)&&!prev.querySelector('header,nav,textarea,input,[contenteditable=\"true\"]')){"
                    + "var pr=prev.getBoundingClientRect();"
                    + "var pcs=getComputedStyle(prev);"
                    + "var fcs=prev.firstElementChild?getComputedStyle(prev.firstElementChild):null;"
                    + "var hasCard=parseFloat(pcs.borderRadius)>=8||(fcs&&parseFloat(fcs.borderRadius)>=8)||(pcs.backgroundColor&&pcs.backgroundColor!=='rgba(0, 0, 0, 0)'&&pcs.backgroundColor!=='transparent')||(fcs&&fcs.backgroundColor&&fcs.backgroundColor!=='rgba(0, 0, 0, 0)'&&fcs.backgroundColor!=='transparent');"
                    + "if(pr.width>=72&&pr.height>=28&&hasCard){alignPair(prev,row2,prev,ag,root);paired.add(ag);}"
                    + "}"
                    + "}"
                    + "}catch(_){}"
                    + "finally{startObs();}"
                    + "}"
                    + "var timerId=0,lastRun=0;"
                    + "function runAlign(){"
                    + "rafId=0;lastRun=Date.now();alignMsgActions();"
                    + "}"
                    + "function scheduleAlign(){"
                    + "if(rafId||timerId)return;"
                    + "var elapsed=Date.now()-lastRun;"
                    + "if(elapsed>=75){rafId=requestAnimationFrame(runAlign);return;}"
                    + "timerId=setTimeout(function(){timerId=0;if(!rafId)rafId=requestAnimationFrame(runAlign);},80-elapsed);"
                    + "}"
                    + "function onMutations(muts){"
                    + "for(var i=0;i<muts.length;i++){"
                    + "var t=muts[i].target;"
                    + "if(t&&t.closest&&t.closest('[data-muse-call-dock=\"1\"]'))continue;"
                    + "scheduleAlign();"
                    + "return;"
                    + "}"
                    + "}"
                    + "function startObs(){"
                    + "var target=document.body||document.documentElement;"
                    + "if(!target)return;"
                    + "if(!obs)obs=new MutationObserver(onMutations);"
                    + "try{obs.observe(target,{childList:true,subtree:true,attributes:true,attributeFilter:['hidden','aria-hidden']});}catch(_){}"
                    + "}"
                    + "if(window.ResizeObserver){resizeObs=new ResizeObserver(scheduleAlign);}"
                    + "window.addEventListener('resize',function(){if(String(window.innerWidth)!==lastWinW)scheduleAlign();},{passive:true});"
                    + "document.addEventListener('click',function(){setTimeout(scheduleAlign,80);},{passive:true,capture:true});"
                    + "window.__museAlignMsgActions=scheduleAlign;"
                    + "alignMsgActions();"
                    + "setTimeout(function(){window.__museMsgAnimArmed=true;},650);"
                    + "}catch(_){}"
                    + "})();";

    private static final String JS_INSTALL_CALL_DOCK =
            "(function(){"
                    + "try{"
                    + "if(!document.getElementById('muse-call-dock-css')){"
                    + "var st=document.createElement('style');"
                    + "st.id='muse-call-dock-css';"
                    + "st.textContent='"
                    + "[data-muse-call-dock=\"1\"]{position:fixed!important;left:0!important;right:0!important;bottom:auto!important;width:100%!important;max-width:100%!important;min-width:100%!important;margin:0!important;translate:none!important;overflow:hidden!important;touch-action:pan-y!important;}"
                    + "[data-muse-call-dock=\"1\"]:not([data-muse-call-entering=\"1\"]){transform:none!important;}"
                    + "[data-muse-call-entering=\"1\"]{will-change:transform,opacity;animation:museCallDockIn 220ms cubic-bezier(0.22,1,0.36,1) both!important;}"
                    + "[data-muse-call-dock-unblock=\"1\"]{transform:none!important;translate:none!important;filter:none!important;backdrop-filter:none!important;-webkit-backdrop-filter:none!important;perspective:none!important;contain:none!important;will-change:auto!important;}"
                    + "[data-muse-call-dock-stage=\"1\"]{width:100%!important;height:100%!important;max-width:100%!important;max-height:100%!important;}"
                    + "[data-muse-call-dock=\"1\"] video{width:100%!important;height:100%!important;max-width:100%!important;max-height:100%!important;object-fit:contain!important;display:block!important;margin:0 auto!important;}"
                    + "[data-muse-call-dock=\"1\"] canvas{height:100%!important;width:auto!important;max-width:100%!important;max-height:100%!important;object-fit:contain!important;display:block!important;margin:0 auto!important;}"
                    + "[data-muse-call-dock=\"1\"] .stroke-hatch-voice-video-resize-arc,[data-muse-call-dock=\"1\"] [class*=\"voice-video-resize-arc\"]{display:none!important;}"
                    + "[data-muse-call-pad=\"1\"]{box-sizing:border-box!important;}"
                    + "';"
                    + "(document.head||document.documentElement).appendChild(st);"
                    + "}"
                    + "if(window.__museCallDockInstalled){if(window.__museSyncCallDock)window.__museSyncCallDock();return;}"
                    + "window.__museCallDockInstalled=true;"
                    + "var obs=null,rafId=0,syncTimer=0,lastRun=0,lastResizeW=window.innerWidth,lastResizeH=window.innerHeight,activeCallEl=null,cachedScroller=null;"
                    + "function isVis(el){"
                    + "if(!el)return false;"
                    + "if(el.getAttribute('data-state')==='closed'||el.getAttribute('aria-hidden')==='true')return false;"
                    + "var cs=getComputedStyle(el);"
                    + "return cs.display!=='none'&&cs.visibility!=='hidden'&&parseFloat(cs.opacity)>0.02;"
                    + "}"
                    + "function isCtrlEl(el){"
                    + "if(!el||!el.matches)return false;"
                    + "return el.matches('.bg-hatch-voice-video-controls-fill,.shadow-hatch-voice-video-controls,button,[role=\"button\"]');"
                    + "}"
                    + "function findCallOverlay(){"
                    + "var mark=document.querySelector('[data-hatch-voice-call-appearance],.bg-hatch-voice-video-stage-fill,.shadow-hatch-voice-video');"
                    + "if(!mark)mark=document.querySelector('.bg-hatch-voice-video-controls-fill,.shadow-hatch-voice-video-controls');"
                    + "if(!mark)return null;"
                    + "var cur=mark,candidate=null;"
                    + "for(var i=0;i<16&&cur&&cur!==document.body&&cur!==document.documentElement;i++){"
                    + "if(cur.matches&&cur.matches('main,nav,header,aside,.hatch-chat-groupable-bubble,[role=\"log\"],[role=\"list\"]'))break;"
                    + "if(cur.id==='__next'||cur.id==='root')break;"
                    + "if(cur.querySelector&&cur.querySelector('main,nav,[role=\"log\"],.hatch-chat-groupable-bubble'))break;"
                    + "if(!isVis(cur))break;"
                    + "var r=cur.getBoundingClientRect();"
                    + "var isDocked=cur.getAttribute('data-muse-call-dock')==='1';"
                    + "if(!isDocked&&r.width>=window.innerWidth*0.92&&r.height>=window.innerHeight*0.86)break;"
                    + "if(r.width>=64&&r.height>=64)candidate=cur;"
                    + "cur=cur.parentElement;"
                    + "}"
                    + "if(!candidate||!isVis(candidate))return null;"
                    + "var cr=candidate.getBoundingClientRect();"
                    + "if(cr.width<64||cr.height<64)return null;"
                    + "if(!candidate.querySelector('video,canvas')&&!mark.matches('[data-hatch-voice-call-appearance],.bg-hatch-voice-video-stage-fill'))return null;"
                    + "if(cr.width>=window.innerWidth*0.92&&cr.height>=window.innerHeight*0.86&&candidate.getAttribute('data-muse-call-dock')!=='1')return null;"
                    + "return candidate;"
                    + "}"
                    + "function unblockAncestors(callEl){"
                    + "var anc=callEl.parentElement;"
                    + "while(anc&&anc!==document.body&&anc!==document.documentElement){"
                    + "var acs=getComputedStyle(anc);"
                    + "if((acs.transform&&acs.transform!=='none')"
                    + "||(acs.translate&&acs.translate!=='none')"
                    + "||(acs.filter&&acs.filter!=='none')"
                    + "||(acs.backdropFilter&&acs.backdropFilter!=='none')"
                    + "||(acs.webkitBackdropFilter&&acs.webkitBackdropFilter!=='none')"
                    + "||(acs.perspective&&acs.perspective!=='none')"
                    + "||(acs.willChange&&acs.willChange.indexOf('transform')!==-1)"
                    + "||(acs.contain&&acs.contain!=='none')){"
                    + "if(anc.getAttribute('data-muse-call-dock-unblock')!=='1')anc.setAttribute('data-muse-call-dock-unblock','1');"
                    + "}"
                    + "anc=anc.parentElement;"
                    + "}"
                    + "}"
                    + "function findTopHeaderProbe(callEl){"
                    + "var btns=document.querySelectorAll('header button,button,[role=\"button\"]');"
                    + "var probe=null,maxBottom=52;"
                    + "for(var i=0;i<btns.length&&i<40;i++){"
                    + "var b=btns[i];"
                    + "if(callEl.contains(b)||!isVis(b))continue;"
                    + "var r=b.getBoundingClientRect();"
                    + "if(r.top>=-4&&r.top<76&&r.width>=20&&r.height>=20&&r.bottom<120){"
                    + "if(r.bottom>maxBottom)maxBottom=r.bottom;"
                    + "if(!probe&&r.left<100)probe=b;"
                    + "}"
                    + "}"
                    + "return {probe:probe,maxBottom:maxBottom};"
                    + "}"
                    + "function findChatScroller(callEl){"
                    + "var bubble=document.querySelector('.hatch-chat-groupable-bubble');"
                    + "var el=bubble?bubble.parentElement:null;"
                    + "while(el&&el!==document.documentElement){"
                    + "if(!callEl.contains(el)&&!el.closest('nav,header,aside,[role=\"dialog\"]')){"
                    + "var cs=getComputedStyle(el);"
                    + "if(cs.overflowY==='auto'||cs.overflowY==='scroll'||cs.overflowY==='overlay'){"
                    + "var r=el.getBoundingClientRect();"
                    + "if(r.width>=window.innerWidth*0.65&&r.height>=window.innerHeight*0.25)return el;"
                    + "}"
                    + "}"
                    + "el=el.parentElement;"
                    + "}"
                    + "var cands=document.querySelectorAll('main,[role=\"log\"],[role=\"list\"],main section,main div');"
                    + "var best=null,bestScore=-1;"
                    + "for(var i=0;i<cands.length&&i<120;i++){"
                    + "var n=cands[i];"
                    + "if(callEl.contains(n)||n.closest('.hatch-chat-groupable-bubble,nav,header,aside,[role=\"dialog\"]'))continue;"
                    + "var ncs=getComputedStyle(n);"
                    + "if(ncs.overflowY!=='auto'&&ncs.overflowY!=='scroll'&&ncs.overflowY!=='overlay')continue;"
                    + "var nr=n.getBoundingClientRect();"
                    + "if(nr.width<window.innerWidth*0.65||nr.height<window.innerHeight*0.25)continue;"
                    + "var score=nr.height;"
                    + "if(n.querySelector('.hatch-chat-groupable-bubble'))score+=10000;"
                    + "if(n.getAttribute('role')==='log'||n.getAttribute('role')==='list')score+=5000;"
                    + "if(score>bestScore){bestScore=score;best=n;}"
                    + "}"
                    + "return best;"
                    + "}"
                    + "function clearDockedState(){"
                    + "activeCallEl=null;"
                    + "cachedScroller=null;"
                    + "var oldDocks=document.querySelectorAll('[data-muse-call-dock=\"1\"]');"
                    + "for(var i=0;i<oldDocks.length;i++){"
                    + "var d=oldDocks[i];"
                    + "d.removeAttribute('data-muse-call-dock');d.removeAttribute('data-muse-call-entering');"
                    + "delete d.dataset.museDockMode;delete d.dataset.museDockTop;delete d.dataset.museDockH;"
                    + "d.style.removeProperty('top');d.style.removeProperty('height');d.style.removeProperty('border-radius');d.style.removeProperty('z-index');d.style.removeProperty('box-shadow');"
                    + "}"
                    + "var oldMedia=document.querySelectorAll('[data-muse-call-media-ok]');"
                    + "for(var m=0;m<oldMedia.length;m++)oldMedia[m].removeAttribute('data-muse-call-media-ok');"
                    + "var oldStages=document.querySelectorAll('[data-muse-call-dock-stage=\"1\"]');"
                    + "for(var k=0;k<oldStages.length;k++)oldStages[k].removeAttribute('data-muse-call-dock-stage');"
                    + "var oldUnblock=document.querySelectorAll('[data-muse-call-dock-unblock=\"1\"]');"
                    + "for(var u=0;u<oldUnblock.length;u++)oldUnblock[u].removeAttribute('data-muse-call-dock-unblock');"
                    + "var padded=document.querySelectorAll('[data-muse-call-pad=\"1\"]');"
                    + "for(var j=0;j<padded.length;j++){"
                    + "var s=padded[j];"
                    + "var curPad=parseFloat(s.dataset.museCallTargetPad)||0;"
                    + "var origPt=s.dataset.museCallOrigPt||'';"
                    + "var origComputedPad=parseFloat(s.dataset.museCallOrigComputedPt)||0;"
                    + "var adjust=curPad-origComputedPad;"
                    + "s.style.paddingTop=origPt;"
                    + "s.style.scrollPaddingTop=s.dataset.museCallOrigSpt||'';"
                    + "if(adjust>0&&getComputedStyle(s).flexDirection!=='column-reverse'&&s.scrollTop>0){"
                    + "s.scrollTop=Math.max(0,s.scrollTop-adjust);"
                    + "}"
                    + "delete s.dataset.museCallOrigPt;delete s.dataset.museCallOrigSpt;delete s.dataset.museCallOrigComputedPt;delete s.dataset.museCallTargetPad;"
                    + "s.removeAttribute('data-muse-call-pad');"
                    + "}"
                    + "}"
                    + "function syncCallDock(){"
                    + "if(obs)obs.disconnect();"
                    + "try{"
                    + "var vw=window.innerWidth,vh=window.innerHeight||800;"
                    + "var widthChanged=Math.abs(vw-lastResizeW)>2;"
                    + "var heightChanged=Math.abs(vh-lastResizeH)>2;"
                    + "if(!widthChanged&&!heightChanged&&activeCallEl&&activeCallEl.isConnected&&activeCallEl.getAttribute('data-muse-call-dock')==='1'&&isVis(activeCallEl)&&cachedScroller&&cachedScroller.isConnected&&cachedScroller.getAttribute('data-muse-call-pad')==='1'&&!activeCallEl.querySelector('video:not([data-muse-call-media-ok]),canvas:not([data-muse-call-media-ok])')){"
                    + "return;"
                    + "}"
                    + "var callEl=(activeCallEl&&activeCallEl.isConnected&&isVis(activeCallEl))?activeCallEl:findCallOverlay();"
                    + "if(!callEl){if(activeCallEl||document.querySelector('[data-muse-call-dock=\"1\"],[data-muse-call-pad=\"1\"]'))clearDockedState();return;}"
                    + "activeCallEl=callEl;"
                    + "if(widthChanged){lastResizeW=vw;lastResizeH=vh;delete callEl.dataset.museDockMode;}"
                    + "else if(heightChanged){lastResizeH=vh;}"
                    + "if(callEl.getAttribute('data-muse-call-dock')!=='1'){"
                    + "callEl.setAttribute('data-muse-call-dock','1');"
                    + "callEl.setAttribute('data-muse-call-entering','1');"
                    + "var clearEnter=function(){callEl.removeAttribute('data-muse-call-entering');};"
                    + "callEl.addEventListener('animationend',clearEnter,{once:true});"
                    + "setTimeout(clearEnter,260);"
                    + "}"
                    + "var stages=callEl.querySelectorAll('.bg-hatch-voice-video-stage-fill,.shadow-hatch-voice-video,[data-hatch-voice-call-appearance]');"
                    + "for(var i=0;i<stages.length;i++){"
                    + "var stg=stages[i];"
                    + "if(stg!==callEl&&!isCtrlEl(stg)&&!stg.closest('.bg-hatch-voice-video-controls-fill,.shadow-hatch-voice-video-controls')&&stg.getAttribute('data-muse-call-dock-stage')!=='1'&&stg.getBoundingClientRect().height>=80){"
                    + "stg.setAttribute('data-muse-call-dock-stage','1');"
                    + "}"
                    + "}"
                    + "var mediaList=callEl.querySelectorAll('video,canvas');"
                    + "for(var mi=0;mi<mediaList.length;mi++){"
                    + "var media=mediaList[mi];"
                    + "if(media.getAttribute('data-muse-call-media-ok')==='1')continue;"
                    + "media.setAttribute('data-muse-call-media-ok','1');"
                    + "var mp=media.parentElement;"
                    + "while(mp&&mp!==callEl){"
                    + "if(!isCtrlEl(mp)&&!mp.closest('.bg-hatch-voice-video-controls-fill,.shadow-hatch-voice-video-controls')&&(!mp.className||String(mp.className).indexOf('hatch-video-aspect-ratio')===-1)&&mp.getAttribute('data-muse-call-dock-stage')!=='1'){"
                    + "mp.setAttribute('data-muse-call-dock-stage','1');"
                    + "}"
                    + "mp=mp.parentElement;"
                    + "}"
                    + "}"
                    + "var compactKbd=(vh<560);"
                    + "if(!callEl.dataset.museDockMode){"
                    + "callEl.style.setProperty('top','0px','important');"
                    + "callEl.style.setProperty('height',compactKbd?'clamp(150px, 36dvh, 220px)':'clamp(180px, 43dvh, 430px)','important');"
                    + "callEl.style.setProperty('border-radius','0 0 26px 26px','important');"
                    + "callEl.style.setProperty('z-index','35','important');"
                    + "callEl.style.setProperty('box-shadow','0 6px 18px rgba(0,0,0,0.22)','important');"
                    + "var chkRect=callEl.getBoundingClientRect();"
                    + "if(chkRect.width<vw*0.88||chkRect.left>8||chkRect.top>120){unblockAncestors(callEl);}"
                    + "var mode='overlay',topPx='0px';"
                    + "var hdr=findTopHeaderProbe(callEl);"
                    + "if(hdr.probe){"
                    + "var pr=hdr.probe.getBoundingClientRect();"
                    + "var hit=document.elementFromPoint(pr.left+pr.width/2,pr.top+pr.height/2);"
                    + "if(hit&&(callEl===hit||callEl.contains(hit))){"
                    + "callEl.style.setProperty('z-index','15','important');"
                    + "var dr=callEl.getBoundingClientRect();"
                    + "var hit2=document.elementFromPoint(pr.left+pr.width/2,pr.top+pr.height/2);"
                    + "var stageHit=document.elementFromPoint(vw/2,Math.max(0,dr.bottom-20));"
                    + "var stageVisible=stageHit&&(callEl===stageHit||callEl.contains(stageHit));"
                    + "if((hit2&&(callEl===hit2||callEl.contains(hit2)))||!stageVisible){"
                    + "mode='below';topPx=Math.max(52,Math.round(hdr.maxBottom+4))+'px';"
                    + "}else{mode='underHdr';}"
                    + "}"
                    + "}"
                    + "callEl.dataset.museDockMode=mode;callEl.dataset.museDockTop=topPx;delete callEl.dataset.museDockH;"
                    + "}"
                    + "var m=callEl.dataset.museDockMode;"
                    + "var targetH=m==='below'?(compactKbd?'clamp(140px, 33dvh, 200px)':'clamp(160px, 38dvh, 390px)'):(compactKbd?'clamp(150px, 36dvh, 220px)':'clamp(180px, 43dvh, 430px)');"
                    + "if(callEl.dataset.museDockH!==targetH){"
                    + "callEl.dataset.museDockH=targetH;"
                    + "if(m==='below'){"
                    + "callEl.style.setProperty('top',callEl.dataset.museDockTop||'56px','important');"
                    + "callEl.style.setProperty('height',targetH,'important');"
                    + "callEl.style.setProperty('border-radius','24px','important');"
                    + "callEl.style.setProperty('z-index','35','important');"
                    + "}else{"
                    + "callEl.style.setProperty('top','0px','important');"
                    + "callEl.style.setProperty('height',targetH,'important');"
                    + "callEl.style.setProperty('border-radius','0 0 26px 26px','important');"
                    + "callEl.style.setProperty('z-index',m==='underHdr'?'15':'35','important');"
                    + "}"
                    + "callEl.style.setProperty('box-shadow','0 6px 18px rgba(0,0,0,0.22)','important');"
                    + "}"
                    + "var dockRect=callEl.getBoundingClientRect();"
                    + "if(dockRect.width<vw*0.88||dockRect.left>8){unblockAncestors(callEl);dockRect=callEl.getBoundingClientRect();}"
                    + "var scroller=(cachedScroller&&cachedScroller.isConnected&&!callEl.contains(cachedScroller))?cachedScroller:findChatScroller(callEl);"
                    + "if(scroller){"
                    + "cachedScroller=scroller;"
                    + "var maxSensiblePad=Math.round(vh*0.56);"
                    + "var rawPad=Math.round(dockRect.bottom+10);"
                    + "var targetPad=Math.max(150,Math.min(maxSensiblePad,rawPad>100?rawPad:Math.round(vh*0.44)));"
                    + "if(scroller.dataset.museCallTargetPad!==String(targetPad)){"
                    + "var prevPad=parseFloat(getComputedStyle(scroller).paddingTop)||0;"
                    + "var wasActive=scroller.getAttribute('data-muse-call-pad')==='1';"
                    + "if(!wasActive){"
                    + "scroller.dataset.museCallOrigPt=scroller.style.paddingTop||'';"
                    + "scroller.dataset.museCallOrigSpt=scroller.style.scrollPaddingTop||'';"
                    + "scroller.dataset.museCallOrigComputedPt=String(prevPad);"
                    + "}"
                    + "scroller.dataset.museCallTargetPad=String(targetPad);"
                    + "scroller.setAttribute('data-muse-call-pad','1');"
                    + "scroller.style.setProperty('padding-top',targetPad+'px','important');"
                    + "scroller.style.setProperty('scroll-padding-top',targetPad+'px','important');"
                    + "if(!wasActive&&getComputedStyle(scroller).flexDirection!=='column-reverse'&&scroller.scrollTop>0){"
                    + "var delta=targetPad-prevPad;"
                    + "if(delta>0)scroller.scrollTop+=delta;"
                    + "}"
                    + "}"
                    + "}"
                    + "}catch(_){}"
                    + "finally{startObs();}"
                    + "}"
                    + "function runSync(){rafId=0;lastRun=Date.now();syncCallDock();}"
                    + "function scheduleSync(){"
                    + "if(rafId||syncTimer)return;"
                    + "var interval=(activeCallEl&&activeCallEl.isConnected)?160:60;"
                    + "var elapsed=Date.now()-lastRun;"
                    + "if(elapsed>=interval){rafId=requestAnimationFrame(runSync);return;}"
                    + "syncTimer=setTimeout(function(){syncTimer=0;if(!rafId)rafId=requestAnimationFrame(runSync);},interval-elapsed);"
                    + "}"
                    + "function startObs(){"
                    + "var target=document.body||document.documentElement;"
                    + "if(!target)return;"
                    + "if(!obs)obs=new MutationObserver(scheduleSync);"
                    + "try{obs.observe(target,{childList:true,subtree:true,attributes:true,attributeFilter:['data-hatch-voice-call-appearance','hidden','data-state','aria-hidden']});}catch(_){}"
                    + "}"
                    + "window.addEventListener('resize',scheduleSync,{passive:true});"
                    + "document.addEventListener('click',function(){if(!rafId)rafId=requestAnimationFrame(runSync);setTimeout(scheduleSync,140);setTimeout(scheduleSync,420);},{passive:true,capture:true});"
                    + "window.__museSyncCallDock=scheduleSync;"
                    + "syncCallDock();"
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
                    + "if(panel&&panel.getAttribute('data-muse-sheet-anim')!=='1'&&getComputedStyle(panel).transitionDuration==='0s'){"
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
                    + "var lastSent=null,lastHoriz=null,lastDrawer=null,debTimer=null,cachedScroller=null;"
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
                    + "if(el.getAttribute&&(el.getAttribute('data-muse-call-dock')==='1'||el.hasAttribute('data-hatch-voice-call-appearance')))break;"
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
                    + "if(!up&&cachedScroller&&cachedScroller.isConnected){"
                    + "if(isElementScrolledFromTop(cachedScroller)){up=true;}"
                    + "}"
                    + "if(!up&&target){"
                    + "var el=target;"
                    + "while(el&&el!==document){if(isElementScrolledFromTop(el)){cachedScroller=el;up=true;break;}el=el.parentElement;}"
                    + "}"
                    + "if(!up){"
                    + "var scrollers=document.querySelectorAll('main,[role=\"log\"],[role=\"list\"],main section,main div');"
                    + "for(var i=0;i<scrollers.length&&i<120;i++){if(isElementScrolledFromTop(scrollers[i])){cachedScroller=scrollers[i];up=true;break;}}"
                    + "}"
                    + "if(up!==lastSent&&window." + SCROLL_BRIDGE_NAME + "){lastSent=up;window." + SCROLL_BRIDGE_NAME + ".setCanScrollUp(up);}"
                    + "}catch(_){}"
                    + "}"
                    + "function scheduleSync(target){"
                    + "if(debTimer)clearTimeout(debTimer);"
                    + "debTimer=setTimeout(function(){debTimer=null;checkUp(target);},120);"
                    + "}"
                    + "document.addEventListener('touchstart',function(e){"
                    + "var el=e.target;"
                    + "var isInput=el&&el.closest&&!!el.closest('textarea,input,[contenteditable=\"true\"]');"
                    + "var horiz=isInput?false:hasHorizontalScroller(el);"
                    + "if(horiz!==lastHoriz&&window." + SCROLL_BRIDGE_NAME + "){lastHoriz=horiz;window." + SCROLL_BRIDGE_NAME + ".setHorizontalBlocked(horiz);}"
                    + "if(window.__museIsDrawerOpen&&window." + SCROLL_BRIDGE_NAME + "){"
                    + "var dOpen=!!window.__museIsDrawerOpen();"
                    + "if(dOpen!==lastDrawer){lastDrawer=dOpen;window." + SCROLL_BRIDGE_NAME + ".setDrawerOpen(dOpen);}"
                    + "}"
                    + "var t=e.touches&&e.touches[0];"
                    + "if(!t||t.clientY>window.innerHeight*0.16||(el&&el.closest&&el.closest('[data-muse-call-dock=\"1\"]'))){"
                    + "if(lastSent!==true&&window." + SCROLL_BRIDGE_NAME + "){lastSent=true;window." + SCROLL_BRIDGE_NAME + ".setCanScrollUp(true);}"
                    + "return;"
                    + "}"
                    + "checkUp(el);"
                    + "},{passive:true,capture:true});"
                    + "document.addEventListener('scroll',function(e){"
                    + "var t=e.target;"
                    + "if(lastSent===true&&t&&t.scrollTop>16)return;"
                    + "scheduleSync(t);"
                    + "},{passive:true,capture:true});"
                    + "document.addEventListener('touchend',function(e){scheduleSync(e.target);},{passive:true,capture:true});"
                    + "document.addEventListener('click',function(){"
                    + "if(window.__museIsDrawerOpen&&window." + SCROLL_BRIDGE_NAME + "){"
                    + "setTimeout(function(){"
                    + "var dOpen=!!window.__museIsDrawerOpen();"
                    + "if(dOpen!==lastDrawer){lastDrawer=dOpen;window." + SCROLL_BRIDGE_NAME + ".setDrawerOpen(dOpen);}"
                    + "},160);"
                    + "}"
                    + "},{passive:true,capture:true});"
                    + "})();";

    private static final String JS_INSTALL_AUTO_HIDE_IME =
            "(function(){"
                    + "if(window.__museAutoHideIme)return;"
                    + "window.__museAutoHideIme=true;"
                    + "var cachedChatScroller=null;"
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
                    + "function scrollToBottomIfNear(el){"
                    + "if(!el||el.scrollHeight<=el.clientHeight+4)return false;"
                    + "var cs=getComputedStyle(el);"
                    + "if(cs.overflowY!=='auto'&&cs.overflowY!=='scroll'&&cs.overflowY!=='overlay')return false;"
                    + "if(cs.flexDirection==='column-reverse'){el.scrollTop=0;}"
                    + "else if(el.scrollHeight-el.scrollTop-el.clientHeight<1100){el.scrollTop=el.scrollHeight;}"
                    + "return true;"
                    + "}"
                    + "function focusChatBottom(){"
                    + "try{"
                    + "if(cachedChatScroller&&cachedChatScroller.isConnected&&scrollToBottomIfNear(cachedChatScroller))return;"
                    + "var sc=document.querySelectorAll('main div,main section,[role=\"log\"],[role=\"list\"]');"
                    + "for(var i=0;i<sc.length&&i<30;i++){"
                    + "if(scrollToBottomIfNear(sc[i])){cachedChatScroller=sc[i];}"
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
    private int currentRootBgColor = Color.TRANSPARENT;
    private ValueAnimator rootBgAnimator;
    private Insets lastSysInsets = Insets.NONE;
    private int lastPadLeft = -1;
    private int lastPadTop = -1;
    private int lastPadRight = -1;
    private int lastPadBottom = -1;
    private int swipeShiftPx = 0;
    private int pageLoadGeneration = 0;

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
        swipeShiftPx = dpToPx(16);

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
        ((MuseApplication) getApplication()).setForegroundUiState(
                true,
                permissionCoordinator,
                () -> MuseBackgroundService.startIfAuthenticated(this)
        );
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
        MuseApplication app = (MuseApplication) getApplication();
        app.setForegroundUiState(
                true,
                permissionCoordinator,
                () -> MuseBackgroundService.startIfAuthenticated(this)
        );
        if (mainWebView != null) {
            mainWebView.onResume();
            mainWebView.evaluateJavascript(
                    "window.__museInBackground=false;if(window.__museStopBgObserver)window.__museStopBgObserver();",
                    null
            );
        }
        if (isAuthenticatedDom) {
            MuseBackgroundService.startIfAuthenticated(this);
        }
        if (preloadCoordinator != null) {
            preloadCoordinator.resume();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        MuseAssetCache.flushCookiesAsync();
        if (mainWebView != null) {
            SnapshotManager.saveLastUrl(this, mainWebView.getUrl(), isAuthenticatedDom);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        ((MuseApplication) getApplication()).setForegroundUiState(false, null, null);
        if (preloadCoordinator != null) {
            preloadCoordinator.pause();
        }
        if (mainWebView != null) {
            boolean keepAlive = isAuthenticatedDom
                    && MuseNotificationHelper.hasNotificationPermission(this);
            if (keepAlive) {
                MuseBackgroundService.startIfAuthenticated(this);
                mainWebView.evaluateJavascript(
                        "window.__museInBackground=true;"
                                + "if(window.__museStartBgObserver)window.__museStartBgObserver(false);",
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
        if (rootBgAnimator != null) {
            rootBgAnimator.cancel();
            rootBgAnimator = null;
        }
        unregisterConnectivityObserver();
        if (mainWebView != null) {
            mainWebView.animate().cancel();
            mainWebView.setTranslationX(0f);
            mainWebView.setAlpha(1f);
            mainWebView.setScaleX(1f);
            mainWebView.setScaleY(1f);
            try {
                mainWebView.removeJavascriptInterface(SCROLL_BRIDGE_NAME);
                mainWebView.removeJavascriptInterface(BlobDownloadHelper.JS_BRIDGE_NAME);
            } catch (Throwable ignored) {
            }
        }
        if (chromeClient != null) {
            chromeClient.clearPendingFileCallback();
            chromeClient.dismissActivePopups();
        }
        if (preloadCoordinator != null) {
            preloadCoordinator.destroy();
        }
        boolean keepAlive = (isAuthenticatedDom || MuseAssetCache.hasAuthenticatedSession(this))
                && ai.muse.app.notify.MuseNotificationHelper.hasNotificationPermission(this);
        ((MuseApplication) getApplication()).detachMainWebView(keepAlive);
    }

    private void attachMainWebView(String overrideUrl, boolean lastDark) {
        MuseApplication app = (MuseApplication) getApplication();
        mainWebView = app.acquireMainWebView(this);
        webViewClient = new MuseWebViewClient(this, this);
        mainWebView.setWebViewClient(webViewClient);
        mainWebView.setWebChromeClient(chromeClient);
        mainWebView.addJavascriptInterface(new ScrollBridge(), SCROLL_BRIDGE_NAME);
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

        if (overrideUrl != null) {
            MuseMessageDispatcher.updateWebViewState(mainWebView, isAuthenticatedDom);
            startLaunchSplash(lastDark);
            mainWebView.loadUrl(overrideUrl);
        } else if (mainWebView.getUrl() == null
                || mainWebView.getUrl().isEmpty()
                || "about:blank".equals(mainWebView.getUrl())) {
            MuseMessageDispatcher.updateWebViewState(mainWebView, isAuthenticatedDom);
            startLaunchSplash(lastDark);
            mainWebView.loadUrl(SnapshotManager.getStartUrl(this));
        } else {
            splashDismissed = true;
            launchSplash.setVisibility(View.GONE);
            injectPageHelpers(mainWebView);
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
        final int gen = pageLoadGeneration;
        hydrationPollRunnable = () -> {
            if (splashDismissed || mainWebView == null || view != mainWebView || gen != pageLoadGeneration) {
                return;
            }
            mainWebView.evaluateJavascript(JS_CHECK_HYDRATION_READY, res -> {
                if (splashDismissed || gen != pageLoadGeneration) {
                    return;
                }
                if (res != null && res.contains("ready")) {
                    long elapsed = SystemClock.elapsedRealtime() - launchStartTimeMs;
                    long remaining = Math.max(0L, MIN_SPLASH_MS - elapsed);
                    mainHandler.postDelayed(this::dismissLaunchSplash, remaining);
                } else {
                    hydrationPollRunnable = () -> scheduleHydrationProbe(view);
                    mainHandler.postDelayed(hydrationPollRunnable, HYDRATION_POLL_INTERVAL_MS);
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
            lastSysInsets = sys;

            applySwipePaddingIfChanged(sys.left, sys.top, sys.right, ime.bottom);
            edgeSwipeOverlay.setPadding(sys.left, sys.top, sys.right, 0);
            launchSplash.setPadding(sys.left, sys.top, sys.right, sys.bottom);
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

        ViewCompat.setWindowInsetsAnimationCallback(
                root,
                new WindowInsetsAnimationCompat.Callback(
                        WindowInsetsAnimationCompat.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                    @NonNull
                    @Override
                    public WindowInsetsCompat onProgress(
                            @NonNull WindowInsetsCompat insets,
                            @NonNull List<WindowInsetsAnimationCompat> runningAnimations) {
                        return insets;
                    }

                    @Override
                    public void onEnd(@NonNull WindowInsetsAnimationCompat animation) {
                        if ((animation.getTypeMask() & WindowInsetsCompat.Type.ime()) != 0) {
                            WindowInsetsCompat rootInsets = ViewCompat.getRootWindowInsets(root);
                            if (rootInsets != null) {
                                Insets ime = rootInsets.getInsets(WindowInsetsCompat.Type.ime());
                                applySwipePaddingIfChanged(
                                        lastSysInsets.left,
                                        lastSysInsets.top,
                                        lastSysInsets.right,
                                        ime.bottom
                                );
                            }
                        }
                    }
                }
        );
    }

    private void applySwipePaddingIfChanged(int left, int top, int right, int bottom) {
        if (left == lastPadLeft && top == lastPadTop && right == lastPadRight && bottom == lastPadBottom) {
            return;
        }
        lastPadLeft = left;
        lastPadTop = top;
        lastPadRight = right;
        lastPadBottom = bottom;
        swipeRefreshLayout.setPadding(left, top, right, bottom);
    }

    private void setupPullToRefresh() {
        swipeRefreshLayout.setColorSchemeResources(R.color.muse_blue);
        swipeRefreshLayout.setProgressViewOffset(false, dpToPx(8), dpToPx(56));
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
        hideOfflineBanner();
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
            float shiftPx = progress * swipeShiftPx * (rightward ? 1f : -1f);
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
                    .setDuration(200L)
                    .setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f))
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
        pageLoadGeneration++;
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
                MuseBackgroundService.stop(this);
                if (preloadCoordinator != null) {
                    preloadCoordinator.reset();
                }
            }
        }
        if (MuseWebViewFactory.isNetworkAvailable(this)) {
            hideOfflineBanner();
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
            hideOfflineBanner();
        }

        injectPageHelpers(view);
        inspectPageAuthAndTheme(view, url);
        if (!splashDismissed) {
            scheduleHydrationProbe(view);
        }
    }

    private void injectPageHelpers(WebView view) {
        String batched = "if(!window.__museAllHelpersV3){window.__museAllHelpersV3=1;"
                + JS_INSTALL_NATIVE_POLISH
                + JS_INSTALL_MESSAGE_ACTIONS_LAYOUT
                + JS_INSTALL_CALL_DOCK
                + JS_INSTALL_DRAWER_HELPERS
                + JS_INSTALL_SCROLL_PROBE
                + JS_INSTALL_AUTO_HIDE_IME
                + MuseNotificationBridge.JS_INSTALL_NOTIFICATION_BRIDGE
                + "}else{"
                + "if(window.__museAlignMsgActions)window.__museAlignMsgActions();"
                + "if(window.__museSyncCallDock)window.__museSyncCallDock();"
                + "}";
        view.evaluateJavascript(batched, null);
    }

    private void inspectPageAuthAndTheme(WebView view, String url) {
        final int gen = pageLoadGeneration;
        view.evaluateJavascript(JS_INSPECT_PAGE_STATE, result -> {
            if (gen != pageLoadGeneration || view != mainWebView || isDestroyed() || isFinishing()) {
                return;
            }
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
                MuseBackgroundService.startIfAuthenticated(this);
                if (preloadCoordinator != null) {
                    preloadCoordinator.resume();
                    preloadCoordinator.onPrimaryPageReady(view, url, true);
                }
            } else if (uri != null && MuseUrls.isMuseHost(uri)) {
                if (MuseUrls.isLoginOrAuthPage(uri)) {
                    MuseAssetCache.setAuthenticatedSession(this, false);
                    MuseAssetCache.clearPageCache(this);
                    MuseBackgroundService.stop(this);
                    if (preloadCoordinator != null) {
                        preloadCoordinator.reset();
                    }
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
                granted -> {
                    if (granted) {
                        MuseBackgroundService.startIfAuthenticated(this);
                    }
                }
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
            if (rootBgAnimator != null) {
                rootBgAnimator.cancel();
                rootBgAnimator = null;
            }
            if (currentRootBgColor == Color.TRANSPARENT || currentRootBgColor == statusBarBgColor) {
                currentRootBgColor = statusBarBgColor;
                rootContainer.setBackgroundColor(statusBarBgColor);
            } else {
                int startColor = currentRootBgColor;
                rootBgAnimator = ValueAnimator.ofObject(new ArgbEvaluator(), startColor, statusBarBgColor);
                rootBgAnimator.setDuration(220L);
                rootBgAnimator.setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f));
                rootBgAnimator.addUpdateListener(anim -> {
                    int c = (int) anim.getAnimatedValue();
                    currentRootBgColor = c;
                    rootContainer.setBackgroundColor(c);
                });
                rootBgAnimator.start();
            }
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
        boolean isConnectivityFailure = !MuseWebViewFactory.isNetworkAvailable(this)
                || errorCode == android.webkit.WebViewClient.ERROR_HOST_LOOKUP
                || errorCode == android.webkit.WebViewClient.ERROR_CONNECT
                || errorCode == android.webkit.WebViewClient.ERROR_TIMEOUT
                || errorCode == android.webkit.WebViewClient.ERROR_IO
                || errorCode == android.webkit.WebViewClient.ERROR_UNKNOWN;
        if (isConnectivityFailure) {
            showOfflineBanner();
        }
    }

    private void showOfflineBanner() {
        if (offlineBanner == null || offlineBanner.getVisibility() == View.VISIBLE) {
            return;
        }
        offlineBanner.animate().setListener(null).cancel();
        offlineBanner.setVisibility(View.VISIBLE);
        offlineBanner.setAlpha(0f);
        offlineBanner.setTranslationY(-dpToPx(24));
        offlineBanner.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220L)
                .setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f))
                .withLayer()
                .start();
    }

    private void hideOfflineBanner() {
        if (offlineBanner == null || offlineBanner.getVisibility() != View.VISIBLE) {
            return;
        }
        offlineBanner.animate().setListener(null).cancel();
        offlineBanner.animate()
                .alpha(0f)
                .translationY(-dpToPx(20))
                .setDuration(180L)
                .setInterpolator(new PathInterpolator(0.4f, 0f, 1f, 1f))
                .withLayer()
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        offlineBanner.setVisibility(View.GONE);
                        offlineBanner.setTranslationY(0f);
                        offlineBanner.setAlpha(1f);
                        offlineBanner.animate().setListener(null);
                    }
                })
                .start();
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
                        hideOfflineBanner();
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
                        showOfflineBanner();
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
                return upgradeMuseSchemeToHttps(uri);
            }
        } else if (Intent.ACTION_SEND.equals(action)) {
            String sharedText = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (sharedText != null && !sharedText.trim().isEmpty()) {
                Matcher matcher = URL_PATTERN.matcher(sharedText);
                if (matcher.find()) {
                    String foundUrl = stripTrailingPunctuation(matcher.group());
                    Uri parsed = Uri.parse(foundUrl);
                    if (MuseUrls.isMuseHost(parsed)) {
                        return upgradeMuseSchemeToHttps(parsed);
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

    private static String upgradeMuseSchemeToHttps(Uri uri) {
        if ("http".equalsIgnoreCase(uri.getScheme())) {
            return uri.buildUpon().scheme("https").build().toString();
        }
        return uri.toString();
    }

    private static String stripTrailingPunctuation(String url) {
        int end = url.length();
        while (end > 0) {
            char ch = url.charAt(end - 1);
            if (ch == '.' || ch == ',' || ch == ';' || ch == ':' || ch == '!' || ch == '?' || ch == ')') {
                end--;
            } else {
                break;
            }
        }
        return url.substring(0, end);
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private void hideSoftKeyboard() {
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (controller != null) {
            controller.hide(WindowInsetsCompat.Type.ime());
            return;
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
}
