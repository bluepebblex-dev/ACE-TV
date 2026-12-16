package com.github.tvbox.osc.player;

import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;

/**
 * 播放中「卡顿自愈」看门狗。
 *
 * <p>背景：PlayFragment 已有的 START_WATCHDOG 只管「起播」阶段，一旦出首帧就撤掉；
 * 出首帧之后若源站拉流变慢（HLS 分片读取超时、缓冲见底），播放器会长时间处于
 * BUFFERING 却不报错，只能干等。本类补齐这一段：出首帧后持续采样播放位置与缓冲，
 * 若「播放位置不前进 + 处于缓冲态」持续超过阈值，判定为真卡顿，回调触发换线/换源。
 *
 * <p>误判防护：
 * <ul>
 *   <li>用户主动暂停（state != BUFFERING）不计；</li>
 *   <li>拖动进度条 / seek 后调用 {@link #onSeek()} 重置计数；</li>
 *   <li>切后台 / 页面隐藏调用 {@link #suspend()}，回来 {@link #resume()}；</li>
 *   <li>缓冲仍在推进（哪怕慢）则清零；只有彻底停滞才累计。</li>
 * </ul>
 *
 * <p>所有采样在主线程 Handler 上做，无后台线程、无 I/O。线程安全由主线程串行保证。
 */
public final class StallWatchdog {

    /** 采样间隔：2 秒 */
    private static final long SAMPLE_INTERVAL_MS = 2000L;
    /** 位置前进多少毫秒算「有进展」：小于该值视为停滞（容忍分包边界抖动） */
    private static final long PROGRESS_EPSILON_MS = 400L;
    /** 默认卡顿阈值：15 秒（出首帧后位置连续 15 秒不动） */
    public static final int DEFAULT_STALL_SECONDS = 15;
    /** 触发换源后本轮休息时长，避免换源后的起播缓冲被再次判成卡顿 */
    private static final long REST_AFTER_FAILOVER_MS = 12_000L;

    /** 被测播放器状态源，解耦具体 VideoView 实现 */
    public interface Probe {
        /** @return 当前播放位置（毫秒）；取不到返回 -1 */
        long positionMs();
        /** @return 底层播放状态；必须是 VideoView.STATE_* 常量 */
        int playState();
        /** @return 缓冲百分比 0-100；取不到返回 -1 */
        int bufferedPercent();
    }

    /** 判定为卡顿后的回调，由调用方执行换线/换源 */
    public interface OnStallListener {
        /** @param stalledMs 实际停滞时长（毫秒） */
        void onStall(long stalledMs);
    }

    private final Probe probe;
    private final OnStallListener listener;
    private final android.os.Handler handler;

    private boolean armed = false;      // 出首帧后是否开始监控
    private boolean suspended = false;  // 页面隐藏/后台
    private boolean cooling = false;    // 换源后冷却中
    private long lastPosMs = -1;
    private long stallSinceMs = -1;
    private int lastState = -1;

    // 诊断统计（供浮层显示）
    private volatile int stallCount = 0;
    private volatile long lastStallAtMs = 0;
    private volatile long lastStallDurationMs = 0;

    public StallWatchdog(Probe probe, OnStallListener listener) {
        this.probe = probe;
        this.listener = listener;
        this.handler = new android.os.Handler(android.os.Looper.getMainLooper());
    }

    /** 出首帧后调用：开始监控。重复调用安全。 */
    public void arm() {
        handler.removeCallbacks(sampleRunnable);
        if (!enabled()) return;
        armed = true;
        suspended = false;
        cooling = false;
        lastPosMs = -1;
        stallSinceMs = -1;
        handler.postDelayed(sampleRunnable, SAMPLE_INTERVAL_MS);
    }

    /** 停止监控（页面销毁 / 换源重新开始 / 播完） */
    public void disarm() {
        armed = false;
        handler.removeCallbacks(sampleRunnable);
        lastPosMs = -1;
        stallSinceMs = -1;
    }

    /** 用户拖动 / seek 后调用，防止把 seek 期间的缓冲误判成卡顿 */
    public void onSeek() {
        lastPosMs = -1;
        stallSinceMs = -1;
    }

