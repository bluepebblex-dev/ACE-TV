package com.github.tvbox.osc.player;

import org.junit.Test;
import static org.junit.Assert.*;

/** StallWatchdog 判定逻辑的 JVM 单测（不依赖 Android 运行时）。 */
public class StallWatchdogTest {
    private static final int STATE_BUFFERING = 6;
    private static final int STATE_PLAYING = 3;
    private static final int STATE_PAUSED = 4;

    @Test
    public void nonBufferingClears() {
        // 用户暂停 / 正常播放 / 错误态：完全清零
        assertEquals(-1, StallWatchdog.classify(STATE_PAUSED, 1000, 1000));
        assertEquals(-1, StallWatchdog.classify(STATE_PLAYING, 1000, 1000));
        assertEquals(-1, StallWatchdog.classify(0, 1000, 1000));
        assertEquals(-1, StallWatchdog.classify(STATE_BUFFERING, -1, 1000));
    }

    @Test
    public void firstBufferingSampleEstablishesBaseline() {
        assertEquals(1, StallWatchdog.classify(STATE_BUFFERING, 5000, -1));
    }

    @Test
    public void positionNotMovingIsStall() {
        // 缓冲态、位置几乎不动 → 停滞（0）
        assertEquals(0, StallWatchdog.classify(STATE_BUFFERING, 5000, 5000));
        assertEquals(0, StallWatchdog.classify(STATE_BUFFERING, 5100, 5000)); // +100ms < 400
    }

    @Test
    public void slowButAdvancingResets() {
        // 位置前进超过 400ms：源站慢但没断，不算卡
        assertEquals(1, StallWatchdog.classify(STATE_BUFFERING, 5500, 5000)); // +500ms
        assertEquals(1, StallWatchdog.classify(STATE_BUFFERING, 8000, 5000)); // +3s
    }

    @Test
    public void seekJumpResets() {
        // 拖动进度条：前进或后退 >=5s 的突变都算 seek，重置
        assertEquals(1, StallWatchdog.classify(STATE_BUFFERING, 20000, 5000)); // 前进 15s
        assertEquals(1, StallWatchdog.classify(STATE_BUFFERING, 1000, 20000)); // 后退 19s
    }

    @Test
    public void hostParsing() {
        assertEquals("hn.bfzy.com", PlaybackDiagnostics.hostOf("https://hn.bfzy.com/play/abc.m3u8"));
        assertEquals("v.qq.com", PlaybackDiagnostics.hostOf("http://v.qq.com/x/y.ts?a=1"));
        assertEquals("1.2.3.4", PlaybackDiagnostics.hostOf("https://1.2.3.4:8080/a"));
        assertEquals("—", PlaybackDiagnostics.hostOf(""));
        assertEquals("—", PlaybackDiagnostics.hostOf(null));
    }
}
