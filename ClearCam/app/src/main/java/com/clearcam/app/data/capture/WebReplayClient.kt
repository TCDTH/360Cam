package com.clearcam.app.data.capture

import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 用 WebView 登录后得到的 Cookie，重放官方网页发出的接口请求，拿到完整响应体。
 *
 * 背景：网页用 JSONP（<script src>）或 XHR 加载设备列表，JS 钩子只能抓到 XHR/fetch，
 * JSONP 抓不到；而原生 shouldInterceptRequest 能看到所有请求 URL 却拿不到响应体。
 * 这里对捕获到的接口 URL 用同一份 Cookie 重新请求一次，即可拿到 JSONP 设备列表等响应。
 */
class WebReplayClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        // 关闭自动跟随重定向：0360 网页接口对已登录请求可能返回 302 + 空 Location + 完整页面体，
        // OkHttp 会把空 Location 解析为自身并循环 20 次后报错；这里直接读取响应体复用。
        .followRedirects(false)
        .build()

    /**
     * 用持久化保存的登录 Cookie 直接请求（不依赖 WebView 是否还活着）。
     * 这是拉取 myList 设备页面的主路径：登录后 Cookie 已存入 Session，
     * 即使 WebView 已关闭也能拿到完整 HTML。
     */
    suspend fun fetch(url: String, cookieHeader: String, userAgent: String): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                // 优先用持久化的 Session Cookie；为空再回退到 WebView CookieManager
                val cookie = cookieHeader.ifBlank {
                    try { CookieManager.getInstance().getCookie(url) ?: "" } catch (_: Exception) { "" }
                }
                execute(url, cookie, userAgent)
            }.getOrNull()
        }

    private fun execute(url: String, cookie: String, userAgent: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Referer", "https://my.jia.360.cn/web/myList")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
            .build()
        client.newCall(request).execute().use { resp -> return resp.body.string() }
    }

    companion object {
        const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        const val MY_LIST_URL = "https://my.jia.360.cn/web/myList"
    }
}
