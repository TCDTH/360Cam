package com.clearcam.app.data.sdcard

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.content.edit
import com.qihoo.livecloud.sdk.QHVCSdk
import com.qihoo.livecloud.sdk.QHVCSdkConfig
import com.qihoo.videocloud.api.QHVCNet
import com.qihoo.videocloud.api.QHVCNetGodSees
import com.qihoo.videocloud.godsees.GodSees
import com.qihoo.videocloud.godsees.QHVCNetGodSeesRecordTimeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.qihoo.videocloud.relaysign.LicenseManager
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** 一段摄像机 TF 卡上的录像（绝对时间戳，毫秒）。 */
data class RecordPiece(
    val startMs: Long,
    val durationMs: Long,
) {
    val endMs: Long get() = startMs + durationMs

    fun covers(timeMs: Long): Boolean = timeMs in startMs..endMs
}

/**
 * 在线卡录像（360 智汇云 GodSee P2P SDK）引擎 —— 自动授权版。
 *
 * 与旧的手动配置版相比，不再要求用户填写智汇云 AppId / AK / SK / productSign：
 *  - AppId / AppVersion / userId 直接采用官方「360智慧生活」App 的参数（super_app / 1.0.1 / 360）；
 *  - productSign 采用官方 App 内置的固定值；
 *  - 关键：在创建会话前调用 [LicenseManager.setGodSeesDeviceNetworkMode] 将
 *    `productId_sn` 置为 1，使 SDK 的 LicenseManager 走「局域网/旧设备」分支，
 *    直接返回伪造的 RelaySignData（sname=LAN_SERVICE_NAME、sign=LAN_SERVICE_SIGN、authTime=-1），
 *    不再请求 license 服务、无需任何 AK/SK；
 *  - 设备侧业务 token 官方实测为空字符串，`pullRemoteDeviceDataStream(sessionId, "")` 即可。
 *
 * 设备侧的 playKey / ukey 来自官方 `getIpcList` 接口（登录 Cookie 自动获取），
 * 通过播放器 setDataSource 的 options（dataSecretKey / p2pForKey）在 startP2PConnect 时传给 SDK。
 */
object GodSeesEngine {
    private const val TAG = "GodSeesEngine"

    /** 官方 App 的 SDK 业务参数（来自官方日志与 Flutter 资源）。 */
    const val APP_ID = "super_app"
    const val APP_VERSION = "1.0.1"
    const val USER_ID = "360"
    const val SESSION_CHANNEL = 1

    private const val PREFS = "godsees_auto"
    private const val KEY_MACHINE_ID = "machine_id"

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var started = false

    /** 供 UI 同步判断是否已预热（避免首帧多一次协程往返）。 */
    val isStarted: Boolean get() = started

    @Volatile
    private var machineIdCache = ""

    /** 活跃会话表：3.1.6 的水滴事件监听器是全局单例，按 sid 分发到对应会话。 */
    internal val sessions = ConcurrentHashMap<String, GodSeesCardSession>()

    /** 注册一次全局水滴事件分发器（SDK 只保留最后一个 listener，多会话不能各自注册）。 */
    private fun installWaterDropletsDispatcher() {
        GodSees.setOnWaterDropletsEventListener { sid, event ->
            val s = sessions[sid]
            if (s == null) {
                Log.w(TAG, "waterDroplets for unknown sid=$sid")
            } else {
                s.onWaterDropletsEvent(event)
            }
        }
    }

    /** 当前 CPU 架构是否可能加载 SDK（SDK 只带 arm64-v8a 与 armeabi-v7a）。 */
    private fun isSdkAvailable(): Boolean = try {
        Class.forName("com.qihoo.videocloud.api.QHVCNetGodSees")
        true
    } catch (t: Throwable) {
        false
    }

