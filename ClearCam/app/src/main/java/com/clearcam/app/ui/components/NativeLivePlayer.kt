package com.clearcam.app.ui.components

import android.annotation.SuppressLint
import android.util.Log
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.clearcam.app.data.model.CameraDevice
import com.clearcam.app.data.sdcard.GodSeesCardSession
import com.clearcam.app.data.sdcard.GodSeesEngine
import com.clearcam.app.ui.AppViewModel
import com.qihoo.livecloud.view.TexturePlayView
import com.qihoo.videocloud.IQHVCPlayer
import com.qihoo.videocloud.IQHVCPlayerAdvanced
import com.qihoo.videocloud.QHVCPlayer
import com.qihoo.videocloud.api.QHVCNetGodSees
import com.qihoo.videocloud.godsees.GodSees
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

private const val TAG = "NativeLivePlayer"

/**
 * 实时预览：QHVCPlayer 原生硬解（对标官方 3.1.6，H265 硬解，替代 WebView WASM 软解）。
 *
 * 复用卡录像已验证成功的 GodSees 帧回调链路，只是会话类型换成 LIVE：
 *   prepareCardRecord(设备信息) → 建立 LIVE GodSees 会话 → getGodSeesPlayUrl
 *   → GodSees.setFrameDataHook → QHVCPlayer.writeStream → 原生解码 → TexturePlayView 渲染。
 *
 * QHVCPlayer 必须在 QHVCSdk.init 成功后（[GodSeesEngine.ensureStarted]）才能创建；
 * setDataSource options 与卡录像 record 场景同构（SRC_OUTSIDE / PLAY_MODE=6 / SESSION_ID /
 * 外部帧 writeStream），仅把 CLOUD_CONTROL_MODE 换成低延迟直播 LOW_DELAY、playscene=live。
 *
 * onEvent 协议沿用早期 WebView 播放器约定：`gesture ...` / `evt ready` / `evt play` /
 * `evt error ...` / `fatal ...`，方便 DeviceDetailScreen 复用同一套界面逻辑。
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun NativeLivePlayer(
    device: CameraDevice,
    viewModel: AppViewModel,
    reloadKey: Int,
    muted: Boolean,
    onEvent: (String) -> Unit,
    modifier: Modifier = Modifier,
    zoom: Float = 1f,
    pan: Offset = Offset.Zero,
    onSessionReady: (String?) -> Unit = {},
) {
    val context = LocalContext.current
    val latestOnEvent by rememberUpdatedState(onEvent)
    val latestMuted by rememberUpdatedState(muted)

    // 首页预热后通道参数已在缓存：同步取用，省掉一次协程调度往返（首帧提前 ~0.1s）。
    var target by remember(device.serial, reloadKey) {
        mutableStateOf(viewModel.cachedCardRecordTarget(device.serial))
    }
    var sdkReady by remember(device.serial, reloadKey) { mutableStateOf(GodSeesEngine.isStarted) }
    var dsApplied by remember(device.serial, reloadKey) { mutableStateOf(false) }
    val playUrl = remember(device.serial, reloadKey) { mutableStateOf<String?>(null) }
    val playerState = remember { mutableStateOf<QHVCPlayer?>(null) }
    val displayState = remember { mutableStateOf<TexturePlayView?>(null) }

    // 1) 获取设备直播通道参数（sn/productId/playKey/ukey/登录态），与对讲/卡录像同一套接口。
    //    缓存未命中才走异步请求（命中时上面已同步取到，不再重复）。
    LaunchedEffect(device.serial, reloadKey) {
        if (target != null) return@LaunchedEffect
        viewModel.prepareCardRecord(device.serial) { result ->
            result.fold(
                onSuccess = { target = it },
                onFailure = {
                    latestOnEvent("evt error " + (it.message ?: "获取直播通道参数失败"))
                },
            )
        }
    }

    // 2) 目标就绪后构造 LIVE GodSees 会话（事件回调里拿到 playUrl / 失败信息）。
    val session: GodSeesCardSession? = remember(target) {
        target?.let { t ->
            GodSeesEngine.newSession(
                sn = t.sn,
                productId = t.productId,
                playKey = t.playKey,
                ukey = t.ukey,
                playCookie = t.playCookie,
                sessionType = QHVCNetGodSees.QHVC_NET_GODSEES_SESSION_TYPE_LIVE,
                liveRelayEnabled = true,
            ) { ev ->
                when (ev) {
                    is GodSeesCardSession.Event.PlayUrl -> playUrl.value = ev.url
                    is GodSeesCardSession.Event.CreateFailed ->
                        latestOnEvent("evt error 设备通道建立失败（${ev.code}）：${ev.message}")
                    else -> {}
                }
            }
        }
    }

    // 2.1) 把当前直播会话 id 暴露给详情页：对讲必须复用同一个 LIVE 会话，
    //      否则 QHVCNetGodSees.sendAudio 找不到 relay_viewer（index[-1] wrong）。
    val latestOnSessionReady by rememberUpdatedState(onSessionReady)
    DisposableEffect(session) {
        val s = session
        if (s != null) latestOnSessionReady(s.sessionId)
        onDispose { if (s != null) latestOnSessionReady(null) }
    }

    // 3) SDK 就绪：已预热时上面同步拿到 isStarted，跳过异步回调；否则并行初始化。
    LaunchedEffect(device.serial, reloadKey) {
        if (sdkReady) return@LaunchedEffect
        GodSeesEngine.ensureStarted(context) { ok, msg ->
            sdkReady = ok
            if (!ok) latestOnEvent("fatal SDK 初始化失败：$msg")
        }
    }

    // 生命周期：退到后台立即静音（预览仍在解码但不出声），回到前台恢复用户选择的静音状态。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> runCatching { playerState.value?.setMute(true) }
                Lifecycle.Event.ON_START -> runCatching { playerState.value?.setMute(latestMuted) }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 4) 创建播放器 + 帧回调 → writeStream + 建立 LIVE 会话。
    DisposableEffect(sdkReady, session) {
        val s = session
        if (!sdkReady || s == null) {
            onDispose {}
        } else {
            var player: QHVCPlayer? = null
            try {
                // 必须在 QHVCSdk.init 成功后再构造（否则 mListenerInfo 未初始化）。
                val p = QHVCPlayer(context)
                player = p
                playerState.value = p
                installLivePlayerCallbacks(
                    player = p,
                    displayProvider = { displayState.value },
                    emit = { msg -> latestOnEvent(msg) },
                )
                // GodSees 帧回调（全局单钩子）：按 sid 过滤本会话，写进原生播放器。
                var frameNo = 0
                GodSees.setFrameDataHook { sid, type, ptr, len, pts, dts, flag, ctx ->
                    val pl = playerState.value
                    if (sid != s.sessionId || pl == null) {
                        0
                    } else {
                        val rc = runCatching {
                            pl.writeStream(pl.playerId, type, ptr, len, pts, dts, flag, ctx)
                        }.getOrDefault(-1)
                        frameNo++
                        if (frameNo <= 3 || frameNo % 200 == 0) {
                            Log.i(TAG, "writeStream #$frameNo type=$type len=$len pid=${pl.playerId} ctx=$ctx rc=$rc")
                        }
                        if (frameNo == 1) latestOnEvent("evt play")
                        rc
                    }
                }
                if (p.playerId != 0L) {
                    Log.i(TAG, "player ready pid=${p.playerId}")
                }
                displayState.value?.let { view ->
                    runCatching { p.setDisplay(view) }
                        .onFailure { Log.e(TAG, "setDisplay error", it) }
                }
                s.create()
            } catch (t: Throwable) {
                Log.e(TAG, "create player error", t)
                latestOnEvent("fatal ${t.javaClass.simpleName}: ${t.message.orEmpty()}")
            }
            onDispose {
                GodSees.setFrameDataHook(null)
                val pl = playerState.value ?: player
                playerState.value = null
                // 先静音再 stop/release，确保退出后原生音频线程立刻停，不残留声音。
                runCatching { pl?.setMute(true) }
                runCatching { pl?.stop() }
                runCatching { pl?.release() }
                runCatching { s.destroy() }
            }
        }
    }

    // 5) 拿到 playUrl + 视图 + 播放器后 setDataSource → prepareAsync。
    val url = playUrl.value
    val display = displayState.value
    val player = playerState.value
    LaunchedEffect(player, url, display) {
        val s = session ?: return@LaunchedEffect
        if (player == null || url == null || display == null || dsApplied) return@LaunchedEffect
        dsApplied = true
        try {
            val options = HashMap<String, Any>()
            // 与卡录像 record 场景同构的外部帧（writeStream）配置。
            options[IQHVCPlayerAdvanced.KEY_OPTION_SRC_OUTSIDE] = 1
            options[IQHVCPlayerAdvanced.KEY_OPTION_DECODE_MODE] =
                IQHVCPlayerAdvanced.LIVECLOUD_SMART_DECODE_MODE
            options[IQHVCPlayerAdvanced.KEY_OPTION_PLAY_MODE] = 6
            options[IQHVCPlayerAdvanced.KEY_OPTION_SESSION_ID] = s.sessionId
            // 直播低延迟低码流控制（官方直播日志 CLOUD_CONTROL_MODE_LOW_DELAY = 2）。
            options[IQHVCPlayerAdvanced.KEY_OPTION_CLOUD_CONTROL_MODE] =
                IQHVCPlayerAdvanced.CLOUD_CONTROL_MODE_LOW_DELAY
            options["playscene"] = "live"
            options["com.qihoo.videocloud.QHVCPlayer.streamType"] = "all"
            options["com.qihoo.videocloud.QHVCPlayer.bufferingEventNotifyDelayMS"] = 2000
            val t = target
            if (t != null && t.productId.isNotBlank()) {
                options["com.qihoo.videocloud.QHVCPlayer.product_id"] = t.productId
            }
            if (s.playKeyValue.isNotBlank()) {
                options[IQHVCPlayerAdvanced.KEY_OPTION_DECRYPT_KEY] = s.playKeyValue
            }
            Log.i(TAG, "setDataSource url=$url sid=${s.sessionId} options=$options")
            val rc = player.setDataSource(IQHVCPlayer.PLAYTYPE_LIVE, url, GodSeesEngine.APP_ID, options)
            Log.i(TAG, "setDataSource rc=$rc")
            if (rc != 0) {
                latestOnEvent("evt error setDataSource=$rc")
            } else {
                val prc = player.prepareAsync()
                Log.i(TAG, "prepareAsync rc=$prc")
                if (prc != 0) latestOnEvent("evt error prepareAsync=$prc")
            }
        } catch (t: Throwable) {
            Log.e(TAG, "setDataSource/prepare exception", t)
            latestOnEvent("evt error ${t.javaClass.simpleName}: ${t.message.orEmpty()}")
        }
    }

    // 6) 静音控制。
    LaunchedEffect(muted, player) {
        player?.let { runCatching { it.setMute(muted) } }
    }

    // 7) 渲染视图：TexturePlayView 由原生播放器输出；缩放/平移直接作用在 TextureView 自身，
    //    不能用 Compose 的 Modifier.graphicsLayer —— 实测 AndroidView 外层加 graphicsLayer 后
    //    放大状态下触摸命中会失效（单击/拖动都收不到事件）；而 View 自身的 scale/translation
    //    由 Android 标准触摸分发做逆变换，手势坐标自动落到画面本地坐标系。
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TexturePlayView(ctx).also { view ->
                displayState.value = view
                val gestures = NativeLiveGestures(view) { msg -> latestOnEvent(msg) }
                // 必须返回 true 消费触摸流：TexturePlayView 继承 TextureView 且未重写 onTouchEvent，
                // 默认返回 false —— 若此处也返回 false，系统只把 ACTION_DOWN 交给监听器，
                // 后续 MOVE/UP 会被父容器接管，双击/双指/拖动全部失效。
                view.setOnTouchListener { _, ev ->
                    gestures.onTouch(ev)
                    true
                }
                playerState.value?.let { p ->
                    runCatching { p.setDisplay(view) }
                        .onFailure { Log.e(TAG, "factory setDisplay error", it) }
                }
            }
        },
        update = { view ->
            displayState.value = view
            view.scaleX = zoom
            view.scaleY = zoom
            view.translationX = pan.x
            view.translationY = pan.y
        },
    )
}

/**
 * 原生播放器回调（对齐卡录像已验证的 installPlayerCallbacks）：
 *  - onPrepared：清空 mPlayerSettings（3.1.6 libjplayer 新 getter 兼容）→ start()；
 *  - onInfo：INFO_DEVICE_RENDER_QUERY_SURFACE 时把 TexturePlayView 的 SurfaceTexture 交给 native 渲染层，
 *    首帧/起播时通知界面清除缓冲提示；H265 硬解路径打日志；
 *  - onError：上报给界面。
 */
