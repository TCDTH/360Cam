package com.clearcam.app.data.capture

import android.webkit.CookieManager
import com.clearcam.app.data.api.cookieValue
import com.clearcam.app.data.api.parseCookiePairs
import com.clearcam.app.data.api.putAllAbsent
import com.clearcam.app.data.model.Session

/**
 * 从 WebView 的 CookieManager 读取并合并 360 网页登录（my.jia.360.cn）后的会话。
 *
 * 登录后 Q / T / jia_web_sid 等 Cookie 可能挂在不同的 path 上（根路径与 /web 下），
 * 只读单一 URL 容易漏字段，所以逐个读取后按 Cookie 名称合并。
 * 读取后立即 flush 写入 WebView 磁盘存储，进程被杀或重启后仍可读，
 * 下次启动即可恢复会话、自动连上设备（无需重新登录）。
 */
object WebCookieStore {

    private val COOKIE_URLS = listOf(
        "https://my.jia.360.cn/web/myList",
        "https://my.jia.360.cn/web/index",
        "https://my.jia.360.cn/",
    )

    /** 读取当前 WebView 保存的 360 登录会话；未登录返回 null。 */
    fun readSession(): Session? {
        val manager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return null
        val pairs = LinkedHashMap<String, String>()
        COOKIE_URLS.forEach { url ->
            val raw = runCatching { manager.getCookie(url) }.getOrNull() ?: return@forEach
            pairs.putAllAbsent(parseCookiePairs(raw))
        }
        if (pairs.isEmpty()) return null
        val q = pairs.cookieValue("Q")
        val t = pairs.cookieValue("T")
        val sid = pairs.cookieValue("jia_web_sid")
        val raw = pairs.entries.joinToString("; ") { "${it.key}=${it.value}" }
        // 把 Cookie 写入 WebView 磁盘存储，保证重启后仍能恢复
        flush()
        return Session(
            q = q,
            t = t,
            jiaWebSid = sid,
            rawCookie = raw,
            loginTime = System.currentTimeMillis(),
        ).takeIf { it.isLoggedIn }
    }

    /** 将 WebView Cookie 刷入磁盘。 */
    fun flush() {
        runCatching { CookieManager.getInstance().flush() }
    }

    /** 退出登录时清空 WebView Cookie，避免下次启动又被自动恢复登录。 */
    fun clear() {
        runCatching {
            val manager = CookieManager.getInstance()
            manager.removeAllCookies(null)
            manager.flush()
        }
    }
}
