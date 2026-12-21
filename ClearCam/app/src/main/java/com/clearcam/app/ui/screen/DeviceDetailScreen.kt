package com.clearcam.app.ui.screen

import com.clearcam.app.ui.theme.CC
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Rect as AndroidRect
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.PixelCopy
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.createBitmap
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.clearcam.app.R
import com.clearcam.app.data.api.DeviceSettingsApi
import com.clearcam.app.data.api.PtzApi
import com.clearcam.app.data.api.boolProp
import com.clearcam.app.data.model.CameraDevice
import com.clearcam.app.data.model.CloudEvent
import com.clearcam.app.data.model.UiState
import com.clearcam.app.data.sdcard.CardRecordTarget
import com.clearcam.app.data.store.DownloadStore
import com.clearcam.app.ui.AppViewModel
import com.clearcam.app.ui.components.ErrorBox
import com.clearcam.app.ui.components.KeepScreenOn
import com.clearcam.app.ui.components.NativeLivePlayer
import com.clearcam.app.ui.components.OfficialIcons
import com.clearcam.app.ui.components.CardReplayPanel
import com.clearcam.app.ui.components.CloudReplaySurface
import com.clearcam.app.ui.components.TalkButton
import com.clearcam.app.ui.components.canLoadThumbUrl
import com.clearcam.app.ui.components.findActivity
import com.clearcam.app.ui.components.rememberRemoteImage
import com.clearcam.app.ui.theme.OfficialCallRed

import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/** 直播画面最大放大倍数 */
private const val LIVE_MAX_ZOOM = 3f

/** 详情页三个页签标题（顺序与 tab 下标一致：0=实时画面 1=云录像 2=卡录像）。 */
private val DETAIL_TABS = listOf("实时画面", "云录像", "卡录像")

/**
 * 设备详情页：对齐官方 3.1.6 实时画面。
 *  - 顶部 16:9 实时画面（左上角返回；支持双击/双指缩放、拖动平移、全屏横屏）
 *  - 下方「实时画面 / 云录像 / 卡录像」三页签
 *  - 实时画面页：复位 / 云台方向盘 / 位置收藏
 *  - 底部图标栏：录像、拍照、中央通话键（点击进入通话模式，再点挂断）、声音、更多
 */
