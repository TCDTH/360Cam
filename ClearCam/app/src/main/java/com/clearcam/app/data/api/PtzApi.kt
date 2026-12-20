package com.clearcam.app.data.api

import android.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * 云台物模型（TSL）协议封装 —— 对齐官方 3.1.6 的 PTZ 控制链路。
 *
 * 官方通过 app.home.360.cn 的 /v1/iot/device/invoke_service[_async] 下发以下服务：
 *  - PTZActionControlV2：Action 0=持续转动(4Hz 脉冲，停止需发 Action=2) 1=单步转动 2=停止；
 *    Direction 0=上 1=右上 2=右 3=右下 4=下 5=左下 6=左 7=左上；MsgID 为毫秒时间戳，SID 为会话 ID。
 *  - PtzCalibration：云台校准（复位）。
 *  - PtzMemoryPointsGet / PtzMemoryPointAdd / PtzMemoryPointGoto / PtzMemoryPointDelete：
 *    设备端收藏点（最多 6 个，名称 UTF-8 + Base64）。
 */
object PtzApi {
    const val SVC_ACTION = "PTZActionControlV2"
    const val SVC_CALIBRATION = "PtzCalibration"
    const val SVC_FAVORITES_GET = "PtzMemoryPointsGet"
    const val SVC_FAVORITE_ADD = "PtzMemoryPointAdd"
    const val SVC_FAVORITE_GOTO = "PtzMemoryPointGoto"
    const val SVC_FAVORITE_DELETE = "PtzMemoryPointDelete"

    const val ACTION_CONTINUOUS = 0
    const val ACTION_STEP = 1
    const val ACTION_STOP = 2

    data class FavoritePoint(val id: String, val name: String)

    fun actionInput(direction: Int, action: Int, sid: String, msgId: Long): String =
        buildJsonObject {
            put("SID", sid)
            put("Action", action.toString())
            put("Direction", direction.toString())
            put("MsgID", msgId.toString())
        }.toString()

    fun nameInput(name: String): String = buildJsonObject {
        put("name", encodeName(name))
    }.toString()

    fun idInput(id: String): String = buildJsonObject {
        put("id", id)
    }.toString()

    /** 收藏点名称：UTF-8 + Base64（官方协议要求，最长 32 字节）。 */
    fun encodeName(name: String): String =
        Base64.encodeToString(name.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    fun decodeName(raw: String): String = runCatching {
        String(Base64.decode(raw.trim(), Base64.DEFAULT), Charsets.UTF_8).trim()
    }.getOrElse { raw.trim() }

    /** 解析 PtzMemoryPointsGet 返回的 Data：{"data":[{"id":13,"name":"MA=="}]}（空时为 {"errorCode":0}）。 */
    fun parseFavorites(dataJson: String?): List<FavoritePoint> {
        if (dataJson.isNullOrBlank()) return emptyList()
        val root = runCatching { Json.parseToJsonElement(dataJson) as? JsonObject }.getOrNull()
            ?: return emptyList()
        val arr = root["data"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = (o["id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (id.isEmpty()) return@mapNotNull null
            val nameRaw = (o["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            FavoritePoint(id, decodeName(nameRaw))
        }
    }

}
