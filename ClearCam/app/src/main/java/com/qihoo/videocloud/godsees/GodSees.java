package com.qihoo.videocloud.godsees;

import android.os.Build;
import android.text.TextUtils;
import android.util.Log;

import com.qihoo.livecloud.sdk.QHVCSdk;
import com.qihoo.livecloud.sdk.QHVCSdkConfig;
import com.qihoo.livecloud.sdk.ServiceAreaConfig;
import com.qihoo.livecloud.tools.UrlSafeEncode;

import net.qihoo.videocloud.LocalServer;

import java.util.HashMap;
import java.util.Map;

/**
 * ClearCam 自动授权版 GodSee 桥接类。
 *
 * 背景：
 *  1) 旧版 qhvc_net_sdk.jar（2021）内置的 GodSees 类缺少 setDeviceBusinessInfo 包装，
 *     而 360 智慧生活 3.1.6 的 liblocalserver.so 已导出对应 JNI 符号
 *     `Java_com_qihoo_videocloud_godsees_GodSees_SetDeviceBusinessInfo`，
 *     且该库保留了旧版全部 45 个 JNI 符号（ABI 向下兼容）。
 *  2) 因此这里用同名类替换旧 jar 中的 GodSees.class：方法签名与原版一致（供旧 jar 内
 *     QHVCNetGodSees 等类链接），同时新增 SetDeviceBusinessInfo 原生声明，
 *     用于在创建卡录像会话前把设备的 playKey / ukey 下发给原生 P2P 引擎
 *     （等价官方 App 的 QHVCNetGodSees.setDeviceBusinessInfo(sn, 2, playKey, ukey)）。
 *
 * 注意：本类位于 com.qihoo.videocloud.godsees 包、类名与原版完全相同，
 * 构建时已从 qhvc_net_sdk.jar 中删除原 GodSees.class 与 GodSees$EventCallback.class。
 */
public class GodSees {
    private static final String TAG = "GodSees";

    private static final double PLAY_SPEED_MIN = 0.1d;
    private static final double PLAY_SPEED_MAX = 4.0d;
    private static boolean sInit = false;

    /** 3.1.6 新增：水滴（设备业务命令）事件回调，供会话层据此调用 playV2 并回灌 relay 信息。 */
    public interface OnWaterDropletsEventListener {
        void onWaterDropletsEvent(String sessionId, String event);
    }

    private static volatile OnWaterDropletsEventListener sWaterDropletsListener;

    public static void setOnWaterDropletsEventListener(OnWaterDropletsEventListener listener) {
        sWaterDropletsListener = listener;
    }

    /**
     * 3.1.6 帧回调桥：liblocalserver.so 的 jni_nvd_frame_data_callback 把音视频帧
     * 以 native 指针形式回调到本方法；官方 App 通过 MultiGodSeesSessionFrameCallback
     * 分发给 QHVCPlayer.writeStream(...)。这里暴露一个全局 hook，由播放界面注册。
     */
    public interface FrameDataHook {
        int onFrame(String sessionId, int frameType, long frameDataPtr, int frameDataLen,
                    long pts, long dts, int flag, long nativeStreamCodecContext);
    }

    private static volatile FrameDataHook sFrameDataHook;

    public static void setFrameDataHook(FrameDataHook hook) {
        sFrameDataHook = hook;
    }

    /**
     * 3.1.6 会话级收帧监听（全双工对讲用）：设备 → 手机的音频帧。
     *
     * 旧 jar 的 QHVCNetGodSees$QHVCNetGodSeesCallbackProxy.onFrameDataCallback 是 2021 年旧签名
     * (…, long)，而 liblocalserver.so 3.1.6 原生回调的是 GodSees.EventCallback 的新签名 (…, AudioStreamParams)，
     * 只会打到本类的 CompatCallback，不经过旧代理；因此 QHVCNetGodSees.setOnGodSeesFrameDataListener
     * 注册的监听永远收不到帧（senFrame 从未被调用 → 对讲时手机听不到设备声音）。
     * 这里按 sid 直接分发，等价官方 QhvcRtc.audioFrameDataListener。
     */
    public interface AudioFrameListener {
        void onAudioFrame(String sessionId, int frameType, long frameDataPtr, int frameDataLen, long dts);
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, AudioFrameListener> sAudioFrameListeners =
            new java.util.concurrent.ConcurrentHashMap<String, AudioFrameListener>();

