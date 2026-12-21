package com.clearcam.app.data.capture

import com.clearcam.app.data.model.CameraDevice
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 运行时网络捕获仓库。
 *
 * WebView 登录期间，官方网页自己发出的请求响应被 JS 钩子回传到这里。
 * 360 设备列表接口的确切路径与字段结构官方未公开，因此采用启发式解析：
 * 遍历任意 JSON，找出含 SN / 设备名等特征字段的对象，还原成 [CameraDevice]。
 * 这样无论官方接口路径怎么变，只要响应里带这些字段就能识别。
 *
 * 捕获内容同时保留原文快照，便于真机调试时导出、反馈并精确定制解析规则。
 */
class CaptureStore(private val maxEntries: Int = 200) {

    companion object {
        /** 把解析出的设备编码成最小 JSON 快照，用于持久化恢复。 */
        fun encodeDevices(devices: List<CameraDevice>): String = buildString {
            append('[')
            devices.forEachIndexed { index, d ->
                if (index > 0) append(',')
                append("{\"sn\":\"").append(escape(d.serial))
                append("\",\"name\":\"").append(escape(d.displayName))
                append("\",\"model\":\"").append(escape(d.model ?: ""))
                append("\",\"online\":").append(if (d.online) 1 else 0)
                append(",\"cover_url\":\"").append(escape(d.coverUrl ?: ""))
                append("\",\"support\":\"").append(escape(d.support ?: ""))
                append("\"}")
            }
            append(']')
        }

        private fun escape(s: String): String = s
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
    }

    data class Entry(val url: String, val body: String)

