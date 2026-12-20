package com.clearcam.app.data.sdcard

import com.clearcam.app.data.model.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** 一次自动准备完成的卡录像目标：设备序列号 + 产品标识 + P2P 密钥 + 登录 Cookie。 */
data class CardRecordTarget(
    val sn: String,
    val productId: String,
    val playKey: String,
    val ukey: String,
    val title: String = "",
    val model: String = "",
    /** 调官方 /app/playV2 换取 relay 授权信息所需的登录 Cookie。 */
    val playCookie: String = "",
)

/** getIpcList 返回的单台设备卡录像信息。 */
data class CardIpcInfo(
    val sn: String,
    val title: String,
    val model: String,
    val playKey: String,
    val ukey: String,
)

/**
 * 自动卡录像数据接口：用 360 网页登录 Cookie（Q / T / jia_web_sid）直接调用官方
 * `/app/getIpcList`，拿到设备储存卡录像所需的 `p2pInfo.playKey`（媒体数据密钥）与
 * `p2pInfo.ukey`（P2P 鉴权密钥）。
 *
 * 与旧版手动配置相反：不需要智汇云 AppId / AK / SK / productSign / token，
 * 这些全部由官方登录态 + 官方 App 内置参数自动获得。
 */
class CardRecordApi {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    /** 依次尝试网页域与 App 域，返回设备卡录像信息列表。 */
    suspend fun fetchIpcList(session: Session): Result<List<CardIpcInfo>> = withContext(Dispatchers.IO) {
        if (session.q.isBlank() || session.t.isBlank()) {
            return@withContext Result.failure(IllegalStateException("360 登录凭据缺失，请重新登录"))
        }
        val cookie = buildCookie(session)
        var lastErr = ""
        for (host in HOSTS) {
            val r = runCatching { requestHost(host, session, cookie) }
            val list = r.getOrNull()
            if (!list.isNullOrEmpty()) return@withContext Result.success(list)
            lastErr = r.exceptionOrNull()?.message ?: "官方接口无设备数据"
        }
        Result.failure(IllegalStateException("获取卡录像设备密钥失败：$lastErr"))
    }