    public static void setAudioFrameListener(String sessionId, AudioFrameListener listener) {
        if (TextUtils.isEmpty(sessionId)) return;
        if (listener == null) {
            sAudioFrameListeners.remove(sessionId);
        } else {
            sAudioFrameListeners.put(sessionId, listener);
        }
    }

    public static final String QHVCNET_DEVICE_BASE_CAPCITY_KEY = "a0e^63b2de5eea&a1451@e0c27c54a80";
    public static final int NVDERR_SUCCESS = 0;
    public static final int NVDERR_FAILED = 1;
    public static final int NVDERR_INVALID_PARAM = 2;
    public static final int NVDERR_SIGNALLING_MODEL_ERROR = 3;
    private static final int NVDERR_GODSEES_NOT_INIT = 102;
    public static final int NVDERR_MQTT_SUBSCRIBE_FAILED = 103;
    public static final int NVDERR_MQTT_CONNECT_FAILED = 104;
    public static final int NVDERR_MQTT_CONNECT_WAIT_TIMEOUT = 105;

    /**
     * 3.1.6 版完整 EventCallback 接口（旧 jar 回调代理实现的旧方法全部保留，
     * 并补齐 3.1.6 native 回调会用到的 onWaterDropletsEvent / onCmdResult /
     * onMotorPositionResult / onReConnectCallback，以及新版 onFrameDataCallback 签名）。
     */
    public interface EventCallback {
        void onVerifyToken(String str, int i);

        void onRecordTimeline(String str, QHVCNetGodSeesRecordTimeline[] arr);

        void onRecordMultiTypeTimeline(String str, QHVCNetGodSeesRecordTimeline[] arr);

        void onRecordMultiTypeDay(String str, QHVCNetGodSeesRecordTimeline[] arr);

        void onRecordUpdateCurrentTimestamp(String str, long j);

        void onSeekComplete(String str);

        void onRecordPlaybackRate(String str, double d);

        void onRecordPlayComplete(String str);

        void onRecordPause(String str);

        void onRecordResume(String str);

        void onVideoState(String str, String str2);

        void onError(String str, int i);

        int onSignallingSendData(String str, String str2);

        int onFrameDataCallback(String str, int i, long j, int i2, long j2, long j3, int i3,
                                com.qihoo.videocloud.api.AudioStreamParams params);

        void onRtcSession(String str, int i);

        void onUserRequestDeviceStop(String str, int i, String str2);

        void onDeviceBaseCapacityCallBack(String str, int i);

        void onSessionDestroy(String str);

        void onTrackerMessage(String str, String str2);

        void onRecordBackgroundImage(String str, int i, byte[] bArr, long j);

        void onRecordFileDownloadProgress(String str, QHVCNetGodSeesDownloadRecordFileStatus status);

        void onRecordFileDownloadComplete(String str, int i, QHVCNetGodSeesDownloadRecordFileStatus status);

        void onRecordDelete(String str, int i);

        void onWaterDropletsEvent(String str, String str2);

        void onCmdResult(String str, long j, String str2);

        void onMotorPositionResult(String str, long j, String str2);

        void onReConnectCallback(String str, int i);
    }

    /**
     * 兼容包装：native Init 收到的是本类实例，其类方法表包含 3.1.6 全部回调方法；
     * 旧回调方法转发给旧 jar 里的 QHVCNetGodSeesCallbackProxy（cb），
     * 新增方法仅记录日志（native 只做通知，不需要返回值）。
     */
    private static final class CompatCallback implements EventCallback {
        private final EventCallback target;

