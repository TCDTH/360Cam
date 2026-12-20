package com.clearcam.app.ui.components

import com.clearcam.app.ui.theme.CC
import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.clearcam.app.R
import com.clearcam.app.data.sdcard.OfficialRtcTalk
import com.clearcam.app.ui.theme.OfficialCallRed

/**
 * 语音对讲「通话模式」按钮（对齐官方实时画面底部中央电话键）：
 *  - 点击一次：进入通话模式（官方 QHVCRTCClient.startWithSessionId 全双工 RTC，麦克风 → 设备，设备 → 扬声器）；
 *  - 再次点击：挂断，退出通话模式并释放麦克风；
 *  - 空闲态为浅青圆底 + 官方电话图标，通话/接通中为浅红圆底 + 官方红色挂断图标。
 *
 * 对讲复用实时画面正在播放的 LIVE GodSees 会话（[sharedSessionId]，由 NativeLivePlayer 提供）：
 * 官方 MultiGodSeesSessionFrameCallback 同样是对当前播放 sid 注册监听；只有同一 sid 上的
 * relay_viewer 才会被 QHVCNetGodSees.sendAudio 命中，否则会报 index[-1] wrong 并丢帧。
 *
 * @param compact 紧凑模式：用于全屏悬浮条（直径略小）。
 */
@Composable
fun TalkButton(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    tint: Color = Color.White,
    size: Dp = if (compact) 48.dp else 66.dp,
    sharedSessionId: String? = null,
    /** 通话态变化回调：通话期间上层据此静音实时预览播放器，声音改由 RTC 通道输出（对齐官方 usePlayerAudio=false）。 */
    onCallActiveChanged: ((Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    val talkState = remember { mutableStateOf(OfficialRtcTalk.State.IDLE) }
    val toast = remember { mutableStateOf<String?>(null) }
    /** 用户点击通话但当时没有麦克风权限：授权成功后自动进入通话。 */
    var startAfterGrant by remember { mutableStateOf(false) }

    // 直播会话重建（重新连接 / 切换设备）时同步重建对讲控制器
    val talk = remember(sharedSessionId) {
        sharedSessionId?.let { sid ->
            OfficialRtcTalk(context, sid) { st -> talkState.value = st }
        }
    }

    DisposableEffect(talk) {
        onDispose {
            runCatching { talk?.releaseQuietly() }
            talkState.value = OfficialRtcTalk.State.IDLE
        }
    }

    LaunchedEffect(talkState.value) {
        if (talkState.value == OfficialRtcTalk.State.ERROR) {
            toast.value = talk?.lastError ?: "通话连接失败，请重试"
        }
    }

    LaunchedEffect(toast.value) {
        toast.value?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            toast.value = null
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (startAfterGrant) {
                startAfterGrant = false
                if (talk != null) {
                    if (!talk.start()) toast.value = "通话启动失败"
                }
            }
        } else {
            startAfterGrant = false
            toast.value = "未授予麦克风权限，无法通话"
        }
    }

    fun startCall() {
        val t = talk
        if (t == null) {
            toast.value = "实时画面尚未就绪，请稍候再试"
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startAfterGrant = true
            permLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (!t.start()) {
            // 错误提示由 state=ERROR 的 LaunchedEffect 统一 Toast
        }
    }

    fun endCall() {
        startAfterGrant = false
        talk?.stop()
    }

    val inCall = talkState.value == OfficialRtcTalk.State.TALKING || talkState.value == OfficialRtcTalk.State.STARTING

    // 通话期间实时预览播放器静音：避免与 RTC 扬声器双路输出/回声；离开组合或挂断时恢复。
    val latestOnCallActive by rememberUpdatedState(onCallActiveChanged)
    LaunchedEffect(inCall) { latestOnCallActive?.invoke(inCall) }
    DisposableEffect(Unit) {
        onDispose { latestOnCallActive?.invoke(false) }
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(if (inCall) OfficialCallRed.copy(alpha = 0.18f) else CC.teal.copy(alpha = 0.14f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                if (inCall) endCall() else startCall()
            },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(if (inCall) R.drawable.official_ic_hangup else R.drawable.official_ic_call),
            contentDescription = if (inCall) "挂断通话" else "开始通话",
            contentScale = ContentScale.Inside,
            colorFilter = ColorFilter.tint(if (inCall) OfficialCallRed else CC.teal),
            modifier = Modifier.size(size * 0.52f),
        )
    }
}
