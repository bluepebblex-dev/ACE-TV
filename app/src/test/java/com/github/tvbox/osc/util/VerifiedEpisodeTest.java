package com.github.tvbox.osc.util;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

/** 换线/换站前必须确认同一集，不能靠列表下标或纯标题包含猜测。 */
public class VerifiedEpisodeTest {

    private static List<String> numbered(int from, int to) {
        List<String> out = new ArrayList<>();
        for (int i = from; i <= to; i++) out.add("第" + i + "集");
        return out;
    }

    @Test
    public void matchesSameEpisodeAcrossLineFormats() {
        List<String> from = Arrays.asList("第01集", "第02集", "第03集");
        List<String> to = Arrays.asList("01", "02", "03");
        assertEquals(1, EpisodeMatcher.verifiedEpisode("咒术回战", from, "咒术回战", to, 1));
    }

    @Test
    public void rejectsDifferentSeason() {
        List<String> from = numbered(1, 3);
        List<String> to = numbered(1, 3);
        assertEquals(-1, EpisodeMatcher.verifiedEpisode("鬼灭之刃", from, "鬼灭之刃 第二季", to, 1));
    }

    @Test
    public void rejectsExtraAgainstMainEpisode() {
        List<String> from = Arrays.asList("第01集", "花絮", "第02集");
        List<String> to = Arrays.asList("第01集", "第02集", "第03集");
        assertEquals(-1, EpisodeMatcher.verifiedEpisode("鬼灭之刃", from, "鬼灭之刃", to, 1));
    }

    @Test
    public void alignsYearRunningRangeWithAbsoluteEpisode() {
        List<String> from = Arrays.asList("第1集", "第2集");
        List<String> to = numbered(1, 20);
        assertEquals(11, EpisodeMatcher.verifiedEpisode("某年番 11-20集", from, "某年番", to, 1));
    }

    @Test
    public void matchesVarietyDateEpisodes() {
        List<String> from = Arrays.asList("20240101 上", "20240102 下");
        List<String> to = Arrays.asList("2024-01-01 上", "2024-01-02 下");
        assertEquals(1, EpisodeMatcher.verifiedEpisode("某综艺", from, "某综艺", to, 1));
        assertEquals(-1, EpisodeMatcher.verifiedEpisode("某综艺", from, "某综艺",
                Arrays.asList("2024-01-01 上", "2024-01-03 下"), 1));
    }
}