        CompatCallback(EventCallback target) {
            this.target = target;
        }

        @Override public void onVerifyToken(String s, int i) { target.onVerifyToken(s, i); }
        @Override public void onRecordTimeline(String s, QHVCNetGodSeesRecordTimeline[] a) { target.onRecordTimeline(s, a); }
        @Override public void onRecordMultiTypeTimeline(String s, QHVCNetGodSeesRecordTimeline[] a) { target.onRecordMultiTypeTimeline(s, a); }
        @Override public void onRecordMultiTypeDay(String s, QHVCNetGodSeesRecordTimeline[] a) { target.onRecordMultiTypeDay(s, a); }
        @Override public void onRecordUpdateCurrentTimestamp(String s, long j) { target.onRecordUpdateCurrentTimestamp(s, j); }
        @Override public void onSeekComplete(String s) { target.onSeekComplete(s); }
        @Override public void onRecordPlaybackRate(String s, double d) { target.onRecordPlaybackRate(s, d); }
        @Override public void onRecordPlayComplete(String s) { target.onRecordPlayComplete(s); }
        @Override public void onRecordPause(String s) { target.onRecordPause(s); }
        @Override public void onRecordResume(String s) { target.onRecordResume(s); }
        @Override public void onVideoState(String s, String s2) { target.onVideoState(s, s2); }
        @Override public void onError(String s, int i) { target.onError(s, i); }
        @Override public int onSignallingSendData(String s, String s2) { return target.onSignallingSendData(s, s2); }
        @Override public void onRtcSession(String s, int i) { target.onRtcSession(s, i); }
        @Override public void onUserRequestDeviceStop(String s, int i, String s2) { target.onUserRequestDeviceStop(s, i, s2); }
        @Override public void onDeviceBaseCapacityCallBack(String s, int i) { target.onDeviceBaseCapacityCallBack(s, i); }
        @Override public void onSessionDestroy(String s) { target.onSessionDestroy(s); }
        @Override public void onTrackerMessage(String s, String s2) { target.onTrackerMessage(s, s2); }
        @Override public void onRecordBackgroundImage(String s, int i, byte[] b, long j) { target.onRecordBackgroundImage(s, i, b, j); }
        @Override public void onRecordFileDownloadProgress(String s, QHVCNetGodSeesDownloadRecordFileStatus st) { target.onRecordFileDownloadProgress(s, st); }
        @Override public void onRecordFileDownloadComplete(String s, int i, QHVCNetGodSeesDownloadRecordFileStatus st) { target.onRecordFileDownloadComplete(s, i, st); }
        @Override public void onRecordDelete(String s, int i) { target.onRecordDelete(s, i); }

        @Override public int onFrameDataCallback(String s, int i, long j, int i2, long j2, long j3, int i3,
                                                  com.qihoo.videocloud.api.AudioStreamParams params) {
            // 3.1.6 原生用 CallIntMethod 调用本方法，返回类型必须是 int，否则 jmethodID 为空直接崩溃。
            // 官方把帧转发给 QHVCPlayer.writeStream（setDataSource options 中 writeStream=1）；
            // 若不转发，播放器永远拿不到数据、一直黑屏。
            FrameDataHook hook = sFrameDataHook;
            int rc = 0;
            if (hook != null) {
                long ctx = params == null ? 0L : params.getNativeStreamCodecContext();
                try {
                    rc = hook.onFrame(s, i, j, i2, j2, j3, i3, ctx);
                } catch (Throwable t) {
                    Log.w(TAG, "frameDataHook error: " + t);
                }
            }
            // 全双工对讲：同一帧再分发给会话级 AudioFrameListener（设备 → 手机声音注入 RTC 播放）。
            AudioFrameListener l = s != null ? sAudioFrameListeners.get(s) : null;
            if (l != null) {
                try {
                    l.onAudioFrame(s, i, j, i2, j2);
                } catch (Throwable t) {
                    Log.w(TAG, "audioFrameListener error: " + t);
                }
            }
            return rc;
        }
        @Override public void onWaterDropletsEvent(String s, String s2) {
            Log.i(TAG, "onWaterDropletsEvent sid=" + s + " event=" + s2);
            OnWaterDropletsEventListener l = sWaterDropletsListener;
            if (l != null) {
                try {
                    l.onWaterDropletsEvent(s, s2);
                } catch (Throwable t) {
                    Log.w(TAG, "waterDroplets dispatch error: " + t);
                }
            }
        }
        @Override public void onCmdResult(String s, long j, String s2) {
            Log.i(TAG, "onCmdResult sid=" + s + " cmd=" + j + " result=" + s2);
        }
        @Override public void onMotorPositionResult(String s, long j, String s2) {
            Log.i(TAG, "onMotorPositionResult sid=" + s);
        }
        @Override public void onReConnectCallback(String s, int i) {
            Log.i(TAG, "onReConnectCallback sid=" + s + " code=" + i);
        }
    }

