package com.clearcam.app.data.api

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.CookieManager
import com.clearcam.app.data.model.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 360 账号密码登录（主登录方式）。
 *
 * 复刻官方网页 passport SDK（jspassport 5.0.3.js）的账号密码登录流程：
 *  1) GET  https://login.360.cn/?o=sso&m=getToken&userName=<账号>  → 取一次性 token
 *  2) POST https://login.360.cn/  (o=sso&m=login&password=md5(明文)&token=...&src=pcw_ipcam_live)
 *     返回 JSONP：errno=0 时带 s（登录 Cookie 串，写入 .360.cn 域即完成登录）；
 *     errno=login_captcha_001 需要图形验证码（capturl）；78502 需要滑块/二次验证 → 转官方网页继续。
 *  3) 把拿到的 Q / T / sid 等 Cookie 同时写入 WebView CookieManager，保持两条登录链路一致。
 */
class LoginApi {

    data class Outcome(
        val ok: Boolean = false,
        val message: String = "",
        val session: Session? = null,
        /** 需要图形验证码时返回验证码图片地址。 */
        val captchaUrl: String? = null,
        /** 需要滑块/短信等二次验证 → 带入账号密码打开官方验证页完成，避免重新输入。 */
        val needWeb: Boolean = false,
    )

    private val jar = MemoryCookieJar()
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .cookieJar(jar)
        .build()

    suspend fun login(account: String, password: String, captcha: String = "", smDeviceId: String = ""): Outcome = withContext(Dispatchers.IO) {
        val acc = account.trim()
        if (acc.isEmpty() || password.isEmpty()) return@withContext Outcome(message = "请输入 360 账号和密码")
        try {
            val token = runCatching { getToken(acc) }.getOrDefault("")
            val cb = "QiUserJsonp" + System.currentTimeMillis()
            val form = FormBody.Builder()
                .add("src", SRC).add("from", SRC)
                .add("charset", "UTF-8").add("requestScema", "https")
                .add("o", "sso").add("m", "login")
                .add("lm", "0").add("captFlag", "1").add("rtype", "data")
                .add("validatelm", "0").add("isKeepAlive", "false")
                .add("captchaApp", "i360")
                .add("quc_sdk_name", "jssdk").add("quc_sdk_version", QUC_SDK_VERSION)
                .add("userName", acc)
                .add("password", md5(password))
                .add("token", token)
                .apply {
                    // 官方 H5 登录会携带数美设备标识 smDeviceId，缺少时更容易触发 78502 滑块风控
                    if (smDeviceId.isNotBlank()) add("smDeviceId", smDeviceId)
                }
                .apply { if (captcha.isNotBlank()) add("captcha", captcha.trim()) }
                .add("callback", cb).add("func", cb)
                .build()
            val body = httpPost(form)
            val json = parseJsonp(body)
                ?: return@withContext Outcome(message = "登录服务返回异常：${body.take(120)}")
            val errno = json.optString("errno")
            when {
                errno == "0" -> {
                    val session = buildSession(json)
                    if (session != null && session.isLoggedIn) {
                        Outcome(ok = true, message = "登录成功", session = session)
                    } else {
                        Outcome(message = "登录成功但未取得有效登录凭据，请重试")
                    }
                }

                errno == "login_captcha_001" -> Outcome(
                    message = json.optString("errmsg").ifBlank { "请输入图形验证码" },
                    captchaUrl = json.optString("capturl").ifBlank { null },
                )

                errno == "78502" || json.optJSONObject("errdetail")?.optString("captchaType").orEmpty().isNotBlank() -> Outcome(
                    message = json.optString("errmsg").ifBlank { "360 要求完成安全验证" },
                    needWeb = true,
                )

                else -> Outcome(
                    message = json.optString("errmsg").ifBlank { "登录失败（errno=$errno）" },
                )
            }
        } catch (t: Throwable) {
            Outcome(message = "登录请求异常：${t.message ?: t.javaClass.simpleName}")
        }
    }

    /** 下载图形验证码图片；HTTPS 证书异常时自动回退 HTTP。 */
    suspend fun loadCaptcha(url: String): Bitmap? = withContext(Dispatchers.IO) {
        val candidates = listOf(url, url.replaceFirst("https://", "http://")).distinct()
        for (u in candidates) {
            val bmp = runCatching {
                val req = Request.Builder().url(u).header("User-Agent", UA)
                    .header("Referer", "https://my.jia.360.cn/").build()
                client.newCall(req).execute().use { resp ->
                    val bytes = resp.body.bytes()
                    if (resp.isSuccessful && bytes.isNotEmpty()) {
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    } else null
                }
            }.getOrNull()
            if (bmp != null) return@withContext bmp
        }
        null
    }

