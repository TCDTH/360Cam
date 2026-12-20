package com.qihoo.videocloud.model;

/** 媒体信息（3.1.6 较旧版新增 hwCodecName 字段，供 libjplayer 填充）。 */
public class MediaInformation {
    private int audioBitrate;
    private int audioChannel;
    private String audioDecodeName;
    private int audioSampleRate;
    private int bitrate;
    private String hwCodecName;
    private String videoDecodeName;
    private String videoDecodePixFmt;
    private int videoFps;
    private int videoHeight;
    private int videoWidth;

    public int getAudioBitrate() { return this.audioBitrate; }
    public int getAudioChannel() { return this.audioChannel; }
    public String getAudioDecodeName() { return this.audioDecodeName; }
    public int getAudioSampleRate() { return this.audioSampleRate; }
    public int getBitrate() { return this.bitrate; }
    public String getHwCodecName() { return this.hwCodecName; }
    public String getVideoDecodeName() { return this.videoDecodeName; }
    public String getVideoDecodePixFmt() { return this.videoDecodePixFmt; }
    public int getVideoFps() { return this.videoFps; }
    public int getVideoHeight() { return this.videoHeight; }
    public int getVideoWidth() { return this.videoWidth; }

    public void setAudioBitrate(int var) { this.audioBitrate = var; }
    public void setAudioChannel(int var) { this.audioChannel = var; }
    public void setAudioDecodeName(String var) { this.audioDecodeName = var; }
    public void setAudioSampleRate(int var) { this.audioSampleRate = var; }
    public void setBitrate(int var) { this.bitrate = var; }
    public void setHwCodecName(String var) { this.hwCodecName = var; }
    public void setVideoDecodeName(String var) { this.videoDecodeName = var; }
    public void setVideoDecodePixFmt(String var) { this.videoDecodePixFmt = var; }
    public void setVideoFps(int var) { this.videoFps = var; }
    public void setVideoHeight(int var) { this.videoHeight = var; }
    public void setVideoWidth(int var) { this.videoWidth = var; }

    @Override
    public String toString() {
        return "MediaInformation{videoWidth=" + this.videoWidth + ", videoHeight=" + this.videoHeight
            + ", videoFps=" + this.videoFps + ", audioChannel=" + this.audioChannel
            + ", audioSampleRate=" + this.audioSampleRate + ", bitrate=" + this.bitrate + '}';
    }
}
