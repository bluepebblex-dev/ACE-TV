package com.github.tvbox.osc.cast;

import org.json.JSONObject;

/**
 * 接收端播放状态快照。
 *
 * <p>由电视上的 PlayFragment 持续写入，供 HTTP 的 {@code /cast/state} 读取，
 * 手机端轮询它来画遥控面板的进度条。全部字段用 volatile，读写不加锁。
 */
public final class CastStateHolder {

    private static volatile boolean casting;
    private static volatile boolean playing;
    private static volatile long positionMs;
    private static volatile long durationMs;
    private static volatile String title = "";
    private static volatile String sub = "";
    private static volatile long updatedAt;

    private CastStateHolder() {
    }

    public static void update(boolean isPlaying, long pos, long dur) {
        playing = isPlaying;
        positionMs = Math.max(0, pos);
        durationMs = Math.max(0, dur);
        updatedAt = System.currentTimeMillis();
    }

    public static void setTitle(String name, String episode) {
        title = name == null ? "" : name;
        sub = episode == null ? "" : episode;
    }

    public static void setCasting(boolean value) {
        casting = value;
        if (!value) {
            playing = false;
            positionMs = 0;
        }
        updatedAt = System.currentTimeMillis();
    }

    public static boolean isCasting() {
        return casting;
    }

    public static boolean isPlaying() {
        return playing;
    }

    public static long position() {
        return positionMs;
    }

    public static long duration() {
        return durationMs;
    }

    /** 接收端状态 JSON，手机端直接解析 */
    public static String toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("casting", casting);
            o.put("playing", playing);
            o.put("pos", positionMs);
            o.put("dur", durationMs);
            o.put("title", title);
            o.put("sub", sub);
            o.put("age", System.currentTimeMillis() - updatedAt);
        } catch (Throwable ignored) {
        }
        return o.toString();
    }
}
