package com.clearcam.app.ui.components

import com.clearcam.app.ui.theme.CC
import android.Manifest
import android.content.Context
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
 * 实时画面语音对讲的会话持有者：由详情页创建并在页面存活期间常驻。
 *
 * 对讲不再由 [TalkButton] 持有：普通画面底部栏与全屏悬浮条各有一个 TalkButton，
 * 切换全屏时其中一个会被移出组合。若通话生命周期跟随按钮，按钮销毁就会调用
 * releaseQuietly() 把正在进行的通话挂断。改为统一由本控制器持有：
 *  - [setSession] 绑定实时画面当前的 LIVE 会话 id（同一个 sid 重复调用无副作用，不打断通话）；
 *  - 实时会话变化（重连 / 换设备）或页面销毁（[release]）时才释放通话；
 *  - 两个 TalkButton 共享同一 [state]，任一处点击挂断另一处立即同步。
 */
class TalkController(context: Context) {
    private val appContext: Context = context.applicationContext
    private val _state = mutableStateOf(OfficialRtcTalk.State.IDLE)
    val state: State<OfficialRtcTalk.State> = _state

    /** 最近一次通话错误文案（state 变为 ERROR 时由 OfficialRtcTalk 给出）。 */
    var lastError: String? = null
        private set

    private var talk: OfficialRtcTalk? = null
    private var sessionId: String? = null

    /** 绑定实时会话 id：同一会话保持不变；变化或置空时释放旧通话。 */
    fun setSession(sid: String?) {
        if (sid == sessionId) return
        release()
        sessionId = sid
        if (sid != null) {
            talk = OfficialRtcTalk(appContext, sid) { st ->
                if (st == OfficialRtcTalk.State.ERROR) lastError = talk?.lastError
                _state.value = st
            }
        }
    }

    /** 是否已绑定可用的实时会话（未绑定时点击通话提示「尚未就绪」）。 */
    fun hasSession(): Boolean = talk != null

    fun start(): Boolean {
        val t = talk ?: return false
        lastError = null
        return t.start()
    }

    fun stop() {
        talk?.stop()
    }

    /** 释放当前通话与控制器（页面销毁 / 实时会话结束时调用）。 */
    fun release() {
        runCatching { talk?.releaseQuietly() }
        talk = null
        sessionId = null
        lastError = null
        _state.value = OfficialRtcTalk.State.IDLE
    }

    companion object {
        /** 通话进行中（含启动中）：用于静音实时预览、保持全屏控制条常驻。 */
        fun isActive(state: OfficialRtcTalk.State): Boolean =
            state == OfficialRtcTalk.State.TALKING || state == OfficialRtcTalk.State.STARTING
    }
}

/**
 * 语音对讲「通话模式」按钮（对齐官方实时画面底部中央电话键）：
 *  - 点击一次：进入通话模式（官方 QHVCRTCClient.startWithSessionId 全双工 RTC，麦克风 → 设备，设备 → 扬声器）；
 *  - 再次点击：挂断，退出通话模式并释放麦克风；
 *  - 空闲态为浅青圆底 + 官方电话图标，通话/接通中为浅红圆底 + 官方红色挂断图标。
 *
 * 对讲复用实时画面正在播放的 LIVE GodSees 会话（[TalkController] 绑定的 sid，由 NativeLivePlayer 提供）：
 * 官方 MultiGodSeesSessionFrameCallback 同样是对当前播放 sid 注册监听；只有同一 sid 上的
 * relay_viewer 才会被 QHVCNetGodSees.sendAudio 命中，否则会报 index[-1] wrong 并丢帧。
 *
 * 通话生命周期归 [controller] 所有：本按钮被移出组合（切换全屏 / 切换布局）不会挂断通话。
 *
 * @param compact 紧凑模式：用于全屏悬浮条（直径略小）。
 */
@Composable
fun TalkButton(
    controller: TalkController,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    tint: Color = Color.White,
    size: Dp = if (compact) 48.dp else 66.dp,
) {
    val context = LocalContext.current
    val state = controller.state.value
    /** 用户点击通话但当时没有麦克风权限：授权成功后自动进入通话。 */
    var startAfterGrant by remember { mutableStateOf(false) }

    LaunchedEffect(state) {
        if (state == OfficialRtcTalk.State.ERROR) {
            Toast.makeText(context, controller.lastError ?: "通话连接失败，请重试", Toast.LENGTH_SHORT).show()
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (startAfterGrant) {
                startAfterGrant = false
                if (!controller.start()) {
                    Toast.makeText(context, "通话启动失败", Toast.LENGTH_SHORT).show()
                }
            }
        } else {
            startAfterGrant = false
            Toast.makeText(context, "未授予麦克风权限，无法通话", Toast.LENGTH_SHORT).show()
        }
    }

    fun startCall() {
        if (controller.state.value == OfficialRtcTalk.State.IDLE && !controller.hasSession()) {
            Toast.makeText(context, "实时画面尚未就绪，请稍候再试", Toast.LENGTH_SHORT).show()
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startAfterGrant = true
            permLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        controller.start()
    }

    fun endCall() {
        startAfterGrant = false
        controller.stop()
    }

    val inCall = TalkController.isActive(state)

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
