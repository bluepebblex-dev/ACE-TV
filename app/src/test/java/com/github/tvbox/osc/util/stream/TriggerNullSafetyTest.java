package com.github.tvbox.osc.util.stream;

import org.junit.Test;

import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * 回归：点播/直播调用 trigger(url, url, null, headers) 时，
 * ua 与 headers 都可能为 null。ConcurrentHashMap 禁止 null value，
 * 旧代码直接 put(null) 导致主线程 NPE —— 「点任何影片必崩」。
 */
public class TriggerNullSafetyTest {

    @Test
    public void putOrRemove_nullRemovesOldValueWithoutNpe() {
        Map<String, String> map = new ConcurrentHashMap<>();
        map.put("flow", "old");
        HlsSegmentPrefetcher.putOrRemove(map, "flow", null);
        assertFalse(map.containsKey("flow"));
    }

    @Test
    public void putOrRemove_nonNullStoresValue() {
        Map<String, String> map = new ConcurrentHashMap<>();
        HlsSegmentPrefetcher.putOrRemove(map, "flow", "UA");
        assertEquals("UA", map.get("flow"));
    }

    @Test
    public void rememberTrigger_nullUaAndHeadersIsSafe() {
        Map<String, Long> times = new ConcurrentHashMap<>();
        Map<String, String> urls = new ConcurrentHashMap<>();
        Map<String, String> uas = new ConcurrentHashMap<>();
        Map<String, Map<String, String>> headers = new ConcurrentHashMap<>();

        HlsSegmentPrefetcher.rememberTrigger(times, urls, uas, headers,
                "http://m3u8", "http://m3u8/list.m3u8", null, null);

        assertTrue(times.containsKey("http://m3u8"));
        assertNotNull(times.get("http://m3u8"));
        assertEquals("http://m3u8/list.m3u8", urls.get("http://m3u8"));
        assertFalse(uas.containsKey("http://m3u8"));
        assertFalse(headers.containsKey("http://m3u8"));
    }

    @Test
    public void rememberTrigger_overwritesWithFreshValuesAndClearsStaleOnes() {
        Map<String, Long> times = new ConcurrentHashMap<>();
        Map<String, String> urls = new ConcurrentHashMap<>();
        Map<String, String> uas = new ConcurrentHashMap<>();
        Map<String, Map<String, String>> headers = new ConcurrentHashMap<>();
        String flow = "http://m3u8";

        HlsSegmentPrefetcher.rememberTrigger(times, urls, uas, headers, flow, flow, "UA-1",
                Collections.singletonMap("Referer", "http://site"));
        assertEquals("UA-1", uas.get(flow));
        assertEquals("http://site", headers.get(flow).get("Referer"));

        // 下一次同 flow 不传 UA/headers → 旧值必须被清掉，防止换源后串味
        HlsSegmentPrefetcher.rememberTrigger(times, urls, uas, headers, flow, flow, null, null);
        assertFalse(uas.containsKey(flow));
        assertFalse(headers.containsKey(flow));
    }
}