    private fun getToken(account: String): String {
        val url = BASE.toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("o", "sso")
            .addQueryParameter("m", "getToken")
            .addQueryParameter("userName", account)
            .addQueryParameter("src", SRC)
            .addQueryParameter("from", SRC)
            .addQueryParameter("charset", "UTF-8")
            .addQueryParameter("requestScema", "https")
            .addQueryParameter("quc_sdk_name", "jssdk")
            .addQueryParameter("quc_sdk_version", QUC_SDK_VERSION)
            .addQueryParameter("func", "cbToken")
            .build()
        val req = Request.Builder().url(url).header("User-Agent", UA).build()
        client.newCall(req).execute().use { resp ->
            val json = parseJsonp(resp.body.string())
            return json?.optString("token").orEmpty()
        }
    }

    private fun httpPost(form: FormBody): String {
        val req = Request.Builder().url(BASE).header("User-Agent", UA)
            .header("Origin", "https://my.jia.360.cn")
            .header("Referer", "https://my.jia.360.cn/")
            .header("Accept", "*/*")
            .post(form).build()
        client.newCall(req).execute().use { return it.body.string() }
    }

    /** errno=0 时：解析 s 中的登录 Cookie，同时把 Cookie 写入 WebView CookieManager。 */
    private fun buildSession(json: JSONObject): Session? {
        val rawS = json.optString("s")
        val pairs = LinkedHashMap<String, String>()
        fun absorb(raw: String) {
            raw.split(';', '&').forEach { part ->
                val kv = part.trim()
                val idx = kv.indexOf('=')
                if (idx > 0) {
                    val k = kv.substring(0, idx).trim()
                    val v = kv.substring(idx + 1).trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) pairs.putIfAbsent(k, v)
                }
            }
        }
        if (rawS.isNotBlank()) {
            val decoded = Uri.decode(rawS)
            absorb(decoded)
            // 顺手调用官方 setcookie 接口（如服务端通过 Set-Cookie 下发则进入 cookieJar）
            val setUrl = BASE.toHttpUrlOrNull()!!.newBuilder()
                .addQueryParameter("o", "sso").addQueryParameter("m", "setcookie")
                .addQueryParameter("s", decoded)
                .addQueryParameter("src", SRC).addQueryParameter("from", SRC)
                .addQueryParameter("charset", "UTF-8").addQueryParameter("requestScema", "https")
                .addQueryParameter("func", "cbSet").build()
            runCatching {
                client.newCall(Request.Builder().url(setUrl).header("User-Agent", UA).build())
                    .execute().use { it.body.string() }
            }
        }
        // JSON 里可能直接给了 qid 等字段
        jar.all().forEach { (k, v) -> if (v.isNotBlank()) pairs.putIfAbsent(k, v) }
        json.optString("qid").takeIf { it.isNotBlank() }?.let { pairs.putIfAbsent("qid", it) }

        val q = pairs.entries.firstOrNull { it.key.equals("Q", true) }?.value.orEmpty()
        val t = pairs.entries.firstOrNull { it.key.equals("T", true) }?.value.orEmpty()
        val sid = pairs.entries.firstOrNull { it.key.equals("jia_web_sid", true) }?.value.orEmpty()
            .ifBlank { pairs.entries.firstOrNull { it.key.equals("sid", true) }?.value.orEmpty() }
        if (q.isBlank() && t.isBlank()) return null
        if (sid.isNotBlank()) {
            pairs.putIfAbsent("jia_web_sid", sid)
            pairs.putIfAbsent("sid", sid)
        }
        val rawCookie = pairs.entries.joinToString("; ") { "${it.key}=${it.value}" }
        val session = Session(
            q = q, t = t, jiaWebSid = sid, rawCookie = rawCookie, loginTime = System.currentTimeMillis(),
        )
        installToWebView(pairs)
        return session
    }

    /** 让 WebView 的 CookieManager 同步持有登录态，官方网页兜底/清理时保持一致。 */
    private fun installToWebView(pairs: Map<String, String>) {
        runCatching {
            val cm = CookieManager.getInstance() ?: return
            cm.setAcceptCookie(true)
            for (host in listOf("https://my.jia.360.cn/", "https://q5.jia.360.cn/", "https://login.360.cn/")) {
                pairs.forEach { (k, v) ->
                    cm.setCookie(host, "$k=$v; path=/")
                }
            }
            cm.flush()
        }
    }

    private class MemoryCookieJar : CookieJar {
        private val store = LinkedHashMap<String, Cookie>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            cookies.forEach { store[it.name] = it }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            store.values.filter { it.matches(url) }

        fun all(): Map<String, String> = store.mapValues { it.value.value }
    }

    companion object {
        private const val BASE = "https://login.360.cn/"
        private const val SRC = "pcw_ipcam_live"
        private const val QUC_SDK_VERSION = "7.3.10"
        private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

        private fun md5(s: String): String =
            MessageDigest.getInstance("MD5").digest(s.toByteArray())
                .joinToString("") { "%02x".format(it) }

        /** 从 JSONP（func({...})）或裸 JSON 中提取 JSONObject。 */
        private fun parseJsonp(body: String): JSONObject? {
            val start = body.indexOf('{')
            val end = body.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return runCatching { JSONObject(body.substring(start, end + 1)) }.getOrNull()
        }
    }
}
