package com.clearcam.app.data.api

import com.clearcam.app.data.model.CloudEvent
import com.clearcam.app.data.model.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class ReplayException(val code: Int, message: String) : Exception(message)

/** IoT 物模型服务（invoke_service）调用结果：ErrorNO=0 成功，其余为设备/服务返回的错误码。 */
data class IotInvokeResult(
    val errorNo: Int,
    val dataJson: String?,
)

/**
 * 回放接口 —— 完整复现微信小程序 app.home.360.cn 的登录与签名链路。
 *
 * 关键突破：从官方 H5 播放器 (jia.360.cn/mp/...) 的 JS 中拿到 appSecret 明文，
 * 并用抓包样本 100% 验证了签名算法：sign = MD5(appKey + m2 + sign_ts + sign_no + appSecret)。
 * 登录链路：网页 Q/T → jws(Q,T) 调 /v1/app/login 换 sid → jws(Q,T,sid) 调 /v2/message/list。
 * 网页登录态与小程序共用同一套 360 账号 Q/T，实测可换到有效 sid 并拿到 MP4 直链。
 */
class ReplayApi {

    companion object {
        const val BASE_URL = "https://app.home.360.cn"
        const val APP_KEY = "homewechat"
        const val APP_SECRET = "qihu_wechat_e728347ecb65eadbfccea8cad3f1cc00_360"
        const val M2 = "eb1049380a543894c8ef9cd015c34c75"
        const val APP_VER = "3.0.0"
        const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        private val HEX = "0123456789abcdef"

        /** 官方签名：MD5(appKey + m2 + sign_ts + sign_no + appSecret)。 */
        fun makeSign(ts: String, no: String): String {
            val raw = APP_KEY + M2 + ts + no + APP_SECRET
            val md5 = MessageDigest.getInstance("MD5").digest(raw.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(md5.size * 2)
            for (b in md5) {
                val v = b.toInt() and 0xFF
                sb.append(HEX[v shr 4]).append(HEX[v and 0x0F])
            }
            return sb.toString()
        }

        /** jws token 就是 base64(JSON)；换 sid 时只需 Q/T，业务接口再加 sid。 */
        fun makeJws(q: String, t: String, sid: String = ""): String {
            val json = if (sid.isEmpty())
                "{\"Q\":\"$q\",\"T\":\"$t\"}"
            else
                "{\"Q\":\"$q\",\"T\":\"$t\",\"sid\":\"$sid\"}"
            return Base64.getEncoder().encodeToString(json.toByteArray(Charsets.UTF_8))
        }

        /** 每次请求生成全新的 sign_ts / sign_no，避免「重放请求」。 */
        private fun freshTsNo(): Pair<String, String> {
            val ts = (System.currentTimeMillis() / 1000L).toString()
            val no = (Math.ceil(Math.random() * 99_999_999_999L)).toLong().toString()
            return ts to no
        }

        private fun commonParams(ts: String, no: String): String {
            val sign = makeSign(ts, no)
            return "appkey=$APP_KEY&sign_ts=$ts&sign_no=$no&appver=$APP_VER&m2=$M2" +
                "&sign=$sign&ci_brand=microsoft&ci_model=microsoft" +
                "&ci_osver=${URLEncoder.encode("Windows 11 x64", "UTF-8")}" +
                "&ci_lang=zh-CN&app_type_id=6"
        }

        private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** 同一账号（Q/T）的 sid 复用，避免云台连续转动 4Hz 脉冲每次都重新登录。 */
    private val sidCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, String>>()

    private val formMediaType = "application/x-www-form-urlencoded".toMediaType()

    /** 统一的 jws 认证请求头。 */
    private fun Request.Builder.jws(session: Session, sid: String, form: Boolean = false): Request.Builder = apply {
        header("Authorization", "jws ${makeJws(session.q, session.t, sid)}")
        header("User-Agent", WEB_UA)
        if (form) header("Content-Type", "application/x-www-form-urlencoded")
        header("Accept", "application/json, text/plain, */*")
    }

    /** 执行请求并解析 JSON 根对象：HTTP 非 2xx 或业务 code != 0 统一抛出 [ReplayException]。 */
    private fun executeJson(
        request: Request,
        label: String,
        errorOf: (JsonObject, Int) -> ReplayException = { obj, code -> replayCode(code, obj.str("msg").orEmpty()) },
    ): JsonObject {
        client.newCall(request).execute().use { resp ->
            val body = resp.body.string()
            if (!resp.isSuccessful) throw ReplayException(resp.code, "$label HTTP ${resp.code}：${body.take(120)}")
            val obj = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
                ?: throw ReplayException(-1, "${label}返回异常：${body.take(120)}")
            val code = obj.int("code") ?: 0
            if (code != 0) throw errorOf(obj, code)
            return obj
        }
    }

    /** 业务错误在 data.errno / data.errmsg 里时的错误构造器。 */
    private fun dataError(fallback: String) = { obj: JsonObject, code: Int ->
        val data = obj["data"] as? JsonObject
        val errno = data?.int("errno") ?: code
        val errmsg = data?.str("errmsg") ?: obj.str("msg").orEmpty()
        ReplayException(if (errno != 0) errno else code, errmsg.ifBlank { fallback })
    }

    private fun iotSid(session: Session): String {
        val key = session.q + "|" + session.t
        val now = System.currentTimeMillis()
        sidCache[key]?.let { (ts, cached) ->
            if (now - ts < 10 * 60 * 1000L && cached.isNotBlank()) return cached
        }
        val (lts, lno) = freshTsNo()
        val sid = exchangeSid("$BASE_URL/v1/app/login?${commonParams(lts, lno)}", session)
        if (sid.isNotBlank()) sidCache[key] = now to sid
        return sid
    }

    /**
     * 调用 IoT 物模型服务（TSL service invoke）。
     * 官方 Flutter 端走 POST app.home.360.cn/v1/iot/device/invoke_service[_async]，
     * 参数为 form-urlencoded：product_key / device_name / identifier / input(JSON 字符串) / timeout。
     * async=true 时接口只表示「已下发」，设备执行结果不返回；sync 时 data.result 为 JSON 字符串。
     */
    suspend fun invokeIotService(
        session: Session,
        productKey: String,
        deviceName: String,
        identifier: String,
        inputJson: String,
        async: Boolean = false,
        timeoutSec: Int = 7,
    ): IotInvokeResult = withSidRetry(session) {
        invokeIotServiceOnce(session, productKey, deviceName, identifier, inputJson, async, timeoutSec)
    }

    private suspend fun invokeIotServiceOnce(
        session: Session,
        productKey: String,
        deviceName: String,
        identifier: String,
        inputJson: String,
        async: Boolean,
        timeoutSec: Int,
    ): IotInvokeResult = withContext(Dispatchers.IO) {
        if (session.q.isBlank() || session.t.isBlank()) {
            throw ReplayException(452, "缺少 360 登录凭据，请重新登录")
        }
        val sid = iotSid(session)
        if (sid.isBlank()) throw ReplayException(100003, "换取登录态失败（sid 为空）")
        val (pts, pno) = freshTsNo()
        val path = if (async) "/v1/iot/device/invoke_service_async" else "/v1/iot/device/invoke_service"
        val url = "$BASE_URL$path?${commonParams(pts, pno)}"
        val form = "product_key=${enc(productKey)}&device_name=${enc(deviceName)}" +
            "&identifier=${enc(identifier)}&input=${enc(inputJson)}&timeout=$timeoutSec"
        val request = Request.Builder().url(url)
            .post(form.toRequestBody(formMediaType))
            .jws(session, sid, form = true)
            .build()
        val obj = executeJson(request, "设备服务接口", dataError("设备操作失败"))
        val data = obj["data"] as? JsonObject
        if (async) {
            val errno = data?.int("errno") ?: 0
            if (errno != 0) throw ReplayException(errno, "设备操作失败（errno=$errno）")
            return@withContext IotInvokeResult(0, null)
        }
        val resultStr = data?.str("result").orEmpty()
        val resultObj = runCatching { json.parseToJsonElement(resultStr) as? JsonObject }.getOrNull()
        val errorNo = resultObj?.int("ErrorNO") ?: 0
        val dataStr = when (val dataEl = resultObj?.get("Data")) {
            null -> null
            is JsonPrimitive -> dataEl.contentOrNull
            else -> dataEl.toString()
        }
        IotInvokeResult(errorNo, dataStr)
    }

    /**
     * 把 message/list 返回的 sign= 地址换成可直接 GET 的 AWS4 预签名地址。
     *
     * 关键：message/list / message/info 里的 video.url 带 `?sign=xxx&src=jia_master`，
     * 该 sign 只对 HEAD 有效，直接交给播放器会 GET 403 AccessDenied。
     * 官方 H5 播放器在点播前会调 v1/oss/get_play_url 换算成 AWS4 预签名 URL
     * （X-Amz-Signature，X-Amz-Expires=43200），才是真正可播放地址。
     *
     * 流程：jws(Q,T) → /v1/app/login 换 sid → jws(Q,T,sid) → /v1/oss/get_play_url。
     */
    suspend fun resolvePlayUrl(session: Session, sn: String, rawUrl: String): String =
        withContext(Dispatchers.IO) {
            if (rawUrl.isBlank()) return@withContext ""
            // 已经是 AWS4 预签名地址则无需转换
            if (rawUrl.contains("X-Amz-Signature=") || rawUrl.contains("X-Amz-Algorithm=")) {
                return@withContext rawUrl
            }
            if (session.q.isBlank() || session.t.isBlank()) {
                throw ReplayException(452, "缺少 360 登录凭据，请重新登录")
            }

            // 1) 换 sid
            val (lts, lno) = freshTsNo()
            val sid = exchangeSid("$BASE_URL/v1/app/login?${commonParams(lts, lno)}", session)
            if (sid.isBlank()) throw ReplayException(100003, "换取回放登录态失败（sid 为空）")

            // 2) 调 get_play_url 换成可播放地址（注意：此接口必须用 GET，POST 返回 404）
            val (pts, pno) = freshTsNo()
            val playUrl = "$BASE_URL/v1/oss/get_play_url?${commonParams(pts, pno)}&url=${enc(rawUrl)}"
            val obj = executeJson(Request.Builder().url(playUrl).jws(session, sid).build(), "播放地址接口")
            val url = (obj["data"] as? JsonObject)?.str("url").orEmpty()
            if (url.isBlank()) throw ReplayException(-1, "播放地址为空")
            // get_play_url 返回里的 & 是 \u0026，json 解析后已是 &，直接可用
            return@withContext if (url.startsWith("//")) "https:$url" else url
        }

    /**
     * 拉取回放列表并按 yyyyMMdd 过滤。
     * 流程：jws(Q,T) → /v1/app/login 换 sid → jws(Q,T,sid) → /v2/message/list。
     *
     * 关键参数（来自官方 H5 `Zs()`）：GET ?product_key=..&device_name=..&date=yyyy-MM-dd
     * &is_rollover=2&limit=200[&nextid=..]。不传 date/device_name 只会返回默认最近 20 条，
     * 这就是之前「只能拿到最近一天」的原因；传 date 可按天查历史，nextid 用于翻页（每页最多 100 条）。
     */
    suspend fun getPlaybackEvents(session: Session, sn: String, date: String): JsonObject =
        withContext(Dispatchers.IO) {
            if (session.q.isBlank() || session.t.isBlank()) {
                throw ReplayException(452, "缺少 360 登录凭据，请在「我的」退出后重新登录")
            }

            // 1) 用网页 Q/T 换取小程序域的 sid
            val (lts, lno) = freshTsNo()
            val loginUrl = "$BASE_URL/v1/app/login?${commonParams(lts, lno)}"
            val sid = exchangeSid(loginUrl, session)
            if (sid.isBlank()) throw ReplayException(100003, "换取回放登录态失败（sid 为空）")

            // 2) 用 Q/T + sid 按天分页拉录像列表（每页 100 条，最多 6 页）
            val dateParam = toDashDate(date)
            val allItems = ArrayList<JsonElement>()
            var nextid: String? = null
            var pages = 0
            do {
                val page = fetchListPage(session, sid, sn, dateParam, nextid)
                val data = page["data"] as? JsonObject
                val items = data?.get("items") as? JsonArray
                if (items != null) allItems.addAll(items)
                nextid = data?.str("nextid")?.takeIf { it.isNotBlank() && it != "0" }
                pages++
            } while (nextid != null && pages < 6)

            // 3) 按日期过滤（保险起见再筛一次）
            val merged = buildJsonObject {
                put("code", 0)
                put("data", buildJsonObject { put("items", JsonArray(allItems)) })
            }
            filterByDate(merged, date)
        }

    /** yyyyMMdd → yyyy-MM-dd（接口只认带横线的格式）。 */
    private fun toDashDate(date: String): String =
        if (date.length == 8 && date.all { it.isDigit() })
            "${date.substring(0, 4)}-${date.substring(4, 6)}-${date.substring(6, 8)}"
        else date

    /** 拉一页列表；每次重新生成 sign_ts/sign_no，遇到 1000（重放请求）自动换签名重试一次。 */
    private fun fetchListPage(
        session: Session,
        sid: String,
        sn: String,
        dateParam: String,
        nextid: String?,
    ): JsonObject {
        var lastErr: ReplayException? = null
        repeat(2) { attempt ->
            try {
                val (ts, no) = freshTsNo()
                val url = buildString {
                    append(BASE_URL).append("/v2/message/list?").append(commonParams(ts, no))
                    append("&device_name=").append(enc(sn))
                    append("&date=").append(dateParam)
                    append("&is_rollover=2&limit=200")
                    if (!nextid.isNullOrBlank()) append("&nextid=").append(enc(nextid))
                }
                return fetchList(url, session, sid)
            } catch (e: ReplayException) {
                lastErr = e
                if (e.code != 1000 || attempt == 1) throw e
            }
        }
        throw lastErr ?: ReplayException(-1, "回放接口请求失败")
    }

    private fun exchangeSid(url: String, session: Session): String {
        val emptyBody = "".toRequestBody(formMediaType)
        val request = Request.Builder().url(url).post(emptyBody).jws(session, sid = "", form = true).build()
        val obj = executeJson(request, "登录接口")
        val data = obj["data"] as? JsonObject
        return data?.str("sid") ?: data?.str("home_sid").orEmpty()
    }

    private fun fetchList(url: String, session: Session, sid: String): JsonObject =
        executeJson(
            Request.Builder().url(url).jws(session, sid)
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .build(),
            "回放接口",
        )

    private fun replayCode(code: Int, rawMsg: String): ReplayException {
        val msg = when (code) {
            1000 -> "签名重放，请重试"
            100003, 102004, 101997, 101998, 101999, 102000, 102001 -> "360 登录已过期，请重新登录"
            1009 -> "签名参数缺失"
            else -> rawMsg.ifBlank { "接口错误" }
        }
        return ReplayException(code, "$msg（code=$code）")
    }

    /** 按 yyyyMMdd 过滤 items，保持结构供 parseEvents 复用。 */
    private fun filterByDate(root: JsonObject, date: String): JsonObject {
        val data = root["data"] as? JsonObject ?: return root
        val items = data["items"] as? JsonArray ?: return root
        val sdf = SimpleDateFormat("yyyyMMdd", Locale.CHINA)
        val kept = JsonArray(items.filter { el ->
            val obj = el as? JsonObject ?: return@filter false
            val td = obj["tdata"] as? JsonObject ?: return@filter false
            val ctime = (td["ctime"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
                ?: return@filter false
            runCatching { sdf.format(Date(ctime * 1000L)) == date }.getOrDefault(false)
        })
        return buildJsonObject {
            put("code", 0)
            put("data", buildJsonObject { put("items", kept) })
        }
    }

    /** 宽松递归解析事件，兼容老接口字段与小程序 tdata.video.url 格式。 */
    fun parseEvents(root: JsonElement): List<CloudEvent> {
        val out = LinkedHashMap<String, CloudEvent>()
        walk(root) { obj ->
            val td = obj["tdata"] as? JsonObject
            val vObj = (td?.get("video") ?: obj["video"]) as? JsonObject

            val video = strField(obj, "videoUrl", "video_url", "playUrl", "play_url", "mp4Url", "url")
                ?.takeIf { it.startsWith("http") || it.startsWith("//") }
                ?: vObj?.str("url")?.takeIf { it.startsWith("http") || it.startsWith("//") }
                ?: return@walk

            val imgObj = (td?.get("image") ?: obj["image"]) as? JsonObject
            val thumb = strField(obj, "thumbUrl", "thumb_url", "imgUrl", "img_url", "picUrl", "pic_url", "coverUrl", "cover_url", "thumbnail")
                ?.takeIf { it.startsWith("http") || it.startsWith("//") }
                ?: imgObj?.str("url")

            val timeRaw = strField(obj, "eventTime", "event_time", "startTime", "beginTime", "time", "date")
                ?: td?.str("ctime") ?: td?.str("ctime_ms")
            val ms = parseTime(timeRaw) ?: return@walk

            val title = strField(obj, "eventName", "title", "content", "desc")
                ?: td?.str("title") ?: "云录像"
            val duration = (vObj?.int("duration") ?: strField(obj, "duration", "length")?.toIntOrNull() ?: 0)
                .let { if (it > 1000) it / 1000 else it }

            out.putIfAbsent(video, CloudEvent(
                title = title,
                videoUrl = video,
                thumbUrl = thumb.orEmpty(),
                eventTime = ms,
                durationSec = duration.coerceAtLeast(0),
            ))
        }
        return out.values.sortedByDescending { it.eventTime }
    }

    /**
     * 用网页登录态获取官方 IoT 设备列表中的 product_key（帝视 GodSees 会话的 productId）。
     * 流程：jws(Q,T) → /v1/app/login 换 sid → jws(Q,T,sid) + 公共签名 → /v1/iot/device/list。
     * 返回 device_name(sn) → product_key。
     */
    suspend fun getIotProductKeys(session: Session): Map<String, String> = withContext(Dispatchers.IO) {
        if (session.q.isBlank() || session.t.isBlank()) {
            throw ReplayException(452, "缺少 360 登录凭据，请重新登录")
        }
        val sid = iotSid(session)
        if (sid.isBlank()) throw ReplayException(100003, "换取登录态失败（sid 为空）")
        val (pts, pno) = freshTsNo()
        val url = "$BASE_URL/v1/iot/device/list?bind_type=0&${commonParams(pts, pno)}"
        val obj = executeJson(Request.Builder().url(url).jws(session, sid).build(), "设备列表接口")
        val devices = (obj["data"] as? JsonObject)?.get("devices") as? JsonArray
            ?: return@withContext emptyMap()
        val map = LinkedHashMap<String, String>()
        for (el in devices) {
            val d = el as? JsonObject ?: continue
            val sn = d.str("device_name") ?: continue
            val pk = d.str("product_key") ?: continue
            map[sn] = pk
        }
        map
    }

    // ====================== 设备设置（TSL 属性 / 设备信息 / 分组） ======================

    /** sid 被服务端判定失效（账号互踢/过期）时清缓存并用新 sid 重试一次。 */
    private inline fun <T> withSidRetry(session: Session, block: () -> T): T {
        return try {
            block()
        } catch (e: ReplayException) {
            if (e.code in setOf(100003, 102003, 102004, 101997, 101998, 101999, 102000, 102001)) {
                sidCache.remove(session.q + "|" + session.t)
                block()
            } else {
                throw e
            }
        }
    }

    /** 带 jws 认证的 IoT GET 请求，返回解析后的 JSON 根对象。 */
    private fun iotGet(session: Session, path: String, query: String = ""): JsonObject = withSidRetry(session) {
        iotGetOnce(session, path, query)
    }

    private fun iotGetOnce(session: Session, path: String, query: String): JsonObject {
        val sid = iotSid(session)
        if (sid.isBlank()) throw ReplayException(100003, "换取登录态失败（sid 为空）")
        val (pts, pno) = freshTsNo()
        val url = buildString {
            append(BASE_URL).append(path).append('?').append(commonParams(pts, pno))
            if (query.isNotBlank()) append('&').append(query)
        }
        return executeJson(Request.Builder().url(url).jws(session, sid).build(), "接口")
    }

    /** 带 jws 认证的 IoT POST form 请求，返回解析后的 JSON 根对象。 */
    private fun iotPostForm(session: Session, path: String, form: String): JsonObject = withSidRetry(session) {
        iotPostFormOnce(session, path, form)
    }

    private fun iotPostFormOnce(session: Session, path: String, form: String): JsonObject {
        val sid = iotSid(session)
        if (sid.isBlank()) throw ReplayException(100003, "换取登录态失败（sid 为空）")
        val (pts, pno) = freshTsNo()
        val url = "$BASE_URL$path?${commonParams(pts, pno)}"
        val request = Request.Builder().url(url)
            .post(form.toRequestBody(formMediaType))
            .jws(session, sid, form = true)
            .build()
        return executeJson(request, "接口", dataError("设备操作失败"))
    }

    /** 读取设备物模型属性（get_property）：返回 identifier → JsonElement。 */
    suspend fun getIotProperty(session: Session, productKey: String, deviceName: String): JsonObject =
        withContext(Dispatchers.IO) {
            val obj = iotGet(
                session, "/v1/iot/device/get_property",
                "product_key=${enc(productKey)}&device_name=${enc(deviceName)}",
            )
            val resultStr = (obj["data"] as? JsonObject)?.str("result").orEmpty()
            runCatching { json.parseToJsonElement(resultStr) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
        }

    /**
     * 写入设备物模型属性（set_property）。
     * itemsJson 为 JSON 对象字符串，例如 {"Switch":false,"TimeOff":"{\"StartTime\":\"22:00\",...}"}。
     */
    suspend fun setIotProperty(
        session: Session,
        productKey: String,
        deviceName: String,
        itemsJson: String,
    ): String = withContext(Dispatchers.IO) {
        val obj = iotPostForm(
            session, "/v1/iot/device/set_property",
            "product_key=${enc(productKey)}&device_name=${enc(deviceName)}&items=${enc(itemsJson)}",
        )
        (obj["data"] as? JsonObject)?.str("result").orEmpty()
    }

    /** 设备基础信息（get_info）：设备名称/产品名/型号/固件版本/角色等。 */
    suspend fun getIotDeviceInfo(session: Session, productKey: String, deviceName: String): JsonObject =
        withContext(Dispatchers.IO) {
            val obj = iotGet(
                session, "/v1/iot/device/get_info",
                "product_key=${enc(productKey)}&device_name=${enc(deviceName)}",
            )
            obj["data"] as? JsonObject ?: JsonObject(emptyMap())
        }

    /** 账号下全部分组（get_group_list）。 */
    suspend fun getIotGroupList(session: Session): JsonArray = withContext(Dispatchers.IO) {
        val obj = iotGet(session, "/v1/iot/group/get_group_list")
        ((obj["data"] as? JsonObject)?.get("list") as? JsonArray) ?: JsonArray(emptyList())
    }

    /** 设备当前所属分组（get_device_groups）。 */
    suspend fun getIotDeviceGroups(session: Session, productKey: String, deviceName: String): JsonArray =
        withContext(Dispatchers.IO) {
            val obj = iotGet(
                session, "/v1/iot/group/get_device_groups",
                "product_key=${enc(productKey)}&device_name=${enc(deviceName)}",
            )
            ((obj["data"] as? JsonObject)?.get("list") as? JsonArray) ?: JsonArray(emptyList())
        }

    /** 把设备移动到新分组：先从旧分组移除（若已知），再加入新分组。 */
    suspend fun moveIotDeviceGroup(
        session: Session,
        productKey: String,
        deviceName: String,
        fromGroupId: String?,
        toGroupId: String,
    ) = withContext(Dispatchers.IO) {
        val devices = "[{\"device_name\":\"${deviceName.replace("\"", "")}\",\"product_key\":\"${productKey.replace("\"", "")}\"}]"
        if (!fromGroupId.isNullOrBlank() && fromGroupId != toGroupId) {
            runCatching {
                iotPostForm(
                    session, "/v1/iot/group/del_device",
                    "product_key=${enc(productKey)}&group_id=${enc(fromGroupId)}&devices=${enc(devices)}",
                )
            }
        }
        iotPostForm(
            session, "/v1/iot/group/add_device",
            "product_key=${enc(productKey)}&group_id=${enc(toGroupId)}&devices=${enc(devices)}",
        )
        Unit
    }

    /** 新建分组，返回 group_id。 */
    suspend fun createIotGroup(session: Session, name: String): String = withContext(Dispatchers.IO) {
        val obj = iotPostForm(session, "/v1/iot/group/create_group", "group_name=${enc(name)}")
        (obj["data"] as? JsonObject)?.let { d ->
            (d["group_id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        }.orEmpty()
    }

    private fun parseTime(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val t = raw.trim()
        t.toLongOrNull()?.let { v ->
            return when {
                v <= 0 -> null
                v < 100_000_000_000L -> v * 1000
                else -> v
            }
        }
        for (p in listOf("yyyy-MM-dd HH:mm:ss", "yyyy/MM/dd HH:mm:ss", "yyyyMMddHHmmss")) {
            runCatching { SimpleDateFormat(p, Locale.CHINA).parse(t)?.time }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun walk(element: JsonElement, visit: (JsonObject) -> Unit) {
        when (element) {
            is JsonObject -> { visit(element); element.values.forEach { walk(it, visit) } }
            is JsonArray -> element.forEach { walk(it, visit) }
            else -> Unit
        }
    }

    private fun strField(obj: JsonObject, vararg keys: String): String? {
        for (k in keys) {
            val p = obj[k] as? JsonPrimitive ?: continue
            val s = p.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            return s
        }
        return null
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.toIntOrNull()
}