@Composable
fun DeviceDetailScreen(
    device: CameraDevice,
    viewModel: AppViewModel,
    onBack: () -> Unit,
    initialTab: DeviceOpenTab = DeviceOpenTab.Live,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val rootView = LocalView.current
    var liveFullscreen by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(initialTab.ordinal) } // 0=实时画面 1=云录像 2=卡录像
    var muted by remember { mutableStateOf(false) }
    // 通话模式下实时预览播放器强制静音：声音由 RTC 通道（WebRTC 远端音轨）输出，避免双路回声
    var inCall by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }
    // 设备设置页（对齐官方：实时画面右上角齿轮 / 首页卡片「设置」进入）
    var showDeviceSettings by remember { mutableStateOf(false) }
    // 直播页「更多」菜单三项（对齐官方）：休眠状态 / 巡航状态
    var cameraOn by remember { mutableStateOf(true) }
    var cruising by remember { mutableStateOf(false) }
    var moreBusy by remember { mutableStateOf(false) }
    var videoBounds by remember { mutableStateOf<AndroidRect?>(null) }
    // 实时画面当前 LIVE 会话 id：对讲必须复用同一会话，才能命中 relay_viewer 发送麦克风音频
    var liveSessionId by remember { mutableStateOf<String?>(null) }
    // 直播悬浮层是否可见（由 LiveVideoArea 的单击显隐逻辑同步）：控制右上角设置齿轮与中心全屏按钮一起出现/隐藏
    var liveOverlayVisible by remember { mutableStateOf(false) }

    // ---------- 云台（PTZ）状态：复位校准 / 方向短按单步 & 长按持续 / 位置收藏 ----------
    val ptzScope = rememberCoroutineScope()
    var ptzCalibrateDialog by remember { mutableStateOf(false) }
    var ptzFavoriteNameDialog by remember { mutableStateOf(false) }
    var ptzFavoriteListDialog by remember { mutableStateOf(false) }
    var ptzFavorites by remember { mutableStateOf<List<PtzApi.FavoritePoint>>(emptyList()) }
    /** 收藏点是否已成功拉取过一次：已加载则菜单立即弹出，未加载时弹窗内显示加载态。 */
    var ptzFavLoaded by remember { mutableStateOf(false) }
    var ptzFavLoading by remember { mutableStateOf(false) }
    var ptzFavName by remember { mutableStateOf("") }
    var ptzCalibratingUntil by remember { mutableLongStateOf(0L) }
    var ptzHoldJob by remember { mutableStateOf<Job?>(null) }
    var ptzHoldSid by remember { mutableStateOf("") }
    var ptzHoldDir by remember { mutableIntStateOf(0) }
    var ptzHoldActive by remember { mutableStateOf(false) }
    var ptzLastToastAt by remember { mutableLongStateOf(0L) }

    // 云录像回放状态：非空时顶部画面区显示回放而非实时画面（对齐官方：回放不弹窗）
    var cloudPlay by remember { mutableStateOf<CloudEvent?>(null) }
    var cloudPlayList by remember { mutableStateOf<List<CloudEvent>>(emptyList()) }
    var cloudPlayIndex by remember { mutableIntStateOf(-1) }
    var cloudResolvedUrl by remember { mutableStateOf<String?>(null) }
    var cloudPlaySeq by remember { mutableIntStateOf(0) }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    /** 在顶部画面区开始播放某条云录像（对齐官方：回放不弹窗）。 */
    fun startCloudPlay(list: List<CloudEvent>, index: Int) {
        val ev = list.getOrNull(index) ?: return
        if (ev.videoUrl.isBlank()) {
            toast("该录像没有可用地址")
            return
        }
        val seq = cloudPlaySeq + 1
        cloudPlaySeq = seq
        cloudPlay = ev
        cloudPlayList = list
        cloudPlayIndex = index
        cloudResolvedUrl = null
        viewModel.resolveReplayUrl(device, ev.videoUrl) { result ->
            if (seq == cloudPlaySeq) {
                result.fold(
                    onSuccess = { cloudResolvedUrl = it },
                    onFailure = {
                        cloudResolvedUrl = ""
                        toast("解析播放地址失败：${it.message ?: "请重试"}")
                    },
                )
            }
        }
    }

    fun exitCloudPlay() {
        cloudPlaySeq++
        cloudPlay = null
        cloudPlayList = emptyList()
        cloudPlayIndex = -1
        cloudResolvedUrl = null
    }

    fun toggleFullscreen() {
        val next = !liveFullscreen
        liveFullscreen = next
        activity?.requestedOrientation = if (next) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    /** 拍照：把画面区域的当前帧（PixelCopy）保存为 PNG 到公共 Download/360Cam 文件夹。 */
    fun takeSnapshot() {
        val act = activity
        val bounds = videoBounds
        if (act == null || bounds == null || bounds.width() <= 0 || bounds.height() <= 0) {
            toast("画面尚未就绪，请稍后再试")
            return
        }
        val bmp = createBitmap(bounds.width(), bounds.height())
        runCatching {
            PixelCopy.request(act.window, bounds, bmp, { result ->
                if (result == PixelCopy.SUCCESS) {
                    val name = "snap_${System.currentTimeMillis()}.png"
                    val saved = DownloadStore.savePng(act, name) { out ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                    if (saved != null) toast("已保存照片：$saved") else toast("保存照片失败")
                } else {
                    toast("拍照失败，请稍后再试")
                }
            }, Handler(Looper.getMainLooper()))
        }.onFailure { toast("拍照失败：${it.message ?: "未知错误"}") }
    }

    // ====================== 云台控制（对齐官方 3.1.6 PTZ） ======================

    fun newPtzSid(): String = UUID.randomUUID().toString().replace("-", "").take(16)

    fun toastThrottled(msg: String) {
        val now = System.currentTimeMillis()
        if (now - ptzLastToastAt > 1200L) {
            ptzLastToastAt = now
            toast(msg)
        }
    }

    fun ptzErrorText(e: Throwable?): String {
        val m = e?.message.orEmpty()
        return when {
            m.contains("product_key") || m.contains("产品标识") -> "未获取到设备标识，无法控制云台"
            m.contains("登录") -> "登录已过期，请重新登录"
            else -> "操作失败"
        }
    }

    /** 方向键短按：单步转动（Action=1）。 */
    fun ptzStep(dir: Int) {
        if (System.currentTimeMillis() < ptzCalibratingUntil) {
            toast("正在校准中，请稍候")
            return
        }
        val sid = newPtzSid()
        ptzScope.launch {
            viewModel.ptzInvoke(
                device.serial, PtzApi.SVC_ACTION,
                PtzApi.actionInput(dir, PtzApi.ACTION_STEP, sid, System.currentTimeMillis()),
                async = true,
            ).onFailure { toastThrottled(ptzErrorText(it)) }
        }
    }

    /** 方向键长按：按官方协议每秒 4 次脉冲下发持续转动（Action=0），松开后发停止（Action=2）。 */
    fun ptzHoldStart(dir: Int) {
        if (System.currentTimeMillis() < ptzCalibratingUntil) {
            toast("正在校准中，请稍候")
            return
        }
        ptzHoldJob?.cancel()
        val sid = newPtzSid()
        ptzHoldSid = sid
        ptzHoldDir = dir
        ptzHoldActive = true
        ptzHoldJob = ptzScope.launch {
            while (isActive) {
                val tick = System.currentTimeMillis()
                val res = viewModel.ptzInvoke(
                    device.serial, PtzApi.SVC_ACTION,
                    PtzApi.actionInput(dir, PtzApi.ACTION_CONTINUOUS, sid, tick),
                    async = true,
                )
                if (res.isFailure) toastThrottled(ptzErrorText(res.exceptionOrNull()))
                val cost = System.currentTimeMillis() - tick
                delay((250L - cost).coerceAtLeast(40L))
            }
        }
    }

    fun ptzHoldEnd(dir: Int) {
        ptzHoldJob?.cancel()
        ptzHoldJob = null
        if (!ptzHoldActive) return
        ptzHoldActive = false
        val sid = ptzHoldSid
        ptzScope.launch {
            viewModel.ptzInvoke(
                device.serial, PtzApi.SVC_ACTION,
                PtzApi.actionInput(dir, PtzApi.ACTION_STOP, sid, System.currentTimeMillis()),
                async = true,
            )
        }
    }

    /** 复位 = 云台校准：确认后调用 PtzCalibration（设备转动一周并回到初始位置，约 25 秒）。 */
    fun ptzCalibrate() {
        ptzScope.launch {
            viewModel.ptzInvoke(device.serial, PtzApi.SVC_CALIBRATION, "{}", async = true)
                .onSuccess {
                    ptzCalibratingUntil = System.currentTimeMillis() + 25_000L
                    Toast.makeText(context, "正在校准中，大约需要25秒钟", Toast.LENGTH_LONG).show()
                }
                .onFailure { toast(ptzErrorText(it)) }
        }
    }

    /** 拉取设备端收藏点：silent=true 时失败不提示（用于预加载 / 后台刷新）。 */
    fun fetchPtzFavorites(silent: Boolean, onDone: (() -> Unit)? = null) {
        ptzScope.launch {
            try {
                val res = viewModel.ptzInvoke(device.serial, PtzApi.SVC_FAVORITES_GET, "{}", async = false)
                res.onFailure { if (!silent) toastThrottled(ptzErrorText(it)) }
                res.onSuccess { r ->
                    if (r.errorNo == 0) {
                        ptzFavorites = PtzApi.parseFavorites(r.dataJson)
                        ptzFavLoaded = true
                    } else if (!silent) {
                        toast("获取位置收藏失败")
                    }
                }
            } finally {
                onDone?.invoke()
            }
        }
    }

    fun refreshPtzFavorites() = fetchPtzFavorites(silent = false)

    /**
     * 位置收藏 / 常看位置：不再等网络请求回来才弹窗——
     * 已加载过：立即弹出（列表或输入名称），同时后台静默刷新；
     * 首次未加载：立即弹出带加载态的「常看位置」，拿到结果后自动切换为列表或输入名称。
     */
    fun openPtzFavorites() {
        if (ptzFavLoaded) {
            if (ptzFavorites.isEmpty()) {
                ptzFavName = ""
                ptzFavoriteNameDialog = true
            } else {
                ptzFavoriteListDialog = true
            }
            fetchPtzFavorites(silent = true)
            return
        }
        ptzFavLoading = true
        ptzFavoriteListDialog = true
        fetchPtzFavorites(silent = false) {
            ptzFavLoading = false
            if (ptzFavorites.isEmpty()) {
                ptzFavoriteListDialog = false
                ptzFavName = ""
                ptzFavoriteNameDialog = true
            }
        }
    }

    fun addPtzFavorite() {
        val name = ptzFavName.trim()
        if (name.isEmpty() || name.length > 6) {
            toast("请输入1-6个字的位置名称")
            return
        }
        ptzFavoriteNameDialog = false
        ptzScope.launch {
            val r = viewModel.ptzInvoke(device.serial, PtzApi.SVC_FAVORITE_ADD, PtzApi.nameInput(name), async = false)
            r.onFailure { toast("操作失败") }
            r.onSuccess { res ->
                when (res.errorNo) {
                    0 -> { toast("收藏成功"); refreshPtzFavorites() }
                    2 -> toast("不需要重复收藏同一位置")
                    3 -> toast("最多可收藏6个位置")
                    else -> toast("操作失败")
                }
            }
        }
    }

    fun gotoPtzFavorite(fp: PtzApi.FavoritePoint) {
        ptzFavoriteListDialog = false
        ptzScope.launch {
            val r = viewModel.ptzInvoke(device.serial, PtzApi.SVC_FAVORITE_GOTO, PtzApi.idInput(fp.id), async = false)
            r.onFailure { toast("操作失败") }
            r.onSuccess { res ->
                when (res.errorNo) {
                    0 -> toast("正在转向「${fp.name}」")
                    2 -> { toast("该位置不存在"); refreshPtzFavorites() }
                    else -> toast("操作失败")
                }
            }
        }
    }

    fun deletePtzFavorite(fp: PtzApi.FavoritePoint) {
        ptzScope.launch {
            val r = viewModel.ptzInvoke(device.serial, PtzApi.SVC_FAVORITE_DELETE, PtzApi.idInput(fp.id), async = false)
            r.onFailure { toast("操作失败") }
            r.onSuccess { res ->
                when (res.errorNo) {
                    0 -> { toast("已删除「${fp.name}」"); refreshPtzFavorites() }
                    2 -> { toast("该位置不存在"); refreshPtzFavorites() }
                    else -> toast("操作失败")
                }
            }
        }
    }

    // ====================== 直播页「更多」菜单（对齐官方三项：休眠 / 巡航 / 常看位置） ======================

    fun toggleSleep() {
        if (moreBusy) return
        moreBusy = true
        val target = !cameraOn
        ptzScope.launch {
            viewModel.setIotProperties(
                device.serial,
                mapOf(DeviceSettingsApi.P_SWITCH to DeviceSettingsApi.boolValue(target)),
            ).onSuccess {
                cameraOn = target
                toast(if (target) "摄像机已开启" else "已进入休眠")
            }.onFailure { toast("操作失败：${it.message ?: "请稍后重试"}") }
            moreBusy = false
        }
    }

    fun toggleCruise() {
        if (moreBusy) return
        moreBusy = true
        val start = !cruising
        ptzScope.launch {
            viewModel.ptzInvoke(
                device.serial,
                if (start) DeviceSettingsApi.SVC_CRUISE else DeviceSettingsApi.SVC_CRUISE_STOP,
                "{}",
                async = true,
            ).onSuccess {
                cruising = start
                toast(if (start) "开始巡航" else "已停止巡航")
            }.onFailure { toast("操作失败：${it.message ?: "请稍后重试"}") }
            moreBusy = false
        }
    }

    // 进入详情页后后台静默预加载云台收藏点，点「常看位置」可立即弹出菜单
    LaunchedEffect(device.serial) {
        delay(500)
        fetchPtzFavorites(silent = true)
    }

    // 进入详情页 / 从设置页返回时同步摄像机开关状态（「开始休眠 / 结束休眠」文案）
    LaunchedEffect(device.serial, showDeviceSettings) {
        if (!showDeviceSettings) {
            viewModel.iotProperties(device.serial).onSuccess { p ->
                cameraOn = p.boolProp(DeviceSettingsApi.P_SWITCH, true)
            }
        }
    }

    BackHandler {
        if (liveFullscreen) {
            liveFullscreen = false
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else if (cloudPlay != null) {
            exitCloudPlay()
        } else {
            onBack()
        }
    }

    // 离开详情页时恢复屏幕方向并显示系统栏，避免把横屏/隐藏状态栏带到其他页面
    DisposableEffect(Unit) {
        onDispose {
            // 若离开页面时仍长按着方向键，补发停止指令，避免云台一直转动
            if (ptzHoldActive) {
                ptzHoldJob?.cancel()
                ptzHoldActive = false
                viewModel.ptzStopAsync(device.serial, ptzHoldDir, ptzHoldSid)
            }
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            val w = activity?.window
            if (w != null) {
                WindowCompat.getInsetsController(w, rootView).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // 全屏直播时隐藏状态栏/导航栏，退出时恢复
    DisposableEffect(liveFullscreen) {
        val window = activity?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, rootView)
            if (liveFullscreen) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {}
    }

    if (showDeviceSettings) {
        DeviceSettingsScreen(
            device = device,
            viewModel = viewModel,
            onBack = { showDeviceSettings = false },
        )
        return
    }

    if (liveFullscreen) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            LiveVideoArea(
                device = device,
                viewModel = viewModel,
                muted = muted || inCall,
                fullscreen = true,
                reloadKey = reloadKey,
                onReload = { reloadKey++ },
                onMuteToggle = { muted = !muted },
                onToggleFullscreen = { toggleFullscreen() },
                onSessionReady = { liveSessionId = it },
                talkSessionId = liveSessionId,
                onCallActiveChanged = { inCall = it },
                modifier = Modifier.fillMaxSize(),
            )
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(CC.pageBg)
                .statusBarsPadding(),
        ) {
            // ---------- 顶部画面 ----------
            // 卡录像页签不渲染直播画面：GodSees 全局帧钩子只有一处，直播与卡录像并存会
            // 抢占帧导致卡录像黑屏（见交接文档 L5）。卡录像面板自带画面区，占满本页内容。
            if (tab != 2) {
            // 云录像回放：顶部块不再强制 16:9 —— 画面 16:9 + 其下方独立控制区（细进度条 + 小按钮），
            // 控件不遮挡画面；实时画面仍是纯 16:9。
            val cloudNow = cloudPlay
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (cloudNow != null) Modifier else Modifier.aspectRatio(16f / 9f))
                    .background(Color.Black)
                    .clipToBounds()
                    .onGloballyPositioned { coords ->
                        val b = coords.boundsInWindow()
                        videoBounds = AndroidRect(
                            b.left.roundToInt(), b.top.roundToInt(),
                            b.right.roundToInt(), b.bottom.roundToInt(),
                        )
                    },
            ) {
                val cloud = cloudNow
                if (cloud != null) {
                    // 云录像回放：在顶部画面区播放（对齐官方，不弹窗）
                    val idx = cloudPlayIndex
                    val list = cloudPlayList
                    CloudReplaySurface(
                        url = cloudResolvedUrl ?: "",
                        resolving = cloudResolvedUrl == null,
                        onPrev = if (idx > 0 && list.getOrNull(idx - 1)?.videoUrl?.isNotBlank() == true) {
                            { startCloudPlay(list, idx - 1) }
                        } else null,
                        onNext = if (idx >= 0 && idx < list.lastIndex && list.getOrNull(idx + 1)?.videoUrl?.isNotBlank() == true) {
                            { startCloudPlay(list, idx + 1) }
                        } else null,
                        indexText = if (list.isNotEmpty() && idx in list.indices) "${idx + 1}/${list.size}" else null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LiveVideoArea(
                        device = device,
                        viewModel = viewModel,
                        muted = muted || inCall,
                        fullscreen = false,
                        reloadKey = reloadKey,
                        onReload = { reloadKey++ },
                        onMuteToggle = { muted = !muted },
                        onToggleFullscreen = { toggleFullscreen() },
                        onSessionReady = { liveSessionId = it },
                        talkSessionId = liveSessionId,
                        onCallActiveChanged = { inCall = it },
                        onOverlayVisibleChange = { liveOverlayVisible = it },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                // 左上角返回（官方样式：白色 < 叠在画面上）；回放时先退出回放。
                // 实时画面时与中心全屏按钮、右上角齿轮共用悬浮显隐逻辑（单击画面唤出，2 秒自动隐藏或再次单击隐藏）；
                // 云录像回放没有悬浮层，返回按钮常驻以便退出回放。
                if (cloudPlay != null || liveOverlayVisible) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color(0x66000000))
                            .clickable(onClick = {
                                if (cloudPlay != null) {
                                    exitCloudPlay()
                                } else {
                                    liveOverlayVisible = false
                                    Log.i("LiveOverlay", "back -> exit live")
                                    onBack()
                                }
                            }),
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
                // 右上角设置入口（对齐官方：齿轮 → 设备设置页）：与中心全屏按钮共用悬浮显隐逻辑
                // （单击画面唤出，2 秒无操作或再次单击画面隐藏）
                if (cloudPlay == null && liveOverlayVisible) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp)
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color(0x66000000))
                            .clickable {
                                liveOverlayVisible = false
                                Log.i("LiveOverlay", "gear -> open device settings")
                                showDeviceSettings = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = OfficialIcons.Settings,
                            contentDescription = "设置",
                            tint = Color.White,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
            }
            }
            // 卡录像页签不渲染顶部块：画面 + 页签栏由 CardReplayPanel 内部按官方顺序渲染。

            // ---------- 页签栏：实时画面 / 云录像 / 卡录像 ----------
            // 卡录像时由面板内部在画面下方渲染（官方顺序：画面 → 页签 → 时间轴），其余页签在此渲染。
            val tabsBar: @Composable () -> Unit = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CC.barBg)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DETAIL_TABS.forEachIndexed { index, label ->
                        val selected = tab == index
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    if (liveFullscreen) toggleFullscreen()
                                    if (cloudPlay != null && tab != index) exitCloudPlay()
                                    tab = index
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = label,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) CC.textPrimary else CC.textSecondary,
                            )
                            Spacer(Modifier.height(5.dp))
                            Box(
                                modifier = Modifier
                                    .width(20.dp)
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(if (selected) CC.teal else Color.Transparent),
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.5.dp)
                        .background(CC.divider),
                )
            }
            if (tab != 2) tabsBar()

            // ---------- 页签内容 ----------
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .then(if (tab == 2) Modifier.navigationBarsPadding() else Modifier),
            ) {
                when (tab) {
                    0 -> LiveControlPanel(
                        onReset = { ptzCalibrateDialog = true },
                        onFavorite = { openPtzFavorites() },
                        onSleep = { toggleSleep() },
                        onCruise = { toggleCruise() },
                        onFavoriteList = { openPtzFavorites() },
                        sleepLabel = if (cameraOn) "开始休眠" else "结束休眠",
                        cruiseLabel = if (cruising) "停止巡航" else "巡航",
                        onPtzStep = { dir -> ptzStep(dir) },
                        onPtzHoldStart = { dir -> ptzHoldStart(dir) },
                        onPtzHoldEnd = { dir -> ptzHoldEnd(dir) },
                    )
                    1 -> CloudReplayTab(
                        device = device,
                        viewModel = viewModel,
                        onPlay = { list, index -> startCloudPlay(list, index) },
                    )
                    else -> CardReplayTab(
                        device = device,
                        viewModel = viewModel,
                        headerSlot = tabsBar,
                        onBack = onBack,
                    )
                }
            }

            // ---------- 底部图标栏：拍照 / 通话 / 声音（卡录像时隐藏；已去除录像入口，卡录像从顶部页签进入） ----------
            // 三个功能按钮（休眠 / 巡航 / 常看位置）在控制区，三项均分空间。
            if (tab != 2) Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CC.barBg)
                    .navigationBarsPadding()
                    .height(62.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BottomBarSlot(modifier = Modifier.weight(1f)) {
                    BottomIconButton(
                        painterRes = R.drawable.official_ic_snapshot,
                        contentDescription = "拍照",
                        onClick = { takeSnapshot() },
                    )
                }
                BottomBarSlot(modifier = Modifier.weight(1.2f)) {
                    TalkButton(
                        size = 56.dp,
                        sharedSessionId = liveSessionId,
                        onCallActiveChanged = { inCall = it },
                    )
                }
                BottomBarSlot(modifier = Modifier.weight(1f)) {
                    BottomIconButton(
                        painterRes = if (muted) R.drawable.official_ic_mute_off else R.drawable.official_ic_mute_on,
                        contentDescription = if (muted) "取消静音" else "静音",
                        onClick = { muted = !muted },
                    )
                }
            }
        }
    }

    // ---------- 云台校准确认框（文案对齐官方） ----------
    if (ptzCalibrateDialog) {
        AlertDialog(
            onDismissRequest = { ptzCalibrateDialog = false },
            containerColor = CC.cardBg,
            shape = RoundedCornerShape(16.dp),
            title = { PtzDialogTitle("云台校准") },
            text = {
                Text(
                    text = "云台校准将修复摄像机在长期转动中造成的云台角度少量偏移的问题，确认后，摄像机将转动一周进行云台校准并自动回到初始位置",
                    fontSize = 14.sp,
                    color = CC.textPrimary,
                    lineHeight = 22.sp,
                )
            },
            confirmButton = {
                PtzDialogButton("确定", primary = true) {
                    ptzCalibrateDialog = false
                    ptzCalibrate()
                }
            },
            dismissButton = {
                PtzDialogButton("取消", primary = false) { ptzCalibrateDialog = false }
            },
        )
    }

    // ---------- 输入位置名称（文案对齐官方） ----------
    if (ptzFavoriteNameDialog) {
        AlertDialog(
            onDismissRequest = { ptzFavoriteNameDialog = false },
            containerColor = CC.cardBg,
            shape = RoundedCornerShape(16.dp),
            title = { PtzDialogTitle("输入位置名称") },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = ptzFavName,
                        onValueChange = { if (it.length <= 12) ptzFavName = it },
                        singleLine = true,
                        placeholder = { Text("位置名称（1-6个字）", fontSize = 14.sp, color = CC.textHint) },
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = CC.teal,
                            unfocusedBorderColor = CC.divider,
                            cursorColor = CC.teal,
                            focusedTextColor = CC.textPrimary,
                            unfocusedTextColor = CC.textPrimary,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "收藏位置后，点击对应位置名称可将摄像机快速转动到指定位置。",
                        fontSize = 13.sp,
                        color = CC.textSecondary,
                        lineHeight = 19.sp,
                    )
                }
            },
            confirmButton = {
                val valid = ptzFavName.trim().length in 1..6
                PtzDialogButton("确定", primary = true, enabled = valid) { addPtzFavorite() }
            },
            dismissButton = {
                PtzDialogButton("取消", primary = false) { ptzFavoriteNameDialog = false }
            },
        )
    }

    // ---------- 常看位置列表（点击转向 / 删除 / 添加当前位置） ----------
    if (ptzFavoriteListDialog) {
        AlertDialog(
            onDismissRequest = { ptzFavoriteListDialog = false },
            containerColor = CC.cardBg,
            shape = RoundedCornerShape(16.dp),
            title = { PtzDialogTitle("常看位置") },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (ptzFavLoading && ptzFavorites.isEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                color = CC.teal,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("正在加载…", fontSize = 14.sp, color = CC.textSecondary)
                        }
                    }
                    ptzFavorites.forEach { fp ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { gotoPtzFavorite(fp) }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = fp.name,
                                fontSize = 15.sp,
                                color = CC.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "删除",
                                fontSize = 13.sp,
                                color = OfficialCallRed,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { deletePtzFavorite(fp) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(0.5.dp)
                                .background(CC.divider),
                        )
                    }
                }
            },
            confirmButton = {
                PtzDialogButton("添加当前位置", primary = true) {
                    ptzFavoriteListDialog = false
                    ptzFavName = ""
                    ptzFavoriteNameDialog = true
                }
            },
            dismissButton = {
                PtzDialogButton("关闭", primary = false) { ptzFavoriteListDialog = false }
            },
        )
    }
}