    static {
        try {
            System.loadLibrary("localserver");
        } catch (Throwable t) {
            Log.w(TAG, "loadLibrary localserver failed: " + t);
        }
    }

    public GodSees() {
    }

    private static boolean isGodseesInit() {
        boolean authOk = LocalServer.isAuthOk();
        boolean inited = LocalServer.isInitialized() && sInit;
        if (!authOk) {
            Log.e(TAG, "GodSees isGodseesInit, LocalServer auth failed.");
        }
        if (!inited) {
            Log.w(TAG, "GodSees isGodseesInit init failed.");
        }
        return inited && authOk;
    }

    public static synchronized int init(EventCallback cb) {
        Log.i(TAG, "init");
        if (!LocalServer.isInitialized()) {
            Log.e(TAG, "localserver not init");
            return NVDERR_GODSEES_NOT_INIT;
        }
        if (cb == null) {
            return 2;
        }
        // 必须传兼容包装对象：3.1.6 native 会查找 onWaterDropletsEvent 等新回调方法，
        // 直接传旧代理对象会因 GetMethodID 为空在原生线程解引用空指针崩溃。
        int ret = Init(new CompatCallback(cb));
        if (ret == 0) {
            sInit = true;
        } else {
            Log.e(TAG, "init ret = " + ret);
        }
        return ret;
    }

    public static synchronized void destory() {
        // 与官方 3.1.6 / 旧版实现一致：仅置 sInit=false，不调用 native（库中无 DestroyNative 导出）
        sInit = false;
    }

    /* ==================== 新增：设备业务信息（自动授权关键） ==================== */

    /**
     * 下发设备的业务信息（playKey / ukey）。
     * 对应 3.1.6 官方 SDK：
     *   QHVCNetGodSees.setDeviceBusinessInfo(sn, 2, playKey, ukey)
     *   → GodSees.setDeviceBusinessInfo("", sn, 2, 1, "", "", playKey, ukey, "")
     */
    public static int setDeviceBusinessInfo(String sessionId, String sn, int deviceType, int flag,
                                             String a, String b, String playKey, String ukey, String c) {
        Log.i(TAG, "setDeviceBusinessInfo sn=" + sn + " type=" + deviceType);
        if (!isGodseesInit()) {
            return NVDERR_GODSEES_NOT_INIT;
        }
        if (TextUtils.isEmpty(sn)) {
            return NVDERR_INVALID_PARAM;
        }
        return SetDeviceBusinessInfo(sessionId, sn, deviceType, flag, a, b, playKey, ukey, c);
    }

