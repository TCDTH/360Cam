package com.clearcam.app.ui.screen

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.clearcam.app.data.capture.WebCookieStore
import com.clearcam.app.data.model.Session
import com.clearcam.app.ui.theme.CC
import io.github.suqi8.coui.kmp.basic.Text
import org.json.JSONObject

private const val LOGIN_URL = "https://my.jia.360.cn/"

/**
 * JS 注入桥：网页里劫持的 fetch/XHR 响应通过它回传给 App。
 */
class CaptureBridge(
    private val onCapture: (url: String, body: String) -> Unit,
) {
    companion object {
        const val NAME = "ClearCamCapture"
        private const val MAX_BODY = 400_000
    }

    @JavascriptInterface
    fun onResponse(url: String, body: String) {
        if (url.isBlank() || body.isBlank()) return
        onCapture(url, body.take(MAX_BODY))
    }

    /** 自动填充脚本的进度日志（仅本地 logcat，便于排查官方页面改版导致的选择器失效）。 */
    @JavascriptInterface
    fun onAutofill(stage: String) {
        Log.i("WebLoginAutofill", stage.take(300))
    }
}

/**
 * 注入到网页的脚本：劫持 window.fetch 与 XMLHttpRequest，
 * 把文本内容（含 JSONP）回传给原生层。
 * 由 addDocumentStartJavaScript 在文档开始时注入，早于页面自身脚本执行。
 */
private val CAPTURE_SCRIPT = """
(function () {
  if (window.__ccCaptureInstalled) return;
  window.__ccCaptureInstalled = true;
  var BRIDGE = '__CC_BRIDGE__';
  function push(url, text) {
    try {
      if (!text || text.length < 2) return;
      var t = String(text);
      // 放宽：只要文本里含 { 或 [ 就回传，交给原生层提取 JSON（兼容 JSONP）
      if (t.indexOf('{') < 0 && t.indexOf('[') < 0) return;
      window[BRIDGE].onResponse(String(url || ''), t);
    } catch (e) {}
  }
  function absUrl(u) {
    try { return new URL(String(u || ''), location.href).href; } catch (e) { return String(u || ''); }
  }
  var origFetch = window.fetch;
  if (origFetch) {
    window.fetch = function () {
      var args = arguments;
      var req = args[0];
      var url = typeof req === 'string' ? req : (req && req.url) || '';
      return origFetch.apply(this, args).then(function (resp) {
        try {
          var clone = resp.clone();
          clone.text().then(function (text) { push(absUrl(url), text); });
        } catch (e) {}
        return resp;
      });
    };
  }
  var OrigXHR = window.XMLHttpRequest;
  if (OrigXHR) {
    var origOpen = OrigXHR.prototype.open;
    var origSend = OrigXHR.prototype.send;
    OrigXHR.prototype.open = function (method, url) {
      this.__ccUrl = absUrl(url);
      return origOpen.apply(this, arguments);
    };
    OrigXHR.prototype.send = function () {
      var self = this;
      this.addEventListener('load', function () {
        try { push(self.__ccUrl || '', self.responseText); } catch (e) {}
      });
      return origSend.apply(this, arguments);
    };
  }
})();
""".trimIndent().replace("__CC_BRIDGE__", CaptureBridge.NAME)

/**
 * 自动填充脚本：把登录页里刚输入的账号密码写入官方 QHPass 登录表单并点击登录，
 * 用户只需在官方页面完成滑块/安全验证，无需在网页里重新输入账号密码。
 * 登录表单由 quc7.js 异步渲染，因此轮询等待输入框出现。
 */
