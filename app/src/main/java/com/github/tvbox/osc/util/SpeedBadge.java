package com.github.tvbox.osc.util;

import android.graphics.Color;

/**
 * 搜索结果「首段吞吐速标」的红黄绿分级与配色。
 *
 * <p>移植自桌面端（ACE TV macOS）SpeedBadge：⚡ 首段实测吞吐 KB/s，
 * 绿 ≥ 150 / 黄 ≥ 60 / 红 &lt; 60。吞吐是「卡不卡」的直接指标，
 * 区别于 {@link PlayableStreamFilter#getLatencyMs} 的播放列表响应延时。
 *
 * <p>纯静态、无 Android Context 依赖，可单测。
 */
public final class SpeedBadge {

    public static final int GREEN_MIN_KBPS = 150;
    public static final int YELLOW_MIN_KBPS = 60;

    /** 三档颜色（带 85% 不透明度，叠在海报上不刺眼）。 */
    public static final int COLOR_GREEN = Color.argb(217, 52, 199, 89);
    public static final int COLOR_YELLOW = Color.argb(217, 255, 179, 0);
    public static final int COLOR_RED = Color.argb(217, 255, 59, 48);

    private SpeedBadge() {
    }

    /** 0 = 未知（不显示）；1 = 红；2 = 黄；3 = 绿。 */
    public static int level(int kbps) {
        if (kbps <= 0) return 0;
        if (kbps >= GREEN_MIN_KBPS) return 3;
        if (kbps >= YELLOW_MIN_KBPS) return 2;
        return 1;
    }

    public static int colorOf(int kbps) {
        switch (level(kbps)) {
            case 3:
                return COLOR_GREEN;
            case 2:
                return COLOR_YELLOW;
            case 1:
                return COLOR_RED;
            default:
                return 0;
        }
    }

    /** 徽标文字，如「⚡150KB/s」。未知返回空串（调用方据此隐藏）。 */
    public static String textOf(int kbps) {
        if (kbps <= 0) return "";
        return "⚡" + kbps + "KB/s";
    }

    /** 供纯文本列表（无独立徽标控件）拼接的速标尾巴，如「 ⚡150」。 */
    public static String textForLite(int kbps) {
        if (kbps <= 0) return "";
        return " ⚡" + kbps;
    }

    /** 悬停/无障碍用的完整说明。 */
    public static String describe(int kbps, long latencyMs) {
        if (kbps <= 0) {
            if (latencyMs > 0) return "未能测出吞吐，仅按响应延时 " + latencyMs + "ms 分级";
            return "尚未测速";
        }
        String tier = level(kbps) == 3 ? "快" : level(kbps) == 2 ? "中" : "慢";
        String base = "⚡ 首段实测吞吐 " + kbps + "KB/s（" + tier + "）· 绿≥" + GREEN_MIN_KBPS
                + " / 黄≥" + YELLOW_MIN_KBPS + " / 红<" + YELLOW_MIN_KBPS;
        if (latencyMs > 0) base += " · 播放列表响应 " + latencyMs + "ms";
        return base;
    }
}
