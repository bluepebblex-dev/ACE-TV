package com.github.tvbox.osc.util.stream;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * 命中率统计修复验证：缓存未命中(take 返回 null)必须计入分母，
 * 否则分母只含「缓存有但代际校验失败」，命中率虚高(曾长期显示 100%)。
 */
public class HitRateMissTest {

    @Test
    public void cacheMiss_isCountedAsMiss() {
        HlsSegmentPrefetcher pf = HlsSegmentPrefetcher.get();
        long hitsBefore = pf.hitCount();

        // 从未 submitGeneration 的 URL：cache.get()==null。
        // 旧版在此直接 return，hits/misses 都不动 → hitRatePercent 一直是 -1（无样本）。
        // 修复后每次 miss 计入分母 → 有 miss 无 hit，命中率恒为 0%。
        byte[] r = pf.take("__hit_rate_test_flow__", "http://example.invalid/never_cached1.ts");
        assertEquals(null, r);
        pf.take("__hit_rate_test_flow__", "http://example.invalid/never_cached2.ts");

        // 命中数不变（miss 不算命中）
        assertEquals(hitsBefore, pf.hitCount());
        // 关键区分点：分母已含 miss，命中率不再是无样本(-1)，而是 0%
        assertEquals("miss must enter denominator (0 hits / N misses = 0%)",
                0, pf.hitRatePercent());
    }

    @Test
    public void pureHitRateMath() {
        // 无样本 → -1
        assertEquals(-1, rate(0, 0));
        // 1 命中 3 未命中 → 25%
        assertEquals(25, rate(1, 3));
        // 全命中 → 100%
        assertEquals(100, rate(5, 0));
    }

    /** 与 hitRatePercent 相同的纯计算，便于断言公式本身。 */
    private static int rate(long h, long m) {
        long total = h + m;
        return total == 0 ? -1 : (int) (h * 100 / total);
    }
}