    /**
     * 3.1.6 新增：回灌会话关联信息（官方 QHVCNetGodSees.setSessionRelevanceInfo → GodSees.setSessionInfo）。
     * 卡录像授权链路里，设备通过水滴命令返回 relay 列表后，必须调用
     * `setSessionInfo(sid, "shuidi_send_command_to_device_res", <playV2 返回的 JSON>)`，
     * 原生 shuidi_toc_video_channel 才会从 qos_wait_token_res 超时转入 relay 连接。
     */
    public static int setSessionInfo(String sessionId, String key, String value) {
        if (TextUtils.isEmpty(sessionId) || TextUtils.isEmpty(key)) return NVDERR_INVALID_PARAM;
        Log.i(TAG, "setSessionRelevanceInfo sid = " + sessionId + ", key = " + key + ", value = " + value);
        if (!isGodseesInit()) {
            return NVDERR_GODSEES_NOT_INIT;
        }
        return SetSessionInfo(sessionId, key, value == null ? "" : value);
    }

    /* ==================== 与原版一致的静态包装 ==================== */

    public static int preConnect(String sn, int type) {
        return isGodseesInit() ? PreConnect(sn, type) : NVDERR_GODSEES_NOT_INIT;
    }

    public static int setDevicePrefix(String sn, String prefix) {
        if (!isGodseesInit()) return NVDERR_GODSEES_NOT_INIT;
        if (TextUtils.isEmpty(sn) || TextUtils.isEmpty(prefix)) return NVDERR_INVALID_PARAM;
        return SetDevicePrefix(sn, prefix);
    }

    public static int handShake(String sn) {
        return isGodseesInit() ? HandShake(sn) : NVDERR_GODSEES_NOT_INIT;
    }

    public static int updateCC(String str, String str2) {
        return isGodseesInit() ? UpdateCC(str, str2) : NVDERR_GODSEES_NOT_INIT;
    }

    public static String getBaseCapcityKey() {
        return QHVCNET_DEVICE_BASE_CAPCITY_KEY;
    }

    public static int receiveSignalingMessages(String str) {
        if (!isGodseesInit()) return NVDERR_GODSEES_NOT_INIT;
        if (TextUtils.isEmpty(str)) return NVDERR_INVALID_PARAM;
        return OnLongLivedData(str.getBytes());
    }

    public static int setMaxWaitP2pTime(int ms) {
        return SetMaxWaitP2pTime(ms);
    }

    public static int createSession(String sessionId, String machineId, String sname, String sn,
                                    String channelId, int chno, String sign, int type, int mode,
                                    Map<String, Object> map) {
        Log.i(TAG, "createSession sid=" + sessionId + " sn=" + sn + " sname=" + sname);
        return CreateSession(sessionId, machineId, sname, sn, channelId, chno, sign, type, mode, map);
    }

    public static int destroySession(String sessionId) {
        Log.i(TAG, "destroySession sid=" + sessionId);
        if (TextUtils.isEmpty(sessionId)) return NVDERR_INVALID_PARAM;
        DestroySession(sessionId);
        return 0;
    }

    public static int transferTokenToDevice(String sessionId, String token) {
        return isGodseesInit() ? TransferTokenToDevice(sessionId, token) : NVDERR_GODSEES_NOT_INIT;
    }

    public static String getPlayUrl(String sessionId) {
        return isGodseesInit() ? GetPlayUrl(sessionId) : null;
    }

    public static int getRecordTimeline(String sessionId, long startMs, long endMs) {
        return isGodseesInit() ? GetRecordTimeline(sessionId, startMs, endMs) : NVDERR_GODSEES_NOT_INIT;
    }

    public static int getRecordMultiTypeTimeline(String sessionId, int type, long startMs, long endMs) {
        // 3.1.6 库该 JNI 为 5 参：(String, int, long, long, int)，最后一个 int 旧版调用方无对应值，固定传 0
        return isGodseesInit() ? GetRecordMultiTypeTimeline(sessionId, type, startMs, endMs, 0)
                : NVDERR_GODSEES_NOT_INIT;
    }

    public static int getRecordMultiTypeDay(String sessionId, int type) {
        return isGodseesInit() ? GetRecordMultiTypeDay(sessionId, type) : NVDERR_GODSEES_NOT_INIT;
    }

