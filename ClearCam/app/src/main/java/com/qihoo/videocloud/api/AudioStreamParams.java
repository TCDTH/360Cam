package com.qihoo.videocloud.api;

/**
 * 3.1.6 新增（liblocalserver.so Init 时缓存该 class，缺失会导致 Init 失败）。
 */
public class AudioStreamParams {
    private int channels;
    private long nativeStreamCodecContext;
    private int sampleBits;
    private int sampleRate;

    public AudioStreamParams(int i, int i2, int i3, long j) {
        this.sampleRate = i;
        this.sampleBits = i2;
        this.channels = i3;
        this.nativeStreamCodecContext = j;
    }

    public int getChannels() {
        return this.channels;
    }

    public long getNativeStreamCodecContext() {
        return this.nativeStreamCodecContext;
    }

    public int getSampleBits() {
        return this.sampleBits;
    }

    public int getSampleRate() {
        return this.sampleRate;
    }

    public void setChannels(int i) {
        this.channels = i;
    }

    public void setNativeStreamCodecContext(long j) {
        this.nativeStreamCodecContext = j;
    }

    public void setSampleBits(int i) {
        this.sampleBits = i;
    }

    public void setSampleRate(int i) {
        this.sampleRate = i;
    }
}