private fun buildAutofillScript(account: String, password: String): String {
    val acc = JSONObject.quote(account)
    val pwd = JSONObject.quote(password)
    val hasPwd = password.isNotBlank()
    return """
(function () {
  var ACC = $acc, PWD = $pwd, HAS_PWD = $hasPwd;
  if (!ACC || window.__ccAutofillStarted) return;
  window.__ccAutofillStarted = true;
  var clicked = false, tries = 0, filledOnce = false;
  function log(m) { try { window.__CC_BRIDGE__.onAutofill(String(m)); } catch (e) {} }
  function visible(el) {
    try { var r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0; } catch (e) { return false; }
  }
  function setVal(el, v) {
    try { el.focus(); } catch (e) {}
    try {
      var proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      var desc = Object.getOwnPropertyDescriptor(proto, 'value');
      if (desc && desc.set) desc.set.call(el, v); else el.value = v;
      var evs = ['input', 'change', 'keyup', 'keydown', 'blur'];
      for (var i = 0; i < evs.length; i++) {
        try { el.dispatchEvent(new Event(evs[i], { bubbles: true })); } catch (e) {}
      }
    } catch (e) { try { el.value = v; } catch (_) {} }
    try { el.blur(); } catch (e) {}
  }
  function pick(selectors) {
    for (var i = 0; i < selectors.length; i++) {
      var list = null;
      try { list = document.querySelectorAll(selectors[i]); } catch (e) { continue; }
      for (var j = 0; j < list.length; j++) {
        if (visible(list[j])) return list[j];
      }
    }
    return null;
  }
  // 官方 QHPass (quc7.js) 登录表单：input.quc-input-account[name=account] / input.quc-input-password[name=password]
  function findAccount() {
    var el = pick(['input.quc-input-account', 'input[name="account"]', 'input[name="userName"]',
      'input[name="username"]', 'input[name="email"]', 'input[name="mobile"]']);
    if (el) return el;
    var inputs = document.querySelectorAll('input');
    for (var i = 0; i < inputs.length; i++) {
      var t = String(inputs[i].type || 'text').toLowerCase();
      if (visible(inputs[i]) && (t === 'text' || t === 'tel' || t === 'email' || t === 'number')) return inputs[i];
    }
    return null;
  }
  // 官方密码框可能被自定义密码控件包裹，真实 input 不可见，因此先不看可见性
  function findPassword() {
    var sels = ['input.quc-input-password', 'input[name="password"]', 'input[type="password"]'];
    for (var i = 0; i < sels.length; i++) {
      try {
        var el = document.querySelector(sels[i]);
        if (el) return el;
      } catch (e) {}
    }
    return null;
  }
  // 自动勾选“已阅读并同意《360用户服务协议》《360用户隐私政策》”协议框
  function checkAgree() {
    var checked = false;
    var inputs = document.querySelectorAll('input[type="checkbox"]');
    for (var i = 0; i < inputs.length; i++) {
      var cb = inputs[i];
      var box = cb.closest('label') || cb.parentElement;
      var txt = '';
      var cur = box;
      for (var k = 0; k < 3 && cur; k++) {
        txt += String(cur.innerText || cur.textContent || '');
        cur = cur.parentElement;
      }
      if (!/同意|协议|隐私|阅读/.test(txt)) continue;
      if (visible(cb) || (box && visible(box))) {
        if (!cb.checked) {
          try { (cb.closest('label') || cb).click(); } catch (e) {}
          if (!cb.checked) { try { cb.click(); } catch (e) {} }
        }
        if (cb.checked) checked = true;
      }
    }
    // 兜底：非原生 input 的自定义协议勾选框（div/span 模拟）
    if (!checked) {
      var cands = document.querySelectorAll('[class*="checkbox"], [class*="agree"], [class*="protocol"]');
      for (var j = 0; j < cands.length; j++) {
        var c = cands[j];
        var t = String(c.innerText || c.textContent || '').replace(/\s+/g, '');
        if (!visible(c) || !/同意|协议|隐私/.test(t)) continue;
        var cls = String(c.className || '');
        if (/checked|active|selected|agree-on|is-checked/i.test(cls)) { checked = true; continue; }
        try { c.click(); } catch (e) {}
        if (/checked|active|selected|agree-on|is-checked/i.test(String(c.className || ''))) checked = true;
        break;
      }
    }
    return checked;
  }
  function findSubmit() {
    var b = pick(['input.quc-button-sign-in', 'input.quc-submit', 'button.quc-button-sign-in',
      'button.quc-submit', 'input[type="submit"]', 'button[type="submit"]']);
    if (b) return b;
    var cands = document.querySelectorAll('button, a, div, span');
    for (var i = 0; i < cands.length; i++) {
      var e = cands[i];
      if (!visible(e)) continue;
      var txt = String(e.innerText || e.value || '').replace(/\s+/g, '');
      if (txt === '登录' || txt === '立即登录' || txt === '登录/注册') return e;
    }
    return null;
  }
  function step() {
    tries++;
    var accEl = findAccount();
    var pwdEl = HAS_PWD ? findPassword() : null;
    if (accEl && accEl.value !== ACC) setVal(accEl, ACC);
    if (pwdEl && pwdEl.value !== PWD) setVal(pwdEl, PWD);
    if (!filledOnce && accEl && accEl.value === ACC && (!HAS_PWD || (pwdEl && pwdEl.value === PWD))) {
      filledOnce = true;
      log('filled account=' + !!accEl + ' pwd=' + !!pwdEl + ' tries=' + tries);
    }
    var agreed = false;
    if (filledOnce || tries > 3) {
      agreed = checkAgree();
      if (!window.__ccAgreeLogged && agreed) {
        window.__ccAgreeLogged = true;
        log('agree checked=true tries=' + tries);
      }
    }
    if (!clicked && filledOnce && tries >= 2) {
      var btn = findSubmit();
      if (btn) {
        clicked = true;
        log('click submit tag=' + btn.tagName + ' class=' + btn.className + ' value=' + (btn.value || btn.innerText || '') + ' agree=' + agreed);
        try { btn.click(); } catch (e) { log('click error ' + e); }
      }
    }
    if (tries < 100) setTimeout(step, clicked ? 600 : 350);
  }
  step();
})();
""".trimIndent().replace("__CC_BRIDGE__", CaptureBridge.NAME)
}