@Composable
private fun PtzDialogTitle(text: String) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(text = text, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = CC.textPrimary)
    }
}

@Composable
private fun PtzDialogButton(
    label: String,
    primary: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(
                when {
                    !enabled -> CC.chipBg
                    primary -> CC.teal
                    else -> CC.chipBg
                },
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 15.sp,
            fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal,
            color = when {
                !enabled -> CC.textHint
                primary -> Color.White
                else -> CC.textPrimary
            },
        )
    }
}

/** 控制区功能按钮：图标 + 文案（休眠 / 巡航 / 常看位置），青绿图标 + 深色文字保证清晰。 */
@Composable
private fun MoreSheetItem(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .height(58.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(CC.chipBg)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = CC.teal,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.height(4.dp))
        Text(text = label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = CC.textPrimary)
    }
}

@Composable
private fun BottomBarSlot(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        content()
    }
}

/** 底部图标按钮（使用官方 3.1.6 提取的 PNG 图标）。 */
@Composable
private fun BottomIconButton(
    painterRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(painterRes),
            contentDescription = contentDescription,
            colorFilter = ColorFilter.tint(CC.textPrimary),
            contentScale = ContentScale.Inside,
            modifier = Modifier.size(33.dp),
        )
    }
}

// ============================== 实时画面控制区 ==============================

