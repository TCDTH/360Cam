package net.qihoo.videocloud;

/**
 * 对应 3.1.6 官方 net.qihoo.videocloud.LocalServer.FileCacheInfo（二进制名 LocalServer$FileCacheInfo）。
 * 旧 jar 的 LocalServer 没有该内部类，而 3.1.6 liblocalserver.so 在 Init 里会 FindClass 它，
 * 故以同二进制名的顶层类补齐（JNI 只认二进制类名与字段名）。
 */
public class LocalServer$FileCacheInfo {
    public long fileSize;
    public String hash;
    public int level;
    public String rid;
}
