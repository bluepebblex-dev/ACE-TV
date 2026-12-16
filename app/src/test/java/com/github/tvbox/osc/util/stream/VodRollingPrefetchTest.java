package com.github.tvbox.osc.util.stream;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 点播滚动预取决策单测（纯函数，不依赖 Android runtime）。
 *
 * <p>背景：点播清单静态、全量 URL 都在 generations 里，播放器推进到第 N 片时应继续往后预取，
 * 否则只预取头部 6 片、之后全程边播边下——晚高峰单连接跟不上消费，卡顿。
 * 直播走 refreshOnTail 重拉滚动清单，不能走点播这条滚动路径（新 URL 不在旧代）。
 */
public class VodRollingPrefetchTest {

    @Test
    public void vod_advancesRollStart() {
        // 点播：播放到第 0 片 → 从第 1 片往后补
        assertEquals(1, HlsSegmentPrefetcher.rollFrom(0, false, 100));
        // 播放到第 9 片 → 从第 10 片往后补（窗口跟着播放位置滚）
        assertEquals(10, HlsSegmentPrefetcher.rollFrom(9, false, 100));
    }

    @Test
    public void live_neverUsesVodRolling() {
        // 直播必须返回 -1（不走点播滚动，避免旧代 URL 串流）
        for (int seq = 0; seq < 20; seq++) {
            assertEquals(-1, HlsSegmentPrefetcher.rollFrom(seq, true, 100));
        }
    }

    @Test
    public void boundary_noRollAtEndOrInvalid() {
        // Already at last segment (size=10, last seq=9) → no roll
        assertEquals(-1, HlsSegmentPrefetcher.rollFrom(9, false, 10));
        assertEquals(-1, HlsSegmentPrefetcher.rollFrom(8, false, 9));
        // 非法 seq / 空清单 → 不滚动
        assertEquals(-1, HlsSegmentPrefetcher.rollFrom(-1, false, 100));
        assertEquals(-1, HlsSegmentPrefetcher.rollFrom(0, false, 0));
        assertEquals(-1, HlsSegmentPrefetcher.rollFrom(0, false, -5));
    }

    @Test
    public void rollWindow_alwaysSixAhead() {
        // 验证 submitSeqRange 的窗口语义：任意位置都保持 TAIL=6 的前瞻（用 rollFrom + 固定 TAIL 推演）
        final int tail = 6;
        int total = 50;
        for (int seq = 0; seq < total - 1; seq++) {
            int from = HlsSegmentPrefetcher.rollFrom(seq, false, total);
            assertTrue("from must be seq+1", from == seq + 1);
            int count = Math.min(tail, total - from);
            assertTrue("window positive", count > 0);
            assertTrue("window at most TAIL", count <= tail);
        }
    }
}