private fun installLivePlayerCallbacks(
    player: QHVCPlayer,
    displayProvider: () -> TexturePlayView?,
    emit: (String) -> Unit,
) {
    var surfaceBound = false
    player.setOnPreparedListener {
        Log.i(TAG, "onPrepared")
        runCatching {
            val f = QHVCPlayer::class.java.getDeclaredField("mPlayerSettings")
            f.isAccessible = true
            f.set(player, null)
        }.onFailure { Log.w(TAG, "clear mPlayerSettings failed: ${it.message}") }
        val src = runCatching { player.start() }.getOrDefault(-1)
        Log.i(TAG, "player.start rc=$src playerId=${player.playerId}")
        emit("evt ready")
        emit("evt play")
    }
    player.setOnErrorListener { what, extra1, extra2 ->
        Log.w(TAG, "player error what=$what extra=$extra1/$extra2")
        emit("evt error $what/$extra1/$extra2")
        true
    }
    player.setOnInfoListener { what, extra1, extra2 ->
        if (extra1 != IQHVCPlayer.INFO_DEVICE_RENDER_QUERY_SURFACE) {
            Log.i(TAG, "player info $what $extra1 $extra2")
        }
        if (extra1 == IQHVCPlayer.INFO_DEVICE_RENDER_FIRST_FRAME ||
            extra1 == IQHVCPlayer.INFO_LIVE_PLAY_START
        ) {
            emit("evt play")
        }
        if (what == IQHVCPlayer.INFO_PLAY_H265) {
            Log.i(TAG, "H265 硬解路径 extra=$extra1/$extra2")
        }
        if (extra1 == IQHVCPlayer.INFO_DEVICE_RENDER_QUERY_SURFACE) {
            val st = displayProvider()?.surfaceTexture
            if (st != null) {
                runCatching { player.setSurface("clearcam", st) }
                    .onFailure { Log.w(TAG, "setSurface failed: ${it.message}") }
                if (!surfaceBound) {
                    surfaceBound = true
                    Log.i(TAG, "QUERY_SURFACE -> setSurface bound, texture=$st")
                }
            }
        }
    }
}