/**
 * 官方实时画面控制区：
 *  - 上半部：复位 / 云台方向盘 / 位置收藏（垂直居中）
 *  - 下半部（原「更多」弹窗位置）：开始休眠 / 巡航 / 常看位置 三个功能按钮
 */
@Composable
private fun LiveControlPanel(
    onReset: () -> Unit,
    onFavorite: () -> Unit,
    onSleep: () -> Unit,
    onCruise: () -> Unit,
    onFavoriteList: () -> Unit,
    sleepLabel: String,
    cruiseLabel: String,
    onPtzStep: (Int) -> Unit,
    onPtzHoldStart: (Int) -> Unit,
    onPtzHoldEnd: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CC.pageBg),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 云台区：垂直居中于上半部
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 26.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                PtzSideButton(icon = OfficialIcons.Reset, label = "复位", onClick = onReset)
                PtzPad(
                    onStep = onPtzStep,
                    onHoldStart = onPtzHoldStart,
                    onHoldEnd = onPtzHoldEnd,
                )
                PtzSideButton(icon = OfficialIcons.Star, label = "位置收藏", onClick = onFavorite)
            }
        }
        // 功能按钮区（原「更多」底部弹窗三项，提取到此处常驻显示）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 40.dp)
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MoreSheetItem(
                icon = OfficialIcons.Power,
                label = sleepLabel,
                modifier = Modifier.weight(1f),
                onClick = onSleep,
            )
            MoreSheetItem(
                icon = OfficialIcons.Cruise,
                label = cruiseLabel,
                modifier = Modifier.weight(1f),
                onClick = onCruise,
            )
            MoreSheetItem(
                icon = OfficialIcons.Star,
                label = "常看位置",
                modifier = Modifier.weight(1f),
                onClick = onFavoriteList,
            )
        }
    }
}

