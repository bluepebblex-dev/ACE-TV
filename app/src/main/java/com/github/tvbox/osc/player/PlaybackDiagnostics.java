package com.github.tvbox.osc.player;

/**
 * 播放诊断共享状态：把 PlayFragment 侧的「当前源站/线路/失败原因」等信息
 * 暴露给统计浮层（PlaybackStatsCollector）显示，便于测试员一截图就能定性。
 *
 * <p>纯内存、单写（播放页主线程）多读（浮层 1Hz），字段用 volatile。无持久化。
 */
public final class PlaybackDiagnostics {
    private static volatile String currentUrl = "";
    private static volatile String sourceName = "";
    private static volatile String lineName = "";
    private static volatile String lastFailReason = "";
    private static volatile long lastFailAtMs = 0;
    private static volatile StallWatchdog watchdog = null;

    private PlaybackDiagnostics() {}

    public static void setCurrentUrl(String url) { currentUrl = url == null ? "" : url; }
    public static String getCurrentUrl() { return currentUrl; }

    public static void setSourceLine(String source, String line) {
        sourceName = source == null ? "" : source;
        lineName = line == null ? "" : line;
    }
    public static String getSourceName() { return sourceName; }
    public static String getLineName() { return lineName; }

    public static void recordFail(String reason) {
        lastFailReason = reason == null ? "" : reason;
        lastFailAtMs = System.currentTimeMillis();
    }
    public static String getLastFailReason() { return lastFailReason; }
    public static long getLastFailAtMs() { return lastFailAtMs; }

    public static void setWatchdog(StallWatchdog w) { watchdog = w; }
    public static StallWatchdog getWatchdog() { return watchdog; }

    /** 从 URL 提取主机名，用于浮层显示「源站」 */
    public static String hostOf(String url) {
        if (url == null || url.isEmpty()) return "—";
        try {
            String s = url;
            int scheme = s.indexOf("://");
            if (scheme >= 0) s = s.substring(scheme + 3);
            int slash = s.indexOf('/');
            if (slash > 0) s = s.substring(0, slash);
            int at = s.indexOf('@');
            if (at >= 0) s = s.substring(at + 1);
            int colon = s.lastIndexOf(':');
            if (colon > 0 && colon == s.indexOf(":") && s.indexOf(":") > s.lastIndexOf("]")) {
                s = s.substring(0, colon);
            }
            return s.isEmpty() ? "—" : s;
        } catch (Throwable t) {
            return "—";
        }
    }
}
