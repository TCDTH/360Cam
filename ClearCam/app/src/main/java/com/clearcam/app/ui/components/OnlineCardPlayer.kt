package com.clearcam.app.ui.components

import com.clearcam.app.ui.theme.CC
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.clearcam.app.data.model.CameraDevice
import com.clearcam.app.data.model.CloudEvent
import com.clearcam.app.data.model.UiState
import com.clearcam.app.data.sdcard.CardRecordTarget
import com.clearcam.app.data.sdcard.GodSeesCardSession
import com.clearcam.app.data.sdcard.GodSeesEngine
import com.clearcam.app.data.sdcard.RecordPiece
import com.clearcam.app.data.store.DownloadStore
import com.clearcam.app.ui.AppViewModel
import com.qihoo.livecloud.view.TexturePlayView
import com.qihoo.videocloud.api.QHVCNetGodSees
import com.qihoo.videocloud.IQHVCPlayer
import com.qihoo.videocloud.IQHVCPlayerAdvanced
import com.qihoo.videocloud.QHVCPlayer
import com.qihoo.videocloud.godsees.GodSees
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.Text
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

private const val TAG = "OnlineCardPlayer"

/** 在线卡录像播放器的可观察状态（Compose Snapshot 状态，回调线程统一 post 到主线程写）。 */
private class OnlineState {
    val status = mutableStateOf<String?>("正在初始化卡录像 SDK…")
    val error = mutableStateOf<String?>(null)
    val playUrl = mutableStateOf<String?>(null)
    val pieces = mutableStateOf<List<RecordPiece>>(emptyList())
    /** 时间轴接口拿不到时，用播放位置回调反向合成的「已确认有录像」片段（进度条蓝块）。 */
    val seenPieces = mutableStateOf<List<RecordPiece>>(emptyList())
    val currentIndex = mutableIntStateOf(-1)
    val positionMs = mutableStateOf<Long?>(null)
    val paused = mutableStateOf(false)
    val speed = mutableFloatStateOf(1f)
    val prepared = mutableStateOf(false)
    /** 是否已对当前播放器调用过 setDataSource（避免重复设置）。 */
    val dsApplied = mutableStateOf(false)
    val display = mutableStateOf<TexturePlayView?>(null)
    /** 视频宽高比（首帧后从 SurfaceTexture 读真实解码尺寸，默认按 1080P 横屏 16:9）。 */
    val aspect = mutableFloatStateOf(16f / 9f)
    /** 播放器实例。注意：必须在 QHVCSdk.init 成功之后才能 new QHVCPlayer()， */
    /** 否则其构造函数会因 QHVCSdk.getConfig()==null 提前 return，mListenerInfo 为 null。 */
    val player = mutableStateOf<QHVCPlayer?>(null)
    /** 是否正在手动录制卡录像（点录制按钮开始，再点停止）。 */
    val recording = mutableStateOf(false)
    /** 录制起点的录像时刻（墙钟毫秒，即视频内容的开始时间）。 */
    val recordStartWallMs = mutableLongStateOf(0L)
    /** 停止录制时的录像时刻（墙钟毫秒，即视频内容的结束时间）。 */
    val recordEndWallMs = mutableLongStateOf(0L)
    /** 已录时长（毫秒，录制中实时递增）。 */
    val recordElapsedMs = mutableLongStateOf(0L)
    /** 录制状态提示（录制中 / 已保存 / 失败）。 */
    val recordStatus = mutableStateOf<String?>(null)
}

/**
 * 在线卡录像播放面板（嵌入详情页，对齐官方：回放不弹窗）：通过 GodSee P2P SDK 的网络通道（P2P / 中继）
 * 直接读取摄像机 TF 卡上的录像时间轴，按墙钟时刻定位播放。
 *
 * 自动授权链路（无需智汇云 AppId/AK/SK）：
 * ensureStarted → 播放器 setDataSource(flashUrl) → onPrepared → pullRemoteDeviceDataStream("")
 * → getGodSeesRecordTimeline → onGodSeesRecordTimeline → setGodSeesRecordSeek(pos, end)。
 */
