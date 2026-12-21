package com.clearcam.app.ui.components

import android.util.Log
import com.qihoo.livecloud.view.TexturePlayView
import com.qihoo.videocloud.IQHVCPlayer
import com.qihoo.videocloud.QHVCPlayer
import com.qihoo.videocloud.godsees.GodSees

/**
 * QHVCPlayer 公共回调安装（实时预览与在线卡录像共用）：
 *  - onPrepared：清空 mPlayerSettings（3.1.6 libjplayer 新 getter 兼容）→ start()，再交给调用方处理；
 *  - onInfo：INFO_DEVICE_RENDER_QUERY_SURFACE 时把 TexturePlayView 的 SurfaceTexture 交给 native 渲染层
 *    （3.1.6 播放器拿到解码首帧前会持续回调，不回灌会一直缓冲且黑屏）；H265 硬解路径打日志；
 *  - onError：打日志后交给调用方上报界面。
 */
internal fun installQhvcPlayerCallbacks(
    player: QHVCPlayer,
    tag: String,
    displayProvider: () -> TexturePlayView?,
    onPrepared: () -> Unit,
    onError: (what: Int, extra1: Int, extra2: Int) -> Unit,
    onInfo: (what: Int, extra1: Int, extra2: Int) -> Unit = { _, _, _ -> },
) {
    var surfaceBound = false
    player.setOnPreparedListener {
        Log.i(tag, "onPrepared")
        // 官方 App 在 prepared 后启动 native 播放引擎；srcOutSide(writeStream)=1 模式下
        // 没有 start() 时 mPlayerId 一直为 0，writeStream 会直接返回 -1。
        // 但 3.1.6 的 libjplayer.so 会调用 PlayerSettings 的新 getter
        // （getUse_hw_lowlatency / getMax_io_buffer 等），播放器 jar 里缺这些方法会导致
        // JNI CallIntMethod 空 jmethodID 崩溃。start() 只在 mPlayerSettings 非空时调
        // playerSetting，因此先置空让 native 使用默认配置。
        runCatching {
            val f = QHVCPlayer::class.java.getDeclaredField("mPlayerSettings")
            f.isAccessible = true
            f.set(player, null)
        }.onFailure { Log.w(tag, "clear mPlayerSettings failed: ${it.message}") }
        val src = runCatching { player.start() }.getOrDefault(-1)
        Log.i(tag, "player.start rc=$src playerId=${player.playerId}")
        onPrepared()
    }
    player.setOnErrorListener { what, extra1, extra2 ->
        Log.w(tag, "player error what=$what extra=$extra1/$extra2")
        onError(what, extra1, extra2)
        true
    }
    player.setOnInfoListener { what, extra1, extra2 ->
        // QHVCPlayer 把 JPLAYER_MSG_DVRENDER 的码放在 extra1（what=0, extra1=2010, extra2=20001）
        if (extra1 != IQHVCPlayer.INFO_DEVICE_RENDER_QUERY_SURFACE) {
            Log.i(tag, "player info $what $extra1 $extra2")
        }
        if (what == IQHVCPlayer.INFO_PLAY_H265) {
            Log.i(tag, "H265 硬解路径 extra=$extra1/$extra2")
        }
        onInfo(what, extra1, extra2)
        if (extra1 == IQHVCPlayer.INFO_DEVICE_RENDER_QUERY_SURFACE) {
            val st = displayProvider()?.surfaceTexture
            if (st != null) {
                runCatching { player.setSurface("clearcam", st) }
                    .onFailure { Log.w(tag, "setSurface failed: ${it.message}") }
                if (!surfaceBound) {
                    surfaceBound = true
                    Log.i(tag, "QUERY_SURFACE -> setSurface bound, texture=$st")
                }
            } else {
                Log.w(tag, "QUERY_SURFACE but TexturePlayView not ready")
            }
        }
    }
}

/**
 * 安装 GodSees 全局帧回调钩子：按会话 id 过滤，把外部解码帧 writeStream 进 QHVCPlayer。
 * 注意：GodSees 帧回调是全局单钩子，dispose 时必须调用 GodSees.setFrameDataHook(null) 清理。
 * [onFirstVideoFrame] 只在首个视频帧（type=1）写入时回调一次，音频帧（type=3）不会提前触发。
 */
internal fun installFrameDataHook(
    tag: String,
    sid: String,
    playerProvider: () -> QHVCPlayer?,
    logEvery: Int,
    onFirstVideoFrame: () -> Unit = {},
) {
    var frameNo = 0
    var videoNotified = false
    GodSees.setFrameDataHook { frameSid, type, ptr, len, pts, dts, flag, ctx ->
        val pl = playerProvider()
        if (frameSid != sid || pl == null) {
            0
        } else {
            val rc = runCatching {
                pl.writeStream(pl.playerId, type, ptr, len, pts, dts, flag, ctx)
            }.getOrDefault(-1)
            frameNo++
            if (frameNo <= 3 || frameNo % logEvery == 0) {
                Log.i(tag, "writeStream #$frameNo type=$type len=$len pid=${pl.playerId} ctx=$ctx rc=$rc")
            }
            if (!videoNotified && type == 1) {
                videoNotified = true
                onFirstVideoFrame()
            }
            rc
        }
    }
}
