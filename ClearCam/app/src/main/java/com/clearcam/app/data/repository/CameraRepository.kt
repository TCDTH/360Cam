package com.clearcam.app.data.repository

import com.clearcam.app.data.api.IotInvokeResult
import com.clearcam.app.data.api.ReplayApi
import com.clearcam.app.data.capture.CaptureStore
import com.clearcam.app.data.capture.WebCookieStore
import com.clearcam.app.data.capture.WebReplayClient
import com.clearcam.app.data.model.AppConfig
import com.clearcam.app.data.model.CameraDevice
import com.clearcam.app.data.model.CloudEvent
import com.clearcam.app.data.model.Session
import com.clearcam.app.data.sdcard.CardRecordApi
import com.clearcam.app.data.sdcard.CardRecordTarget
import com.clearcam.app.data.store.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * 仓储层：目前只保留「登录 → 设备列表 → 直播」主链路，全部走 360 官方个人账号接口：
 *  - 网页版 my.jia.360.cn：设备列表(myList)、直播(playV2)
 *  - 视频流由 QhwwPlayer（WebView）解密播放
 */
class CameraRepository(
    private val settings: SettingsStore,
    val capture: CaptureStore = CaptureStore(),
    private val replay: WebReplayClient = WebReplayClient(),
    private val replayApi: ReplayApi = ReplayApi(),
    private val cardRecordApi: CardRecordApi = CardRecordApi(),
) {
    val configFlow: Flow<AppConfig> = settings.configFlow

    suspend fun saveSession(session: Session) = settings.saveSession(session)
    suspend fun setEyeCare(enabled: Boolean) = settings.setEyeCare(enabled)

    /** 退出登录：清空本地会话，同时清空 WebView 本地 Cookie（防止重启后又被 Cookie 自动恢复）。 */
    suspend fun signOut() {
        settings.signOut()
        WebCookieStore.clear()
    }

    /** 收到一条 WebView 捕获的响应，缓存起来供设备列表解析。 */
    fun onCaptured(url: String, body: String) = capture.capture(url, body)

    /** 原生层观察到的请求 URL（不依赖响应体捕获）。 */
    fun onRequestUrl(url: String) = capture.recordRequest(url)

    suspend fun persistCapturedDevices() {
        val devices = capture.parseDevices()
        if (devices.isNotEmpty()) settings.saveCapturedDevices(CaptureStore.encodeDevices(devices))
    }

    private fun cookieOf(session: Session): String =
        session.rawCookie.ifBlank { session.cookieHeader }

    private fun isUsableListHtml(html: String?): Boolean =
        !html.isNullOrBlank() &&
            (html.contains("__ipcs_data") || html.contains("sn", ignoreCase = true) || html.contains("在线"))

    suspend fun getDevices(config: AppConfig): Result<List<CameraDevice>> {
        // 主路径：带已保存的登录 Cookie 直接拉官方“我的摄像机”页面，从 window.__ipcs_data 解析真实设备。
        val savedCookie = cookieOf(config.session)
        var html = if (savedCookie.isNotBlank()) {
            replay.fetch(WebReplayClient.MY_LIST_URL, savedCookie, WebReplayClient.DESKTOP_UA)
        } else null
        // 首次未拿到设备页时，用 WebView 本地最新 Cookie 再试一次，并同步保存（Cookie 可能已轮换/补全）
        if (!isUsableListHtml(html)) {
            val fresh = WebCookieStore.readSession()
            if (fresh != null && fresh.isLoggedIn) {
                val freshCookie = cookieOf(fresh)
                if (freshCookie.isNotBlank() && freshCookie != savedCookie) {
                    val retryHtml = replay.fetch(WebReplayClient.MY_LIST_URL, freshCookie, WebReplayClient.DESKTOP_UA)
                    if (isUsableListHtml(retryHtml)) {
                        html = retryHtml
                        settings.saveSession(
                            fresh.copy(
                                loginTime = config.session.loginTime.takeIf { config.session.isLoggedIn && it > 0 }
                                    ?: fresh.loginTime,
                            ),
                        )
                    }
                }
            }
        }
        if (html != null && isUsableListHtml(html)) {
            capture.capture(WebReplayClient.MY_LIST_URL, html)
        }
        // 兜底：恢复上次成功解析并持久化的设备缓存
        if (config.capturedDeviceJson.isNotBlank()) capture.seedFromCache(config.capturedDeviceJson)
        val devices = capture.parseDevices()
        return if (devices.isNotEmpty()) {
            Result.success(devices)
        } else {
            Result.failure(
                IllegalStateException(
                    "未能读取到设备。可能是 360 登录状态已失效，或账号下尚未绑定摄像机；请重试或点「重新登录」。"
                )
            )
        }
    }

    /** 统一的 Result 包装：取最新会话后执行一次官方接口调用，异常转为 failure。 */
    private suspend inline fun <T> apiCall(config: AppConfig, block: (Session) -> T): Result<T> = try {
        Result.success(block(freshSession(config)))
    } catch (e: Exception) {
        Result.failure(e)
    }

    /** 拉取某设备某天（yyyyMMdd）的录像事件列表。复用网页登录 Q/T，走小程序同款签名链路。 */
    suspend fun getPlaybackEvents(config: AppConfig, device: CameraDevice, date: String): Result<List<CloudEvent>> =
        apiCall(config) { replayApi.parseEvents(replayApi.getPlaybackEvents(it, device.serial, date)) }

    /**
     * 把录像的 sign= 地址换成可直接播放的 AWS4 预签名地址。
     * message/list 里的地址直接播会 403，必须先过 v1/oss/get_play_url。
     */
    suspend fun resolveReplayUrl(config: AppConfig, device: CameraDevice, rawUrl: String): Result<String> =
        apiCall(config) { replayApi.resolvePlayUrl(it, device.serial, rawUrl) }

    /**
     * 自动准备在线卡录像目标：登录态 → getIpcList 取 p2p 密钥（playKey/ukey）
     * → IoT 设备列表取 product_key（productId）。全部自动完成，无需用户配置任何 SDK 参数。
     */
    suspend fun prepareCardRecord(config: AppConfig, serial: String): Result<CardRecordTarget> {
        return try {
            val session = freshSession(config)
            val infos = cardRecordApi.fetchIpcList(session).getOrElse { e ->
                return Result.failure(IllegalStateException(e.message ?: "获取卡录像设备信息失败"))
            }
            val info = infos.firstOrNull { it.sn == serial }
                ?: return Result.failure(IllegalStateException("账号设备中未找到 $serial 的卡录像信息，请确认设备已绑定且在线"))
            if (info.playKey.isBlank() || info.ukey.isBlank()) {
                return Result.failure(IllegalStateException("设备未返回卡录像密钥（playKey/ukey 为空），请确认摄像机在线且支持存储卡录像"))
            }
            val productKeys = replayApi.getIotProductKeys(session)
            val productId = productKeys[serial].orEmpty()
            if (productId.isBlank()) {
                return Result.failure(IllegalStateException("未获取到设备产品标识 product_key，请稍后重试"))
            }
            Result.success(
                CardRecordTarget(
                    sn = info.sn,
                    productId = productId,
                    playKey = info.playKey,
                    ukey = info.ukey,
                    title = info.title,
                    model = info.model,
                    playCookie = cardRecordApi.buildCookie(session),
                ),
            )
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.message ?: "准备卡录像失败"))
        }
    }

    /** 取最新会话：WebView 可能已轮换 Cookie，优先用刚落盘的那份。 */
    private suspend fun freshSession(config: AppConfig): Session {
        var session = config.session
        val fresh = WebCookieStore.readSession()
        if (fresh != null && fresh.isLoggedIn && (session.q != fresh.q || session.t != fresh.t)) {
            session = fresh.copy(
                loginTime = session.loginTime.takeIf { session.isLoggedIn && it > 0 } ?: fresh.loginTime,
            )
            settings.saveSession(session)
        }
        return session
    }

    /** 取某设备的 IoT product_key（云台等物模型服务调用需要）。 */
    suspend fun getIotProductKey(config: AppConfig, serial: String): Result<String> =
        apiCall(config) { replayApi.getIotProductKeys(it)[serial].orEmpty() }

    /** 调用设备物模型服务（云台控制 / 云台校准 / 收藏点），identifier 与 inputJson 由 PtzApi 构造。 */
    suspend fun invokeIotService(
        config: AppConfig,
        serial: String,
        productKey: String,
        identifier: String,
        inputJson: String,
        async: Boolean,
    ): Result<IotInvokeResult> = apiCall(config) {
        replayApi.invokeIotService(it, productKey, serial, identifier, inputJson, async = async)
    }

    /** 读取设备物模型属性（设备设置页用）。 */
    suspend fun getIotProperty(config: AppConfig, serial: String, productKey: String): Result<JsonObject> =
        apiCall(config) { replayApi.getIotProperty(it, productKey, serial) }

    /** 写入设备物模型属性（itemsJson 为属性名→值的 JSON 对象）。 */
    suspend fun setIotProperty(
        config: AppConfig,
        serial: String,
        productKey: String,
        itemsJson: String,
    ): Result<String> = apiCall(config) { replayApi.setIotProperty(it, productKey, serial, itemsJson) }

    /** 设备基础信息（名称/型号/固件版本）。 */
    suspend fun getIotDeviceInfo(config: AppConfig, serial: String, productKey: String): Result<JsonObject> =
        apiCall(config) { replayApi.getIotDeviceInfo(it, productKey, serial) }

    /** 账号下全部分组。 */
    suspend fun getIotGroupList(config: AppConfig): Result<JsonArray> =
        apiCall(config) { replayApi.getIotGroupList(it) }

    /** 设备所属分组。 */
    suspend fun getIotDeviceGroups(config: AppConfig, serial: String, productKey: String): Result<JsonArray> =
        apiCall(config) { replayApi.getIotDeviceGroups(it, productKey, serial) }

    /** 移动设备到新分组。 */
    suspend fun moveIotDeviceGroup(
        config: AppConfig,
        serial: String,
        productKey: String,
        fromGroupId: String?,
        toGroupId: String,
    ): Result<Unit> = apiCall(config) {
        replayApi.moveIotDeviceGroup(it, productKey, serial, fromGroupId, toGroupId)
    }

    /** 新建分组。 */
    suspend fun createIotGroup(config: AppConfig, name: String): Result<String> =
        apiCall(config) { replayApi.createIotGroup(it, name) }
}
