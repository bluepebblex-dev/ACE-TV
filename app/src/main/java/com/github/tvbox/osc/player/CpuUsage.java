package com.github.tvbox.osc.player;

import android.os.Process;
import android.os.SystemClock;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 本 App 进程 CPU 占用采样（仅统计浮层用）。
 *
 * <p>为什么不读 /proc/stat：50 版在主线程同步读它,部分电视上 read 阻塞直接卡死主线程崩溃；
 * 重上版挪到后台线程后,实测这台 TCL 上 /proc/stat 属 root、普通 app 被 SELinux 拒读(EACCES),
 * 根本拿不到。改用 Android 官方 API {@link Process#getElapsedCpuTime()}——进程累计 CPU 毫秒,
 * 无文件 I/O、无 SELinux/权限问题,从根上避开 50 版崩溃路径。
 *
 * <p>口径：本 App 进程占用整机 CPU 的百分比（Δ进程CPU时间 / Δ墙钟时间 / 核数 ×100）。
 * 不是全系统 CPU——普通 app 拿不到全局值,不谎称。
 *
 * <p>硬约束：
 * <ol>
 *   <li>所有采样只在单个后台守护线程,主线程只读 volatile double,零 I/O。</li>
 *   <li>数值有限性保护：NaN / Infinity / 负值 / >100 / 异常跳变一律丢弃,回退上一有效值。</li>
 *   <li>用完即停：stop() 立即唤醒并结束线程,页面退出不留后台耗电。</li>
 * </ol>
 * 不覆盖 GPU：普通 app 读 GPU sysfs 被 SELinux 挡,读不到也不承诺。
 */
public final class CpuUsage {
    /** 采样周期（毫秒）。与浮层 1Hz 刷新匹配。 */
    private static final long SAMPLE_INTERVAL_MS = 1000L;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile Thread worker;
    /** 最近一次有效 CPU 占用百分比 [0,100]；-1 表示尚无有效样本。主线程只读这个。 */
    private volatile double usagePercent = -1d;
    /** CPU 核数,构造时取一次。 */
    private final int cpuCount;

    private static final CpuUsage INSTANCE = new CpuUsage();

    public static CpuUsage get() { return INSTANCE; }

    private CpuUsage() {
        int n;
        try { n = Runtime.getRuntime().availableProcessors(); }
        catch (Throwable t) { n = 1; }
        cpuCount = Math.max(1, n);
    }

    /** 启动采样（幂等）。只在浮层开启时调用。 */
    public void start() {
        if (!running.compareAndSet(false, true)) return;
        worker = new Thread(this::loop, "cpu-usage-sample");
        worker.setDaemon(true);
        worker.start();
    }

    /** 停止采样并唤醒线程，立即生效。 */
    public void stop() {
        if (!running.compareAndSet(true, false)) return;
        Thread t = worker;
        if (t != null) t.interrupt();
        worker = null;
    }

    /** 主线程调用：零 I/O，只读缓存值。 */
    public double usagePercent() { return usagePercent; }

    /** 是否已有有效样本。 */
    public boolean hasSample() { return usagePercent >= 0d; }

    private void loop() {
        long prevCpuMs = -1, prevWallMs = -1;
        while (running.get()) {
            try {
                long cpuMs = Process.getElapsedCpuTime();
                long wallMs = SystemClock.elapsedRealtime();
                if (prevCpuMs >= 0 && cpuMs >= prevCpuMs && wallMs > prevWallMs) {
                    double pct = cpuPercent(cpuMs - prevCpuMs, wallMs - prevWallMs, cpuCount);
                    if (isAcceptable(pct, usagePercent)) usagePercent = pct;
                }
                prevCpuMs = cpuMs;
                prevWallMs = wallMs;
            } catch (Throwable ignored) {
                // 单次采样失败：保留上一有效值，本轮不更新
                prevCpuMs = -1;
                prevWallMs = -1;
            }
            sleep(SAMPLE_INTERVAL_MS);
        }
    }

    /**
     * 纯函数：进程 CPU 时间增量(ms) / 墙钟增量(ms) / 核数 → 占整机百分比 [0,100]。
     * 抽出来便于单测。增量非法返回 -1。
     */
    static double cpuPercent(long dCpuMs, long dWallMs, int cores) {
        if (dCpuMs < 0 || dWallMs <= 0 || cores <= 0) return -1d;
        double pct = (dCpuMs * 100.0) / (dWallMs * cores);
        if (!Double.isFinite(pct) || pct < 0d || pct > 100d) return pct; // 交给 isAcceptable 过滤越界
        return pct;
    }

    private static boolean isValid(double v) {
        return !Double.isNaN(v) && !Double.isInfinite(v);
    }

    /**
     * 数值有限性保护（纯函数，便于单测）：
     * NaN/Inf/越界[0,100]/相对上一值跳变 ≥80% 全部拒绝。
     * last < 0 表示尚无有效样本，跳过跳变检查。
     */
    static boolean isAcceptable(double pct, double last) {
        if (!isValid(pct) || pct < 0d || pct > 100d) return false;
        if (last < 0d) return true;
        return Math.abs(pct - last) < 80d;
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /** 给浮层显示用：无样本返回「—」，有样本返回如「12.3%」。 */
    public String display() {
        double v = usagePercent;
        if (v < 0d || !isValid(v)) return "—";
        return String.format(Locale.ROOT, "%.1f%%", v);
    }
}