    /** 页面进入后台：暂停判定 */
    public void suspend() {
        suspended = true;
        resetStall();
    }

    /** 页面回到前台：恢复判定（若仍 armed） */
    public void resume() {
        suspended = false;
        resetStall();
    }

    /** 换源触发后调用：本轮休息，避免换源起播缓冲被重复判定 */
    public void restAfterFailover() {
        cooling = true;
        handler.removeCallbacks(sampleRunnable);
        resetStall();
        handler.postDelayed(() -> {
            cooling = false;
            if (armed && !suspended) handler.postDelayed(sampleRunnable, SAMPLE_INTERVAL_MS);
        }, REST_AFTER_FAILOVER_MS);
    }

    private void resetStall() {
        lastPosMs = -1;
        stallSinceMs = -1;
    }

    private boolean enabled() {
        try {
            return Hawk.get(HawkConfig.STALL_FAILOVER_ENABLED, true);
        } catch (Throwable t) {
            return true; // 配置读取失败时保持开启，符合默认行为
        }
    }

    private int thresholdMs() {
        int sec;
        try {
            sec = Hawk.get(HawkConfig.STALL_FAILOVER_SECONDS, DEFAULT_STALL_SECONDS);
        } catch (Throwable t) {
            sec = DEFAULT_STALL_SECONDS;
        }
        if (sec < 5) sec = 5;
        if (sec > 120) sec = 120;
        return sec * 1000;
    }

    private static final int STATE_BUFFERING = 6; // VideoView.STATE_BUFFERING

    /** 采样判定的纯逻辑，抽出来便于 JVM 单测：
     *  @return 0=无进展需继续累计, 1=有进展/seek 需重置基准, -1=非缓冲需完全清零 */
    static int classify(int state, long pos, long lastPos) {
        if (state != STATE_BUFFERING || pos < 0) return -1;
        if (lastPos < 0) return 1; // 首次进入缓冲，建立基准
        long advanced = pos - lastPos;
        if (Math.abs(advanced) >= 5000L) return 1; // seek 突变
        if (advanced >= PROGRESS_EPSILON_MS) return 1; // 有进展
        return 0; // 停滞
    }

    private final Runnable sampleRunnable = new Runnable() {
        @Override
        public void run() {
            if (!armed || suspended || cooling) return;
            try {
                sample();
            } catch (Throwable t) {
                // 采样绝不能把主线程搞崩；异常时安静重置，下一轮继续
                resetStall();
            }
            handler.postDelayed(this, SAMPLE_INTERVAL_MS);
        }
    };

    private void sample() {
        int state = probe.playState();
        lastState = state;
        long pos = probe.positionMs();

        int kind = classify(state, pos, lastPosMs);
        if (kind == -1) {
            // 非缓冲态（含用户暂停 PAUSED、播放中 PLAYING、完成、错误）：清零停滞
            resetStall();
            return;
        }
        if (kind == 1) {
            // 首次进入缓冲 / seek 突变 / 位置有进展：重建基准、清零停滞
            lastPosMs = pos;
            stallSinceMs = System.currentTimeMillis();
            return;
        }

        // kind == 0：位置几乎不动，且持续处于缓冲态
        long now = System.currentTimeMillis();
        if (stallSinceMs < 0) stallSinceMs = now;
        long stalled = now - stallSinceMs;
        if (stalled >= thresholdMs()) {
            // 判定真卡顿：记统计、回调换源、本轮冷却
            stallCount++;
            lastStallAtMs = now;
            lastStallDurationMs = stalled;
            OnStallListener l = listener;
            if (l != null) l.onStall(stalled);
            restAfterFailover();
        }
    }

    // ---------------- 诊断快照（供统计浮层显示） ----------------
    public int stallCount() { return stallCount; }
    public long lastStallAtMs() { return lastStallAtMs; }
    public long lastStallDurationMs() { return lastStallDurationMs; }
    public int lastState() { return lastState; }
    public boolean isArmed() { return armed; }
}