    public static int getRecordBackgroundImage(String sessionId, long timeMs) {
        return isGodseesInit() ? GetRecordBackgroundImage(sessionId, timeMs) : NVDERR_GODSEES_NOT_INIT;
    }

    public static int getRecordTimelineWithType(String sessionId, int type, long startMs, long endMs) {
        return isGodseesInit() ? GetRecordTimelineWithType(sessionId, type, startMs, endMs) : NVDERR_GODSEES_NOT_INIT;
    }

    public static int recordSeek(String sessionId, long positionMs, long endMs) {
        return isGodseesInit() ? RecordSeek(sessionId, positionMs, endMs) : NVDERR_GODSEES_NOT_INIT;
    }

    public static int recordPause(String sessionId) {
        return isGodseesInit() ? RecordPause(sessionId) : NVDERR_GODSEES_NOT_INIT;
    }

    public static int recordCancelPause(String sessionId) {
        return isGodseesInit() ? RecordCancelPause(sessionId) : NVDERR_GODSEES_NOT_INIT;
    }

    public static int setRecordPlaySpeed(String sessionId, double speed) {
        if (!isGodseesInit()) return NVDERR_GODSEES_NOT_INIT;
        if (speed < PLAY_SPEED_MIN || speed > PLAY_SPEED_MAX) return NVDERR_INVALID_PARAM;
        return SetRecordPlaySpeed(sessionId, speed);
    }

    public static int networkChange(int type) {
        Log.i(TAG, "Network change");
        if (!isGodseesInit()) return NVDERR_GODSEES_NOT_INIT;
        return reconnect(1, type);
    }

    public static int updateSecretKey(String sn, int[] keys, String[] values, int intervalSec) {
        if (!isGodseesInit()) return NVDERR_GODSEES_NOT_INIT;
        if (TextUtils.isEmpty(sn) || keys == null || values == null) return NVDERR_INVALID_PARAM;
        return UpdateSecretKey(sn, keys, values, intervalSec);
    }

    public static long decryptMediaData(int type, String sn, long ptr, long len) {
        return DecryptMediaData(type, sn, ptr, len);
    }

    public static int setMonitorVideoState(boolean on) {
        if (!isGodseesInit()) return NVDERR_GODSEES_NOT_INIT;
        return SetMonitorVideoState(on ? 1 : 0);
    }

    public static int setNetConnectType(int type) {
        return SetNetConnectType(type);
    }

    public static int setDeviceNetAddr(String sn, String addr, int port) {
        return isGodseesInit() ? SetDeviceNetAddr(sn, addr, port) : NVDERR_GODSEES_NOT_INIT;
    }

    public static int coreOnAppStart(String bid, String pid, String ver, String os, String mid,
                                     String model, String urlCC, Map<String, Object> params) {
        if (params == null) {
            params = new HashMap<>();
        }
        try {
            params.put("brand", UrlSafeEncode.encode(Build.BRAND));
            params.put("sys_ver", UrlSafeEncode.encode(Build.VERSION.RELEASE));
            params.put("serviceArea", ServiceAreaConfig.getCurrentArea());
            QHVCSdkConfig cfg = QHVCSdk.getInstance().getConfig();
            params.put("bsid", cfg != null ? cfg.getGodSeesBsid() : "");
        } catch (Throwable t) {
            Log.w(TAG, "coreOnAppStart params: " + t);
        }
        Log.i(TAG, "core onAppStart bid=" + bid + " mid=" + mid + " model=" + model + " urlCC=" + urlCC);
        return CoreOnAppStart(bid, pid, ver, os, mid, model, urlCC, params);
    }

    public static int sendTrakerMessage(String sessionId, String msg) {
        return SendTrakerMessage(sessionId, msg);
    }

    public static int connectTpye(String sn, int type) {
        return ConnectTpye(sn, type);
    }