@Composable
fun CardReplayPanel(
    device: CameraDevice,
    target: CardRecordTarget,
    viewModel: AppViewModel,
    modifier: Modifier = Modifier,
    /** 详情页注入的页签栏（实时画面 / 云录像 / 卡录像），渲染在画面与控制区之间。 */
    headerSlot: @Composable () -> Unit = {},
    onBack: () -> Unit = {},
    /** 全屏横屏：只保留画面 + 悬浮退出全屏按钮 + 右下角录制按钮。 */
    fullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
) {
    val context = LocalContext.current
    val state = remember { OnlineState() }
    // 单击画面唤出中心全屏按钮：2 秒无操作自动隐藏，再次单击画面则隐藏（与实时画面同一套规则）
    var showFullscreenButton by remember { mutableStateOf(false) }
    LaunchedEffect(showFullscreenButton) {
        if (showFullscreenButton) {
            delay(2000)
            showFullscreenButton = false
        }
    }
    LaunchedEffect(fullscreen) { showFullscreenButton = false }
    val hourFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
    val sessionRef = remember { mutableStateOf<GodSeesCardSession?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val syncScope = rememberCoroutineScope()

    /** 当天云端事件（时间轴节点数据），按设备 + 所选日期拉取。 */
    val events = remember { mutableStateOf<List<CloudEvent>>(emptyList()) }
    val eventsError = remember { mutableStateOf(false) }
    /** 卡录像浏览日期（官方左下角日期胶囊），切换后重拉事件并定位到当天最新一段。 */
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var showDatePicker by remember { mutableStateOf(false) }
    val dateSeekPending = remember { mutableStateOf(false) }
    val dateSeekTarget = remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(device.serial, selectedDate, attempt) {
        eventsError.value = false
        val date = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.CHINA).format(selectedDate)
        viewModel.loadPlaybackEvents(device, date) { st ->
            when (st) {
                is UiState.Success -> {
                    events.value = st.data
                    eventsError.value = false
                    // 官方 record_seek 需要一个 UI 选定的起始时刻：取云端最新事件时间，
                    // 保证 seek 落在有录像的位置（事件型录像也不会扑空）。
                    st.data.firstOrNull()?.eventTime?.let { t ->
                        sessionRef.value?.initialSeekMs = t
                    }
                    // 日期胶囊切换后：定位到该天最新一段事件录像；无事件则提示。
                    if (dateSeekPending.value) {
                        dateSeekPending.value = false
                        dateSeekTarget.value = st.data.firstOrNull()?.eventTime ?: -1L
                    }
                }
                is UiState.Error -> {
                    eventsError.value = true
                    if (dateSeekPending.value) {
                        dateSeekPending.value = false
                        dateSeekTarget.value = -1L
                    }
                }
                else -> {}
            }
        }
    }
    val session = remember(target.sn, attempt) {
        GodSeesEngine.newSession(
            sn = target.sn,
            productId = target.productId,
            playKey = target.playKey,
            ukey = target.ukey,
            playCookie = target.playCookie,
        ) { ev ->
            when (ev) {
                is GodSeesCardSession.Event.Created -> {
                    if (state.playUrl.value == null) state.status.value = "会话已创建，等待播放地址…"
                }

                is GodSeesCardSession.Event.PlayUrl -> {
                    state.playUrl.value = ev.url
                    state.status.value = "正在缓冲在线卡录像…"
                }

                is GodSeesCardSession.Event.Timeline -> {
                    state.pieces.value = ev.pieces
                    val seg = ev.pieces.firstOrNull()
                    if (seg == null) {
                        state.status.value = "设备储存卡上没有可回放的录像"
                    } else {
                        state.currentIndex.intValue = 0
                        state.positionMs.value = seg.startMs
                        state.status.value = "正在定位到 ${hourFmt.format(Date(seg.startMs))}…"
                        val rc = sessionRef.value?.seek(seg.startMs, seg.endMs) ?: -1
                        if (rc != 0) {
                            state.status.value = null
                            state.error.value = "定位录像失败（setGodSeesRecordSeek 返回 $rc）"
                        }
                    }
                }

                is GodSeesCardSession.Event.Position -> {
                    val list = state.pieces.value
                    val seg = list.getOrNull(state.currentIndex.intValue)
                    var wall = ev.timestampMs
                    if (wall < 1_000_000_000_000L && seg != null) wall = seg.startMs + wall
                    state.positionMs.value = wall
                    // 画面已在该时刻真实出帧推进 → 定位/缓冲提示即刻清除。
                    // 不能只依赖 SeekComplete：旧 jar 的该回调经常不派发，
                    // 「正在定位到…」会永远盖在画面中间。
                    val st = state.status.value
                    if (st?.startsWith("正在定位") == true || st?.startsWith("正在回放") == true) {
                        state.status.value = null
                    }
                    if (seg == null || wall !in seg.startMs..seg.endMs) {
                        val newIdx = list.indexOfFirst { it.covers(wall) }
                        if (newIdx >= 0) state.currentIndex.intValue = newIdx
                    }
                    // SDK 时间轴拿不到（get_record_timeline no-found）时，用播放位置
                    // 反向合成「已确认有录像」片段：连续到达的位置自动延长蓝块。
                    if (wall >= 1_000_000_000_000L && state.seenPieces.value.none { it.covers(wall) }) {
                        val seen = state.seenPieces.value
                        val last = seen.lastOrNull()
                        state.seenPieces.value = if (last != null && wall in last.startMs..last.endMs + 15_000L) {
                            seen.dropLast(1) + last.copy(durationMs = wall + 5_000L - last.startMs)
                        } else {
                            (seen + RecordPiece(wall - 1_000L, 6_000L)).sortedBy { it.startMs }
                        }
                    }
                }

                is GodSeesCardSession.Event.RecordSeek -> {
                    if (ev.rc == 0) {
                        state.status.value = "正在回放 ${hourFmt.format(Date(ev.positionMs))} 起的卡录像…"
                    } else {
                        state.status.value = null
                        state.error.value = "定位卡录像失败（record_seek 返回 ${ev.rc}）"
                    }
                }

                GodSeesCardSession.Event.SeekComplete -> {
                    state.status.value = null
                    state.error.value = null
                }

                GodSeesCardSession.Event.PlayComplete -> {
                    state.status.value = "本段录像播放结束"
                    state.paused.value = true
                }

                is GodSeesCardSession.Event.SdkError -> {
                    state.error.value = "SDK 回调错误（code=${ev.code}）"
                    state.status.value = null
                }

                is GodSeesCardSession.Event.Rate -> {
                    if (ev.rate > 0.0) state.speed.floatValue = ev.rate.toFloat()
                }

                is GodSeesCardSession.Event.CreateFailed -> {
                    state.status.value = null
                    state.error.value = "创建卡录像会话失败（${ev.code}）：" + ev.message.ifBlank { "设备无响应或不在线" }
                }
            }
        }.also { sessionRef.value = it }
    }

    // 隐性 LIVE(1) 会话：对讲 UI 已迁至实时预览页（TalkButton），但此会话必须保留——
    // 它先于 RECORD 会话建立并消耗 p2p_pre 句柄，RECORD 会话才会走
    // 「水滴事件 → playV2 relay」链路（见下方 DisposableEffect 注释）。
    val talkSession = remember(target.sn, attempt) {
        GodSeesEngine.newSession(
            sn = target.sn,
            productId = target.productId,
            playKey = target.playKey,
            ukey = target.ukey,
            playCookie = target.playCookie,
            sessionType = QHVCNetGodSees.QHVC_NET_GODSEES_SESSION_TYPE_LIVE,
        ) { }
    }

    DisposableEffect(session, talkSession) {
        var disposed = false
        state.status.value = "正在初始化卡录像 SDK…"
        state.error.value = null
        state.prepared.value = false
        state.dsApplied.value = false
        state.playUrl.value = null
        state.seenPieces.value = emptyList()
        GodSeesEngine.ensureStarted(context) { ok, msg ->
            if (disposed) return@ensureStarted
            if (!ok) {
                state.status.value = null
                state.error.value = msg
                return@ensureStarted
            }
            try {
                // 必须在 QHVCSdk.init 成功后再构造播放器：否则 mListenerInfo 未初始化，
                // 后续 setOnPreparedListener 会抛 NPE。
                val p = QHVCPlayer(context)
                installQhvcPlayerCallbacks(
                    player = p,
                    tag = TAG,
                    displayProvider = { state.display.value },
                    onPrepared = {
                        state.prepared.value = true
                        state.status.value = "正在缓冲在线卡录像…"
                    },
                    onError = { what, extra1, extra2 ->
                        state.status.value = null
                        state.error.value = "播放器错误（$what / $extra1 / $extra2）：设备无响应、令牌被拒或网络不可达"
                    },
                    onInfo = { _, extra1, _ ->
                        // 首帧已渲染 / 起播：清掉缓冲提示，避免画面出来后仍显示「等待时间轴」。
                        if (extra1 == IQHVCPlayer.INFO_DEVICE_RENDER_FIRST_FRAME ||
                            extra1 == IQHVCPlayer.INFO_LIVE_PLAY_START
                        ) {
                            state.status.value = null
                            state.error.value = null
                        }
                    },
                )
                state.player.value = p
                // 3.1.6 官方链路：GodSees 帧回调 → QHVCPlayer.writeStream。
                // setDataSource 必须带 writeStream=1（srcOutSide），否则播放器不会消费外部帧。
                installFrameDataHook(
                    tag = TAG,
                    sid = session.sessionId,
                    playerProvider = { state.player.value },
                    logEvery = 100,
                )
                state.display.value?.let { view ->
                    try {
                        p.setDisplay(view)
                    } catch (t: Throwable) {
                        Log.e(TAG, "setDisplay error", t)
                        state.error.value = "绑定渲染视图失败：${t.message.orEmpty()}"
                    }
                }
                state.status.value = "SDK 已就绪，正在建立设备通道…"
                // 不调用 preConnect：一旦存在可用的 p2p_pre 句柄，RECORD 会话会选择
                // conn_type[p2p]，不再触发水滴 shuidi_send_command_to_device 事件，
                // 拿不到 playV2 的 relay token（qos_wait_token_res timeout err_code[133]）。
                // 官方 RECORD 走 relay 是因为 p2p_pre 句柄已被 LIVE 会话消耗。
                // 官方顺序：LIVE 先建，再建 RECORD 独占 playV2 relay 卡录像流。
                talkSession.create()
                val main = Handler(Looper.getMainLooper())
                main.postDelayed({
                    if (!disposed) session.create()
                }, 1500L)
            } catch (t: Throwable) {
                Log.e(TAG, "create player error", t)
                state.status.value = null
                state.error.value = "创建播放器失败：${t.javaClass.simpleName} ${t.message.orEmpty()}"
            }
        }
        onDispose {
            disposed = true
            GodSees.setFrameDataHook(null)
            state.prepared.value = false
            state.dsApplied.value = false
            val p = state.player.value
            state.player.value = null
            if (p != null) {
                // 先静音再 stop 再 release：只调 release 在部分机型上原生音频线程不会立刻停，
                // 退出页面后还会残留声音。
                runCatching { p.setMute(true) }
                runCatching { p.stop() }.onFailure { Log.w(TAG, "player.stop: ${it.message}") }
                runCatching { p.release() }.onFailure { Log.w(TAG, "player.release: ${it.message}") }
            }
            talkSession.destroy()
            session.destroy()
        }
    }

    // 生命周期：退到后台时静音并暂停卡录像，回到前台恢复，避免后台继续出声/拉流。
    val lifecycleOwner = LocalLifecycleOwner.current
    val mutedByBackground = remember { mutableStateOf(false) }
    val pausedByBackground = remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    val p = state.player.value
                    if (p != null) {
                        runCatching { p.setMute(true) }
                        mutedByBackground.value = true
                        if (state.prepared.value && !state.paused.value) {
                            val rc = sessionRef.value?.pause() ?: -1
                            if (rc == 0) {
                                state.paused.value = true
                                pausedByBackground.value = true
                            }
                        }
                    }
                }
                Lifecycle.Event.ON_START -> {
                    if (mutedByBackground.value) {
                        mutedByBackground.value = false
                        runCatching { state.player.value?.setMute(false) }
                    }
                    if (pausedByBackground.value) {
                        pausedByBackground.value = false
                        if (state.paused.value) {
                            val rc = sessionRef.value?.resume() ?: -1
                            if (rc == 0) state.paused.value = false
                        }
                    }
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val url = state.playUrl.value
    val display = state.display.value
    val player = state.player.value
    LaunchedEffect(session, url, display, player) {
        if (player != null && url != null && display != null &&
            !state.prepared.value && !state.dsApplied.value
        ) {
            state.dsApplied.value = true
            try {
                val options = HashMap<String, Any>()
                // 官方 3.1.6 卡录像（playscene=record）播放器配置，
                // 见 android_player_20261217_225023_000.log_0 的 setDataSource options 日志。
                options[IQHVCPlayerAdvanced.KEY_OPTION_SRC_OUTSIDE] = 1
                options[IQHVCPlayerAdvanced.KEY_OPTION_DECODE_MODE] =
                    IQHVCPlayerAdvanced.LIVECLOUD_SMART_DECODE_MODE
                options[IQHVCPlayerAdvanced.KEY_OPTION_PLAY_MODE] = 6
                options[IQHVCPlayerAdvanced.KEY_OPTION_SESSION_ID] = session.sessionId
                options[IQHVCPlayerAdvanced.KEY_OPTION_CLOUD_CONTROL_MODE] =
                    IQHVCPlayerAdvanced.CLOUD_CONTROL_MODE_CARD_REC
                options["playscene"] = "record"
                options["com.qihoo.videocloud.QHVCPlayer.streamType"] = "all"
                options["com.qihoo.videocloud.QHVCPlayer.bufferingEventNotifyDelayMS"] = 2000
                if (target.productId.isNotBlank()) {
                    options["com.qihoo.videocloud.QHVCPlayer.product_id"] = target.productId
                }
                if (session.playKeyValue.isNotBlank()) {
                    options[IQHVCPlayerAdvanced.KEY_OPTION_DECRYPT_KEY] = session.playKeyValue
                }
                Log.i(TAG, "setDataSource start url=$url sid=${session.sessionId} options=$options")
                val rc = player.setDataSource(IQHVCPlayer.PLAYTYPE_LIVE, url, GodSeesEngine.APP_ID, options)
                Log.i(TAG, "setDataSource rc=$rc")
                if (rc != 0) {
                    state.error.value = "设置播放源失败（setDataSource 返回 $rc）"
                    state.status.value = null
                } else {
                    val prc = player.prepareAsync()
                    Log.i(TAG, "prepareAsync rc=$prc")
                    if (prc != 0) {
                        state.status.value = null
                        state.error.value = "准备播放器失败（prepareAsync 返回 $prc）"
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "setDataSource/prepare exception", t)
                state.error.value = "设置播放源异常：${t.javaClass.simpleName} ${t.message.orEmpty()}"
                state.status.value = null
            }
        }
    }

    // 卡录像播放中保持屏幕常亮；暂停 / 播完 / 退到后台 / 退出卡录像页时恢复系统息屏时间
    KeepScreenOn(state.prepared.value && !state.paused.value && state.error.value == null)

    Box(modifier = modifier.fillMaxSize().background(CC.pageBg)) {
        val pieces = state.pieces.value
        val current = pieces.getOrNull(state.currentIndex.intValue)
        val position = state.positionMs.value
        val wallMs: Long = when {
            current != null && position != null && position in current.startMs..current.endMs -> position
            current != null && position != null && position < 1_000_000_000_000L -> current.startMs + position
            // 无 SDK 时间轴片段时直接用设备回的墙钟位置（record_seek 回放链路）
            position != null -> position
            current != null -> current.startMs
            else -> 0L
        }

        fun seekTo(timeMs: Long) {
            val targetSeg = pieces.firstOrNull { it.covers(timeMs) }
            // 时间轴片段缺失时也允许直接定位：设备会从最近一段录像开始推流（官方 end=-1 行为）。
            state.currentIndex.intValue = targetSeg?.let { pieces.indexOf(it) } ?: -1
            state.positionMs.value = timeMs
            state.paused.value = false
            state.status.value = "正在定位到 ${hourFmt.format(Date(timeMs))}…"
            val rc = session.seek(timeMs, targetSeg?.endMs ?: -1L)
            if (rc != 0) {
                state.status.value = null
                state.error.value = "定位失败（返回 $rc）"
            }
        }

        /** 把毫秒时长格式化成 mm:ss（超过 1 小时显示 hh:mm:ss）。 */
        fun fmtDur(ms: Long): String {
            val total = (ms / 1000).coerceAtLeast(0)
            val h = total / 3600
            val m = (total % 3600) / 60
            val s = total % 60
            return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
            else String.format(Locale.US, "%02d:%02d", m, s)
        }

        /**
         * 开始录制（对齐官方卡录像「录制」按钮）：用播放器的 startRecorder 把当前播放流录成 MP4，
         * 写到应用私有缓存，点停止后搬到公共 Download/360Cam。
         * 同时记录录制起点（录像时间）与已录时长，供状态栏实时提示。
         */
        fun startRecording() {
            val player = state.player.value
            if (player == null) {
                state.recordStatus.value = "播放器尚未就绪"
                return
            }
            if (state.recording.value) return
            if (position == null || wallMs <= 0L) {
                state.recordStatus.value = "请先定位到有录像的时间点"
                return
            }
            if (state.paused.value) {
                // 暂停中没有新帧，先恢复播放再录
                val rc = session.resume()
                if (rc == 0) state.paused.value = false
            }
            val startWall = wallMs
            val name = "卡录像_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(startWall))}.mp4"
            val tmp = File(context.cacheDir, "rec_${System.currentTimeMillis()}.mp4")
            val listener = object : IQHVCPlayerAdvanced.OnRecordListener {
                override fun onRecordSuccess() {
                    Handler(Looper.getMainLooper()).post {
                        val elapsed = state.recordElapsedMs.longValue
                        val endWall = state.recordEndWallMs.longValue.takeIf { it > startWall }
                            ?: (startWall + elapsed)
                        val saved = runCatching {
                            if (tmp.exists() && tmp.length() > 0) {
                                DownloadStore.copyFileToDownload(context, tmp, name)
                            } else null
                        }.getOrNull()
                        state.recording.value = false
                        state.recordStatus.value = if (saved != null) {
                            "已录制 ${hourFmt.format(Date(startWall))}–${hourFmt.format(Date(endWall))}" +
                                "（时长 ${fmtDur(endWall - startWall)}），已保存到 $saved"
                        } else {
                            "录制失败，请重试"
                        }
                        tmp.delete()
                    }
                }

                @Suppress("UNUSED_PARAMETER")
                override fun onRecordFailed(code: Int) {
                    Handler(Looper.getMainLooper()).post {
                        state.recording.value = false
                        state.recordStatus.value = "录制失败（$code）"
                        tmp.delete()
                    }
                }
            }
            val rc = runCatching {
                player.startRecorder(tmp.absolutePath, IQHVCPlayerAdvanced.RECORDER_FORMAT_MP4, null, listener)
            }.getOrDefault(-1)
            if (rc != 0) {
                state.recordStatus.value = "开始录制失败（$rc）"
                tmp.delete()
                return
            }
            state.recording.value = true
            state.recordStartWallMs.longValue = startWall
            state.recordEndWallMs.longValue = 0L
            state.recordElapsedMs.longValue = 0L
            state.recordStatus.value = null
            val startedAt = System.currentTimeMillis()
            syncScope.launch {
                while (state.recording.value) {
                    delay(250)
                    state.recordElapsedMs.longValue = System.currentTimeMillis() - startedAt
                }
            }
        }

        /** 停止录制（并把停止时刻记为录像内容的结束时间）。 */
        fun stopRecording(wallAtStop: Long) {
            if (!state.recording.value) return
            state.recordEndWallMs.longValue = wallAtStop
            runCatching { state.player.value?.stopRecorder() }
        }

        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().then(if (fullscreen) Modifier.background(Color.Black) else Modifier),
            contentAlignment = Alignment.TopCenter,
        ) {
            // 官方样式：竖屏画面 16:9 铺满屏宽；全屏时按真实比例居中，不拉伸。
            val aspect = state.aspect.floatValue
            val fitW = if (fullscreen) minOf(maxWidth, maxHeight * aspect) else maxWidth
            val videoH = fitW / aspect
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (fullscreen) Arrangement.Center else Arrangement.Top,
        ) {
            // 顶部画面（16:9，左上角返回箭头叠在画面上，与实时画面/云录像回放位置一致）
            Box(
                modifier = Modifier.width(fitW).height(videoH).background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                AndroidView(
                    // 不加 fillMax 系修饰：宽高约束冲突时 aspectRatio 会 fallback 成拉伸。
                    // 宽松约束下 aspectRatio 自取最大 16:9 矩形并居中，TextureView 默认把
                    // 16:9 解码 buffer 拉伸到该 bounds，比例一致即无变形。
                    modifier = Modifier.aspectRatio(aspect),
                    factory = { ctx ->
                        TexturePlayView(ctx).also { view ->
                            state.display.value = view
                            val p = state.player.value
                            if (p != null) {
                                try {
                                    p.setDisplay(view)
                                } catch (t: Throwable) {
                                    Log.e(TAG, "setDisplay error", t)
                                    state.error.value = "绑定渲染视图失败：${t.message.orEmpty()}"
                                }
                            }
                        }
                    },
                )
                // 单击画面切换中心全屏按钮显隐：透明覆盖层位于返回/悬浮按钮之下，按钮点击优先消费
                Box(
                    modifier = Modifier.fillMaxSize().pointerInput(fullscreen) {
                        detectTapGestures {
                            showFullscreenButton = !showFullscreenButton
                            Log.i(TAG, "tap -> ${if (showFullscreenButton) "shown" else "hidden"} fullscreen=$fullscreen")
                        }
                    }
                )
                val error = state.error.value
                val status = state.status.value
                // 兜底：定位/回放过渡类提示 10 秒后自动消失，
                // 防止 SeekComplete 等回调丢失导致提示永久遮挡画面。
                LaunchedEffect(status) {
                    if (status?.startsWith("正在定位") == true || status?.startsWith("正在回放") == true) {
                        kotlinx.coroutines.delay(10_000)
                        if (state.status.value == status) state.status.value = null
                    }
                }
                if (error != null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(24.dp).background(Color(0xCC000000)).padding(16.dp),
                    ) {
                        Text(error, color = Color.White)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                // 重建会话与播放器（destroy 后的 session 不可复用）
                                state.error.value = null
                                state.status.value = "正在重试…"
                                attempt++
                            }) { Text("重试") }
                        }
                    }
                } else if (status != null) {
                    Text(status, color = Color.White)
                }
                // 左上角返回箭头（与实时画面/云录像回放一致；全屏时隐藏，靠中心按钮或系统返回）
                if (!fullscreen) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color(0x4D000000))
                            .clickable(onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = OfficialIcons.Back,
                            contentDescription = "返回",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }

                // 单击画面唤出的中心全屏按钮：半透明圆形底，2 秒无操作自动隐藏，再次单击画面隐藏
                if (showFullscreenButton) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(Color(0x66000000))
                            .clickable {
                                showFullscreenButton = false
                                onToggleFullscreen()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (fullscreen) OfficialIcons.FullscreenExit else OfficialIcons.Fullscreen,
                            contentDescription = if (fullscreen) "退出全屏" else "全屏播放",
                            tint = Color.White,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }

                // 全屏播放：画面右下角常驻半透明录制按钮（点一次开始，再点停止）
                if (fullscreen) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(16.dp)
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color(0x66000000))
                            .clickable {
                                if (state.recording.value) stopRecording(wallMs) else startRecording()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (state.recording.value) 18.dp else 20.dp)
                                .clip(if (state.recording.value) RoundedCornerShape(3.dp) else CircleShape)
                                .background(Color(0xFFE53935)),
                        )
                    }
                }
            }

            // 全屏只显示画面 + 悬浮按钮 + 右下角录制按钮，页签与控制区隐藏
            if (!fullscreen) {
            // 页签栏（实时画面 / 云录像 / 卡录像），由详情页注入，位于画面与控制区之间
            headerSlot()

            // 控制区（官方白底样式）：占满画面与页签栏以下的剩余高度，片段列表随之铺到底
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).background(CC.cardBg).padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (current != null) {
                            "卡录像 ${hourFmt.format(Date(current.startMs))}–${hourFmt.format(Date(current.endMs))}"
                        } else "卡录像",
                        color = CC.textSecondary,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = if (position != null) hourFmt.format(Date(wallMs)) else "--:--:--",
                        color = CC.textPrimary,
                        fontWeight = FontWeight.Medium,
                    )
                }

                // 时间轴：全天 24h 窗口，录像片段青绿色块、白色游标 + ▶时间胶囊（官方样式）。
                // 点击 / 拖动按墙钟时刻 seek（拖动松手才触发，避免密集中断 P2P 通道）。
                val dayStart = remember(selectedDate) {
                    selectedDate.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                }
                val dayEnd = dayStart + 24 * 3600_000L
                // 云端事件视作录像片段（官方片段列表即事件录像段），与 SDK/播放位置片段合并成块。
                val eventPieces = remember(events.value) {
                    events.value.map { e ->
                        RecordPiece(e.eventTime, (if (e.durationSec > 0) e.durationSec else 20) * 1000L)
                    }
                }
                TimelineBar(
                    windowStart = dayStart,
                    windowEnd = dayEnd,
                    pieces = mergePieces(pieces + eventPieces, state.seenPieces.value),
                    positionMs = wallMs,
                    futureFromMs = if (selectedDate == LocalDate.now()) System.currentTimeMillis() else null,
                    onSeek = { seekTo(it) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                )
                if (eventsError.value && events.value.isEmpty()) {
                    Text(
                        text = "云端事件加载失败，仅显示已播放到的片段",
                        color = CC.textSecondary,
                        fontSize = 10.sp,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    IconButton(onClick = {
                        val idx = state.currentIndex.intValue
                        val prev = pieces.getOrNull(idx - 1)
                        if (prev != null) seekTo(prev.startMs)
                    }) {
                        Icon(Icons.Filled.SkipPrevious, contentDescription = "上一段", tint = CC.teal)
                    }
                    IconButton(onClick = {
                        // 只要播放器已就绪即可暂停/继续：不能以 current != null 为前提，
                        // 否则 SDK 时间轴缺失（走 seenPieces 兜底）时暂停按钮点了没反应。
                        if (!state.prepared.value) return@IconButton
                        if (state.paused.value) {
                            val rc = session.resume()
                            Log.i(TAG, "resume rc=$rc")
                            if (rc == 0) state.paused.value = false else state.error.value = "恢复播放失败（返回 $rc）"
                        } else {
                            val rc = session.pause()
                            Log.i(TAG, "pause rc=$rc")
                            if (rc == 0) state.paused.value = true else state.error.value = "暂停失败（返回 $rc）"
                        }
                    }) {
                        Icon(
                            imageVector = if (state.paused.value) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = if (state.paused.value) "继续" else "暂停",
                            tint = CC.teal,
                        )
                    }
                    IconButton(onClick = {
                        val next = when {
                            state.speed.floatValue < 1.5f -> 2f
                            state.speed.floatValue < 3.9f -> 4f
                            else -> 1f
                        }
                        state.speed.floatValue = next
                        val rc = session.setRate(next.toDouble())
                        if (rc != 0) state.error.value = "切换倍速失败（返回 $rc）"
                    }) {
                        Text("${trimSpeed(state.speed.floatValue)}×", color = CC.teal, fontWeight = FontWeight.Medium)
                    }
                    IconButton(onClick = {
                        val idx = state.currentIndex.intValue
                        val next = pieces.getOrNull(idx + 1) ?: pieces.firstOrNull()
                        if (next != null) seekTo(next.startMs)
                    }) {
                        Icon(Icons.Filled.SkipNext, contentDescription = "下一段", tint = CC.teal)
                    }
                    // 录制按钮（对齐官方卡录像「录制」）：点一次开始录制，再点停止并保存到 Download/360Cam；
                    // 录制起止时间与时长在下方状态栏实时提示。
                    IconButton(onClick = {
                        if (state.recording.value) stopRecording(wallMs) else startRecording()
                    }) {
                        if (state.recording.value) {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(Color(0xFFE53935)),
                                contentAlignment = Alignment.Center,
                            ) {}
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFE53935)),
                            )
                        }
                    }
                }

                // 片段列表 + 日期胶囊（对齐官方卡录像页）：
                // 左圆点标记播放中段落（青色高亮），点击任意段落从其起始时刻回放；
                // 左下角日期胶囊弹日期选择器，切换后重拉事件并定位到当天最新一段。
                val segments = remember(events.value) {
                    events.value.sortedByDescending { it.eventTime }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(CC.chipBg)
                            .clickable { showDatePicker = true }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.CalendarMonth,
                                contentDescription = "选择日期",
                                tint = CC.teal,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.US).format(selectedDate),
                                color = CC.textPrimary,
                                fontSize = 13.sp,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = if (segments.isEmpty()) "暂无事件录像" else "共 ${segments.size} 段录像",
                        color = CC.textSecondary,
                        fontSize = 12.sp,
                    )
                }
                // 录制状态提示：录制中显示「开始时刻 + 实时已录时长」，结束后显示「起止时间 + 时长 + 保存位置」
                val isRecording = state.recording.value
                val recStart = state.recordStartWallMs.longValue
                val recElapsed = state.recordElapsedMs.longValue
                val recordStatus = state.recordStatus.value
                val statusText = when {
                    isRecording -> "● 录制中  开始 ${hourFmt.format(Date(recStart))} · 已录 ${fmtDur(recElapsed)}（再点红色按钮结束）"
                    else -> recordStatus
                }
                if (statusText != null) {
                    Text(
                        text = statusText,
                        color = if (isRecording) Color(0xFFE53935) else CC.teal,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, start = 8.dp, end = 8.dp),
                    )
                    LaunchedEffect(statusText) {
                        if (statusText.startsWith("已录制") || statusText.startsWith("录制失败") ||
                            statusText.startsWith("开始录制失败") || statusText.startsWith("请先")
                        ) {
                            delay(6_000)
                            if (state.recordStatus.value == recordStatus) state.recordStatus.value = null
                        }
                    }
                }
                if (segments.isNotEmpty()) {
                    SegmentList(
                        segments = segments,
                        positionMs = wallMs,
                        onSeek = { seekTo(it) },
                        // 不再限制最大高度：列表撑满剩余空间，避免只显示 3 条、下方大片留白
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(top = 4.dp),
                    )
                }

                // 日期选择器（官方日期胶囊行为）：确认后切换日期并定位到当天最新录像。
                if (showDatePicker) {
                    // material3 DatePicker 以 UTC 解释毫秒值：输入输出都走 UTC 零点，
                    // 否则东八区下表头会显示成前一天。
                    val pickerState = rememberDatePickerState(
                        initialSelectedDateMillis =
                        selectedDate.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli(),
                    )
                    DatePickerDialog(
                        onDismissRequest = { showDatePicker = false },
                        confirmButton = {
                            TextButton(
                                colors = ButtonDefaults.textButtonColors(contentColor = CC.teal),
                                onClick = {
                                showDatePicker = false
                                pickerState.selectedDateMillis?.let { ms ->
                                    val d = Instant.ofEpochMilli(ms)
                                        .atZone(ZoneId.of("UTC")).toLocalDate()
                                    if (d != selectedDate) {
                                        selectedDate = d
                                        dateSeekPending.value = true
                                    }
                                }
                            }) { Text("确定", fontWeight = FontWeight.Medium) }
                        },
                        dismissButton = {
                            TextButton(
                                colors = ButtonDefaults.textButtonColors(contentColor = CC.textSecondary),
                                onClick = { showDatePicker = false },
                            ) { Text("取消") }
                        },
                    ) {
                        DatePicker(
                            state = pickerState,
                            colors = DatePickerDefaults.colors(
                                containerColor = CC.cardBg,
                                titleContentColor = CC.textPrimary,
                                headlineContentColor = CC.textPrimary,
                                weekdayContentColor = CC.textSecondary,
                                navigationContentColor = CC.textPrimary,
                                yearContentColor = CC.textPrimary,
                                currentYearContentColor = CC.teal,
                                selectedYearContentColor = Color.White,
                                selectedYearContainerColor = CC.teal,
                                dividerColor = CC.divider,
                                todayContentColor = CC.teal,
                                todayDateBorderColor = CC.teal,
                                dayContentColor = CC.textPrimary,
                                selectedDayContentColor = Color.White,
                                selectedDayContainerColor = CC.teal,
                            ),
                        )
                    }
                }
                LaunchedEffect(dateSeekTarget.value) {
                    val target = dateSeekTarget.value ?: return@LaunchedEffect
                    dateSeekTarget.value = null
                    if (target > 0) seekTo(target) else state.status.value = "所选日期没有事件录像"
                }
            }
            }
        }
        }
    }
}

