package com.clearcam.app.ui.components

import android.media.MediaPlayer
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.Text
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * 录像回放画面（嵌入详情页顶部 16:9 画面区，对齐官方：回放不弹窗）：
 * - 画面区（VideoView，黑底居中），加载/缓冲/错误态集中在此
 * - 控制条叠在画面底部：进度 + 时间，以及
 *   「上一条 / 播放暂停重播 / 下一条 / 序号」操作行
 * 只依赖 Android 系统组件，不引入 Media3，保持安装包体积。
 *
 * 通过 [modifier] 决定显示区域；退出回放由调用方把画面切回实时画面，
 * 因此这里不持有 BackHandler / Dialog 外壳。
 */
@Composable
fun CloudReplaySurface(
    url: String,
    modifier: Modifier = Modifier,
    resolving: Boolean = false,
    onPrev: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
    indexText: String? = null,
) {
    var retryKey by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    // 播放器实例（Compose 状态持有，供控制栏调用 seek/start/pause）
    val vvState = remember { mutableStateOf<VideoView?>(null) }
    var ready by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var durationMs by remember { mutableIntStateOf(0) }
    var positionMs by remember { mutableIntStateOf(0) }
    // 退到后台时若在播放则暂停，回到前台自动续播
    var resumeOnStart by remember { mutableStateOf(false) }
    // 控制区显隐：播放中自动隐藏、点画面唤出；隐藏时保留控制区高度，布局不跳动
    var controlsVisible by remember { mutableStateOf(true) }

    // 播放中保持屏幕常亮；暂停 / 播完 / 退到后台 / 退出回放时恢复系统息屏时间
    KeepScreenOn(playing)

    // 生命周期：应用退到后台立即暂停（否则 VideoView 的 MediaPlayer 会在后台继续出声）
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    val vv = vvState.value
                    if (vv != null && vv.isPlaying) {
                        runCatching { vv.pause() }
                        playing = false
                        resumeOnStart = true
                        controlsVisible = true
                    }
                }
                Lifecycle.Event.ON_START -> {
                    if (resumeOnStart) {
                        resumeOnStart = false
                        val vv = vvState.value
                        if (vv != null && !ended) {
                            runCatching {
                                vv.start()
                                playing = true
                                controlsVisible = true
                            }
                        }
                    }
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 切换录像 / 重试时重置全部播放状态
    LaunchedEffect(url, retryKey) {
        error = null
        ready = false
        playing = false
        ended = false
        buffering = false
        dragging = false
        durationMs = 0
        positionMs = 0
        controlsVisible = true
    }

    // 播放中 3.2 秒无操作自动收起控制区；暂停 / 播完 / 拖动时常显
    LaunchedEffect(ready, playing, ended, dragging, controlsVisible, error) {
        if (ready && error == null && playing && controlsVisible && !dragging) {
            delay(3200)
            controlsVisible = false
        }
    }

    // 拉取播放进度（播放中每 200ms 刷新）
    LaunchedEffect(url, ready, ended) {
        while (ready && url.isNotBlank() && !ended) {
            val vv = vvState.value
            if (vv != null && !dragging) {
                runCatching {
                    if (vv.isPlaying) {
                        positionMs = vv.currentPosition.coerceAtLeast(0)
                        val d = vv.duration
                        if (d > 0) durationMs = d
                    }
                }
            }
            delay(200)
        }
    }

    fun togglePlay() {
        val vv = vvState.value ?: return
        controlsVisible = true
        if (ended || (durationMs > 0 && positionMs >= durationMs - 60 && !vv.isPlaying)) {
            // 播完后再点即重播
            vv.seekTo(0)
            positionMs = 0
            ended = false
            vv.start()
            playing = true
        } else if (vv.isPlaying) {
            vv.pause()
            playing = false
            positionMs = vv.currentPosition.coerceAtLeast(0)
        } else {
            vv.start()
            playing = true
        }
    }

    Column(modifier = modifier.background(Color(0xFF0E0F10))) {
        // ---------- 画面区：顶部 16:9，控件不再叠加在画面上 ----------
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (resolving) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp, modifier = Modifier.size(32.dp))
                    Text("正在解析录像地址…", color = Color(0xCCFFFFFF), fontSize = 13.sp)
                }
            } else if (url.isBlank()) {
                Text("该录像没有可用地址", color = Color(0xCCFFFFFF), fontSize = 13.sp)
            } else {
                key(url, retryKey) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                // 点画面唤出/收起下方控制区：触摸交给 VideoView 自己处理
                                // （Compose 叠在 AndroidView 上的点击层会被互通层吞掉，点击监听挂在 view 上更可靠）
                                isClickable = true
                                setOnClickListener { controlsVisible = !controlsVisible }
                                setOnPreparedListener { mp ->
                                    ready = true
                                    error = null
                                    ended = false
                                    buffering = false
                                    durationMs = mp.duration.takeIf { it > 0 } ?: 0
                                    positionMs = 0
                                    mp.isLooping = false
                                    mp.start()
                                    playing = true
                                    controlsVisible = true
                                }
                                setOnCompletionListener { mp ->
                                    ended = true
                                    playing = false
                                    buffering = false
                                    controlsVisible = true
                                    positionMs = durationMs.takeIf { it > 0 } ?: mp.currentPosition.coerceAtLeast(0)
                                }
                                setOnErrorListener { _, what, extra ->
                                    error = "播放失败（$what/$extra）"
                                    playing = false
                                    ready = false
                                    buffering = false
                                    controlsVisible = true
                                    true
                                }
                                setOnInfoListener { _, what, _ ->
                                    when (what) {
                                        MediaPlayer.MEDIA_INFO_BUFFERING_START -> buffering = true
                                        MediaPlayer.MEDIA_INFO_BUFFERING_END,
                                        MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START -> buffering = false
                                    }
                                    true
                                }
                                vvState.value = this
                                setVideoURI(url.toUri())
                            }
                        },
                        // 离开画面（退出回放 / 换一条录像 / 关闭弹窗）必须显式停播：
                        // VideoView 从窗口摘除后其 MediaPlayer 不会自动停，音频会在后台继续播。
                        onRelease = { vv ->
                            runCatching { vv.stopPlayback() }
                            if (vvState.value === vv) vvState.value = null
                        },
                    )
                }

                // 初始加载中（不是播完后的状态）
                if (!ready && error == null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp, modifier = Modifier.size(32.dp))
                        Text("正在加载录像…", color = Color(0xCCFFFFFF), fontSize = 13.sp)
                    }
                }

                // 播放中缓冲提示
                if (ready && buffering && !ended) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp, modifier = Modifier.size(32.dp))
                }
            }

            if (error != null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .padding(24.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xE61A1A1A))
                        .padding(horizontal = 24.dp, vertical = 18.dp),
                ) {
                    Text(error.orEmpty(), color = Color.White, fontSize = 13.sp)
                    Button(onClick = { retryKey++ }) { Text("重试") }
                }
            }

        }

        // ---------- 控制区：移到画面下方，细进度条 + 小图标，不再遮挡画面 ----------
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp)
                .background(Color(0xFF141618)),
            contentAlignment = Alignment.Center,
        ) {
            if (ready && error == null && controlsVisible) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    // 进度行：当前时间 + 细进度条 + 总时长
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(text = fmtMs(positionMs), color = Color(0xCCFFFFFF), fontSize = 11.sp)
                        PlaybackProgressBar(
                            positionMs = positionMs,
                            durationMs = durationMs,
                            onScrubStart = {
                                dragging = true
                                if (ended) ended = false
                            },
                            onScrubTo = { positionMs = it },
                            onScrubEnd = {
                                dragging = false
                                vvState.value?.seekTo(positionMs)
                            },
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        )
                        Text(text = fmtMs(durationMs), color = Color(0x99FFFFFF), fontSize = 11.sp)
                    }

                    // 按钮行：上一条 / 播放暂停 / 下一条（小尺寸，居中）+ 序号（右侧）
                    Box(modifier = Modifier.fillMaxWidth().height(34.dp)) {
                        Row(
                            modifier = Modifier.align(Alignment.Center),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(26.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .then(
                                        if (onPrev != null) {
                                            Modifier.clickable {
                                                controlsVisible = true
                                                onPrev.invoke()
                                            }
                                        } else {
                                            Modifier
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.SkipPrevious,
                                    contentDescription = "上一条",
                                    tint = Color.White.copy(alpha = if (onPrev != null) 1f else 0.28f),
                                    modifier = Modifier.size(20.dp),
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x26FFFFFF))
                                    .clickable { togglePlay() },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (ready && playing) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(Modifier.size(width = 3.5.dp, height = 14.dp).clip(RoundedCornerShape(2.dp)).background(Color.White))
                                        Box(Modifier.size(width = 3.5.dp, height = 14.dp).clip(RoundedCornerShape(2.dp)).background(Color.White))
                                    }
                                } else if (ready && ended) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = "重播",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp),
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.PlayArrow,
                                        contentDescription = "播放",
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .then(
                                        if (onNext != null) {
                                            Modifier.clickable {
                                                controlsVisible = true
                                                onNext.invoke()
                                            }
                                        } else {
                                            Modifier
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.SkipNext,
                                    contentDescription = "下一条",
                                    tint = Color.White.copy(alpha = if (onNext != null) 1f else 0.28f),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }

                        if (!indexText.isNullOrBlank()) {
                            Text(
                                text = indexText,
                                color = Color(0x99FFFFFF),
                                fontSize = 11.sp,
                                maxLines = 1,
                                modifier = Modifier.align(Alignment.CenterEnd),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 自绘细进度条：圆角轨道 + 白色进度 + 圆形滑块，支持点击跳转和横向拖动。 */
@Composable
private fun PlaybackProgressBar(
    positionMs: Int,
    durationMs: Int,
    onScrubStart: () -> Unit,
    onScrubTo: (Int) -> Unit,
    onScrubEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val total = durationMs.coerceAtLeast(1)
    val fraction = (positionMs.toFloat() / total).coerceIn(0f, 1f)
    val widthState = remember { mutableIntStateOf(1) }
    fun msAt(x: Float): Int = ((x / widthState.intValue.coerceAtLeast(1)).coerceIn(0f, 1f) * total).toInt()

    Box(
        modifier = modifier
            .height(24.dp)
            .onSizeChanged { widthState.intValue = it.width.coerceAtLeast(1) }
            .pointerInput(total) {
                detectTapGestures { off ->
                    onScrubStart()
                    onScrubTo(msAt(off.x))
                    onScrubEnd()
                }
            }
            .pointerInput(total) {
                detectHorizontalDragGestures(
                    onDragStart = { off ->
                        onScrubStart()
                        onScrubTo(msAt(off.x))
                    },
                    onDragEnd = { onScrubEnd() },
                    onDragCancel = { onScrubEnd() },
                ) { change, _ ->
                    change.consume()
                    onScrubTo(msAt(change.position.x))
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cy = size.height / 2f
            val trackH = 2.5.dp.toPx()
            val radius = CornerRadius(trackH / 2f, trackH / 2f)
            // 轨道
            drawRoundRect(
                color = Color(0x33FFFFFF),
                topLeft = Offset(0f, cy - trackH / 2f),
                size = Size(size.width, trackH),
                cornerRadius = radius,
            )
            // 已播放
            if (fraction > 0f) {
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(0f, cy - trackH / 2f),
                    size = Size(size.width * fraction, trackH),
                    cornerRadius = radius,
                )
            }
            // 滑块
            val thumbR = 5.dp.toPx()
            val cx = (size.width * fraction).coerceIn(thumbR, (size.width - thumbR).coerceAtLeast(thumbR))
            drawCircle(color = Color.White, radius = thumbR, center = Offset(cx, cy))
        }
    }
}

private fun fmtMs(ms: Int): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    return String.format(Locale.US, "%d:%02d", totalSec / 60, totalSec % 60)
}

/**
 * 兼容封装：全屏回放弹窗。设备详情页已改用嵌入式 [CloudReplaySurface]（回放不弹窗），
 * 但「事件」聚合页仍使用弹窗回放，这里保留其入口并复用同一播放器核心。
 */
@Composable
fun ReplayPlayerDialog(
    title: String,
    url: String,
    onDismiss: () -> Unit,
    resolving: Boolean = false,
    onPrev: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
    indexText: String? = null,
) {
    BackHandler(onBack = onDismiss)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0A0A0A))
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    color = Color(0xF2FFFFFF),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "关闭",
                        tint = Color.White,
                    )
                }
            }
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                CloudReplaySurface(
                    url = url,
                    resolving = resolving,
                    onPrev = onPrev,
                    onNext = onNext,
                    indexText = indexText,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