/**
 * 视觉整理脚本：把官方登录页里与「安全验证」无关的区块隐藏，让内嵌小窗只呈现验证相关元素。
 * 刻意保守：只按可见文本命中「快速注册 / 忘记密码 / 短信登录 / 手机登录 / 邮箱登录 /
 * 更多登录方式」等入口并隐藏其最外层容器；任何含 captcha/slide/verify/validate 的元素、
 * 以及账号/密码输入框、协议勾选框、登录按钮一律不动，避免影响官方滑块验证流程。
 */
private val TIDY_SCRIPT = """
(function () {
  if (window.__ccTidyInstalled) return;
  window.__ccTidyInstalled = true;
  var HIDE_TEXT = ['快速注册','忘记密码','短信登录','手机登录','邮箱登录','更多登录方式'];
  function safe(el) {
    if (!el || el.nodeType !== 1) return false;
    var cls = String(el.className || '');
    var id = String(el.id || '');
    if (/captcha|slide|verify|valid|seccode|quc|password|account|submit|sign-in|agree|protocol/i.test(cls + ' ' + id)) return false;
    return true;
  }
  function tidy() {
    try {
      var nodes = document.querySelectorAll('a, button, div, span, li');
      for (var i = 0; i < nodes.length; i++) {
        var el = nodes[i];
        if (!safe(el)) continue;
        var t = String(el.innerText || el.textContent || '').replace(/\s+/g, '');
        if (!t) continue;
        var hit = false;
        for (var j = 0; j < HIDE_TEXT.length; j++) {
          if (t.indexOf(HIDE_TEXT[j]) >= 0 && t.length <= 12) { hit = true; break; }
        }
        if (hit) el.style.setProperty('display', 'none', 'important');
      }
    } catch (e) {}
  }
  // 官方页异步渲染，延迟多次执行以覆盖动态插入的区块
  tidy();
  setTimeout(tidy, 600);
  setTimeout(tidy, 1500);
})();
""".trimIndent()