@Composable
private fun PtzSideButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = CC.textSecondary,
            modifier = Modifier.size(26.dp),
        )
        Spacer(Modifier.height(6.dp))
        Text(text = label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = CC.textSecondary)
    }
}

/** 云台方向盘：浅灰圆盘 + 四个方向箭头（短按单步 / 长按持续转动）+ 中央白色圆点。 */
@Composable
private fun PtzPad(
    onStep: (Int) -> Unit,
    onHoldStart: (Int) -> Unit,
    onHoldEnd: (Int) -> Unit,
) {
    Box(
        modifier = Modifier
            .size(158.dp)
            .clip(CircleShape)
            .background(CC.chipBg),
        contentAlignment = Alignment.Center,
    ) {
        // 中央圆点：点击停止转动（避免长按后误触持续转动）
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(CC.cardBg),
        )
        // 四个方向箭头
        val arrowColor = CC.textSecondary
        PtzArrow(
            direction = PtzDirection.Up,
            color = arrowColor,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp),
            onStep = onStep,
            onHoldStart = onHoldStart,
            onHoldEnd = onHoldEnd,
        )
        PtzArrow(
            direction = PtzDirection.Down,
            color = arrowColor,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
            onStep = onStep,
            onHoldStart = onHoldStart,
            onHoldEnd = onHoldEnd,
        )
        PtzArrow(
            direction = PtzDirection.Left,
            color = arrowColor,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 10.dp),
            onStep = onStep,
            onHoldStart = onHoldStart,
            onHoldEnd = onHoldEnd,
        )
        PtzArrow(
            direction = PtzDirection.Right,
            color = arrowColor,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 10.dp),
            onStep = onStep,
            onHoldStart = onHoldStart,
            onHoldEnd = onHoldEnd,
        )
    }
}

