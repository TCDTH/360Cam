package com.qihoo.videocloud.godsees;

import java.util.Arrays;

/**
 * 3.1.6 新版卡录像时间轴数据结构（替代旧 jar 中的同名类）。
 * 新 liblocalserver.so 在回调中按 3.1.6 的字段/方法构造对象：
 *   mSubTimelines / recordType / startMS / timePoint + RecordFlagSubTimeline[]。
 * 旧类字段结构不同（durationMS 等），会导致原生回调构造/读取失败，故同名替换。
 */
public class QHVCNetGodSeesRecordTimeline {
    private RecordFlagSubTimeline[] mSubTimelines;
    private int recordType;
    private long startMS;
    private int timePoint;

    public QHVCNetGodSeesRecordTimeline(int i, int i2, int i3) {
        this.recordType = i;
        this.timePoint = i2;
        this.mSubTimelines = new RecordFlagSubTimeline[]{new RecordFlagSubTimeline(i3, 0, 0L, 0L)};
    }

    public QHVCNetGodSeesRecordTimeline(int i, long j, long j2) {
        this.timePoint = -1;
        this.recordType = i;
        this.startMS = j;
        this.mSubTimelines = new RecordFlagSubTimeline[]{new RecordFlagSubTimeline(j2, 0, 0L, 0L)};
    }

    public QHVCNetGodSeesRecordTimeline(int i, long j, RecordFlagSubTimeline[] recordFlagSubTimelineArr) {
        this.timePoint = -1;
        this.recordType = i;
        this.startMS = j;
        this.mSubTimelines = recordFlagSubTimelineArr;
        if (recordFlagSubTimelineArr == null || recordFlagSubTimelineArr.length <= 0) {
            return;
        }
        RecordFlagSubTimeline recordFlagSubTimeline = recordFlagSubTimelineArr[0];
        recordFlagSubTimeline.setStartMS(j);
        if (recordFlagSubTimelineArr.length > 1) {
            for (int i2 = 1; i2 < recordFlagSubTimelineArr.length; i2++) {
                recordFlagSubTimelineArr[i2].setStartMS(recordFlagSubTimeline.getStartMS() + recordFlagSubTimeline.getDurationMS());
                recordFlagSubTimeline = recordFlagSubTimelineArr[i2];
            }
        }
    }

    public QHVCNetGodSeesRecordTimeline(long j, long j2) {
        this.recordType = -1;
        this.timePoint = -1;
        this.startMS = j;
        this.mSubTimelines = new RecordFlagSubTimeline[]{new RecordFlagSubTimeline(j2, 0, 0L, 0L)};
        this.recordType = -1;
    }

    public long[] getBackgroundImageId() {
        RecordFlagSubTimeline[] recordFlagSubTimelineArr = this.mSubTimelines;
        if (recordFlagSubTimelineArr == null) {
            return null;
        }
        long[] jArr = new long[recordFlagSubTimelineArr.length];
        int i = 0;
        while (true) {
            RecordFlagSubTimeline[] recordFlagSubTimelineArr2 = this.mSubTimelines;
            if (i >= recordFlagSubTimelineArr2.length) {
                return jArr;
            }
            jArr[i] = recordFlagSubTimelineArr2[i].getBackgroundImageId();
            i++;
        }
    }

    public int getBackgroundImageNum() {
        RecordFlagSubTimeline[] recordFlagSubTimelineArr = this.mSubTimelines;
        if (recordFlagSubTimelineArr == null) {
            return 0;
        }
        return recordFlagSubTimelineArr.length;
    }

    public long getDurationMS() {
        RecordFlagSubTimeline[] recordFlagSubTimelineArr = this.mSubTimelines;
        long durationMS = 0;
        if (recordFlagSubTimelineArr != null) {
            for (RecordFlagSubTimeline recordFlagSubTimeline : recordFlagSubTimelineArr) {
                durationMS += recordFlagSubTimeline.getDurationMS();
            }
        }
        return durationMS;
    }

    public RecordFlagSubTimeline[] getRecordFlagSubTimelines() {
        return this.mSubTimelines;
    }

    public int getRecordType() {
        return this.recordType;
    }

    public long getStartMS() {
        return this.startMS;
    }

    public int getTimePoint() {
        return this.timePoint;
    }

    public int getUserFlag() {
        RecordFlagSubTimeline[] recordFlagSubTimelineArr = this.mSubTimelines;
        if (recordFlagSubTimelineArr == null || recordFlagSubTimelineArr.length <= 0) {
            return 0;
        }
        return recordFlagSubTimelineArr[0].getUserFlag();
    }

    public void setRecordType(int i) {
        this.recordType = i;
    }

    public void setStartMS(long j) {
        this.startMS = j;
    }

    public void setTimePoint(int i) {
        this.timePoint = i;
    }

    public String toString() {
        return "QHVCNetGodSeesRecordTimeline{startMS=" + this.startMS + ", durationMS=" + getDurationMS()
                + ", recordType=" + this.recordType + ", timePoint=" + this.timePoint
                + ", backgroundImageNum=" + getBackgroundImageNum() + ", subTimelines="
                + Arrays.toString(this.mSubTimelines) + '}';
    }
}
