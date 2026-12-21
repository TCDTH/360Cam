package com.clearcam.app.data.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.util.Locale

/**
 * 设备设置（TSL 物模型属性 / 设备信息 / 分组）协议封装。
 *
 * 官方 Flutter 端设备设置页通过以下接口读写设备属性：
 *  - GET  /v1/iot/device/get_property?product_key=&device_name=  → data.result 为 JSON 字符串（属性名→值）
 *  - POST /v1/iot/device/set_property  form: product_key / device_name / items（JSON 对象，属性名→值）
 *  - GET  /v1/iot/device/get_info?product_key=&device_name=      → 设备名称/型号/固件版本/角色
 *  - GET  /v1/iot/group/get_group_list                            → 账号下全部分组
 *  - GET  /v1/iot/group/get_device_groups?product_key=&device_name= → 设备所属分组
 *  - POST /v1/iot/group/del_device / add_device  form: product_key / group_id / devices（JSON 数组）
 */
object DeviceSettingsApi {
    // ---- 属性 identifier（对齐 get_dsl 物模型 Attributes） ----
    const val P_SWITCH = "Switch"
    const val P_TIME_OFF = "TimeOff"
    const val P_PTZ_CRUISE_SWITCH = "PtzCruiseSwitch"
    const val P_DETECTION_SWITCH = "DetectionSwitch"
    const val P_DETECT_TIMER = "DetecTimerSetting"
    const val P_DETECT_SENSITIVITY = "DetectSensitivity"
    const val P_CRY_SWITCH = "CryDetectSwitch"
    const val P_DECIBEL_SWITCH = "DecibelDetectSwitch"
    const val P_IMAGE_FLIP = "ImageFlip"
    const val P_VOLUME = "DeviceVolume"
    const val P_VOICE_ONLINE = "IpcVoiceOnline"
    const val P_VOICE_OFFLINE = "IpcVoiceOffline"
    const val P_VOICE_WATCH = "IpcVoiceWatch"
    const val P_VOICE_UPGRADE = "IpcVoiceUpgrade"
    const val P_SD_STORAGE = "SdStorage"
    const val P_SD_FORMAT_STATE = "SdFormatState"
    const val P_NIGHTVISION = "Nightvision"
    const val P_CLARITY_MODE = "ClarityMode"
    const val P_MUTE_RECORD = "IpcMuteRecord"
    const val P_HUMAN_OUTLINE = "HumanOutline"

    // ---- 可选属性：部分固件不上报这些属性，仅当 get_property 返回了对应字段时才展示入口 ----
    const val P_PING_IP_OFF = "PingIPOffSwitch"
    const val P_PHONE_MAC_LIST = "PhoneMacInfoList"
    const val P_WDR_SWITCH = "IpcWDRSwitch"
    const val P_HUMANOID_FILTER = "HumanoidFilter"
    const val P_FACE_RECON = "AiFaceReconSwitch"
    const val P_PTZ_TRACKING = "PtzMotionTracking"
    const val P_DECIBEL_TRACKING = "DecibelMotionTracking"
    const val P_CRY_SENSITIVITY = "CryDetectSensitivity"

    // ---- 物模型服务 ----
    const val SVC_CRUISE = "PtzCruise"
    const val SVC_CRUISE_STOP = "PtzCruiseStop"
    const val SVC_SD_FORMAT = "SdFormat"

    /** 默认定时休眠时段（官方默认 22:00-07:00 周一至周五）。 */
    val DEFAULT_SLEEP = TimeRangeSetting("22:00", "07:00", setOf(1, 2, 3, 4, 5), enable = false)

    /** 定时设置（定时休眠 TimeOff / 智能看护时间段 DetecTimerSetting）。Repeat 为 1=周一 … 7=周日。 */
    data class TimeRangeSetting(
        val start: String,
        val end: String,
        val repeat: Set<Int>,
        val enable: Boolean = false,
    )

    /** 账号下的设备分组。 */
    data class IotGroup(val id: String, val name: String, val count: Int = 0)

    fun parseTimeOff(raw: String?): TimeRangeSetting? = parseTimeRange(raw, withEnable = true)

    fun parseTimer(raw: String?): TimeRangeSetting? = parseTimeRange(raw, withEnable = false)