/** 方向值对齐物模型 PTZActionControlV2：0=上 2=右 4=下 6=左（1/3/5/7 为四角方向）。 */
private enum class PtzDirection(val value: Int) {
    Up(0), Right(2), Down(4), Left(6)
}

@Composable
private fun PtzArrow(
    direction: PtzDirection,
    color: Color,
    modifier: Modifier = Modifier,
    onStep: (Int) -> Unit,
    onHoldStart: (Int) -> Unit,
    onHoldEnd: (Int) -> Unit,
) {
    val curOnStep by rememberUpdatedState(onStep)
    val curOnHoldStart by rememberUpdatedState(onHoldStart)
    val curOnHoldEnd by rememberUpdatedState(onHoldEnd)
    // awaitEachGesture 是 restricted 挂起作用域，不能直接起协程，长按计时用组合作用域
    val gestureScope = rememberCoroutineScope()
    Box(
        modifier = modifier
            .size(38.dp)
            .clip(CircleShape)
            .pointerInput(direction) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var holding = false
                    val holdJob = gestureScope.launch {
                        // 按住超过 220ms 进入持续转动（官方 4Hz 脉冲），否则松手时按单步处理
                        delay(220)
                        holding = true
                        curOnHoldStart(direction.value)
                    }
                    val up = waitForUpOrCancellation()
                    holdJob.cancel()
                    if (holding) {
                        curOnHoldEnd(direction.value)
                    } else if (up != null) {
                        curOnStep(direction.value)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(10.dp)) {
            val w = size.width
            val h = size.height
            val p = Path()
            when (direction) {
                PtzDirection.Up -> {
                    p.moveTo(w / 2f, 0f); p.lineTo(w, h); p.lineTo(0f, h)
                }
                PtzDirection.Down -> {
                    p.moveTo(w / 2f, h); p.lineTo(w, 0f); p.lineTo(0f, 0f)
                }
                PtzDirection.Left -> {
                    p.moveTo(0f, h / 2f); p.lineTo(w, 0f); p.lineTo(w, h)
                }
                PtzDirection.Right -> {
                    p.moveTo(w, h / 2f); p.lineTo(0f, 0f); p.lineTo(0f, h)
                }
            }
            p.close()
            drawPath(p, color = color)
        }
    }
}

// ============================== 实时画面 ==============================

