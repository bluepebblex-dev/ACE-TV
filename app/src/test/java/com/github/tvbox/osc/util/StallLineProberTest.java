package com.github.tvbox.osc.util;

import com.github.tvbox.osc.bean.VodInfo;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.*;

/** 卡顿换线只切到同集、实测可播且延迟达标的线路。 */
public class StallLineProberTest {

    private static VodInfo vod(String... lines) {
        VodInfo info = new VodInfo();
        info.name = "测试剧";
        info.sourceKey = "site";
        info.seriesMap = new java.util.LinkedHashMap<>();
        info.seriesFlags = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            String[] parts = lines[i].split("\\|");
            VodInfo.VodSeriesFlag flag = new VodInfo.VodSeriesFlag();
            flag.name = parts[0];
            info.seriesFlags.add(flag);
            List<VodInfo.VodSeries> eps = new ArrayList<>();
            String[] epNames = parts[1].split(",");
            String[] epUrls = parts[2].split(",");
            for (int j = 0; j < epNames.length; j++) {
                VodInfo.VodSeries ep = new VodInfo.VodSeries();
                ep.name = epNames[j];
                ep.url = epUrls[j];
                eps.add(ep);
            }
            info.seriesMap.put(flag.name, eps);
        }
        info.playFlag = info.seriesFlags.get(0).name;
        info.playIndex = 1;
        return info;
    }

    private static StreamProbe.Result ok(long ms) {
        return new StreamProbe.Result(StreamProbe.Status.PLAYABLE, ms, "ok", null);
    }

    @Test
    public void picksFastestVerifiedSameEpisode() {
        VodInfo info = vod(
                "A|第1集,第2集,第3集|https://a.test/1.m3u8,https://a.test/2.m3u8,https://a.test/3.m3u8",
                "B|01,02,03|https://b.test/1.m3u8,https://b.test/2.m3u8,https://b.test/3.m3u8",
                "C|01,02,03|https://c.test/1.m3u8,https://c.test/2.m3u8,https://c.test/3.m3u8");
        List<String> probed = new ArrayList<>();
        StallLineProber.Hit hit = StallLineProber.findBetter(info, Collections.emptySet(), new AtomicBoolean(),
                (url, site, cancel) -> {
                    probed.add(url);
                    return ok(url.startsWith("https://b.test") ? 1200 : 1800);
                });
        assertNotNull(hit);
        assertEquals("B", hit.flag);
        assertEquals(1, hit.index);
        assertEquals("https://b.test/2.m3u8", hit.url);
        assertEquals(1200L, hit.latencyMs);
        assertEquals(2, probed.size());
    }

    @Test
    public void rejectsSlowOrUnplayableOrWrongEpisode() {
        VodInfo info = vod(
                "A|第1集,第2集|https://a.test/1.m3u8,https://a.test/2.m3u8",
                "B|第1集,第2集|https://b.test/1.m3u8,https://b.test/2.m3u8",
                "C|第1集,番外|https://c.test/1.m3u8,https://c.test/extra.m3u8");
        assertNull(StallLineProber.findBetter(info, Collections.emptySet(), new AtomicBoolean(),
                (url, site, cancel) -> ok(3000)));
        assertNull(StallLineProber.findBetter(info, Collections.emptySet(), new AtomicBoolean(),
                (url, site, cancel) -> new StreamProbe.Result(StreamProbe.Status.FAILED, 100, "fail", null)));
        Set<String> excluded = new java.util.HashSet<>(Arrays.asList("B"));
        assertNull(StallLineProber.findBetter(info, excluded, new AtomicBoolean(),
                (url, site, cancel) -> ok(500)));
    }
}