/**
 * 录像片段列表（对齐官方卡录像页）：
 * 每段一行，左侧圆点标记播放状态（播放中青色圆点 + 青色文字 + 「播放中」角标），
 * 点击任意段落从其起始时刻开始回放。
 */
@Composable
private fun SegmentList(
    segments: List<CloudEvent>,
    positionMs: Long?,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.US) }
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(vertical = 2.dp),
    ) {
        items(segments.size) { i ->
            val e = segments[i]
            val endMs = e.eventTime + (if (e.durationSec > 0) e.durationSec else 20) * 1000L
            val playing = positionMs != null && positionMs in e.eventTime..endMs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (playing) CC.teal.copy(alpha = 0.10f) else CC.chipBg)
                    .clickable { onSeek(e.eventTime) }
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(if (playing) CC.teal else CC.textHint),
                )
                Spacer(Modifier.width(10.dp))
                val startText = fmt.format(Date(e.eventTime))
                val endText = fmt.format(Date(endMs))
                Text(
                    text = if (e.durationSec > 0 && startText != endText) "$startText–$endText" else startText,
                    color = if (playing) CC.teal else CC.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = if (playing) FontWeight.Medium else FontWeight.Normal,
                )
                Spacer(Modifier.weight(1f))
                if (playing) {
                    Text("播放中", color = CC.teal, fontSize = 12.sp)
                }
            }
        }
    }
}

