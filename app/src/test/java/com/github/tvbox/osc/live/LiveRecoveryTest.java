package com.github.tvbox.osc.live;

import org.junit.Test;
import static org.junit.Assert.*;

public class LiveRecoveryTest {
    private final String a = "#EXTM3U\n#EXTINF:-1,A\nhttps://example.org/a\n";
    private final String b = "#EXTM3U\n#EXTINF:-1,B\nhttps://example.org/b\n";

    @Test public void incrementalRefreshRetainsOldAndDeduplicates() {
        String merged = LiveCatalog.merge(a, b);
        assertEquals(2, LiveSourceParser.parse(merged).size());
        assertEquals(merged, LiveCatalog.merge(merged, b));
        assertTrue(merged.contains("example.org/a"));
    }

    @Test public void neverReplaceWithTruncatedInput() {
        assertNull(LiveCatalog.merge(a, b + "#EXTINF:-1,C\n"));
        assertNull(LiveCatalog.merge(a, "#EXTM3U\n#EXTINF:-1,B\n"));
        assertNull(LiveCatalog.merge(a, "bad"));
    }

    @Test public void interruptedLinesDoNotResetRound() {
        LiveChannelSwitcher c = LiveChannelSwitcher.create();
        c.resetForChannel(2);
        c.playingSince(0);
        assertFalse(c.stable(4999));
        assertEquals(LiveChannelSwitcher.FailAction.NEXT_SOURCE, c.onFailure());
        c.playingSince(5000);
        assertFalse(c.stable(6000));
        assertEquals(LiveChannelSwitcher.FailAction.ALL_FAILED, c.onFailure());
        assertEquals(2, c.attempts());
    }

    @Test public void stableRequiresContinuousTime() {
        LiveChannelSwitcher c = LiveChannelSwitcher.create();
        c.playingSince(0);
        c.interrupted();
        c.playingSince(4000);
        assertFalse(c.stable(5000));
        assertTrue(c.stable(9000));
    }
}