@Composable
private fun LiveVideoArea(
    device: CameraDevice,
    viewModel: AppViewModel,
    muted: Boolean,
    fullscreen: Boolean,
    reloadKey: Int,
    onReload: () -> Unit,
    onMuteToggle: () -> Unit,
    onToggleFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
    onSessionReady: (String?) -> Unit = {},
    talkSessionId: String? = null,
    onCallActiveChanged: (Boolean) -> Unit = {},
    onOverlayVisibleChange: (Boolean) -> Unit = {},
) {
    val density = LocalDensity.current
    var statusText by remember { mutableStateOf<String?>("正在获取直播地址…") }
    var playError by remember { mutableStateOf<String?>(null) }

    // 实时画面播放中保持屏幕常亮；离线 / 播放失败 / 退出实时画面（切卡录像页、离开详情页）时恢复系统息屏时间
    KeepScreenOn(device.online && playError == null)

    // 画面放大（1x~3x）：双击以点击点为中心放大/还原、双指缩放/拖动，或全屏按钮；平移限制在画面范围内
    var zoom by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var playerBoxSize by remember { mutableStateOf(IntSize.Zero) }
    var contentSize by remember { mutableStateOf(IntSize.Zero) }
    val zoomLabel = String.format(Locale.US, "%.1f×", zoom)

    // 单击画面唤出悬浮层：非全屏只有中心「全屏」按钮；全屏为中心「退出全屏」按钮 + 底部缩放/静音/通话条。
    // 2 秒无操作自动消失（任何触摸/缩放/点按控制条都会通过 interactionSeq 重新计时）。
    var showFullscreenButton by remember { mutableStateOf(false) }
    var interactionSeq by remember { mutableIntStateOf(0) }

    // 重新连接时清空错误并显示加载中
    LaunchedEffect(reloadKey) {
        playError = null
        statusText = "正在获取直播地址…"
    }

    fun clampPan(o: Offset, z: Float, box: IntSize, content: IntSize): Offset {
        if (z <= 1.001f || box.width == 0 || box.height == 0) return Offset.Zero
        val cw = if (content.width > 0) content.width.toFloat() else box.width.toFloat()
        val ch = if (content.height > 0) content.height.toFloat() else box.height.toFloat()
        val mx = maxOf(0f, (cw * z - box.width) / 2f)
        val my = maxOf(0f, (ch * z - box.height) / 2f)
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }

    fun applyZoom(z: Float) {
        val nz = z.coerceIn(1f, LIVE_MAX_ZOOM)
        zoom = nz
        panOffset = clampPan(panOffset, nz, playerBoxSize, contentSize)
    }

    // 原生手势经桥回传：避免 Compose 与 WebView 触摸互操作冲突
    //   gesture dbltap <xRatio> <yRatio>               双击：未放大时以点击点为不动点放大到 2.5x，已放大则还原
    //   gesture pinch <scaleRatio> <cxRatio> <cyRatio> 双指缩放（相对上一帧的增量比例 + 当前双指中点）
    //   gesture panpx <dx> <dy>                        单指拖动平移（原生手势给出的画面本地像素增量）
    fun handleGesture(msg: String) {
        val p = msg.removePrefix("gesture ").trim().split(' ')
        val kind = p.firstOrNull() ?: return
        val cw = if (contentSize.width > 0) contentSize.width.toFloat() else playerBoxSize.width.toFloat()
        val ch = if (contentSize.height > 0) contentSize.height.toFloat() else playerBoxSize.height.toFloat()
        when (kind) {
            "dbltap" -> {
                val rx = p.getOrNull(1)?.toFloatOrNull() ?: 0.5f
                val ry = p.getOrNull(2)?.toFloatOrNull() ?: 0.5f
                if (zoom > 1.001f) {
                    zoom = 1f
                    panOffset = Offset.Zero
                } else {
                    val target = minOf(2.5f, LIVE_MAX_ZOOM)
                    val fx = (rx - 0.5f) * cw
                    val fy = (ry - 0.5f) * ch
                    // 以点击点为不动点：pan' = pan - (target - zoom) * focal（焦距为画面本地坐标偏移）
                    val nx = panOffset.x - (target - zoom) * fx
                    val ny = panOffset.y - (target - zoom) * fy
                    zoom = target
                    panOffset = clampPan(Offset(nx, ny), target, playerBoxSize, contentSize)
                }
            }
            "pinch" -> {
                val ratio = p.getOrNull(1)?.toFloatOrNull() ?: return
                if (ratio <= 0.01f) return
                val cx = p.getOrNull(2)?.toFloatOrNull() ?: 0.5f
                val cy = p.getOrNull(3)?.toFloatOrNull() ?: 0.5f
                val old = zoom
                val nz = (old * ratio).coerceIn(1f, LIVE_MAX_ZOOM)
                if (nz <= 1.001f) {
                    zoom = 1f
                    panOffset = Offset.Zero
                } else {
                    val fx = (cx - 0.5f) * cw
                    val fy = (cy - 0.5f) * ch
                    val nx = panOffset.x - (nz - old) * fx
                    val ny = panOffset.y - (nz - old) * fy
                    zoom = nz
                    panOffset = clampPan(Offset(nx, ny), nz, playerBoxSize, contentSize)
                }
            }
            "panpx" -> {
                // 原生手势给出的是画面本地坐标系下的像素增量（View 自身 scale 后 Android 触摸分发
                // 会做逆变换），乘 zoom 换算成屏幕位移，保证拖动时画面 1:1 跟随手指
                if (zoom <= 1.001f) return
                val dx = (p.getOrNull(1)?.toFloatOrNull() ?: 0f) * zoom
                val dy = (p.getOrNull(2)?.toFloatOrNull() ?: 0f) * zoom
                panOffset = clampPan(panOffset + Offset(dx, dy), zoom, playerBoxSize, contentSize)
            }
        }
    }

    // 退出全屏时还原画面缩放，避免普通 16:9 区域只露出局部
    LaunchedEffect(fullscreen) {
        showFullscreenButton = false
        if (!fullscreen) {
            zoom = 1f
            panOffset = Offset.Zero
        }
    }

    // 全屏悬浮按钮自动隐藏：显示后 2 秒内没有新的触摸/缩放操作则消失
    LaunchedEffect(showFullscreenButton, interactionSeq) {
        if (showFullscreenButton) {
            delay(2000)
            Log.i("LiveOverlay", "auto-hide fullscreen=$fullscreen")
            showFullscreenButton = false
        }
    }

    // 悬浮层显隐同步给外层：右上角设置齿轮与中心全屏按钮共用同一套显隐逻辑
    // （单击画面唤出、2 秒自动隐藏、再次单击隐藏）；画面区销毁（切页签/进回放/离开页面）时复位。
    LaunchedEffect(showFullscreenButton) { onOverlayVisibleChange(showFullscreenButton) }
    DisposableEffect(Unit) {
        onDispose { onOverlayVisibleChange(false) }
    }

    BoxWithConstraints(
        modifier = modifier
            .background(Color.Black)
            .clipToBounds()
            .onSizeChanged { playerBoxSize = it },
        contentAlignment = Alignment.Center,
    ) {
        // 全屏时在外层区域里按 16:9 居中，不拉伸画面；放大后可平移看细节
        val fitW: Dp = if (fullscreen) minOf(maxWidth, maxHeight * 16f / 9f) else maxWidth
        val fitH: Dp = fitW * 9f / 16f
        val fitPxW = with(density) { fitW.roundToPx() }
        val fitPxH = with(density) { fitH.roundToPx() }
        SideEffect { contentSize = IntSize(fitPxW, fitPxH) }

        if (device.online) {
            NativeLivePlayer(
                device = device,
                viewModel = viewModel,
                reloadKey = reloadKey,
                muted = muted,
                modifier = Modifier.size(fitW, fitH),
                zoom = zoom,
                pan = panOffset,
                onSessionReady = onSessionReady,
                onEvent = { msg ->
                    when {
                        // 原生手势识别结果
                        msg.startsWith("gesture ") -> {
                            interactionSeq++
                            if (msg == "gesture tap") {
                                // 非全屏：单击唤出中心全屏按钮；全屏：唤出中心退出全屏按钮 + 底部控制栏。
                                // 悬浮层已显示时再次单击画面则隐藏（切换），而不是重置 2 秒计时。
                                showFullscreenButton = !showFullscreenButton
                                Log.i("LiveOverlay", "tap -> ${if (showFullscreenButton) "shown" else "hidden"} fullscreen=$fullscreen")
                            } else {
                                handleGesture(msg)
                            }
                        }
                        // 播放器状态/错误事件：evt ready 只代表播放器就绪，缓冲提示保留到首帧 evt play 才清除
                        msg.startsWith("evt ready") -> {
                            playError = null
                            statusText = "正在缓冲画面…"
                        }
                        msg.startsWith("evt play") -> {
                            statusText = null
                            playError = null
                        }
                        msg.startsWith("evt error") -> {
                            playError = "播放失败：" + msg.removePrefix("evt error").trim()
                            statusText = null
                        }
                        msg.startsWith("fatal") -> {
                            playError = "播放器错误：" + msg.removePrefix("fatal").trim()
                            statusText = null
                        }
                    }
                },
            )
            if (playError != null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .padding(16.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x99000000))
                        .padding(16.dp),
                ) {
                    Text(
                        text = playError.orEmpty(),
                        color = Color.White,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Button(onClick = onReload) { Text("重试") }
                }
            } else if (statusText != null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .padding(12.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x88000000))
                        .padding(12.dp),
                ) {
                    Text(statusText.orEmpty(), color = Color.White)
                }
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(16.dp),
            ) {
                Icon(
                    imageVector = OfficialIcons.Video,
                    contentDescription = null,
                    modifier = Modifier.size(40.dp),
                    tint = Color.White,
                )
                Text(text = "设备离线，无法预览", color = Color.White, fontSize = 13.sp)
            }
        }

        // 单击画面唤出的悬浮按钮：位于画面正中、半透明圆形底，2 秒无操作自动隐藏。
        // 非全屏显示「全屏」图标，全屏显示「退出全屏」图标（顶栏已去掉，退出全屏靠它或系统返回键）。
        if (showFullscreenButton && device.online && playError == null) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(Color(0x66000000))
                    .clickable {
                        showFullscreenButton = false
                        Log.i("LiveOverlay", "center button -> toggle fullscreen (from=$fullscreen)")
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

        if (fullscreen) {
            // 全屏：不显示常驻顶栏；单击画面时底部悬浮缩放/静音/通话条出现，2 秒无操作随中心按钮一起隐藏
            if (showFullscreenButton) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(Color(0x99000000))
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.size(42.dp).clip(CircleShape).clickable {
                            interactionSeq++
                            applyZoom(zoom / 1.5f)
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(imageVector = OfficialIcons.Minus, contentDescription = "缩小", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                    Text(
                        text = zoomLabel,
                        color = Color.White,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                interactionSeq++
                                zoom = 1f
                                panOffset = Offset.Zero
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                    Box(
                        modifier = Modifier.size(42.dp).clip(CircleShape).clickable {
                            interactionSeq++
                            applyZoom(zoom * 1.5f)
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(imageVector = OfficialIcons.Plus, contentDescription = "放大", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                    Box(
                        modifier = Modifier.size(42.dp).clip(CircleShape).clickable {
                            interactionSeq++
                            onMuteToggle()
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(if (muted) R.drawable.official_ic_mute_off else R.drawable.official_ic_mute_on),
                            contentDescription = if (muted) "取消静音" else "静音",
                            colorFilter = ColorFilter.tint(Color.White),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    TalkButton(
                        compact = true,
                        tint = Color.White,
                        sharedSessionId = talkSessionId,
                        onCallActiveChanged = {
                            interactionSeq++
                            onCallActiveChanged(it)
                        },
                    )
                }
            }
        }
    }
}

// ============================== 云录像 ==============================

@Composable
private fun CloudReplayTab(
    device: CameraDevice,
    viewModel: AppViewModel,
    onPlay: (List<CloudEvent>, Int) -> Unit,
) {
    val context = LocalContext.current
    val dayFmt = remember { DateTimeFormatter.ofPattern("yyyyMMdd", Locale.US) }
    val monthFmt = remember { DateTimeFormatter.ofPattern("MM-dd", Locale.US) }
    val days = remember { (0..6).map { LocalDate.now().minusDays(it.toLong()) } }
    var selectedDate by remember { mutableStateOf(days.first()) }
    var state by remember { mutableStateOf<UiState<List<CloudEvent>>>(UiState.Idle) }
    var reloadKey by remember { mutableIntStateOf(0) }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    LaunchedEffect(device.serial, selectedDate, reloadKey) {
        viewModel.loadPlaybackEvents(device, dayFmt.format(selectedDate)) { state = it }
    }

    Column(modifier = Modifier.fillMaxSize().background(CC.pageBg)) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(days.size) { idx ->
                val day = days[idx]
                val label = when (day) {
                    days.first() -> "今天"
                    days.getOrNull(1) -> "昨天"
                    else -> day.format(monthFmt)
                }
                val selected = day == selectedDate
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) CC.teal else CC.cardBg)
                        .clickable { selectedDate = day }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = label,
                        fontSize = 13.sp,
                        color = if (selected) Color.White else CC.textPrimary,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    )
                }
            }
        }

        when (val s = state) {
            is UiState.Idle, is UiState.Loading -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator(color = CC.teal, strokeWidth = 2.5.dp) }

            is UiState.Error -> ErrorBox(
                message = s.message,
                onRetry = { reloadKey++ },
                secondaryText = "重新登录",
                onSecondary = { viewModel.signOut() },
            )

            is UiState.Success -> {
                if (s.data.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = OfficialIcons.Cloud,
                            contentDescription = null,
                            tint = CC.textSecondary,
                            modifier = Modifier.size(40.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        Text("这一天没有云录像", fontWeight = FontWeight.Medium, color = CC.textPrimary)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "云录像由设备侦测触发并上传云端（近 7 天），可切换其他日期查看。",
                            color = CC.textSecondary,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp, top = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(s.data.size) { idx ->
                            val ev = s.data[idx]
                            ReplayRow(
                                event = ev,
                                timeText = timeFmt.format(Date(ev.eventTime)),
                                onClick = { onPlay(s.data, idx) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReplayRow(event: CloudEvent, timeText: String, onClick: () -> Unit) {
    val thumb = rememberRemoteImage(event.thumbUrl.takeIf(::canLoadThumbUrl))
    Card(cornerRadius = 12.dp, onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(108.dp)
                    .height(64.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF2A2D30)),
                contentAlignment = Alignment.Center,
            ) {
                if (thumb != null) {
                    Image(
                        bitmap = thumb,
                        contentDescription = "录像缩略图",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Image(
                        painter = painterResource(R.drawable.official_ic_play),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(Color.White),
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = event.typeLabel, fontWeight = FontWeight.Medium, fontSize = 15.sp, color = CC.textPrimary)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = buildString {
                        append(timeText)
                        if (event.durationSec > 0) append(" · ${event.durationSec} 秒")
                        if (event.videoUrl.isBlank()) append(" · 无录像")
                    },
                    color = CC.textSecondary,
                    fontSize = 12.sp,
                )
            }
            Box(
                modifier = Modifier.size(34.dp).clip(CircleShape).background(CC.teal.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.official_ic_play),
                    contentDescription = "播放",
                    colorFilter = ColorFilter.tint(CC.teal),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

// ============================== 卡录像 ==============================

@Composable
private fun CardReplayTab(
    device: CameraDevice,
    viewModel: AppViewModel,
    headerSlot: @Composable () -> Unit = {},
    onBack: () -> Unit = {},
) {
    var preparing by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf<CardRecordTarget?>(null) }
    var retryKey by remember { mutableIntStateOf(0) }

    // 对齐官方：进入卡录像页签即自动准备并展示时间轴/分段列表，无需再点「打开卡录像」
    LaunchedEffect(device.serial, retryKey) {
        if (!device.online) {
            preparing = false
            errorMsg = "设备离线，无法连接摄像机读取卡录像"
            return@LaunchedEffect
        }
        preparing = true
        errorMsg = null
        target = null
        viewModel.prepareCardRecord(device.serial) { result ->
            preparing = false
            result.fold(
                onSuccess = { target = it },
                onFailure = { errorMsg = it.message ?: "准备卡录像失败" },
            )
        }
    }

    val t = target
    when {
        t != null -> CardReplayPanel(
            device = device,
            target = t,
            viewModel = viewModel,
            modifier = Modifier.fillMaxSize(),
            headerSlot = headerSlot,
            onBack = onBack,
        )

        preparing -> Column(
            modifier = Modifier.fillMaxSize().background(CC.pageBg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            CircularProgressIndicator(color = CC.teal, strokeWidth = 2.5.dp)
            Spacer(Modifier.height(10.dp))
            Text(text = "正在获取设备密钥并建立连接…", color = CC.textSecondary, fontSize = 12.sp)
        }

        else -> Column(
            modifier = Modifier.fillMaxSize().background(CC.pageBg).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.official_ic_record),
                contentDescription = null,
                colorFilter = ColorFilter.tint(CC.textSecondary),
                modifier = Modifier.size(48.dp),
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = errorMsg ?: "无法读取卡录像",
                color = CC.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(CC.teal)
                    .clickable { retryKey++ }
                    .padding(horizontal = 28.dp, vertical = 10.dp),
            ) {
                Text(text = "重试", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}