/**
 * 24 小时时间轴（对齐官方卡录像页样式）：
 * 深灰轨道 + 青绿色录像片段块（今天含「未来区域」浅灰遮罩），
 * 每 30 分钟刻度、每 2 小时标签，当前播放位置 = 白色竖线 + 青色「▶ HH:mm:ss」胶囊。
 * 点击跳到该时刻；水平拖动预览游标、松手才真正 seek（避免拖动过程反复打断 P2P）。
 */
@Composable
private fun TimelineBar(
    windowStart: Long,
    windowEnd: Long,
    pieces: List<RecordPiece>,
    positionMs: Long?,
    futureFromMs: Long?,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragTimeMs by remember { mutableStateOf<Long?>(null) }
    val span = (windowEnd - windowStart).coerceAtLeast(1L)
    val cursorFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
    val cursorText = (dragTimeMs ?: positionMs)?.let { "▶ " + cursorFmt.format(Date(it)) }
    // 手势回调始终读取最新窗口/缩放/seek 回调：播放位置刷新触发的重组不会重启或打断手势。
    val curStart by rememberUpdatedState(windowStart)
    val curSpan by rememberUpdatedState(span)
    val curSeek by rememberUpdatedState(onSeek)
    // 拖动时自动聚焦：竖向轻微放大（不变更横向坐标，避免拖动定位偏移）
    val dragging = dragTimeMs != null
    val focusScale by animateFloatAsState(if (dragging) 1.26f else 1f, label = "tlFocusScale")
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleY = focusScale
                scaleX = if (dragging) 1.015f else 1f
            }
            .height(52.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF1E1E1E))
            // 触摸即预览、滑动实时跟随、抬手才 seek（避免拖动过程反复打断 P2P 通道）。
            // 整个手势放在 pointerInput(Unit) 里，不随播放进度/片段刷新重建，拖动不会中途被打断。
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    dragTimeMs = curStart + (((down.position.x / w).coerceIn(0f, 1f)) * curSpan).toLong()
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id }
                        if (ch == null) {
                            dragTimeMs = null
                            break
                        }
                        if (!ch.pressed) {
                            val t = dragTimeMs
                            dragTimeMs = null
                            if (t != null) curSeek(t)
                            break
                        }
                        if (ch.positionChanged()) {
                            ch.consume()
                            val frac = (ch.position.x / w).coerceIn(0f, 1f)
                            dragTimeMs = curStart + (frac * curSpan).toLong()
                        }
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            fun xOf(t: Long) = ((t - windowStart).toFloat() / span) * size.width
            val barTop = size.height * 0.40f
            val barH = size.height * 0.24f
            // 深灰轨道（官方底色）
            drawRoundRect(
                color = Color(0xFF262626),
                topLeft = Offset(0f, barTop),
                size = Size(size.width, barH),
                cornerRadius = CornerRadius(6f, 6f),
            )
            // 录像片段：青绿色（官方卡录像时间轴色）
            pieces.forEach { p ->
                if (p.endMs < windowStart || p.startMs > windowEnd) return@forEach
                val x0 = xOf(p.startMs.coerceAtLeast(windowStart))
                val x1 = xOf(p.endMs.coerceAtMost(windowEnd))
                drawRoundRect(
                    color = Color(0xFF00A896),
                    topLeft = Offset(x0, barTop),
                    size = Size((x1 - x0).coerceAtLeast(3f), barH),
                    cornerRadius = CornerRadius(4f, 4f),
                )
            }
            // 未来区域浅灰遮罩（今天 24h 轴上尚未来到的部分，官方同款）
            futureFromMs?.let { now ->
                if (now in windowStart..windowEnd) {
                    drawRoundRect(
                        color = Color(0x663C3C3C),
                        topLeft = Offset(xOf(now), barTop),
                        size = Size((size.width - xOf(now)).coerceAtLeast(0f), barH),
                        cornerRadius = CornerRadius(6f, 6f),
                    )
                }
            }
            // 刻度：每 30 分钟一根短线，每 2 小时标注时刻（官方刻度样式）
            val tick = 30 * 60_000L
            var t = windowStart
            val labelPaint = AndroidPaint().apply {
                color = AndroidColor.argb(255, 150, 150, 150)
                textSize = size.height * 0.17f
                isAntiAlias = true
            }
            while (t < windowEnd) {
                val x = xOf(t)
                val isHour2 = ((t - windowStart) / 60_000L) % 120L == 0L
                if (isHour2) {
                    drawLine(
                        color = Color(0xFF666666),
                        start = Offset(x, barTop + barH),
                        end = Offset(x, size.height * 0.97f),
                        strokeWidth = 1.5f,
                    )
                    val hourLabel = String.format(
                        Locale.US, "%02d:00",
                        ((t - windowStart) / 3600_000L) % 24,
                    )
                    drawContext.canvas.nativeCanvas.drawText(
                        hourLabel,
                        (x + 4f).coerceAtMost(size.width - labelPaint.measureText(hourLabel) - 2f),
                        size.height * 0.99f,
                        labelPaint,
                    )
                } else {
                    drawLine(
                        color = Color(0xFF444444),
                        start = Offset(x, barTop + barH),
                        end = Offset(x, barTop + barH + size.height * 0.07f),
                        strokeWidth = 1f,
                    )
                }
                t += tick
            }
            // 播放游标：白色竖线 + 青色「▶ 时间」胶囊（拖动时跟随手指）
            val cur = dragTimeMs ?: positionMs
            if (cur != null && cur in windowStart..windowEnd) {
                val x = xOf(cur)
                drawLine(
                    color = Color.White,
                    start = Offset(x, barTop - size.height * 0.06f),
                    end = Offset(x, barTop + barH + size.height * 0.05f),
                    strokeWidth = size.height * 0.045f,
                    cap = StrokeCap.Round,
                )
                cursorText?.let { label ->
                    val pillPaint = AndroidPaint().apply {
                        textSize = size.height * 0.20f
                        isAntiAlias = true
                    }
                    val tw = pillPaint.measureText(label)
                    val pillW = tw + size.height * 0.24f
                    val pillH = size.height * 0.30f
                    val px = (x - pillW / 2).coerceIn(2f, size.width - pillW - 2f)
                    drawRoundRect(
                        color = Color(0xFF00A896),
                        topLeft = Offset(px, 2f),
                        size = Size(pillW, pillH),
                        cornerRadius = CornerRadius(pillH / 2, pillH / 2),
                    )
                    drawContext.canvas.nativeCanvas.drawText(
                        label,
                        px + size.height * 0.12f,
                        2f + pillH * 0.72f,
                        pillPaint.apply { color = AndroidColor.WHITE },
                    )
                }
            }
        }
    }
}

private fun trimSpeed(v: Float): String =
    if (v == v.toInt().toFloat()) v.toInt().toString() else v.toString()

/** 合并 SDK 时间轴片段与播放位置合成的片段（重叠或 10s 内相邻的合并成一块）。 */
private fun mergePieces(a: List<RecordPiece>, b: List<RecordPiece>): List<RecordPiece> {
    val out = ArrayList<RecordPiece>()
    for (p in (a + b).sortedBy { it.startMs }) {
        val last = out.lastOrNull()
        if (last != null && p.startMs >= last.startMs && p.startMs <= last.endMs + 10_000L) {
            out[out.size - 1] = last.copy(durationMs = maxOf(last.endMs, p.endMs) - last.startMs)
        } else {
            out.add(p)
        }
    }
    return out
}
