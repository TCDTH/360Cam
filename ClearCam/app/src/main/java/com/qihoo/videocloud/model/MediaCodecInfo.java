package com.qihoo.videocloud.model;

/** 3.1.6 版 libjplayer.so 使用的解码器信息。 */
public class MediaCodecInfo {
    private String audioCodec;
    private String videoCodec;

    public String getAudioCodec() { return this.audioCodec; }
    public String getVideoCodec() { return this.videoCodec; }
    public void setAudioCodec(String var) { this.audioCodec = var; }
    public void setVideoCodec(String var) { this.videoCodec = var; }

    @Override
    public String toString() {
        return "MediaCodecInfo{videoCodec='" + this.videoCodec + "', audioCodec='" + this.audioCodec + "'}";
    }
}