    /** 组装接口 Cookie：保留网页登录原始 Cookie，并补一个 `sid` 别名（接口按 sid 校验 jia 会话）。 */
    fun buildCookie(session: Session): String {
        val pairs = LinkedHashMap<String, String>()
        fun absorb(raw: String) {
            raw.split(";").forEach { part ->
                val kv = part.trim()
                val idx = kv.indexOf('=')
                if (idx > 0) {
                    val k = kv.substring(0, idx).trim()
                    val v = kv.substring(idx + 1).trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) pairs.putIfAbsent(k, v)
                }
            }
        }
        absorb(session.rawCookie.ifBlank { session.cookieHeader })
        absorb(session.cookieHeader)
        val webSid = pairs["jia_web_sid"].orEmpty().ifBlank { session.jiaWebSid }
        if (webSid.isNotBlank()) {
            pairs.putIfAbsent("jia_web_sid", webSid)
            // my.jia / q5 的 /app/* 接口以 Cookie `sid` 识别会话；网页登录只下发 jia_web_sid，这里做别名补齐。
            if (pairs["sid"].isNullOrBlank()) pairs["sid"] = webSid
        }
        return pairs.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun requestHost(host: String, session: Session, cookie: String): List<CardIpcInfo> {
        val body = FormBody.Builder()
            .add("q", session.q)
            .add("t", session.t)
            .add("version", "3")
            .build()
        val request = Request.Builder()
            .url("https://$host/app/getIpcList")
            .header("Cookie", cookie)
            .header("User-Agent", UA)
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", "https://my.jia.360.cn/web/myList")
            .post(body)
            .build()
        client.newCall(request).execute().use { resp ->
            val text = resp.body.string()
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}：${text.take(120)}")
            val obj = runCatching { JSONObject(text) }.getOrElse {
                throw IllegalStateException("返回非 JSON：${text.take(120)}")
            }
            val code = obj.optInt("errorCode", -1)
            if (code != 0) {
                val msg = obj.optString("errorMsg").ifBlank { "errorCode=$code" }
                throw IllegalStateException(msg)
            }
            val arr = obj.optJSONArray("devices") ?: return emptyList()
            val out = ArrayList<CardIpcInfo>()
            for (i in 0 until arr.length()) {
                val d = arr.optJSONObject(i) ?: continue
                val p2p = d.optJSONObject("p2pInfo")
                out.add(
                    CardIpcInfo(
                        sn = d.optString("sn"),
                        title = d.optString("title"),
                        model = d.optString("model"),
                        playKey = p2p?.optString("playKey").orEmpty(),
                        ukey = p2p?.optString("ukey").orEmpty(),
                    ),
                )
            }
            return out
        }
    }

    /**
     * 官方 App 的 relay 授权接口（对应 360 智慧生活 Flutter 端 OldCameraAPUseCase.createRelayInfo）：
     *   POST https://q5.jia.360.cn/app/playV2?sn=<sn>&mode=1&timePoint=<秒>&taskid=task_<毫秒>&from=mpc_smart_har
     * 返回的整段 JSON（含 playKey / relay 列表 / relayId / relaySig / relayStream / flashUrl）原样回灌
     * GodSees.setSessionInfo(sid, "shuidi_send_command_to_device_res", json)，原生据此建立 relay 连接。
     *
     * 官方实测 timePoint=0 与指定秒值均可返回 errorCode=0；q5 域失败时回退 my 域。
     */
    suspend fun fetchRelayInfo(cookie: String, sn: String, timePointSec: Long): Result<String> = withContext(Dispatchers.IO) {
        if (cookie.isBlank()) return@withContext Result.failure(IllegalStateException("登录 Cookie 为空"))
        val taskId = "task_" + System.currentTimeMillis()
        var lastErr = ""
        for (host in RELAY_HOSTS) {
            val r = runCatching { requestRelayInfo(host, cookie, sn, timePointSec, taskId) }
            val body = r.getOrNull()
            if (!body.isNullOrBlank()) return@withContext Result.success(body)
            lastErr = r.exceptionOrNull()?.message ?: "playV2 返回空"
        }
        Result.failure(IllegalStateException("获取 relay 授权失败：$lastErr"))
    }

    private fun requestRelayInfo(host: String, cookie: String, sn: String, timePointSec: Long, taskId: String): String {
        val url = "https://$host/app/playV2?sn=$sn&mode=1&timePoint=$timePointSec&taskid=$taskId&from=mpc_smart_har"
        val body = "".toRequestBody(null)
        val request = Request.Builder()
            .url(url)
            .header("Cookie", cookie)
            .header("User-Agent", UA)
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", "https://my.jia.360.cn/web/myList")
            .post(body)
            .build()
        client.newCall(request).execute().use { resp ->
            val text = resp.body.string()
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}：${text.take(120)}")
            val obj = runCatching { JSONObject(text) }.getOrElse {
                throw IllegalStateException("playV2 返回非 JSON：${text.take(120)}")
            }
            val code = obj.optInt("errorCode", -1)
            if (code != 0) {
                val msg = obj.optString("errorMsg").ifBlank { "errorCode=$code" }
                throw IllegalStateException(msg)
            }
            if (obj.optJSONArray("relay") == null && obj.optString("relayStream").isBlank()) {
                throw IllegalStateException("playV2 未返回 relay 信息")
            }
            return text
        }
    }

    /** 释放底层连接池（会话销毁时调用）。 */
    fun close() {
        runCatching {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    companion object {
        private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

        /** 优先网页域（与网页登录态直接匹配），失败回退官方 App 使用的 q5 域。 */
        private val HOSTS = listOf("my.jia.360.cn", "q5.jia.360.cn")

        /** relay 授权接口：官方 App 用 q5 域，失败回退网页域。 */
        private val RELAY_HOSTS = listOf("q5.jia.360.cn", "my.jia.360.cn")
    }
}
