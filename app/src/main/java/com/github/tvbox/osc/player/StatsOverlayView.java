package com.github.tvbox.osc.player;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

/** 播放统计浮层（Stats for nerds 风格）：左上角半透明等宽面板，1Hz 刷新。 */
public final class StatsOverlayView {
    /** 采集器未连上时的兜底文案：绝不让用户看到一个空框。 */
    private static final String NO_COLLECTOR =
            "播放统计未连接\n当前内核不支持 EXO 统计\n切换 EXO 内核后重进播放页";

    private final TextView tv;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            try {
                if (visible) tv.setText(collector == null ? NO_COLLECTOR : collector.snapshot());
            } catch (Throwable t) {
                android.util.Log.e("StatsOverlay", "tick failed: " + t);
            }
            handler.postDelayed(this, 1000);
        }
    };

    private boolean visible = false;
    private PlaybackStatsCollector collector;

    /** 挂到播放页根 FrameLayout。 */
    public StatsOverlayView(FrameLayout root) {
        tv = new TextView(root.getContext());
        int dp = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 11,
                root.getResources().getDisplayMetrics());
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, dp);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextColor(Color.parseColor("#D8FFFFFF"));
        tv.setBackgroundColor(Color.parseColor("#B0000000"));
        tv.setPadding(dp, dp, dp * 2, dp);
        tv.setGravity(Gravity.TOP | Gravity.START);
        tv.setShadowLayer(2, 1, 1, Color.BLACK);
        tv.setFocusable(false);
        tv.setClickable(false);
        int w = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 330,
                root.getResources().getDisplayMetrics());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.topMargin = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 56,
                root.getResources().getDisplayMetrics());
        lp.leftMargin = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 24,
                root.getResources().getDisplayMetrics());
        root.addView(tv, lp);
        tv.setVisibility(android.view.View.GONE);
    }

    /** 是否展示由 HawkConfig.PLAY_STATS_OVERLAY 决定，shutdown 时停轮询。 */
    public void setEnabled(boolean on) {
        if (visible == on) return;
        visible = on;
        if (on) {
            tv.setVisibility(android.view.View.VISIBLE);
            tv.setText(collector == null ? NO_COLLECTOR : "统计采集中…");
            handler.removeCallbacks(tick);
            handler.post(tick);
            safeStartCpu(collector);
        } else {
            handler.removeCallbacks(tick);
            tv.setVisibility(android.view.View.GONE);
            safeStopCpu(collector);
        }
    }

    /** bind 时若浮层已开，补启 CPU 采样（collector 可能晚于 setEnabled 绑定）。 */
    public void bind(@Nullable PlaybackStatsCollector c) {
        this.collector = c;
        if (visible) {
            safeStartCpu(c);
            handler.removeCallbacks(tick);
            handler.post(tick); // 采集器晚绑定时立即刷新，不再空等 1 秒
        }
    }

    public void shutdown() {
        handler.removeCallbacks(tick);
        safeStopCpu(collector);
        visible = false;
    }

    private static void safeStartCpu(@Nullable PlaybackStatsCollector c) {
        if (c == null) return;
        try { c.startCpu(); } catch (Throwable t) { android.util.Log.e("StatsOverlay", "startCpu failed: " + t); }
    }
    private static void safeStopCpu(@Nullable PlaybackStatsCollector c) {
        if (c == null) return;
        try { c.stopCpu(); } catch (Throwable t) { android.util.Log.e("StatsOverlay", "stopCpu failed: " + t); }
    }
}