/**
 * 内嵌 360 官方登录/验证页。账号密码登录触发 78502 滑块风控时，自动带入已输入的账号密码，
 * 用户在官方页面只需完成验证即可登录；App 静默捕获 Cookie 并自动进入主界面。
 *
 * 视觉上以「App 内小窗」呈现：外层半透明遮罩 + 中央圆角卡片，卡片内嵌官方验证页，
 * 不再是全屏独立页面；账号密码自动带入，用户只需完成滑块验证。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebLoginScreen(
    onLoggedIn: (Session) -> Unit,
    onCapture: (url: String, body: String) -> Unit,
    onRequestUrl: (url: String) -> Unit,
    prefillAccount: String = "",
    prefillPassword: String = "",
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    // 系统返回键：关闭验证小窗回到登录页，而不是直接退出 App
    BackHandler(enabled = onBack != null) { onBack?.invoke() }
    var progress by remember { mutableIntStateOf(0) }
    val hasPrefill = prefillAccount.isNotBlank()
    var statusText by remember {
        mutableStateOf(
            if (hasPrefill) "已带入账号「$prefillAccount」，正在打开官方安全验证…"
            else "正在打开 360 官方登录页…",
        )
    }

    val bridge: CaptureBridge = remember { CaptureBridge(onCapture = onCapture) }
    val autofillScript = remember(prefillAccount, prefillPassword) {
        if (hasPrefill) buildAutofillScript(prefillAccount, prefillPassword) else null
    }

    // App 内小窗：半透明遮罩 + 中央圆角卡片，视觉聚焦官方验证框，不再是全屏独立页面。
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x99000000)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .fillMaxHeight(0.82f)
                .clip(RoundedCornerShape(20.dp))
                .background(CC.cardBg)
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    Text(
                        text = "‹ 返回",
                        fontSize = 14.sp,
                        color = CC.teal,
                        modifier = Modifier
                            .clickable(onClick = onBack)
                            .padding(end = 12.dp, top = 4.dp, bottom = 4.dp),
                    )
                }
                Text(
                    text = if (hasPrefill) "360 安全验证" else "登录 360 账号",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CC.textPrimary,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (hasPrefill) {
                    "已自动填入账号密码，请在下方完成滑块验证，通过后自动进入设备列表。"
                } else {
                    "在下方官方页面中登录，App 会自动同步你账号下的设备。"
                },
                fontSize = 12.sp,
                color = CC.textSecondary,
            )
            if (progress in 1..99) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(text = statusText, fontSize = 11.sp,
                color = CC.textSecondary)
            Spacer(Modifier.height(8.dp))

            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp)),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            javaScriptCanOpenWindowsAutomatically = true
                            loadWithOverviewMode = true
                            useWideViewPort = true
                            cacheMode = WebSettings.LOAD_DEFAULT
                            userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                        }
                        CookieManager.getInstance().setAcceptCookie(true)
                        // CaptureBridge 的方法均带 @JavascriptInterface；显式转型便于 lint 正确解析类型
                        addJavascriptInterface(bridge as CaptureBridge, CaptureBridge.NAME)

                        // ① 文档开始时注入脚本（最早时机），早于页面自身脚本
                        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                            WebViewCompat.addDocumentStartJavaScript(this, CAPTURE_SCRIPT, setOf("*"))
                            if (autofillScript != null) {
                                WebViewCompat.addDocumentStartJavaScript(this, autofillScript, setOf("*"))
                            }
                        }

                        var loginHandled = false
                        val mainHandler = Handler(Looper.getMainLooper())

                        // 登录成功后立刻提取并保存 Cookie（WebCookieStore 会 flush 到磁盘），
                        // 随后直接进入主界面用保存的 Cookie 拉取设备列表；下次启动自动复用会话。
                        fun scheduleEnter() {
                            if (loginHandled) return
                            val session = WebCookieStore.readSession() ?: return
                            loginHandled = true
                            statusText = "登录成功，已保存登录状态，正在同步设备…"
                            onLoggedIn(session)
                        }

                        // 只有真正进入设备列表页才算登录完成。
                        // 账号密码提交后 Q/T 就已写入，但此时可能还停留在短信/安全验证页，
                        // 不能仅凭 Cookie 存在就跳转，否则会跳过验证界面。
                        fun isDeviceListUrl(url: String?): Boolean {
                            if (url.isNullOrBlank()) return false
                            // 只看路径部分，避免查询参数里的 auth/validate 等词误伤
                            val path = url.substringBefore('?').lowercase()
                            if (path.contains("verify") || path.contains("captcha") || path.contains("seccode") ||
                                path.contains("validate") || path.contains("checkcode") || path.contains("auth")
                            ) return false
                            return path.contains("my.jia.360.cn/web/mylist")
                        }

                        fun maybeEnter(url: String?) {
                            if (loginHandled) return
                            if (!isDeviceListUrl(url)) return
                            if (WebCookieStore.readSession() != null) scheduleEnter()
                        }

                        webViewClient = object : WebViewClient() {
                            // ② 原生层记录所有请求 URL（不依赖 JS 钩子，100% 可靠）
                            override fun shouldInterceptRequest(
                                view: WebView,
                                request: WebResourceRequest,
                            ): WebResourceResponse? {
                                try {
                                    val url = request.url.toString()
                                    mainHandler.post { onRequestUrl(url) }
                                } catch (_: Exception) {}
                                return super.shouldInterceptRequest(view, request)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                // 兜底：即使文档开始注入失效，加载完成后再注入一次
                                view?.evaluateJavascript(CAPTURE_SCRIPT, null)
                                if (autofillScript != null) {
                                    view?.evaluateJavascript(autofillScript, null)
                                }
                                // 视觉整理：隐藏官方页里与验证无关的第三方登录/注册入口
                                view?.evaluateJavascript(TIDY_SCRIPT, null)
                                maybeEnter(url ?: view?.url)
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                super.onPageStarted(view, url, favicon)
                                maybeEnter(url ?: view?.url)
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                                if (newProgress >= 90) maybeEnter(view?.url)
                            }
                        }
                        loadUrl(LOGIN_URL)
                    }
                },
            )
        }
    }
}
