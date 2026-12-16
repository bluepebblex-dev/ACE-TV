package com.github.tvbox.osc.util.stream;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** 自适应读因子：水位档位 + 并发数的纯函数测试。 */
public class AdaptiveReadFactorTest {

    @Test
    public void tierOf_thresholds() {
        long max = 100;
        // 饥饿 <0.3
        assertEquals(0, HlsSegmentPrefetcher.tierOf(0, max));
        assertEquals(0, HlsSegmentPrefetcher.tierOf(29, max));
        // 稳态 0.3~0.8
        assertEquals(1, HlsSegmentPrefetcher.tierOf(30, max));
        assertEquals(1, HlsSegmentPrefetcher.tierOf(79, max));
        // 饱满 >=0.8
        assertEquals(2, HlsSegmentPrefetcher.tierOf(80, max));
        assertEquals(2, HlsSegmentPrefetcher.tierOf(100, max));
        // 上限异常 → 饥饿（安全回退）
        assertEquals(0, HlsSegmentPrefetcher.tierOf(50, 0));
    }

    @Test
    public void allowedParallel_threeTiers() {
        // 默认上限 6：饥饿 6 / 稳态 4 / 饱满 2
        assertEquals(6, HlsSegmentPrefetcher.allowedParallel(6, 0));
        assertEquals(4, HlsSegmentPrefetcher.allowedParallel(6, 1));
        assertEquals(2, HlsSegmentPrefetcher.allowedParallel(6, 2));
    }

    @Test
    public void allowedParallel_respectsConfiguredCap() {
        // 上限 3：饥饿 3 / 稳态 2 / 饱满 1（3/3=1）
        assertEquals(3, HlsSegmentPrefetcher.allowedParallel(3, 0));
        assertEquals(2, HlsSegmentPrefetcher.allowedParallel(3, 1));
        assertEquals(1, HlsSegmentPrefetcher.allowedParallel(3, 2));
        // 上限 1：全档至少 1，不会变 0
        assertEquals(1, HlsSegmentPrefetcher.allowedParallel(1, 0));
        assertEquals(1, HlsSegmentPrefetcher.allowedParallel(1, 1));
        assertEquals(1, HlsSegmentPrefetcher.allowedParallel(1, 2));
    }

    @Test
    public void allowedParallel_upToTen() {
        // 放开到 10：饥饿 10 / 稳态 6 / 饱满 3
        assertEquals(10, HlsSegmentPrefetcher.allowedParallel(10, 0));
        assertEquals(6, HlsSegmentPrefetcher.allowedParallel(10, 1));
        assertEquals(3, HlsSegmentPrefetcher.allowedParallel(10, 2));
    }

    @Test
    public void allowedParallel_clampsEvilValues() {
        // 用户设超大/负值都 clamp 到 1-10
        assertEquals(10, HlsSegmentPrefetcher.allowedParallel(99, 0));
        assertEquals(1, HlsSegmentPrefetcher.allowedParallel(-5, 0));
        assertEquals(3, HlsSegmentPrefetcher.allowedParallel(99, 2));
    }
}
