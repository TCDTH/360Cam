package com.clearcam.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 摄像机设备（由官方 myList 的 window.__ipcs_data 解析而来）。 */
@Serializable
data class CameraDevice(
    @SerialName("sn") val serial: String,
    val name: String,
    @SerialName("device_name") val deviceName: String? = null,
    @SerialName("model") val model: String? = null,
    @SerialName("online") val online: Boolean = false,
    @SerialName("cover_url") val coverUrl: String? = null,
    @SerialName("firmware_version") val firmwareVersion: String? = null,
    @SerialName("support") val support: String? = null,
) {
    val displayName: String get() = deviceName?.takeIf { it.isNotBlank() } ?: name
}

/** 云端录像/事件片段（由 my.jia.360.cn event/getListBySn 解析而来）。 */
data class CloudEvent(
    val title: String = "",
    val videoUrl: String = "",
    val thumbUrl: String = "",
    val eventTime: Long = 0L,
    val durationSec: Int = 0,
) {
    val typeLabel: String get() = title.ifBlank { "云录像" }
}

/** 从官方登录页 WebView 中提取的会话 Cookie。 */
data class Session(
    val q: String = "",
    val t: String = "",
    val jiaWebSid: String = "",
    val rawCookie: String = "",
    val loginTime: Long = 0L,
) {
    /** 账号密码登录只拿得到 Q/T/sid，不一定有 jia_web_sid，因此以 Q/T 为准。 */
    val isLoggedIn: Boolean
        get() = q.isNotBlank() || t.isNotBlank()

    val cookieHeader: String
        get() = listOfNotNull(
            q.takeIf { it.isNotBlank() }?.let { "Q=$it" },
            t.takeIf { it.isNotBlank() }?.let { "T=$it" },
            jiaWebSid.takeIf { it.isNotBlank() }?.let { "jia_web_sid=$it" },
        ).joinToString("; ")
}

/** 应用内持久化配置。 */
data class AppConfig(
    /** DataStore 是否已完成首次读取（避免冷启动时误闪登录页）。 */
    val loaded: Boolean = false,
    val eyeCare: Boolean = false,
    val session: Session = Session(),
    val capturedDeviceJson: String = "",
)

/** 页面统一的加载状态。 */
sealed interface UiState<out T> {
    data object Idle : UiState<Nothing>
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}
