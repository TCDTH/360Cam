package com.qihoo.videocloud.model;

/** 3.1.6 版 libjplayer.so 通过 JNI 填充的播放状态（字段名/类型须与官方一致）。 */
public class PlayerStatus {
    private long audio_buffer_ms;
    private long audio_buffer_size;
    private long avsync;
    private long max_buffer_ms;
    private long max_delay_ms;
    private int play_mode;
    private int play_type;
    private int stream_type;
    private long video_buffer_ms;
    private long video_buffer_size;

    public long getAudioBufferMs() { return this.audio_buffer_ms; }
    public long getAudioBufferSize() { return this.audio_buffer_size; }
    public long getAvsync() { return this.avsync; }
    public long getMaxBufferMs() { return this.max_buffer_ms; }
    public long getMaxDelayMs() { return this.max_delay_ms; }
    public int getPlayMode() { return this.play_mode; }
    public int getPlayType() { return this.play_type; }
    public int getStreamType() { return this.stream_type; }
    public long getVideoBufferMs() { return this.video_buffer_ms; }
    public long getVideoBufferSize() { return this.video_buffer_size; }

    public void setAudioBufferMs(long var) { this.audio_buffer_ms = var; }
    public void setAudioBufferSize(long var) { this.audio_buffer_size = var; }
    public void setAvsync(long var) { this.avsync = var; }
    public void setMaxBufferMs(long var) { this.max_buffer_ms = var; }
    public void setMaxDelayMs(long var) { this.max_delay_ms = var; }
    public void setPlayMode(int var) { this.play_mode = var; }
    public void setPlayType(int var) { this.play_type = var; }
    public void setStreamType(int var) { this.stream_type = var; }
    public void setVideoBufferMs(long var) { this.video_buffer_ms = var; }
    public void setVideoBufferSize(long var) { this.video_buffer_size = var; }

    @Override
    public String toString() {
        return "PlayerStatus{playType=" + this.play_type + ", playMode=" + this.play_mode
            + ", streamType=" + this.stream_type + ", videoBufferSize=" + this.video_buffer_size
            + ", videoBufferMs=" + this.video_buffer_ms + ", audioBufferSize=" + this.audio_buffer_size
            + ", audioBufferMs=" + this.audio_buffer_ms + ", avsync=" + this.avsync
            + ", maxBufferMs=" + this.max_buffer_ms + ", maxDelayMs=" + this.max_delay_ms + '}';
    }
}