    /** 稳定的设备机器码：首次生成 UUID 并持久化，与官方 App 的 machineId 语义一致。 */
    @Synchronized
    private fun machineId(context: Context): String {
        if (machineIdCache.isNotBlank()) return machineIdCache
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var mid = prefs.getString(KEY_MACHINE_ID, null).orEmpty()
        if (mid.isBlank()) {
            mid = runCatching {
                Settings.Secure.getString(app.contentResolver, Settings.Secure.ANDROID_ID)
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            prefs.edit { putString(KEY_MACHINE_ID, mid) }
        }
        machineIdCache = mid
        return mid
    }

    /**
     * 启动 SDK：QHVCSdk.init（super_app 参数）→ startLocalServer。
     * 不调用 validityCheck（官方自动授权链路不依赖智汇云 AK/SK 鉴权）。
     * 回调在主线程。
     */
    @Suppress("DEPRECATION")
    @Synchronized
    fun ensureStarted(context: Context, callback: (Boolean, String) -> Unit) {
        val app = context.applicationContext
        if (started) {
            callback(true, "SDK 已就绪")
            return
        }
        if (!isSdkAvailable()) {
            callback(false, "GodSee SDK 加载失败：当前设备架构不支持（仅 arm64-v8a / armeabi-v7a）")
            return
        }
        try {
            val mid = machineId(app)
            QHVCSdk.getInstance().init(
                QHVCSdkConfig.Builder(app)
                    .setAppId(APP_ID)
                    .setAppVersion(APP_VERSION)
                    .setMachineId(mid)
                    .setUserId(USER_ID)
                    .setCrashReportEnable(false)
                    .build(),
            )
            QHVCNet.setLogLevel(QHVCNet.QHVC_NET_LOG_LEVEL_INFO)
            bypassAppAuthStatus()
            ensureSslLib(app)
            if (!QHVCNet.isStartLocalServer()) {
                val params = HashMap<String, Any>()
                params[QHVCNet.QHVC_NET_PARAM_CACHE_SIZE] = 100
                params[QHVCNet.QHVC_NET_PARAM_CHANNEL_ID] = "live_camera_v2"
                val cacheDir = File(app.cacheDir, "godsees").apply { mkdirs() }
                // 必须走 6 参的 QHVCNetGodSees.startService（带回调监听）：
                // 旧版 startLocalServer 只调用父类 QHVCNet.startService 启动本地服务，
                // 不会初始化 GodSees 回调代理、不会 coreOnAppStart、也不会 GodSees.init，
                // 导致后续 createGodSeesSession 一直返回 102（NVDERR_GODSEES_NOT_INIT）。
                val ok = QHVCNetGodSees.startService(
                    app,
                    cacheDir.absolutePath,
                    mid,
                    APP_ID,
                    params,
                    object : QHVCNetGodSees.OnGodSeesCompletionListener {
                        override fun onFailed(i: Int, str: String?) {
                            Log.w(TAG, "startService onFailed: $i $str")
                        }

                        override fun onSuccess() {
                            Log.i(TAG, "startService onSuccess")
                        }
                    },
                )
                if (!ok) {
                    callback(false, "卡录像 SDK 启动失败（QHVCNetGodSees.startService 返回 false）")
                    return
                }
                probe(TAG, "after startService")
            }
            installWaterDropletsDispatcher()
            // 官方 3.1.6 App 从不调用 extendDeviceIdSwitch（其日志中 0 次出现），
            // startService 之后调用只会返回 1034「core_on_app_start inited already」。
            // compose_id_from_extend / notify_user_start 报错在官方日志里同样存在，属于正常噪声。
            started = true
            callback(true, "SDK 已就绪（自动授权模式）")
        } catch (t: Throwable) {
            Log.e(TAG, "ensureStarted error", t)
            callback(false, "GodSee SDK 初始化异常：${t.javaClass.simpleName} ${t.message.orEmpty()}")
        }
    }

    /**
     * 旧版 SDK 的 LocalServer.isAuthOk() 只认 QHVCAppAuth.getAuthStatus() == 1，
     * 而 GodSees.isGodseesInit()（创建会话前的检查）要求 isAuthOk() && isInitialized() && sInit，
     * 否则 createGodSeesSession 直接返回 102（NVDERR_GODSEES_NOT_INIT）。
     *
     * 自动授权模式不调用智汇云 validityCheck（没有 AK/SK），这里仅把进程内的鉴权状态
     * 字段 mAuthStatus 置为 1，等价于「应用鉴权已通过」的本地标记。
     */
    private fun bypassAppAuthStatus() {
        try {
            val cls = Class.forName("com.qihoo.livecloud.authentication.QHVCAppAuth")
            val inst = cls.getMethod("getInstance").invoke(null)
            val field = cls.getDeclaredField("mAuthStatus")
            field.isAccessible = true
            field.setInt(inst, 1)
            Log.i(TAG, "QHVCAppAuth.mAuthStatus => 1 (auto auth bypass)")
        } catch (t: Throwable) {
            Log.w(TAG, "bypass QHVCAppAuth.mAuthStatus failed: ${t.javaClass.simpleName} ${t.message.orEmpty()}")
        }
    }

    private fun probe(tag: String, stage: String) {
        try {
            val ls = Class.forName("net.qihoo.videocloud.LocalServer")
            val inited = ls.getMethod("isInitialized").invoke(null)
            val authOk = ls.getMethod("isAuthOk").invoke(null)
            val gs = Class.forName("com.qihoo.videocloud.godsees.GodSees")
            val f = gs.getDeclaredField("sInit").apply { isAccessible = true }
            Log.i(TAG, "[$stage] LocalServer.init=$inited authOk=$authOk GodSees.sInit=${f.getBoolean(null)}")
        } catch (t: Throwable) {
            Log.w(TAG, "[$stage] probe failed: ${t.javaClass.simpleName} ${t.message.orEmpty()}")
        }
    }

    /** 彻底释放 SDK（退出登录时会调用）。 */
    @Suppress("DEPRECATION")
    @Synchronized
    fun shutdown() {
        try {
            QHVCNetGodSees.stopLocalServer()
            QHVCNetGodSees.stopService()
        } catch (_: Throwable) {
        }
        try {
            QHVCSdk.getInstance().destroy()
        } catch (_: Throwable) {
        }
        sessions.clear()
        started = false
    }

    /**
     * 3.1.6 liblocalserver 的 ssl_wrapper 会加载 files/plugin/armeabi-v7a/ssl/libmyssl.so.1.1；
     * 在 64 位进程（如 MuMu 的 arm64 转译）中它若自行下载会拿到 32 位 armeabi-v7a 版而 dlopen 失败。
     * 这里把 APK 自带的 arm64 libmyssl.so 复制成该文件名，保证 TLS（消息 tracker / 调度）可用。
     */
    private fun ensureSslLib(app: Context) {
        try {
            val src = File(app.applicationInfo.nativeLibraryDir, "libmyssl.so")
            if (!src.exists() || src.length() <= 0L) return
            if (!isElf64(src)) return
            val dir = File(app.filesDir, "plugin/armeabi-v7a/ssl")
            if (!dir.exists()) dir.mkdirs()
            val dst = File(dir, "libmyssl.so.1.1")
            if (!dst.exists() || dst.length() != src.length() || !isElf64(dst)) {
                src.inputStream().use { ins -> dst.outputStream().use { outs -> ins.copyTo(outs) } }
                dst.setExecutable(true, false)
                Log.i(TAG, "ensureSslLib copied ${src.absolutePath} -> ${dst.absolutePath} (${dst.length()}B)")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "ensureSslLib failed: ${t.javaClass.simpleName} ${t.message}")
        }
    }

    private fun isElf64(f: File): Boolean = try {
        val h = ByteArray(5)
        val n = f.inputStream().use { it.read(h) }
        n >= 5 && h[0] == 0x7f.toByte() && h[1] == 'E'.code.toByte() &&
            h[2] == 'L'.code.toByte() && h[3] == 'F'.code.toByte() && h[4] == 2.toByte()
    } catch (t: Throwable) {
        false
    }

    /**
     * 为某台摄像机创建一次卡录像会话。
     * @param sn 设备序列号
     * @param productId 设备 product_key（来自 app.home.360.cn IoT 设备列表）
     * @param playKey 卡录像解密密钥（getIpcList 的 p2pInfo.playKey）
     * @param ukey P2P 鉴权密钥（getIpcList 的 p2pInfo.ukey）
     */
    fun newSession(
        sn: String,
        productId: String,
        playKey: String,
        ukey: String,
        playCookie: String = "",
        sessionType: Int = QHVCNetGodSees.QHVC_NET_GODSEES_SESSION_TYPE_RECORD,
        /** LIVE 会话是否也注入 playV2 relay（仅直播预览需要；对讲会话必须保持 false 避免抢流）。 */
        liveRelayEnabled: Boolean = false,
        onEvent: (GodSeesCardSession.Event) -> Unit,
    ): GodSeesCardSession = GodSeesCardSession(
        sn, productId, playKey, ukey, playCookie, sessionType, liveRelayEnabled, onEvent,
    )
}

/**
 * 一次「卡录像」会话：创建会话 → 拿播放地址 → 播放器 prepare → 下发空 token →
 * 取时间轴 → seek / 暂停 / 倍速。事件回调统一在主线程。
 */
class GodSeesCardSession(
    private val sn: String,
    private val productId: String,
    private val playKey: String,
    private val ukey: String,
    private val playCookie: String = "",
    private val sessionType: Int = QHVCNetGodSees.QHVC_NET_GODSEES_SESSION_TYPE_RECORD,
    private val liveRelayEnabled: Boolean = false,
    private val onEvent: (Event) -> Unit,
) {
    sealed interface Event {
        data class Created(val sessionId: String) : Event
        data class CreateFailed(val code: Int, val message: String) : Event
        data class PlayUrl(val url: String) : Event
        data class Timeline(val pieces: List<RecordPiece>) : Event
        data class Position(val timestampMs: Long) : Event
        /** 已向设备下发 record_seek（官方链路里把实时流切到卡录像回放的开关）。 */
        data class RecordSeek(val positionMs: Long, val rc: Int) : Event
        data object SeekComplete : Event
        data object PlayComplete : Event
        data class SdkError(val code: Int) : Event
        data class Rate(val rate: Double) : Event
    }

    val sessionId: String = UUID.randomUUID().toString().replace("-", "")
    val playKeyValue: String get() = playKey

    /**
     * record_seek 起始墙钟时刻（毫秒）。UI 在拿到云端事件后设置（一般取最新事件时间）；
     * 未设置时引擎回退为「当前时间 - 30 分钟」。官方 3.1.6 不取 SDK 时间轴，
     * 直接以 UI 选定的时间点 record_seek(pos, -1) 开始回放。
     */
    @Volatile
    var initialSeekMs: Long = 0L

    @Volatile
    private var destroyed = false

    private val main = Handler(Looper.getMainLooper())
    private val relayScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val relayApi = CardRecordApi()
    private val relayBusy = AtomicBoolean(false)
    /** 保证初始 record_seek 只下发一次（令牌校验路径 / relay 注入路径取先到者）。 */
    private val recordSeekIssued = AtomicBoolean(false)
    /** playV2 去重：同一 timePoint 3 秒内只请求一次（见 injectRelay）。 */
    private val relayDedupLock = Any()
    private var lastRelayTimePoint = -1L
    private var lastRelayAtMs = 0L
    /** playV2 失败后的快速重试计数（按 timePoint），最多重试 3 次。 */
    private val relayFailures = ConcurrentHashMap<Long, Int>()

    private inline fun emit(crossinline e: () -> Event) {
        main.post { if (!destroyed) onEvent(e()) }
    }

    /**
     * 注册回调并创建卡录像会话（sessionType = RECORD）。
     * 成功依次回调 [Event.Created]、[Event.PlayUrl]；失败回调 [Event.CreateFailed]。
     */
    fun create(): Boolean {
        return try {
            // 全局水滴事件分发器在 ensureStarted 里注册一次，这里只把本会话登记进表，
            // 避免「卡录像会话 + 对讲会话」双会话互相覆盖监听器。
            GodSeesEngine.sessions[sessionId] = this

            // 关键：把本设备的 productId_sn 标记为「局域网模式」，
            // 使 LicenseManager.getLicense 直接返回伪造的旧设备 license（LAN_SERVICE_NAME / LAN_SERVICE_SIGN），
            // 跳过对 license.live.360.cn 的请求，也不需要 AppId / AK / SK。
            if (productId.isNotBlank()) {
                // 反汇编确认：setGodSeesDeviceNetworkMode(a, b, mode) 内部直接 put(a + b, mode)，
                // 没有分隔符（见 LicenseManager 字节码：append(a).append(b)）；
                // 而 getLicense(authTime, randomNum, productSign, sn, productId) 查找的 key 是
                // productId + "_" + sn。因此这里传 (productId + "_", sn, 1)，
                // 拼出 "productId_sn" 才能命中 modeMap==1 的伪造 license 分支。
                LicenseManager.getInstance()
                    .setGodSeesDeviceNetworkMode("${productId.trim()}_", sn, 1)
            }

            // 关键（P2P 自动授权）：把设备业务信息 playKey / ukey 下发给原生 P2P 引擎，
            // 对应官方 3.1.6 的 QHVCNetGodSees.setDeviceBusinessInfo(sn, 2, playKey, ukey)
            // → LicenseManager.setGodSeesDeviceType(sn, 2) + GodSees.setDeviceBusinessInfo("", sn, 2, 1, "", "", playKey, ukey, "")
            // 旧 jar 无该包装，直接用同名替换的 GodSees 类调用（3.1.6 liblocalserver.so 导出对应 JNI）。
            applyDeviceBusinessInfo()

            // 与官方 3.1.6 抓包/日志完全一致的会话参数（官方打开「卡录像」时）：
            //   sid=<sessionId>, clientId=machineId, serviceName=live_camera_v2, sn=设备SN,
            //   userId=360, chno=1, sign=LAN_SERVICE_SIGN, sessionType=2(RECORD), mode(pmode)=1,
            //   options={QHVC_NET_GODSEES_KEY_STREAM_TYPE=1, KEY_PLAYER_RECEIVE_DATA_TYPE=2(FLV)}
            // 旧 jar 的公开 8 参 createGodSeesSession 固定 mode=0，故反射调用其私有 10 参版本（带 mode）。
            val options = HashMap<String, Any?>()
            options[QHVCNetGodSees.QHVC_NET_GODSEES_KEY_STREAM_TYPE] =
                QHVCNetGodSees.QHVC_NET_GODSEES_STREAM_TYPE_MAIN
            // 官方 3.1.6 用 CALLBACK(=1) 把帧交给 QHVCRTCClient/自家播放器；我们没有 RTC 组件，
            // 改为 FLV(=2)：SDK 直接把 FLV 推到本地 8123 HTTP 服务，QHVCPlayer 用 getGodSeesPlayUrl 播放。
            options[QHVCNetGodSees.QHVC_NET_GODSEES_KEY_PLAYER_RECEIVE_DATA_TYPE] =
                QHVCNetGodSees.QHVC_NET_GODSEES_PLAYER_RECEIVE_DATA_MODE_CALLBACK
            val mid = try {
                QHVCSdk.getInstance().config.machineId
            } catch (t: Throwable) {
                Log.w(TAG, "read QHVCSdk machineId failed: ${t.message}")
                ""
            }
            Log.i(TAG, "createSession params sid=$sessionId mid=$mid sname=live_camera_v2 sn=$sn type=$sessionType mode=1 options=$options")
            val rc = try {
                val m = QHVCNetGodSees::class.java.getDeclaredMethod(
                    "createGodSeesSession",
                    String::class.java, String::class.java, String::class.java, String::class.java,
                    String::class.java, Int::class.javaPrimitiveType, String::class.java,
                    Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Map::class.java,
                )
                m.isAccessible = true
                // 参数顺序（反汇编/官方日志确认）：sessionId, machineId, serviceName, userId, serialNumber, chno, sign, sessionType, mode
                (m.invoke(
                    null, sessionId, mid, "live_camera_v2", GodSeesEngine.USER_ID, sn,
                    GodSeesEngine.SESSION_CHANNEL, "LAN_SERVICE_SIGN",
                    sessionType, 1, options,
                ) as? Int) ?: -1
            } catch (t: Throwable) {
                Log.e(TAG, "createGodSeesSession invoke error", t)
                -1
            }
            if (rc != 0) {
                Log.w(TAG, "createSession failed: $rc")
                emit { Event.CreateFailed(rc, "设备无响应或鉴权失败") }
                return false
            }
            Log.i(TAG, "createSession ok: $sessionId ret=$rc")
            // 关键：所有 setOnGodSeesXxxListener(sessionId) 都必须放在 createGodSeesSession
            // 成功之后。旧 jar 实现是 sSessionInfoMap.get(sid)，SessionInfo 由
            // createGodSeesSession 内部创建；在此之前注册的监听器会被静默丢弃
            // （表现为 Position / SeekComplete / PlayComplete / pullStreamSucceed 全部收不到）。
            registerSessionListeners()
            emit { Event.Created(sessionId) }
            val url = try {
                QHVCNetGodSees.getGodSeesPlayUrl(sessionId)
            } catch (t: Throwable) {
                Log.w(TAG, "getGodSeesPlayUrl error: ${t.message}")
                null
            }
            if (!url.isNullOrBlank()) {
                emit { Event.PlayUrl(url) }
            } else {
                emit { Event.CreateFailed(-1, "获取播放地址失败（getGodSeesPlayUrl 返回空）") }
            }
            // 关键：官方在 prepareAsync 前立即 pullRemoteDeviceDataStream(sid, "")，
            // 触发 transfer_token_to_device → 设备经「水滴」通道返回 playKey/relay 列表 → 令牌校验通过。
            val pullRc = pullStream()
            Log.i(TAG, "pullStream after create rc=$pullRc")
            // 官方在令牌校验通过后还会打开媒体数据回调开关（media_data_callback_switch onoff=1）
            val mdRc = try {
                QHVCNetGodSees.mediaDataCallbackSwitch(sessionId, 1)
            } catch (t: Throwable) {
                Log.w(TAG, "mediaDataCallbackSwitch error: ${t.message}")
                -1
            }
            Log.i(TAG, "mediaDataCallbackSwitch rc=$mdRc")
            // 官方 App 在创建会话后即请求卡录像时间轴，这里同样主动请求。
            // （pullStreamSucceed 监听已能正常注册，令牌校验通过后会自动 record_seek；
            //   若该回调仍未派发，relay 注入成功后 issueInitialRecordSeek 会兜底补发。）
            if (sessionType == QHVCNetGodSees.QHVC_NET_GODSEES_SESSION_TYPE_RECORD) {
                val tlRc = requestTimeline(0L, -1L)
                Log.i(TAG, "requestTimeline after create rc=$tlRc")
                // 注意：这里绝不能提前注入 playV2（timePoint=0 会让设备推「实时尾部」，
                // 且会抢先占用 relayBusy，把 record_seek 产生的真实 timePoint 命令挤掉）。
                // relay 注入统一由 record_seek 触发的 waterDroplets(timePoint>0) 事件驱动，
                // 见 onWaterDropletsEvent / issueInitialRecordSeek。
            } else if (liveRelayEnabled) {
                // 直播 LIVE 会话：首帧慢的主因是原来要等设备回 waterDroplets(command=play,
                // timePoint=0) 才发起 playV2 relay 注入，实测白等 ~0.5s。直播的 timePoint
                // 恒为 0（实时尾部），与设备命令无关，这里创建会话后立即注入。
                // 后续 waterDroplets 到达时，injectRelay 的 3s 去重 + relayBusy 会跳过重复请求。
                Log.i(TAG, "LIVE: inject relay early after create")
                injectRelay(0L)
            }
            true
        } catch (t: Throwable) {
            Log.e(TAG, "create error", t)
            emit { Event.CreateFailed(-1, "${t.javaClass.simpleName}: ${t.message.orEmpty()}") }
            false
        }
    }

    /**
     * 处理 3.1.6 原生「水滴」事件，例如
     * `{"command":"play", "timePoint":1797522600, "sdPlaySpeed":1}`。
     * 官方链路：onWaterDropletsEvent → POST /app/playV2（拿 relay 列表/relaySig/relayStream/flashUrl）
     * → QHVCNetGodSees.setSessionRelevanceInfo(sid, "shuidi_send_command_to_device_res", 响应JSON)。
     */
    internal fun onWaterDropletsEvent(event: String) {
        val obj = runCatching { JSONObject(event) }.getOrNull()
        if (obj == null) {
            Log.w(TAG, "waterDroplets 事件非 JSON: $event")
            return
        }
        val command = obj.optString("command")
        val timePoint = obj.optLong("timePoint", 0L)
        val speed = obj.optDouble("sdPlaySpeed", 1.0)
        Log.i(TAG, "waterDroplets sid=$sessionId command=$command timePoint=$timePoint speed=$speed")
        if (command != "play") return
        if (destroyed) return
        // 官方链路里 ptype=2（RECORD）与 ptype=1（直播预览）会话都要注入 playV2 的
        // relay 授权信息（shuidi_send_command_to_device_res），设备才会推流；
        // 对讲用的 LIVE 会话不能注入（liveRelayEnabled=false），否则会与直播/卡录像抢流。
        val isRecord = sessionType == QHVCNetGodSees.QHVC_NET_GODSEES_SESSION_TYPE_RECORD
        if (!isRecord && !liveRelayEnabled) {
            Log.i(TAG, "waterDroplets: LIVE 会话不注入 relay（走 P2P）sid=$sessionId")
            return
        }
        if (isRecord) {
            // 关键：设备推流的起点由 playV2 请求的 timePoint 决定（record_seek 只负责产生
            // 带 timePoint 的 play 命令事件）。timePoint=0 是 native 建立通道后的默认
            // 「实时尾部」命令——若拿它请求 playV2，设备就会推最新录像（表现为打开卡录像
            // 却是实时画面，且它会在 record_seek 之前抢先占用 relayBusy，把真正带位置的
            // 命令挤掉）。因此 RECORD 的 timePoint<=0 一律忽略，只响应 record_seek 产生的命令。
            if (timePoint <= 0) {
                Log.i(TAG, "waterDroplets: timePoint=0 忽略（等待 record_seek 的真实 timePoint）")
                return
            }
            injectRelay(timePoint)
        } else {
            // 直播：timePoint=0 即实时尾部，直接注入 relay。
            injectRelay(0L)
        }
    }

    /**
     * 请求 playV2 并回灌 relay 授权（同一会话可重复执行）：
     * 每次带 timePoint 的 record_seek 都会产生新的 play 命令事件，必须为它请求
     * 新的 playV2（taskid 唯一），设备才会从该 timePoint 重新推卡录像流。
     * 去重：同一 timePoint 3 秒内不重复请求。
     */
    private fun injectRelay(timePoint: Long) {
        if (destroyed) return
        if (playCookie.isBlank()) {
            Log.w(TAG, "injectRelay: playCookie 为空（未携带登录态），无法请求 playV2 回灌 relay")
            return
        }
        synchronized(relayDedupLock) {
            if (timePoint == lastRelayTimePoint &&
                SystemClock.elapsedRealtime() - lastRelayAtMs < 3_000L
            ) {
                Log.i(TAG, "injectRelay: timePoint=$timePoint 3s 内已注入，跳过")
                return
            }
        }
        if (!relayBusy.compareAndSet(false, true)) {
            Log.i(TAG, "injectRelay: 上一次 playV2 请求仍在进行，忽略 timePoint=$timePoint")
            return
        }
        relayScope.launch {
            try {
                relayApi.fetchRelayInfo(playCookie, sn, timePoint).fold(
                    onSuccess = { json ->
                        if (destroyed) return@fold
                        val rc = GodSees.setSessionInfo(
                            sessionId, "shuidi_send_command_to_device_res", json,
                        )
                        Log.i(TAG, "playV2 ok -> setSessionRelevanceInfo rc=$rc json=${json.take(240)}")
                        if (rc == 0) {
                            relayFailures.remove(timePoint)
                            synchronized(relayDedupLock) {
                                lastRelayTimePoint = timePoint
                                lastRelayAtMs = SystemClock.elapsedRealtime()
                            }
                            if (sessionType == QHVCNetGodSees.QHVC_NET_GODSEES_SESSION_TYPE_RECORD) {
                                // 回灌前 native 尚未建立 video_channel，创建后立即请求时间轴会报
                                // "get_record_timeline ... no-found"；relay 连接建立后再补一次。
                                delay(1200)
                                if (!destroyed) {
                                    val tl = requestTimeline(0L, -1L)
                                    Log.i(TAG, "requestTimeline after relay rc=$tl")
                                    // 令牌校验回调若因旧 jar 代理未派发而错过，这里兜底补发
                                    // record_seek（见 issueInitialRecordSeek 注释）。
                                    issueInitialRecordSeek()
                                }
                            }
                        }
                    },
                    onFailure = { t ->
                        // 域名解析抖动 / 瞬时网络失败很常见：立即按 0.6s、1.2s、1.8s 退避重试，
                        // 不再等下次水滴 play 命令（实测可能隔 20~30s 才来，表现为首帧卡很久）。
                        val fails = (relayFailures[timePoint] ?: 0) + 1
                        if (!destroyed && fails <= 3) {
                            relayFailures[timePoint] = fails
                            val retryDelay = 600L * fails
                            Log.w(TAG, "playV2 获取 relay 失败（${t.message}），${retryDelay}ms 后第 $fails 次重试 timePoint=$timePoint")
                            relayScope.launch {
                                delay(retryDelay)
                                if (!destroyed) injectRelay(timePoint)
                            }
                        } else {
                            relayFailures.remove(timePoint)
                            Log.e(TAG, "playV2 获取 relay 失败: ${t.message}")
                        }
                    },
                )
            } catch (t: Throwable) {
                Log.e(TAG, "injectRelay 处理异常", t)
            } finally {
                relayBusy.set(false)
            }
        }
    }

    private fun applyDeviceBusinessInfo() {
        val pk = playKey.trim()
        val uk = ukey.trim()
        if (pk.isEmpty() && uk.isEmpty()) {
            Log.w(TAG, "setDeviceBusinessInfo skipped: playKey/ukey 均为空")
            return
        }
        try {
            val lm = LicenseManager.getInstance()
            val m = lm.javaClass.getMethod("setGodSeesDeviceType", String::class.java, Int::class.javaPrimitiveType)
            val rc0 = m.invoke(lm, sn, 2)
            Log.i(TAG, "LicenseManager.setGodSeesDeviceType rc=$rc0")
        } catch (t: Throwable) {
            Log.i(TAG, "LicenseManager.setGodSeesDeviceType 不存在/不可用: ${t.javaClass.simpleName}: ${t.message}")
        }
        val rc = try {
            GodSees.setDeviceBusinessInfo("", sn, 2, 1, "", "", pk, uk, "")
        } catch (t: Throwable) {
            Log.e(TAG, "setDeviceBusinessInfo error", t)
            -999
        }
        Log.i(TAG, "setDeviceBusinessInfo sn=$sn type=2 playKeyLen=${pk.length} ukeyLen=${uk.length} rc=$rc")
    }

    /** 会话级回调：必须在 createGodSeesSession 成功后调用（见 create 内注释）。 */
    private fun registerSessionListeners() {
        QHVCNetGodSees.setOnGodSeesPullStreamSucceedListener(sessionId) { sid, result ->
            Log.i(TAG, "pullStreamSucceed $sid result=$result")
            if (sid == sessionId && result == 0) {
                if (sessionType == QHVCNetGodSees.QHVC_NET_GODSEES_SESSION_TYPE_RECORD) {
                    // 官方 3.1.6：令牌校验通过后立即请求时间轴并 record_seek（见 issueInitialRecordSeek）。
                    requestTimeline(0L, -1L)
                    issueInitialRecordSeek()
                }
            } else if (sid == sessionId) {
                emit { Event.CreateFailed(result, "设备业务令牌校验失败（$result）") }
            }
        }
        QHVCNetGodSees.setOnGodSeesRecordTimelineListener(sessionId) { sid, data ->
            if (sid == sessionId) {
                val pieces = (data ?: emptyArray())
                    .map { t: QHVCNetGodSeesRecordTimeline ->
                        RecordPiece(t.startMS, t.durationMS)
                    }
                    .filter { it.durationMs > 0 }
                    .sortedBy { it.startMs }
                Log.i(TAG, "timeline $sid pieces=${pieces.size}")
                emit { Event.Timeline(pieces) }
            }
        }
        QHVCNetGodSees.setOnGodSeesRecordUpdateCurrentTimestampListener(sessionId) { sid, ts ->
            if (sid == sessionId) emit { Event.Position(ts) }
        }
        QHVCNetGodSees.setOnGodSeesSeekCompleteListener(sessionId) { sid ->
            if (sid == sessionId) emit { Event.SeekComplete }
        }
        QHVCNetGodSees.setOnGodSeesRecordPlayCompleteListener(sessionId) { sid ->
            if (sid == sessionId) emit { Event.PlayComplete }
        }
        QHVCNetGodSees.setOnGodSeesRecordPlaybackRateListener(sessionId) { sid, rate ->
            if (sid == sessionId) emit { Event.Rate(rate) }
        }
        QHVCNetGodSees.setOnGodSeesErrorListener(sessionId) { sid, code ->
            if (sid == sessionId) emit { Event.SdkError(code) }
        }
    }

    /**
     * 官方 3.1.6 链路（android_net 官方日志 22:40:04）：
     *   令牌校验通过 → set_record_play_speed(1.0) → record_seek(pos, end=-1)
     *   → 设备命令 {"command":"play","timePoint":...} → 设备开始推卡录像流。
     * record_seek 才是把设备从「实时流」切到「卡录像回放」的开关；
     * 不 seek 时设备在 RECORD 通道上一直推实时画面（打开卡录像却是实况）。
     * 起始位置取 [initialSeekMs]（UI 从云端事件取得），未设置则回退「当前时间 - 30 分钟」。
     */
    private fun issueInitialRecordSeek() {
        if (!recordSeekIssued.compareAndSet(false, true)) return
        val pos = if (initialSeekMs > 0) initialSeekMs
        else System.currentTimeMillis() - 30 * 60_000L
        val rateRc = setRate(1.0)
        val seekRc = seek(pos, -1L)
        Log.i(TAG, "initial record seek pos=$pos rateRc=$rateRc seekRc=$seekRc")
        emit { Event.RecordSeek(pos, seekRc) }
    }

    /** 会话创建成功后立即调用：向设备下发业务 token（官方实测为空字符串），触发卡录像通道鉴权。 */
    private fun pullStream(): Int = try {
        QHVCNetGodSees.pullRemoteDeviceDataStream(sessionId, "")
    } catch (t: Throwable) {
        Log.e(TAG, "pullRemoteDeviceDataStream error", t)
        -1
    }

    @Suppress("DEPRECATION")
    private fun requestTimeline(startMs: Long = 0L, endMs: Long = -1L): Int = try {
        QHVCNetGodSees.getGodSeesRecordTimeline(sessionId, startMs, endMs)
    } catch (t: Throwable) {
        Log.e(TAG, "getGodSeesRecordTimeline error", t)
        -1
    }

    /** 播放 [positionMs, endMs] 区间的卡录像。 */
    fun seek(positionMs: Long, endMs: Long): Int = try {
        QHVCNetGodSees.setGodSeesRecordSeek(sessionId, positionMs, endMs)
    } catch (t: Throwable) {
        Log.e(TAG, "setGodSeesRecordSeek error", t)
        -1
    }

    fun pause(): Int = try {
        QHVCNetGodSees.setGodSeesRecordPause(sessionId)
    } catch (_: Throwable) {
        -1
    }

    fun resume(): Int = try {
        QHVCNetGodSees.setGodSeesRecordResume(sessionId)
    } catch (_: Throwable) {
        -1
    }

    fun setRate(rate: Double): Int = try {
        QHVCNetGodSees.setGodSeesRecordPlayRate(sessionId, rate)
    } catch (_: Throwable) {
        -1
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        GodSeesEngine.sessions.remove(sessionId)
        runCatching { relayScope.cancel() }
        relayApi.close()
        try {
            QHVCNetGodSees.destroyGodSeesSession(sessionId)
        } catch (t: Throwable) {
            Log.w(TAG, "destroy error: ${t.message}")
        }
    }

    companion object {
        private const val TAG = "GodSeesCard"
    }
}
