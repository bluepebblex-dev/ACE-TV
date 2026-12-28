package com.github.tvbox.osc.util;

import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.util.media.VideoQuality;
import org.junit.Test;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

public class SeasonResultsTest {
    private static Movie.Video video(String source, String name) {
        Movie.Video v = new Movie.Video();
        v.sourceKey = source; v.name = name; v.id = source + name;
        return v;
    }

    @Test public void sortedSeasonsRetainEveryBackup() {
        Movie.Video one = video("a", "怪奇物语第一季");
        Movie.Video two = video("a", "怪奇物语第二季");
        Movie.Video three = video("b", "怪奇物语第三季");
        List<Movie.Video> all = Arrays.asList(three, two, video("b", "怪奇物语 S02"),
                video("c", "怪奇物语 第2季"), one, video("d", "怪奇物语第二季"), video("b", one.name));
        assertEquals(Arrays.asList(one, two, three), new SeasonResults("怪奇物语", all, true).cards);
        assertEquals(3, SeasonResults.candidates(two, all).size());
        assertEquals(Arrays.asList(two), new SeasonResults("怪奇物语第二季", all, true).cards);
    }

    @Test public void noWrongSeasonAndNoPrematurePartial() {
        String q = "怪奇物语第二季";
        List<Movie.Video> partial = Arrays.asList(video("a", "物语第二季"), video("b", "怪奇物语第三季"));
        assertTrue(new SeasonResults(q, partial, false).cards.isEmpty());
        SeasonResults related = new SeasonResults(q, partial, true);
        assertTrue(related.related);
        assertEquals(1, related.cards.size());
        assertTrue(SeasonResults.candidates(video("c",q), partial).isEmpty());
        assertFalse(SeasonResults.sameWork(q, "物语第二季"));
        assertFalse(SeasonResults.sameWork(q, "怪奇物语第三季"));
    }

    @Test public void keepRemakesSeparate() {
        Movie.Video a = video("a","测试第一季"), b = video("b","测试第一季");
        a.year=2010; b.year=2026;
        assertEquals(2, new SeasonResults("测试", Arrays.asList(a,b), true).cards.size());
        assertTrue(SeasonResults.candidates(a, Arrays.asList(b)).isEmpty());
    }

    @Test public void preciseQualityWindow() {
        assertEquals(1000L, SeasonResults.qualityWaitMs(VideoQuality.UNKNOWN));
        assertEquals(1000L, SeasonResults.qualityWaitMs(VideoQuality.of(1280,720, VideoQuality.Codec.H264)));
        assertEquals(0L, SeasonResults.qualityWaitMs(VideoQuality.of(1920,1080, VideoQuality.Codec.H264)));
        assertEquals(0L, SeasonResults.qualityWaitMs(VideoQuality.of(3840,2160, VideoQuality.Codec.HEVC)));
    }

    @Test public void alignByEpisodeNotPosition() {
        List<String> a = Arrays.asList("第17集", "第18集");
        List<String> b = Arrays.asList("第18集", "第19集");
        assertEquals(0, EpisodeMatcher.verifiedEpisode("测试第二季", a, "测试 S02", b, 1));
        assertEquals(-1, EpisodeMatcher.verifiedEpisode("测试第二季", a, "测试第三季", b, 1));
        assertEquals(-1, EpisodeMatcher.verifiedEpisode("测试第二季", a, "测试第二季", b, 0));
    }
}
