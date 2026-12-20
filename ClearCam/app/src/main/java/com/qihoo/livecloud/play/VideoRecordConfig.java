package com.qihoo.livecloud.play;

/** 3.1.6 版录像配置（较旧版新增 rotate 字段）。 */
public class VideoRecordConfig extends RecordConfig {
    public static final int BITRATE_MODE_CBR = 2;
    public static final int BITRATE_MODE_CQ = 0;
    public static final int BITRATE_MODE_VBR = 1;

    private int audioBitrate;
    private int audioChannel;
    private int audioSampleRate;
    private int bitrateMode = -1;
    private int iFrameInterval;
    private int orientation;
    private int rotate;
    private int videoBitrate;
    private int videoFps;

    public int getAudioBitrate() { return this.audioBitrate; }
    public int getAudioChannel() { return this.audioChannel; }
    public int getAudioSampleRate() { return this.audioSampleRate; }
    public int getBitrateMode() { return this.bitrateMode; }
    public int getOrientation() { return this.orientation; }
    public int getRotate() { return this.rotate; }
    public int getVideoBitrate() { return this.videoBitrate; }
    public int getVideoFps() { return this.videoFps; }
    public int getiFrameInterval() { return this.iFrameInterval; }

    public void setAudioBitrate(int var) { this.audioBitrate = var; }
    public void setAudioChannel(int var) { this.audioChannel = var; }
    public void setAudioSampleRate(int var) { this.audioSampleRate = var; }
    public void setBitrateMode(int var) { this.bitrateMode = var; }
    public void setOrientation(int var) { this.orientation = var; }
    public void setRotate(int var) { this.rotate = var; }
    public void setVideoBitrate(int var) { this.videoBitrate = var; }
    public void setVideoFps(int var) { this.videoFps = var; }
    public void setiFrameInterval(int var) { this.iFrameInterval = var; }

    @Override
    public String toString() {
        return "VideoRecordConfig{width=" + getWidth() + ", height=" + getHeight()
            + ", videoBitrate=" + this.videoBitrate + ", audioBitrate=" + this.audioBitrate
            + ", audioSampleRate=" + this.audioSampleRate + ", audioChannel=" + this.audioChannel
            + ", videoFps=" + this.videoFps + ", iFrameInterval=" + this.iFrameInterval
            + ", orientation=" + this.orientation + ", rotate=" + this.rotate
            + ", bitrateMode=" + this.bitrateMode + '}';
    }
}
