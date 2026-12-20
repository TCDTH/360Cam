package com.clearcam.app.data.sdcard

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.qihoo.videocloud.api.QHVCNetGodSees
import com.qihoo.videocloud.godsees.GodSees
import java.lang.reflect.Proxy

/**
 * 官方 3.1.6 全双工语音对讲（通话模式）的反射桥接。
 *
 * 官方链路（抓包 + dex 反汇编 QhvcRtc.smali / QhvcRtc$start$1.smali 确认）：
 *  1) QHVCNetGodSees.setSendAudioParam(sid, 4, 16000, 16, 1)      // outFmt/outRate/16bit/outCh
 *  2) QHVCNetGodSees.startTalk(sid, 2)                            // 2 = 全双工
 *  3) QHVCRTCClient.muteLocalAudioStream(false)                   // 开启本地上行
 *  4) 注册 GodSees 帧监听：设备 → 扬声器（type 3/4/5/7 → sendAudioFrame(ptr, len, dts, 1, 16000)）
 *  5) QHVCRTCClient.startWithSessionId(ctx, sid, AudioParam(3,16000,1), AudioParam(4,16000,1),
 *         options, onRtcFrameCallback, callback)
 *     WebRTC 采集/编码麦克风，经 onRtcFrameCallback(type, ptr, len, dts, ch, rate)
 *     回调 → QHVCNetGodSees.sendAudio(sid, type, ptr, len, dts, ch, rate) 上行到设备
 *  6) 挂断：muteLocalAudioStream(true) → stopTalk(sid) → 注销监听 → QHVCRTCClient.stop(cb)
 *
 * 通道重连（sid 后缀 _1→_2）后，native 侧旧 relay_viewer 被销毁，RTC 之前绑定的发送索引失效，
 * 每次 sendAudio 都报 "relay_viewer send_audio, index[-1] wrong"。此时 native 会对新通道再次
 * 回调 onGodSeesRtcSession(sid, 1)（日志 nvd rtc session sessionType=1），这里据此重新下发
 * setSendAudioParam + startTalk，把发送路径重新绑到当前通道。
 *
 * 类来自官方 APK 编译好的 dex（随 APK 附加的 rtc_extra.dex），这里全部用反射调用，
 * 避免编译期依赖；这样 R8 不会裁剪这些运行时才加载的类。
 */