    private val entries = ArrayDeque<Entry>()
    /** 从请求 URL 的 sn= 参数中提取到的真实设备 SN（去重、保序）。 */
    private val snFromUrls = LinkedHashSet<String>()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // HTML 解析热路径的正则全部预编译一次，避免每次解析重复构造。
    private val linkSnRegex = Regex("""(?:sn|serial|deviceSn)[=:]\s*["']?([0-9]{3,4}[A-Z][0-9A-Z]{8,16})""", RegexOption.IGNORE_CASE)
    private val nameByClassRegex = Regex("""class\s*=\s*["'][^"']*(?:name|title|alias|device)[^"']*["'][^>]*>\s*([^<>{}\s][^<]{0,30})<""", RegexOption.IGNORE_CASE)
    private val attrNameRegex = Regex("""(?:data-name|title|alt|name)\s*=\s*["']([^"']{1,40})["']""", RegexOption.IGNORE_CASE)
    private val tagNameRegex = Regex("""class\s*=\s*["'][^"']*(?:name|title|alias)[^"']*["'][^>]*>\s*([^<]{1,40})<""", RegexOption.IGNORE_CASE)
    private val imgSrcRegex = Regex("""<img[^>]+src\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val offlineMarkRegex = Regex("""(?:不在线|离线)""")
    private val snPatternRegex = Regex("""\b[0-9]{3,4}[A-Z][0-9A-Z]{8,16}\b""")
    private val nearAttrRegex = Regex("""(?:data-name|data-title|data-device-name|data-alias|title|alt|name)\s*=\s*["']([^"']{1,40})["']""", RegexOption.IGNORE_CASE)
    private val nearClassRegex = Regex("""class\s*=\s*["'][^"']*(?:name|title|alias|remark)[^"']*["'][^>]*>\s*([^<>{}\s][^<]{0,30})<""", RegexOption.IGNORE_CASE)
    private val nearLabelRegex = Regex("""(?:名称|备注|别名)\s*[:：]\s*([^\s<>"]{1,30})""")
    private val urlSnRegex = Regex("""[?&]sn=([A-Za-z0-9]{6,})""", RegexOption.IGNORE_CASE)

    /**
     * 从任意文本中提取 JSON 主体，兼容 JSONP（如 cb({...}) / jQuery123({...})）。
     * 返回 null 表示文本里找不到以 { 或 [ 开头的结构。
     */
    private fun extractJson(raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        // HTML 页面原文保留（设备数据可能内嵌其中）
        if (t.contains("<") && (t.contains("<html", true) || t.contains("<!doctype", true) ||
                t.contains("window.") || t.contains("__INITIAL") || t.contains("__NEXT_DATA__"))) {
            return t
        }
        if (t[0] == '{' || t[0] == '[') return t
        // JSONP / 变量赋值：找第一个 { 或 [，截到最后一个匹配符号
        val firstObj = t.indexOf('{')
        val firstArr = t.indexOf('[')
        val start = when {
            firstObj < 0 -> firstArr
            firstArr < 0 -> firstObj
            else -> minOf(firstObj, firstArr)
        }
        if (start < 0) return null
        val open = t[start]
        val close = if (open == '{') '}' else ']'
        val end = t.lastIndexOf(close)
        if (end <= start) return null
        return t.substring(start, end + 1)
    }

    fun capture(url: String, body: String) {
        if (url.isBlank() || body.isBlank()) return
        val payload = extractJson(body) ?: return
        if (payload.length < 2) return
        // 记录请求 URL（响应体捕获成功也顺带登记）
        recordRequest(url)
        synchronized(this) {
            // 同一 URL 只保留最新响应，避免重复刷屏
            entries.removeAll { it.url == url }
            entries.add(Entry(url, payload))
            if (entries.size > maxEntries) entries.removeFirst()
        }
    }

    /** 原生层记录一条请求 URL：只关心其中的 sn= 参数，用于兜底发现设备。 */
    fun recordRequest(url: String) {
        if (url.isBlank()) return
        val sn = urlSnRegex.find(url)?.groupValues?.getOrNull(1)
        if (!sn.isNullOrBlank() && sn.any { it.isLetter() } && sn.length in 8..40) {
            synchronized(this) { snFromUrls.add(sn) }
        }
    }

    /** 恢复之前持久化的设备列表 JSON。 */
    fun seedFromCache(cachedJson: String) {
        if (cachedJson.isBlank()) return
        synchronized(this) {
            if (entries.any { it.body == cachedJson }) return
            entries.add(Entry("cache://captured_devices", cachedJson))
        }
    }

    /**
     * 从所有捕获响应中启发式解析设备列表。
     * 识别策略：递归遍历 JSON，凡对象含 sn/serial 之类字段且可推断名称，就视为一台设备。
     */
    fun parseDevices(): List<CameraDevice> {
        val found = LinkedHashMap<String, CameraDevice>()
        val sources = synchronized(this) { entries.map { it.body } }
        val urlSnList = synchronized(this) { snFromUrls.toList() }

        // 最高优先级：官方 myList 页面内嵌的 window.__ipcs_data JSON 数组。
        // 这是官方渲染设备卡片用的真实数据，含标题(title)、型号(model)、封面(thumbnail)，最准确。
        for (raw in sources) {
            parseIpcData(raw).forEach { device ->
                val existing = found[device.serial]
                if (existing == null) {
                    found[device.serial] = device
                } else {
                    // 用真实数据覆盖仅从 URL/SN 兜底得到的占位设备
                    found[device.serial] = existing.copy(
                        name = device.name,
                        deviceName = device.deviceName,
                        model = device.model ?: existing.model,
                        coverUrl = device.coverUrl ?: existing.coverUrl,
                        online = true,
                        support = device.support ?: existing.support,
                    )
                }
            }
        }

        // 再从 JSON / HTML 里启发式解析设备
        for (raw in sources) {
            // HTML 页面：用专门的 DOM 文本解析提取设备
            if (raw.contains("<!doctype", true) || raw.contains("<html", true)) {
                parseHtmlDevices(raw).forEach { found.putIfAbsent(it.serial, it) }
                continue
            }
            val element = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: continue
            walk(element) { obj ->
                val sn = firstString(
                    obj, "sn", "serial", "device_sn", "deviceSn",
                    "deviceSerial", "device_serial", "sn_code", "camera_sn",
                ) ?: return@walk
                if (sn.isBlank() || sn.length < 4) return@walk
                // 排除明显不是摄像机 SN 的值（纯数字短串、布尔文本等）
                if (sn.equals("true", true) || sn.equals("false", true)) return@walk
                val name = firstString(
                    obj, "name", "device_name", "deviceName",
                    "alias", "nickname", "camera_name", "cameraName",
                ) ?: sn
                val online = when (val v = obj["online"] ?: obj["status"] ?: obj["state"]) {
                    is JsonPrimitive -> when (v.content.trim()) {
                        "1", "true", "online", "ONLINE", "2" -> true
                        else -> false
                    }
                    else -> false
                }
                val cover = firstString(
                    obj, "cover_url", "coverUrl", "img_url", "imgUrl",
                    "pic_url", "picUrl", "thumb_url", "thumbnail",
                )
                val model = firstString(obj, "model", "device_model", "deviceModel", "product_name")
                val support = firstString(obj, "support")
                val device = CameraDevice(
                    serial = sn,
                    name = name,
                    deviceName = name,
                    online = online,
                    coverUrl = cover,
                    model = model,
                    support = support,
                )
                found.putIfAbsent(sn, device)
            }
        }

        // 最后：URL 参数里出现的真实 SN 无条件兜底加入。
        // playV2?...&sn=XXX 是官方页面为每台设备生成的播放请求，SN 100% 真实；
        // 即使 HTML/JSON 解析失败，也绝不能漏掉这台设备。已解析到的则补齐名称。
        urlSnList.forEach { sn ->
            var device = found[sn] ?: CameraDevice(serial = sn, name = sn, deviceName = sn, online = true)
            // 关键：官方为这个 SN 生成过 /app/playV2 播放请求，就证明设备在线。
            // HTML 里的“在线/离线”常同时出现在筛选栏，文本启发式极易误判，必须以播放请求为准纠偏。
            if (!device.online) device = device.copy(online = true)
            if (device.name.isBlank() || device.name == sn) {
                findNameNearSn(sources, sn)?.let { device = device.copy(name = it, deviceName = it) }
            }
            found[sn] = device
        }
        return found.values.toList()
    }

    /**
     * 解析官方 myList 页面内嵌的权威设备数据：window.__ipcs_data = [ {...}, ... ];
     * 字段：sn / title(设备名，含 \uXXXX 转义) / model / thumbnail / online 等，
     * kotlinx.serialization 会自动解码 \uXXXX。这是最准确的设备信息来源。
     */
    private fun parseIpcData(raw: String): List<CameraDevice> {
        val marker = "__ipcs_data"
        if (!raw.contains(marker)) return emptyList()
        // 定位赋值号后的 [ ... ] 数组（用括号配对，避免误截断）
        val assign = raw.indexOf(marker)
        val bracket = raw.indexOf('[', assign)
        if (bracket < 0) return emptyList()
        var depth = 0
        var inString = false
        var escaped = false
        var end = -1
        for (i in bracket until raw.length) {
            val c = raw[i]
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
                continue
            }
            when (c) {
                '"' -> inString = true
                '[' -> depth++
                ']' -> {
                    depth--
                    if (depth == 0) { end = i + 1; break }
                }
            }
        }
        if (end < 0) return emptyList()
        val jsonText = raw.substring(bracket, end)
        val arr = runCatching { json.parseToJsonElement(jsonText) }.getOrNull() as? JsonArray
            ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val sn = firstString(obj, "sn", "serial", "device_sn", "deviceSn") ?: return@mapNotNull null
            if (sn.length < 4) return@mapNotNull null
            val title = firstString(obj, "title", "name", "deviceName", "alias", "remark") ?: sn
            val model = firstString(obj, "model", "device_model", "deviceModel", "product_model")
            val cover = firstString(obj, "thumbnail", "cover_url", "coverUrl", "img_url", "pic_url")
            val support = firstString(obj, "support")
            // 注意：__ipcs_data 的 status 字段是设备状态码（0=正常），不是在线态，不能当离线判断；
            // 只有显式 online 字段才作为离线依据，否则按在线处理（真正离线时后续接口/SDK 会报错）。
            val online = when (val v = obj["online"]) {
                is JsonPrimitive -> v.content.trim() !in setOf("0", "false", "offline", "OFFLINE")
                else -> true
            }
            CameraDevice(
                serial = sn,
                name = title,
                deviceName = title,
                model = model,
                coverUrl = cover,
                online = online,
                support = support,
            )
        }
    }

    /**
     * 从 myList HTML 页面提取设备。
     * 360 SN 特征：以数字开头、含大写字母、总长 12-20 的字母数字串（如 3600V0700126336）。
     * 设备名取 SN 附近标签的文本或 title/alt/data-name 属性；封面取附近 img 的 src。
     */
    private fun parseHtmlDevices(html: String): List<CameraDevice> {
        val found = LinkedHashMap<String, CameraDevice>()

        // 第一优先：从 playV2 / 播放链接的 sn= 参数提取。最可靠——
        // 官方页面为每台在线设备生成的播放链接都带 sn，且 SN 精确无歧义。
        linkSnRegex.findAll(html).forEach { m ->
            val sn = m.groupValues[1]
            if (!found.containsKey(sn)) {
                // 在 SN 出现位置附近找中文设备名（卡片的名称文本）
                val from = (m.range.first - 400).coerceAtLeast(0)
                val to = (m.range.last + 400).coerceAtMost(html.length)
                val ctx = html.substring(from, to)
                val name = nameByClassRegex.findAll(ctx).map { it.groupValues[1].trim() }
                    .firstOrNull { it.isNotBlank() && !it.equals(sn, true) && !it.contains("http", true) }
                    ?: sn
                found[sn] = CameraDevice(serial = sn, name = name, deviceName = name, online = true)
            }
        }

        // 第二优先：裸 SN 模式扫描（覆盖没有播放链接、只在 data 属性里出现的情况）
        val matches = snPatternRegex.findAll(html).toList()
        for (m in matches) {
            val sn = m.value
            // 上下文窗口：SN 前后各 600 字符，设备名/封面通常在同一卡片内
            val from = (m.range.first - 600).coerceAtLeast(0)
            val to = (m.range.last + 600).coerceAtMost(html.length)
            val ctx = html.substring(from, to)

            // 设备名：优先 data-name / title / alt 属性，其次标签内文本（正则已在循环外编译）
            // 中文名称兜底：设备卡片里常有独立的中文文本（如“客厅摄像头”），
            // 排除页面通用词（在线/离线/全部/摄像机/名称 等 UI 文案）。
            // 注意：不要用宽泛的中文文本兜底——会误抓导航词（如“收藏”“登录”）。
            // 设备名只认带明确语义的标签/属性，宁可显示 SN，也不要显示错误的名字。
            val name = attrNameRegex.findAll(ctx).map { it.groupValues[1].trim() }
                .firstOrNull { it.isNotBlank() && !it.equals(sn, true) && !it.contains("http", true) }
                ?: tagNameRegex.find(ctx)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
                ?: sn

            // 封面图：附近 img 的 src
            val cover = imgSrcRegex.findAll(ctx).map { it.groupValues[1] }
                .firstOrNull { it.contains("snap", true) || it.contains("cover", true) || it.contains("pic", true) || it.contains("qhimg", true) || it.contains("qhmsg", true) }
                ?: imgSrcRegex.find(ctx)?.groupValues?.getOrNull(1)

            // 在线状态：HTML 顶部“1台在线”和筛选栏的“离线”常同时出现，文本判断不可靠。
            // 默认视为在线；只要 playV2 为该 SN 生成过播放请求，parseDevices 末尾会强制纠正为在线。
            // 只有 SN 紧邻处明确标注“离线/不在线”（如卡片状态区）才判为离线。
            val online = !offlineMarkRegex.containsMatchIn(ctx)

            found.putIfAbsent(
                sn,
                CameraDevice(serial = sn, name = name, deviceName = name, online = online, coverUrl = cover),
            )
        }
        return found.values.toList()
    }

    /**
     * 在捕获的原文里按 SN 位置找设备显示名。
     * 360 myList 的设备卡片结构不固定，这里聚合常见写法：
     * data-name/title/alt 属性、class 含 name/title/alias 的标签文本、以及“名称：xxx”文本。
     */
    private fun findNameNearSn(sources: List<String>, sn: String): String? {
        return sources.firstNotNullOfOrNull { src ->
            var idx = src.indexOf(sn)
            while (idx >= 0) {
                val from = (idx - 600).coerceAtLeast(0)
                val to = (idx + sn.length + 600).coerceAtMost(src.length)
                val ctx = src.substring(from, to)
                val name = (nearAttrRegex.findAll(ctx).map { it.groupValues[1].trim() } +
                    nearClassRegex.findAll(ctx).map { it.groupValues[1].trim() } +
                    nearLabelRegex.findAll(ctx).map { it.groupValues[1].trim() })
                    .firstOrNull { candidate ->
                        candidate.isNotBlank() && candidate != sn &&
                            !candidate.contains("http", true) && candidate.length <= 30 &&
                            !candidate.equals("undefined", true) && !candidate.equals("null", true)
                    }
                if (name != null) return@firstNotNullOfOrNull name
                idx = src.indexOf(sn, idx + 1)
            }
            null
        }
    }

    private fun walk(element: JsonElement, visit: (JsonObject) -> Unit) {
        when (element) {
            is JsonObject -> {
                visit(element)
                element.values.forEach { walk(it, visit) }
            }
            is JsonArray -> element.forEach { walk(it, visit) }
            else -> Unit
        }
    }

    private fun firstString(obj: JsonObject, vararg keys: String): String? {
        for (key in keys) {
            val value = obj[key] as? JsonPrimitive ?: continue
            val text = value.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            if (text != null) return text
        }
        return null
    }
}