    public static String getDeviceFileDownloadUrl(String sn, String machineId, String sname, String token,
                                                  String sign, String str6, String str7,
                                                  long startMs, long endMs, int type, int ext) {
        return isGodseesInit()
                ? GetDeviceFileDownloadUrl(sn, machineId, sname, token, sign, str6, str7, startMs, endMs, type, ext)
                : null;
    }

    public static void enableTestEnvironment(boolean enable) {
        Log.i(TAG, "enable test environment " + enable);
        if (!isGodseesInit()) return;
        EnableTestEnvironment(enable ? 1 : 0);
    }

    public static void setScheduleAddr(String addr) {
        try {
            setscheduleaddr(addr);
        } catch (Throwable t) {
            Log.w(TAG, "setScheduleAddr: " + t);
        }
    }

    public static int setSendAudioParam(String sessionId, int codec, int sampleRate, int sampleDepth, int channels) {
        return isGodseesInit() ? SetSendAudioParam(sessionId, codec, sampleRate, sampleDepth, channels)
                : NVDERR_GODSEES_NOT_INIT;
    }

    /** 对讲：下发一段音频帧（frameData 为 native 内存地址，原生按 (dataPtr,len,dts) 读取）。 */
    public static int sendAudio(String sessionId, int frameType, long frameDataPtr, int frameDataLen,
                                long dts, int nbChannel, int sampleRate) {
        if (!isGodseesInit()) return NVDERR_GODSEES_NOT_INIT;
        return SendAudio(sessionId, frameDataPtr, frameDataLen, dts);
    }

    public static int mediaDataCallbackSwitch(String sessionId, int onoff) {
        return MediaDataCallbackSwitch(sessionId, onoff);
    }

    public static int extendDeviceIdSwitch(int onoff) {
        return ExtendDeviceIdSwitch(onoff);
    }

    public static int reconnect(int reason, int param) {
        return Reconnect(reason, param);
    }

    public static void setNotifySwitch(boolean on) {
        try {
            SetNotifySwitch(on ? 1 : 0);
        } catch (Throwable t) {
            Log.w(TAG, "setNotifySwitch: " + t);
        }
    }

    public static int setGodSeesRecordFileDownloadStatusCallbackInterval(int interval) {
        return SetGodSeesRecordFileDownloadStatusCallbackInterval(interval);
    }

    public static int startDownloadRecordFile(String str, String str2, int i, int i2, String str3,
                                              long j, long j2, int i3, String str4, String str5,
                                              String str6, String str7, String str8) {
        // 3.1.6 库该 JNI 仅保留 1 参 StartDownloadRecordFile(String)，旧 13 参版本不再调用
        Log.w(TAG, "startDownloadRecordFile: 3.1.6 ABI 不支持旧 13 参调用");
        return NVDERR_FAILED;
    }

    public static int stopDownloadRecordFile(String sessionId, boolean stop) {
        return StopDownloadRecordFile(sessionId, stop ? 1 : 0);
    }

    public static int pauseDownloadRecordFile(String sessionId) {
        return PauseDownloadRecordFile(sessionId);
    }

    public static int resumeDownloadRecordFile(String sessionId) {
        return ResumeDownloadRecordFile(sessionId);
    }

    public static QHVCNetGodSeesDownloadRecordFileStatus getDownloadRecordFileStatus(String sessionId) {
        return GetDownloadRecordFileStatus(sessionId);
    }

    public static int relayPreConnect(String sn) {
        return isGodseesInit() ? RelayPreConnect(sn) : NVDERR_GODSEES_NOT_INIT;
    }

    public static int recordFileDelete(String sessionId, QHVCGodSeesRecordTimeline[] files) {
        if (!isGodseesInit()) return NVDERR_GODSEES_NOT_INIT;
        if (files == null) return NVDERR_INVALID_PARAM;
        return RecordFileDelete(sessionId, files, files.length);
    }

    /* ==================== native 声明（与 liblocalserver.so 导出的 JNI 符号一一对应） ==================== */

    private static native int Init(EventCallback cb);

    private static native int PreConnect(String sn, int type);