/**
 * 原生视图手势识别（与 WebView 版协议一致）：
 *  - 单击：`gesture tap`（延后 doubleTapTimeout 确认不是双击再上报，用于唤出全屏悬浮按钮）
 *  - 双击：`gesture dbltap <xRatio> <yRatio>`
 *  - 双指缩放：`gesture pinch <scaleRatio> <cxRatio> <cyRatio>`
 *  - 单指拖动：`gesture panpx <dxPx> <dyPx>`
 *  - 任何触摸按下：`gesture down`（仅用于刷新界面自动隐藏计时）
 */
private class NativeLiveGestures(
    private val view: android.view.View,
    private val emit: (String) -> Unit,
) {
    private val density = view.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(view.context).scaledTouchSlop.toFloat()
    private val doubleTapSlop = 56f * density
    private val doubleTapTimeout = 320L
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var pinching = false
    private var prevDist = 0f
    private var lastTapTime = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var doubleHandled = false
    private var pendingTap: Runnable? = null

    private fun fmt(v: Float): String = String.format(Locale.US, "%.4f", v)
    private fun fmtPx(v: Float): String = String.format(Locale.US, "%.1f", v)
    private fun rx(x: Float): Float = if (view.width > 0) x / view.width else 0.5f
    private fun ry(y: Float): Float = if (view.height > 0) y / view.height else 0.5f
    private fun dist(ev: MotionEvent, a: Int, b: Int) =
        hypot(ev.getX(a) - ev.getX(b), ev.getY(a) - ev.getY(b))

    private fun cancelPendingTap() {
        pendingTap?.let { view.removeCallbacks(it) }
        pendingTap = null
    }

    fun onTouch(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pinching = false; moved = false; doubleHandled = false
                downX = ev.x; downY = ev.y; lastX = downX; lastY = downY
                downTime = ev.eventTime
                emit("gesture down")
                val dt = ev.eventTime - lastTapTime
                if (lastTapTime != 0L && dt in 1..doubleTapTimeout &&
                    hypot(downX - lastTapX, downY - lastTapY) <= doubleTapSlop
                ) {
                    // 第二击：取消待上报的单击，识别为双击
                    cancelPendingTap()
                    doubleHandled = true; lastTapTime = 0L
                    Log.i(TAG, "gesture dbltap x=${fmt(rx(downX))} y=${fmt(ry(downY))}")
                    emit("gesture dbltap ${fmt(rx(downX))} ${fmt(ry(downY))}")
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (ev.pointerCount >= 2) {
                pinching = true; moved = true
                cancelPendingTap(); lastTapTime = 0L
                prevDist = dist(ev, 0, 1)
            }
            MotionEvent.ACTION_MOVE -> {
                if (pinching && ev.pointerCount >= 2) {
                    val d = dist(ev, 0, 1)
                    if (prevDist > 1f && d > 1f) {
                        val ratio = d / prevDist
                        if (abs(ratio - 1f) > 0.002f) {
                            emit(
                                "gesture pinch ${fmt(ratio)} " +
                                    "${fmt(rx((ev.getX(0) + ev.getX(1)) / 2))} " +
                                    "${fmt(ry((ev.getY(0) + ev.getY(1)) / 2))}",
                            )
                        }
                    }
                    prevDist = d
                } else if (!pinching && ev.pointerCount == 1) {
                    val x = ev.x; val y = ev.y; val dx = x - lastX; val dy = y - lastY
                    if (!moved && hypot(x - downX, y - downY) > touchSlop) {
                        moved = true
                        Log.i(TAG, "gesture pan start")
                        cancelPendingTap(); lastTapTime = 0L
                    }
                    if (moved && (dx != 0f || dy != 0f)) emit("gesture panpx ${fmtPx(dx)} ${fmtPx(dy)}")
                    lastX = x; lastY = y
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val remain = if (ev.actionIndex == 0) 1 else 0
                if (ev.pointerCount - 1 == 1) {
                    lastX = ev.getX(remain); lastY = ev.getY(remain)
                    pinching = false; prevDist = 0f; moved = true
                } else if (ev.pointerCount - 1 >= 2) prevDist = 0f
            }
            MotionEvent.ACTION_UP -> {
                val dt = ev.eventTime - downTime
                val d = hypot(ev.x - downX, ev.y - downY)
                if (!pinching && !doubleHandled && !moved && dt <= 300 && d <= touchSlop * 2) {
                    lastTapTime = ev.eventTime; lastTapX = downX; lastTapY = downY
                    // 延后确认：若超时前没有第二击，则上报单击
                    cancelPendingTap()
                    val r = Runnable {
                        pendingTap = null
                        if (lastTapTime != 0L) {
                            lastTapTime = 0L
                            Log.i(TAG, "gesture single tap")
                            emit("gesture tap")
                        }
                    }
                    pendingTap = r
                    view.postDelayed(r, doubleTapTimeout + 40L)
                }
                pinching = false; prevDist = 0f
            }
            MotionEvent.ACTION_CANCEL -> {
                pinching = false; prevDist = 0f; lastTapTime = 0L
                cancelPendingTap()
            }
        }
    }
}
