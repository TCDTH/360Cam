package com.qihoo.livecloud.play.callback;

/**
 * 3.1.6 版 libjplayer.so 使用的播放回调接口。
 * 兼容旧版（2021）jar 的全部方法，并补齐 3.1.6 新增的三个回调（默认空实现，
 * 旧 jar 中的 PlayerControl 等实现类无需改动即可继续工作）。
 */
public interface PlayerCallback {
    int DEVICE_RENDER_ERR = 4;
    int DEVICE_RENDER_FIRST_FRAME = 3;
    int DEVICE_RENDER_QUERY_SURFACE = 1;
    int DEVICE_RENDER_SURFACE_CHANGE = 2;
    int JPLAYER_MSG_ADD_CHANNEL = -960;
    int JPLAYER_MSG_AUDIO_IS_READY = -992;
    int JPLAYER_MSG_AUDIO_IS_SILENT = -997;
    int JPLAYER_MSG_BUSY = -899;
    int JPLAYER_MSG_CODECSWITCH = -947;
    int JPLAYER_MSG_CONNECT_COMPLETE = -974;
    int JPLAYER_MSG_CONNECT_FAILED = -975;
    int JPLAYER_MSG_CONNECT_INBACKGOURND = -973;
    int JPLAYER_MSG_DATA_USERDEFINE = -600;
    int JPLAYER_MSG_DVRENDER = -994;
    int JPLAYER_MSG_DVRENDER_RESETSURFACE = -700;
    int JPLAYER_MSG_ERROR_FILENOTOPEN = -931;
    int JPLAYER_MSG_ERROR_FORMATNOTSUPPORT = -930;
    int JPLAYER_MSG_FAILED_HEVCPLAYBACK = -920;
    int JPLAYER_MSG_FILE_OPEN = -948;
    int JPLAYER_MSG_FILE_PROPERTY_ROTATE = -601;
    int JPLAYER_MSG_HW_DECODER_IS_NOT_SUPPORT = -800;
    int JPLAYER_MSG_MAIN_SCHEDULE_HANDLE = -963;
    int JPLAYER_MSG_NORMAL = 100;
    int JPLAYER_MSG_NO_INIT_FAIL = -1001;
    int JPLAYER_MSG_RECORD_ENDSTREAM = -988;
    int JPLAYER_MSG_RECORD_ERROR = -989;
    int JPLAYER_MSG_RECORD_INVALID_FILE = -987;
    int JPLAYER_MSG_RECORD_SUCCUSS = -500;
    int JPLAYER_MSG_RECORD_TIMER = -977;
    int JPLAYER_MSG_SESSION_CLOSED = -979;
    int JPLAYER_MSG_SESSION_CONNECTED = -978;
    int JPLAYER_MSG_STARTBUFFERING = -950;
    int JPLAYER_MSG_START_CHANNEL_FAILED = -962;
    int JPLAYER_MSG_START_CHANNEL_OK = -961;
    int JPLAYER_MSG_START_SUCCESS = 10;
    int JPLAYER_MSG_STATUS_SEEK = -972;
    int JPLAYER_MSG_STATUS_UPDATE = -996;
    int JPLAYER_MSG_STOPBUFFERING = -949;
    int JPLAYER_MSG_SUBSCRIBE_FAILED = -1000;
    int JPLAYER_MSG_VIDEOCACHE = -929;
    int JPLAYER_MSG_VIDEO_IS_READY = -999;
    int JPLAYER_MSG_VIDEO_RESOLUTION = -998;
    int JPLAYER_MSG_VIDEO_SAR = -991;
    int JPLAYER_MSG_VIDEO_SIZE_CHANGE = -995;

    void onPlayerMsg(long j, int i, long j2, long j3, int i2);

    void onUpdateStatus(long j, int i, int i2, int i3, int i4, int i5, int i6, int i7, int i8, int i9);

    void onUpdateGPPlayState(long j, long j2, long j3, long j4);

    void onMessage(long j, int i, int i2, int i3, int i4, long j2, long j3);

    void onUserDefineData(long j, byte[] b, int i);

    long onPacketCallBack(long j, long j2, long j3);

    void onSeiMeta(long j, long j2, byte[] b, int i);

    void onCustomizeSeiMeta(long j, byte[] b, byte[] b2);

    // ==== 3.1.6 新增回调（默认空实现，兼容旧实现类） ====
    default void onDelayCallBack(long j, long j2, long j3, long j4) {
    }

    default void onFrameDataCallBack(long j, int i, int i2, int i3, byte[] b) {
    }

    default void onPerfStatCallBack(long j, long j2, long j3, long j4, long j5) {
    }
}
