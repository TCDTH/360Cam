package com.clearcam.app.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.provider.Settings
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.clearcam.app.data.api.DeviceSettingsApi
import com.clearcam.app.data.api.IotInvokeResult
import com.clearcam.app.data.api.LoginApi
import com.clearcam.app.data.api.PtzApi
import com.clearcam.app.data.capture.WebCookieStore
import com.clearcam.app.data.model.AppConfig
import com.clearcam.app.data.model.CameraDevice
import com.clearcam.app.data.model.CloudEvent
import com.clearcam.app.data.model.Session
import com.clearcam.app.data.model.UiState
import com.clearcam.app.data.repository.CameraRepository
import com.clearcam.app.data.sdcard.CardRecordTarget
import com.clearcam.app.data.sdcard.GodSeesEngine
import com.clearcam.app.data.store.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** 应用级 ViewModel：持有配置流，并向 UI 暴露设备 / 直播能力。 */
class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val settings = SettingsStore(application.applicationContext)
    private val repository = CameraRepository(settings = settings)
    private val loginApi = LoginApi()

    val config: StateFlow<AppConfig> = repository.configFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppConfig(),
    )

    private val _cookieChecked = MutableStateFlow(false)

    /** 冷启动是否已完成「用 WebView 本地 Cookie 恢复会话」检查，避免闪登录页。 */
    val cookieChecked: StateFlow<Boolean> = _cookieChecked

    private val _restoringSession = MutableStateFlow(false)

    /** 正在把 WebView 本地 Cookie 同步回会话（短暂 loading，防止登录页闪一下）。 */
    val restoringSession: StateFlow<Boolean> = _restoringSession

    init {
        viewModelScope.launch {
            tryRestoreFromWebCookies()
            _cookieChecked.value = true
        }
    }

    /**
     * 自动连上：WebView 的 Cookie 由系统持久化在本地，冷启动时如果仍有效，
     * 就把它同步回 DataStore 会话（或补全缺失/轮换后的 Cookie），直接进入设备列表。
     */
    private suspend fun tryRestoreFromWebCookies() {
        val stored = config.first { it.loaded }.session
        // 已有登录会话（账号密码登录或上次登录）时以本地会话为准，
        // 避免被 WebView 里残留的不完整 Cookie 覆盖导致反复跳登录页。
        if (stored.isLoggedIn) return
        val web = WebCookieStore.readSession() ?: return
        if (!web.isLoggedIn) return
        _restoringSession.value = true
        repository.saveSession(web)
        // 等配置流反映新会话再放开界面，避免登录页闪一下
        withTimeoutOrNull(1500) { config.first { it.session.isLoggedIn } }
        _restoringSession.value = false
    }

    /** 账号密码登录（主登录方式）。成功后写入会话并回调结果。 */
    fun login(account: String, password: String, captcha: String, onResult: (LoginApi.Outcome) -> Unit) {
        viewModelScope.launch {
            val out = loginApi.login(account, password, captcha, stableSmDeviceId())
            if (out.ok && out.session != null) {
                runCatching { GodSeesEngine.shutdown() }
                repository.saveSession(out.session)
            }
            onResult(out)
        }
    }

    /** 官方 H5 登录会带数美设备标识 smDeviceId，这里生成并持久化一个本机标识以减少风控触发。 */
    private fun stableSmDeviceId(): String {
        val app = getApplication<Application>()
        val prefs = app.getSharedPreferences("login_pref", Context.MODE_PRIVATE)
        val cached = prefs.getString("sm_device_id", null)
        if (!cached.isNullOrBlank()) return cached
        val androidId = runCatching {
            Settings.Secure.getString(app.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty().filter { it.isLetterOrDigit() }
        val rand = UUID.randomUUID().toString().replace("-", "")
        val id = (androidId.padEnd(16, '0').take(16) + rand.take(16))
        prefs.edit { putString("sm_device_id", id) }
        return id
    }

    suspend fun loadCaptcha(url: String): Bitmap? = loginApi.loadCaptcha(url)

    fun saveSession(session: Session) = viewModelScope.launch {
        // 换了登录态后旧通道参数里的 playCookie 可能已失效，清掉缓存让下次重新获取
        targetCache.clear()
        productKeyCache.clear()
        repository.saveSession(session)
    }

    /** WebView 捕获到一条响应时调用。 */
    fun onCaptured(url: String, body: String) = repository.onCaptured(url, body)

    /** WebView 原生层观察到一条请求 URL 时调用。 */
    fun onRequestUrl(url: String) = repository.onRequestUrl(url)

    fun loadDevices(onResult: (UiState<List<CameraDevice>>) -> Unit) {
        viewModelScope.launch {
            onResult(UiState.Loading)
            val result = repository.getDevices(config.value)
            onResult(result.fold(
                onSuccess = {
                    if (it.isNotEmpty()) viewModelScope.launch { repository.persistCapturedDevices() }
                    UiState.Success(it)
                },
                onFailure = { UiState.Error(it.message ?: "加载设备失败") },
            ))
        }
    }

    /** 加载某设备某天（yyyyMMdd）的录像事件。 */
    fun loadPlaybackEvents(device: CameraDevice, date: String, onResult: (UiState<List<CloudEvent>>) -> Unit) {
        viewModelScope.launch {
            onResult(UiState.Loading)
            val result = repository.getPlaybackEvents(config.value, device, date)
            onResult(result.fold(
                onSuccess = { UiState.Success(it) },
                onFailure = { UiState.Error(it.message ?: "加载录像失败") },
            ))
        }
    }

    /** 挂起版事件加载：供「事件」聚合页并发拉取多设备当天事件。 */
    suspend fun fetchPlaybackEvents(device: CameraDevice, date: String): UiState<List<CloudEvent>> =
        repository.getPlaybackEvents(config.value, device, date).fold(
            onSuccess = { UiState.Success(it) },
            onFailure = { UiState.Error(it.message ?: "加载事件失败") },
        )

    /** 把录像地址换成可直接播放的预签名地址（message/list 的 sign= 地址直接播会 403）。 */
    fun resolveReplayUrl(device: CameraDevice, rawUrl: String, onResult: (Result<String>) -> Unit) {
        viewModelScope.launch {
            onResult(repository.resolveReplayUrl(config.value, device, rawUrl))
        }
    }

    fun setEyeCare(enabled: Boolean) = viewModelScope.launch { repository.setEyeCare(enabled) }

    /** 自动准备在线卡录像（取 playKey/ukey 与 product_key），成功后可直接打开播放器。 */
    fun prepareCardRecord(serial: String, onResult: (Result<CardRecordTarget>) -> Unit) {
        viewModelScope.launch {
            onResult(cardRecordTarget(serial))
        }
    }

    // 同一设备的通道参数（playKey/ukey/product_key）在预览/对讲/卡录像间共享：
    // 串行化并短期缓存，避免直播预览与对讲按钮并发各拉一次接口触发风控
    // （并发请求会被 360 接口判为「账号在其他设备登录」102003 而失败）。
    private val targetMutex = Mutex()
    private val targetCache = ConcurrentHashMap<String, Pair<Long, CardRecordTarget>>()

    /** 同步读取已缓存的通道参数（首页预热后命中），供首帧零延迟取用。 */
    fun cachedCardRecordTarget(serial: String): CardRecordTarget? {
        val cached = targetCache[serial] ?: return null
        return if (System.currentTimeMillis() - cached.first < TARGET_CACHE_MS) cached.second else null
    }

    suspend fun cardRecordTarget(serial: String): Result<CardRecordTarget> {
        val now = System.currentTimeMillis()
        targetCache[serial]?.let { (ts, t) ->
            if (now - ts < TARGET_CACHE_MS) return Result.success(t)
        }
        return targetMutex.withLock {
            val cached = targetCache[serial]
            if (cached != null && System.currentTimeMillis() - cached.first < TARGET_CACHE_MS) {
                return@withLock Result.success(cached.second)
            }
            val result = repository.prepareCardRecord(config.value, serial)
            result.onSuccess { targetCache[serial] = System.currentTimeMillis() to it }
            result
        }
    }

    // ---------- 云台（PTZ）物模型服务 ----------

    private val productKeyCache = ConcurrentHashMap<String, Pair<Long, String>>()

    // 360 网关对同账号并发请求敏感（并发会被判 102003「账号在其他设备上登录」），
    // 设备设置/云台/信息等所有 IoT 请求统一串行执行。
    private val iotMutex = Mutex()

    /** 取设备 product_key：优先复用直播/卡录像已缓存的通道参数，其次单独查 IoT 设备列表。 */
    suspend fun iotProductKey(serial: String): String? {
        val now = System.currentTimeMillis()
        targetCache[serial]?.let { (ts, t) ->
            if (now - ts < TARGET_CACHE_MS && t.productId.isNotBlank()) return t.productId
        }
        productKeyCache[serial]?.let { (ts, pk) ->
            if (now - ts < TARGET_CACHE_MS && pk.isNotBlank()) return pk
        }
        val pk = repository.getIotProductKey(config.value, serial).getOrNull().orEmpty()
        if (pk.isNotBlank()) productKeyCache[serial] = now to pk
        return pk.takeIf { it.isNotBlank() }
    }

    /** 物模型调用统一入口：串行执行并自动补齐 product_key。 */
    private suspend fun <T> withIot(serial: String, block: suspend (String) -> Result<T>): Result<T> =
        iotMutex.withLock {
            val pk = iotProductKey(serial)
                ?: return@withLock Result.failure(IllegalStateException("未获取到设备产品标识 product_key"))
            block(pk)
        }

    /** 调用设备物模型服务（云台控制 / 校准 / 收藏点 / 巡航 / 格式化）。 */
    suspend fun ptzInvoke(
        serial: String,
        identifier: String,
        inputJson: String,
        async: Boolean,
    ): Result<IotInvokeResult> = withIot(serial) { pk ->
        repository.invokeIotService(config.value, serial, pk, identifier, inputJson, async)
    }

    /** 页面退出时补发云台停止指令（在 viewModelScope 中执行，避免页面协程被取消后设备仍在转动）。 */
    fun ptzStopAsync(serial: String, direction: Int, sid: String) {
        viewModelScope.launch {
            val pk = iotProductKey(serial) ?: return@launch
            repository.invokeIotService(
                config.value, serial, pk, PtzApi.SVC_ACTION,
                PtzApi.actionInput(direction, PtzApi.ACTION_STOP, sid, System.currentTimeMillis()),
                async = true,
            )
        }
    }

    // ---------- 设备设置（TSL 属性 / 设备信息 / 分组） ----------

    /** 读取设备全部物模型属性。 */
    suspend fun iotProperties(serial: String): Result<JsonObject> = withIot(serial) { pk ->
        repository.getIotProperty(config.value, serial, pk)
    }

    /** 写入设备物模型属性（items 为 属性名→值）。 */
    suspend fun setIotProperties(
        serial: String,
        items: Map<String, JsonElement>,
    ): Result<String> = withIot(serial) { pk ->
        repository.setIotProperty(config.value, serial, pk, JsonObject(items).toString())
    }

    /** 设备基础信息（产品名/型号/固件版本/设备标题）。 */
    suspend fun iotDeviceInfo(serial: String): Result<JsonObject> = withIot(serial) { pk ->
        repository.getIotDeviceInfo(config.value, serial, pk)
    }

    /** 账号下全部分组。 */
    suspend fun iotGroups(): Result<List<DeviceSettingsApi.IotGroup>> = iotMutex.withLock {
        repository.getIotGroupList(config.value).map { arr -> DeviceSettingsApi.parseGroups(arr) }
    }

    /** 设备当前所属分组。 */
    suspend fun iotDeviceGroup(serial: String): Result<DeviceSettingsApi.IotGroup?> = withIot(serial) { pk ->
        repository.getIotDeviceGroups(config.value, serial, pk).map { arr ->
            DeviceSettingsApi.parseGroups(arr).firstOrNull()
        }
    }

    /** 移动设备到新分组。 */
    suspend fun moveIotGroup(serial: String, fromGroupId: String?, toGroupId: String): Result<Unit> =
        withIot(serial) { pk ->
            repository.moveIotDeviceGroup(config.value, serial, pk, fromGroupId, toGroupId)
        }

    /** 新建分组。 */
    suspend fun createIotGroup(name: String): Result<String> = iotMutex.withLock {
        repository.createIotGroup(config.value, name)
    }

    /** 退出登录：清空本地会话与 WebView Cookie，并释放卡录像 SDK，回到登录页。 */
    fun signOut() = viewModelScope.launch {
        targetCache.clear()
        productKeyCache.clear()
        runCatching { GodSeesEngine.shutdown() }
        repository.signOut()
    }

    override fun onCleared() {
        targetCache.clear()
        productKeyCache.clear()
        runCatching { GodSeesEngine.shutdown() }
    }

    private companion object {
        // 首页预热缓存有效期：设备通道参数（playKey/ukey/productId）基本固定，
        // 拉长到 30 分钟避免用户在首页停留超过 10 分钟后进直播又要现拉两次接口（首帧多等 ~0.5~1s）。
        const val TARGET_CACHE_MS = 30 * 60 * 1000L
    }
}
