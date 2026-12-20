package com.qihoo.videocloud.godsees;

/**
 * 3.1.6 新增数据结构（旧 2021 jar 缺失，liblocalserver.so Init 时 FindClass 失败会直接 abort）。
 * 字段与官方 3.1.6 classes11.dex 中 com.qihoo.videocloud.godsees.RecordFlagSubTimeline 对齐。
 */
public class RecordFlagSubTimeline {
    private long backgroundImageId;
    private long durationMS;
    private long mStartTime;
    private long timepoint;
    private int userFlag;

    public RecordFlagSubTimeline(long j, int i, long j2, long j3) {
        this.durationMS = j;
        this.userFlag = i;
        this.backgroundImageId = j2;
        this.timepoint = j3;
    }

    public long getBackgroundImageId() {
        return this.backgroundImageId;
    }

    public long getDurationMS() {
        return this.durationMS;
    }

    public long getStartMS() {
        return this.mStartTime;
    }

    public long getTimepoint() {
        return this.timepoint;
    }

    public int getUserFlag() {
        return this.userFlag;
    }

    public void setStartMS(long j) {
        this.mStartTime = j;
    }

    public void setTimepoint(long j) {
        this.timepoint = j;
    }

    public String toString() {
        return "RecordFlagSubTimeline{durationMS=" + this.durationMS + ", userFlag=" + this.userFlag
                + ", mStartTime=" + this.mStartTime + ", backgroundImageId=" + this.backgroundImageId
                + ", timepoint=" + this.timepoint + '}';
    }
}