class OfficialRtcTalk(
    private val context: Context,
    private val sessionId: String,
    private val onState: (State) -> Unit,
) {
    enum class State { IDLE, STARTING, TALKING, ERROR }

    @Volatile
    private var started = false
    @Volatile
    private var error: String? = null
    private var audioListener: GodSees.AudioFrameListener? = null
    private var rtcSessionProxy: Any? = null
    private var startedAtMs = 0L
    private var lastRebindAtMs = 0L
    private var sentFrames = 0
    private var downFrames = 0
    private var sendFailStreak = 0
    private val main = Handler(Looper.getMainLooper())

    val lastError: String? get() = error

    private fun setSendAudioParam(codec: Int, sampleRate: Int, sampleDepth: Int, channels: Int): Int =
        runCatching { QHVCNetGodSees.setSendAudioParam(sessionId, codec, sampleRate, sampleDepth, channels) }
            .getOrDefault(-1)

    private fun startTalk(mode: Int): Int =
        runCatching { QHVCNetGodSees.startTalk(sessionId, mode) }.getOrDefault(-1)

    private fun stopTalk(): Int =
        runCatching { QHVCNetGodSees.stopTalk(sessionId) }.getOrDefault(-1)

    private fun sendAudio(type: Int, ptr: Long, len: Int, dts: Long, ch: Int, rate: Int): Int =
        runCatching { QHVCNetGodSees.sendAudio(sessionId, type, ptr, len, dts, ch, rate) }.getOrDefault(-1)

    private fun post(state: State, err: String? = null) {
        error = err
        main.post { onState(state) }
    }

    @Synchronized
    fun start(): Boolean {
        if (started) return true
        post(State.STARTING)
        try {
            val clsRtc = Class.forName("com.qihoo.videocloud.rtc.QHVCRTCClient")
            val clsParam = Class.forName("com.qihoo.livecloud.tools.AudioParam")
            val cbFrame = Class.forName("com.qihoo.videocloud.rtc.RTCClient\$QHVCOneToOneRTCCallBack")
            val cbResult = Class.forName("com.qihoo.videocloud.rtc.QHVCCallback")
            val clsGodSees = Class.forName("com.qihoo.videocloud.api.QHVCNetGodSees")

            val inParam = clsParam.getConstructor(Int::class.java, Int::class.java, Int::class.java)
                .newInstance(3, 16000, 1)
            val outParam = clsParam.getConstructor(Int::class.java, Int::class.java, Int::class.java)
                .newInstance(4, 16000, 1)

            // 官方前置命令：codec=4（SDK 支持）、16kHz、16bit、单声道
            val pRc = setSendAudioParam(4, 16000, 16, 1)
            // 全双工模式：官方 QhvcRtc.duplexMode=2，LSNVDSendAudio ms[2]，即 startTalk(sid, 2)。
            // mode=1 是半双工，设备不会进入 "start rtc"，sendAudio 会报 viewer_handle no-found h[-1]。
            val tRc = startTalk(2)
            Log.i(TAG, "start: setSendAudioParam rc=$pRc startTalk(mode=2) rc=$tRc")
            if (tRc != 0) {
                post(State.ERROR, "设备未接受对讲请求（$tRc）")
                return false
            }

            val frameCb = Proxy.newProxyInstance(cbFrame.classLoader, arrayOf(cbFrame)) { _, method, args ->
                invokeFrameCallback(method, args)
            }
            val resultCb = Proxy.newProxyInstance(cbResult.classLoader, arrayOf(cbResult)) { _, method, args ->
                invokeResultCallback(method, args)
            }

            started = true
            startedAtMs = SystemClock.elapsedRealtime()
            lastRebindAtMs = 0L
            sentFrames = 0
            downFrames = 0
            sendFailStreak = 0

            // 设备 → 扬声器：GodSees 音频帧喂给 RTC。官方在 startWithSessionId 之前注册。
            // 必须走本应用 GodSees.CompatCallback 的会话级分发：旧 jar 的
            // QHVCNetGodSees.setOnGodSeesFrameDataListener 在 3.1.6 原生链路下收不到任何帧
            // （旧回调代理签名不匹配，原生只回调 CompatCallback），否则 senFrame 永不触发。
            val listener = GodSees.AudioFrameListener { sid, type, ptr, len, dts ->
                onGodSeesAudioFrame(sid, type, ptr, len, dts)
            }
            audioListener = listener
            GodSees.setAudioFrameListener(sessionId, listener)

            // RTC 会话状态回调：用于识别通道重连并重新绑定发送路径
            runCatching {
                val clsSession = Class.forName("com.qihoo.videocloud.api.QHVCNetGodSees\$OnGodSeesRtcSessionListener")
                val sessionL = Proxy.newProxyInstance(clsSession.classLoader, arrayOf(clsSession)) { _, method, args ->
                    if (method.name == "onGodSeesRtcSession") {
                        val type = args?.getOrNull(1) as? Int ?: -1
                        onRtcSessionEvent(type)
                    }
                    defaultReturn(method)
                }
                rtcSessionProxy = sessionL
                clsGodSees.getMethod(
                    "setOnGodSeesRtcSessionListener", String::class.java, clsSession,
                ).invoke(null, sessionId, sessionL)
            }.onFailure { Log.w(TAG, "setOnGodSeesRtcSessionListener: ${it.message}") }

            // 官方：先 muteLocalAudioStream(false)，再 startWithSessionId
            runCatching {
                clsRtc.getMethod("muteLocalAudioStream", Boolean::class.javaPrimitiveType)
                    .invoke(null, false)
            }.onFailure { Log.w(TAG, "muteLocalAudioStream(false): ${it.message}") }

            // 官方：QHVCRTCClient.startWithSessionId(ctx, sid, in, out, options, frameCb, resultCb)
            val emptyMap = java.util.Collections.emptyMap<String, Any>()
            clsRtc.getMethod(
                "startWithSessionId", Context::class.java, String::class.java,
                clsParam, clsParam, Map::class.java, cbFrame, cbResult,
            ).invoke(null, context, sessionId, inParam, outParam, emptyMap, frameCb, resultCb)

            // 流式 startWithSessionId 之前 started 已置真；此处不再重复赋值
            post(State.TALKING)
            return true
        } catch (t: Throwable) {
            Log.e(TAG, "start failed", t)
            started = false
            runCatching { muteLocal(true) }
            stopTalk()
            unregisterListeners()
            post(State.ERROR, "对讲启动失败：${t.message.orEmpty()}")
            return false
        }
    }

    private fun invokeFrameCallback(method: java.lang.reflect.Method, args: Array<out Any?>?): Any? {
        if (method.name == "onRtcFrameCallback" && args != null && args.size >= 6) {
            val type = args[0] as? Int ?: 0
            val ptr = args[1] as? Long ?: 0L
            val len = args[2] as? Int ?: 0
            val dts = args[3] as? Long ?: 0L
            val ch = args[4] as? Int ?: 1
            val rate = args[5] as? Int ?: 16000
            val rc = sendAudio(type, ptr, len, dts, ch, rate)
            if (rc != 0) {
                val n = ++sendFailStreak
                if (n == 1 || n % 100 == 0) {
                    Log.w(TAG, "rtc sendAudio rc=$rc streak=$n type=$type len=$len dts=$dts ch=$ch rate=$rate")
                }
            } else {
                if (sendFailStreak > 0) {
                    Log.i(TAG, "rtc sendAudio recovered after $sendFailStreak fails")
                    sendFailStreak = 0
                }
                val f = ++sentFrames
                if (f == 1 || f % 500 == 0) {
                    Log.i(TAG, "rtc sendAudio ok frames=$f type=$type len=$len dts=$dts ch=$ch rate=$rate")
                }
            }
        }
        return defaultReturn(method)
    }

    /** native 回调：RTC 会话建立 / 通道重连后的再次握手（sessionType=1）。 */
    private fun onRtcSessionEvent(type: Int) {
        if (!started) return
        val now = SystemClock.elapsedRealtime()
        val sinceStart = now - startedAtMs
        Log.i(TAG, "onGodSeesRtcSession type=$type sinceStart=${sinceStart}ms")
        if (type != 1) return
        // 启动后 1.5s 内的首次 type=1 是正常建链确认
        if (sinceStart < 1500) return
        rebind("rtc session event type=$type sinceStart=${sinceStart}ms")
    }

    /** 把 GodSees 发送音频路径重新绑到当前活跃通道（通道重连后旧 relay_viewer 已销毁）。 */
    @Synchronized
    private fun rebind(reason: String) {
        if (!started) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastRebindAtMs < REBIND_COOLDOWN_MS) return
        lastRebindAtMs = now
        Log.i(TAG, "rebind: $reason -> setSendAudioParam + startTalk(mode=2)")
        val p = setSendAudioParam(4, 16000, 16, 1)
        val t = startTalk(2)
        sendFailStreak = 0
        Log.i(TAG, "rebind: setSendAudioParam rc=$p startTalk rc=$t")
    }

    private fun invokeResultCallback(method: java.lang.reflect.Method, args: Array<out Any?>?): Any? {
        if (method.name == "onFailed") {
            val code = args?.getOrNull(0) as? Int ?: -1
            val msg = args?.getOrNull(1) as? String
            Log.w(TAG, "RTC onFailed code=$code msg=$msg")
            started = false
            post(State.ERROR, "对讲连接失败（$code）${msg?.let { ": $it" }.orEmpty()}")
        } else if (method.name == "onSuccess") {
            Log.i(TAG, "RTC onSuccess ${args?.getOrNull(0)}")
        }
        return defaultReturn(method)
    }

    /** 官方 talkEnd 流程：先静音本地采集再 stopTalk；通话结束恢复。 */
    private fun muteLocal(mute: Boolean) {
        Class.forName("com.qihoo.videocloud.rtc.QHVCRTCClient")
            .getMethod("muteLocalAudioStream", Boolean::class.javaPrimitiveType)
            .invoke(null, mute)
    }

    /**
     * 设备 → 手机音频帧：官方 audioFrameDataListener 只把 3/4/5/7 四类音频帧送进 WebRTC
     * （QHVCRTCClient.sendAudioFrame → RTCClient.senFrame → gateway → 解码出扬声器）。
     */
    private fun onGodSeesAudioFrame(sid: String, type: Int, ptr: Long, len: Int, dts: Long) {
        if (!started) return
        if (type == 3 || type == 4 || type == 5 || type == 7) {
            val rc = runCatching {
                Class.forName("com.qihoo.videocloud.rtc.QHVCRTCClient")
                    .getMethod(
                        "sendAudioFrame", Long::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType, Long::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
                    )
                    .invoke(null, ptr, len, dts, 1, 16000)
            }.onFailure { Log.w(TAG, "sendAudioFrame: ${it.message}") }.getOrDefault(-1)
            val f = ++downFrames
            if (f == 1 || f % 500 == 0) {
                Log.i(TAG, "godsees audio→rtc frames=$f sid=$sid type=$type len=$len dts=$dts rc=$rc")
            }
        }
    }

    private fun defaultReturn(method: java.lang.reflect.Method): Any? = when (method.returnType) {
        java.lang.Boolean.TYPE -> false
        java.lang.Integer.TYPE -> 0
        java.lang.Long.TYPE -> 0L
        java.lang.Float.TYPE -> 0f
        java.lang.Double.TYPE -> 0.0
        else -> null
    }

    private fun unregisterListeners() {
        val listener = audioListener
        audioListener = null
        if (listener != null) {
            runCatching { GodSees.setAudioFrameListener(sessionId, null) }
        }
        val sessionL = rtcSessionProxy
        rtcSessionProxy = null
        val clsGodSees = runCatching { Class.forName("com.qihoo.videocloud.api.QHVCNetGodSees") }.getOrNull()
        if (sessionL != null && clsGodSees != null) {
            runCatching {
                val clsSession = Class.forName("com.qihoo.videocloud.api.QHVCNetGodSees\$OnGodSeesRtcSessionListener")
                clsGodSees.getMethod(
                    "setOnGodSeesRtcSessionListener", String::class.java, clsSession,
                ).invoke(null, sessionId, null)
            }
        }
    }

    @Synchronized
    fun stop() {
        if (!started && audioListener == null && rtcSessionProxy == null) return
        started = false
        // 官方 talkEnd：先 muteLocalAudioStream(true) 停本地采集，再 stopTalk，注销监听，最后停 RTC。
        runCatching { muteLocal(true) }
        stopTalk()
        unregisterListeners()
        try {
            val cbResult = Class.forName("com.qihoo.videocloud.rtc.QHVCCallback")
            val cb = Proxy.newProxyInstance(cbResult.classLoader, arrayOf(cbResult)) { _, m, _ -> defaultReturn(m) }
            Class.forName("com.qihoo.videocloud.rtc.QHVCRTCClient")
                .getMethod("stop", cbResult).invoke(null, cb)
            Log.i(TAG, "stop: mute(true) + stopTalk + QHVCRTCClient.stop called")
        } catch (t: Throwable) {
            Log.w(TAG, "stop: ${t.message}")
        }
        post(State.IDLE)
    }

    /** 会话销毁时强制释放，不再回调上层。 */
    fun releaseQuietly() {
        started = false
        runCatching { muteLocal(true) }
        stopTalk()
        unregisterListeners()
        try {
            val cbResult = Class.forName("com.qihoo.videocloud.rtc.QHVCCallback")
            val cb = Proxy.newProxyInstance(cbResult.classLoader, arrayOf(cbResult)) { _, m, _ -> defaultReturn(m) }
            Class.forName("com.qihoo.videocloud.rtc.QHVCRTCClient")
                .getMethod("stop", cbResult).invoke(null, cb)
        } catch (_: Throwable) {
        }
        stopTalk()
    }

    companion object {
        private const val TAG = "OfficialRtcTalk"
        private const val REBIND_COOLDOWN_MS = 2500L
    }
}