    private fun parseTimeRange(raw: String?, withEnable: Boolean): TimeRangeSetting? {
        if (raw.isNullOrBlank()) return null
        val o = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        val start = (o[P_TIME_START] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val end = (o[P_TIME_END] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val repeat = (o[P_REPEAT] as? JsonPrimitive)?.contentOrNull.orEmpty()
            .split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 1..7 }
            .toSet()
        val enable = if (withEnable) {
            (o["Enable"] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() } ?: false
        } else {
            false
        }
        return TimeRangeSetting(
            start = start.ifBlank { "22:00" },
            end = end.ifBlank { "07:00" },
            repeat = repeat.ifEmpty { setOf(1, 2, 3, 4, 5) },
            enable = enable,
        )
    }

    fun buildTimeOff(s: TimeRangeSetting): String = buildJsonObject {
        put("StartTime", s.start)
        put("EndTime", s.end)
        put("Repeat", s.repeat.sorted().joinToString(","))
        put("Enable", s.enable)
    }.toString()

    fun buildTimer(s: TimeRangeSetting): String = buildJsonObject {
        put("StartTime", s.start)
        put("EndTime", s.end)
        put("Repeat", s.repeat.sorted().joinToString(","))
    }.toString()

    /** 周几单字名：1→周一 … 7→周日。 */
    fun weekdayName(n: Int): String {
        val names = "一二三四五六日"
        return if (n in 1..7) "周${names[n - 1]}" else ""
    }

    /** 重复日期摘要：每天 / 周一至周五 / 周一、周三。 */
    fun repeatSummary(repeat: Set<Int>): String {
        val days = repeat.filter { it in 1..7 }.sorted()
        return when {
            days.isEmpty() -> "未选择"
            days.size == 7 -> "每天"
            days == listOf(1, 2, 3, 4, 5) -> "周一至周五"
            days == listOf(6, 7) -> "周六、周日"
            else -> days.joinToString("、") { weekdayName(it) }
        }
    }

    /** 智能看护时间段摘要：官方只显示起止时间（00:00-24:00）。 */
    fun timeRangeSummary(s: TimeRangeSetting): String = "${s.start}-${s.end}"

    /** 定时休眠时间段摘要（官方两行：22:00-07:00 / 周一至周五）。 */
    fun sleepSummary(s: TimeRangeSetting): String =
        "${s.start}-${s.end}\n${repeatSummary(s.repeat)}"

    fun parseGroups(arr: JsonArray?): List<IotGroup> {
        if (arr == null) return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = (o["group_id"] as? JsonPrimitive)?.contentOrNull
                ?: return@mapNotNull null
            val name = (o["group_name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val count = (o["device_count"] as? JsonPrimitive)?.intOrNull ?: 0
            IotGroup(id, name, count)
        }
    }

    /** 解析 PhoneMacInfoList：[{"ip":"","mac":"aa:bb:cc:dd:ee:ff","phone_mode":"","qid":""}]。 */
    fun parsePhoneMacList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { el ->
            ((el as? JsonObject)?.get("mac") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    /** 构造 PhoneMacInfoList（最多 5 个）。 */
    fun buildPhoneMacList(macs: List<String>): String = JsonArray(
        macs.take(5).map { mac ->
            buildJsonObject {
                put("ip", "")
                put("mac", mac)
                put("phone_mode", "")
                put("qid", "")
            }
        },
    ).toString()

    /** 解析 SdStorage："总容量,已使用,剩余"（字节），缺省返回 0,0,0。 */
    fun parseSdStorage(raw: String?): Triple<Long, Long, Long> {
        val parts = raw.orEmpty().split(',').map { it.trim().toLongOrNull() ?: 0L }
        return Triple(parts.getOrElse(0) { 0L }, parts.getOrElse(1) { 0L }, parts.getOrElse(2) { 0L })
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0.0B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = bytes.toDouble()
        var i = 0
        while (v >= 1024.0 && i < units.lastIndex) {
            v /= 1024.0
            i++
        }
        return String.format(Locale.US, "%.1f%s", v, units[i])
    }

    const val P_TIME_START = "StartTime"
    const val P_TIME_END = "EndTime"
    const val P_REPEAT = "Repeat"

    fun boolValue(v: Boolean): JsonElement = JsonPrimitive(v)
    fun intValue(v: Int): JsonElement = JsonPrimitive(v)
    fun strValue(v: String): JsonElement = JsonPrimitive(v)
}

/** 属性读取助手：缺失字段按默认值处理。 */
fun JsonObject.boolProp(key: String, default: Boolean = false): Boolean =
    (this[key] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() } ?: default

fun JsonObject.intProp(key: String, default: Int = 0): Int =
    (this[key] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() } ?: default

fun JsonObject.strProp(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull
