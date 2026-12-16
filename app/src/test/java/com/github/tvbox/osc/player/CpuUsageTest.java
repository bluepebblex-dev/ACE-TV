package com.github.tvbox.osc.player;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * CPU 数值有限性保护：50 版主线程读 /proc 崩溃后重上的核心防护之一。
 * 异常采样一律拒绝，避免把 NaN/越界/跳变值显示到浮层或引发后续计算问题。
 */
public class CpuUsageTest {

    @Test
    public void rejectsNonFinite() {
        assertFalse(CpuUsage.isAcceptable(Double.NaN, 10d));
        assertFalse(CpuUsage.isAcceptable(Double.POSITIVE_INFINITY, 10d));
        assertFalse(CpuUsage.isAcceptable(Double.NEGATIVE_INFINITY, 10d));
    }

    @Test
    public void rejectsOutOfRange() {
        assertFalse(CpuUsage.isAcceptable(-1d, 10d));
        assertFalse(CpuUsage.isAcceptable(100.1d, 10d));
        assertFalse(CpuUsage.isAcceptable(150d, -1d));
    }

    @Test
    public void acceptsValidWithNoPriorSample() {
        assertTrue(CpuUsage.isAcceptable(0d, -1d));
        assertTrue(CpuUsage.isAcceptable(12.3d, -1d));
        assertTrue(CpuUsage.isAcceptable(100d, -1d));
    }

    @Test
    public void rejectsHugeJumpFromLast() {
        // 上一有效值 10%，本轮 95% → 跳变 85% ≥80，拒绝（进程刚起/统计重置）
        assertFalse(CpuUsage.isAcceptable(95d, 10d));
        // 正常小波动放行
        assertTrue(CpuUsage.isAcceptable(15d, 10d));
    }

    private static boolean near(double a, double b) { return Math.abs(a - b) < 0.0001d; }

    @Test
    public void cpuPercent_normalizesByWallAndCores() {
        // 1s 墙钟内进程用了 200ms CPU、4 核 → 200/(1000*4)*100 = 5%
        assertTrue("5% expected, got " + CpuUsage.cpuPercent(200L, 1000L, 4),
                near(CpuUsage.cpuPercent(200L, 1000L, 4), 5.0));
        // 1s 内用满 1 核(1000ms)、4 核 → 25%
        assertTrue(near(CpuUsage.cpuPercent(1000L, 1000L, 4), 25.0));
        // 单核用满 → 100%
        assertTrue(near(CpuUsage.cpuPercent(1000L, 1000L, 1), 100.0));
    }

    @Test
    public void cpuPercent_rejectsInvalidDeltas() {
        assertTrue(near(CpuUsage.cpuPercent(-1L, 1000L, 4), -1.0));
        assertTrue(near(CpuUsage.cpuPercent(100L, 0L, 4), -1.0));
        assertTrue(near(CpuUsage.cpuPercent(100L, 1000L, 0), -1.0));
    }
}