    private static native int SetDevicePrefix(String sn, String prefix);

    private static native int HandShake(String sn);

    private static native int UpdateCC(String str, String str2);

    private static native int OnLongLivedData(byte[] data);

    private static native int SetMaxWaitP2pTime(int ms);

    private static native int CreateSession(String sessionId, String machineId, String sname, String sn,
                                            String channelId, int chno, String sign, int type, int mode,
                                            Map<String, Object> map);

    private static native void DestroySession(String sessionId);

    private static native int TransferTokenToDevice(String sessionId, String token);

    private static native String GetPlayUrl(String sessionId);

    private static native int GetRecordTimeline(String sessionId, long startMs, long endMs);

    private static native int GetRecordMultiTypeTimeline(String sessionId, int type, long startMs, long endMs, int extra);

    private static native int GetRecordMultiTypeDay(String sessionId, int type);

    private static native int GetRecordBackgroundImage(String sessionId, long timeMs);

    private static native int GetRecordTimelineWithType(String sessionId, int type, long startMs, long endMs);

    private static native int RecordSeek(String sessionId, long positionMs, long endMs);

    private static native int RecordPause(String sessionId);

    private static native int RecordCancelPause(String sessionId);

    private static native int SetRecordPlaySpeed(String sessionId, double speed);

    private static native int UpdateSecretKey(String sn, int[] keys, String[] values, int intervalSec);

    private static native long DecryptMediaData(int type, String sn, long ptr, long len);

    private static native int SetMonitorVideoState(int on);

    private static native int SetNetConnectType(int type);

    private static native int SetDeviceNetAddr(String sn, String addr, int port);

    private static native int CoreOnAppStart(String bid, String pid, String ver, String os, String mid,
                                              String model, String urlCC, Map<String, Object> params);

    private static native int SendTrakerMessage(String sessionId, String msg);

    private static native int ConnectTpye(String sn, int type);

    private static native String GetDeviceFileDownloadUrl(String sn, String machineId, String sname, String token,
                                                          String sign, String str6, String str7,
                                                          long startMs, long endMs, int type, int ext);

    private static native void EnableTestEnvironment(int enable);

    private static native void setscheduleaddr(String addr);

    private static native int SetSendAudioParam(String sessionId, int codec, int sampleRate, int sampleDepth, int channels);

    /** 旧版 JNI 签名 (sid, frameData, frameDataLen, dts)，与官方 3.1.6 一致。 */
    private static native int SendAudio(String sessionId, long frameData, int frameDataLen, long dts);

    private static native int MediaDataCallbackSwitch(String sessionId, int onoff);

    private static native int ExtendDeviceIdSwitch(int onoff);

    private static native int Reconnect(int reason, int param);

    private static native void SetNotifySwitch(int on);

    private static native int SetGodSeesRecordFileDownloadStatusCallbackInterval(int interval);

    /** 3.1.6 库仅导出 1 参版本，当前流程不使用下载录像文件。 */
    private static native int StartDownloadRecordFile(String str);

    private static native int StopDownloadRecordFile(String sessionId, int stop);

    private static native int PauseDownloadRecordFile(String sessionId);

    private static native int ResumeDownloadRecordFile(String sessionId);

    private static native QHVCNetGodSeesDownloadRecordFileStatus GetDownloadRecordFileStatus(String sessionId);

    private static native int RelayPreConnect(String sn);

    private static native int RecordFileDelete(String sessionId, QHVCGodSeesRecordTimeline[] files, int count);

    /** 仅 3.1.6 版 liblocalserver.so 导出（旧版没有）。 */
    private static native int SetDeviceBusinessInfo(String sessionId, String sn, int deviceType, int flag,
                                                    String a, String b, String playKey, String ukey, String c);

    /** 3.1.6 库导出 Java_com_qihoo_videocloud_godsees_GodSees_SetSessionInfo。 */
    private static native int SetSessionInfo(String sessionId, String key, String value);
}
