package com.github.tvbox.osc.util;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ContentSafetyFilterTest {

    @Test
    public void blocksAdultMediaUrlsWithoutFalsePositives() {
        assertTrue(ContentSafetyFilter.isBlockedMediaUrl("https://www.18xav.cc/1/1.m3u8"));
        assertTrue(ContentSafetyFilter.isBlockedMediaUrl("https://cdn.18av.tv/hls/index.m3u8"));
        assertTrue(ContentSafetyFilter.isBlockedMediaUrl("https://v.91porn.com/play/1.m3u8"));
        assertTrue(ContentSafetyFilter.isBlockedMediaUrl("https://missav.ws/stream/1.m3u8"));

        assertFalse(ContentSafetyFilter.isBlockedMediaUrl("https://vip.dytt-see.com/20260830/43779/3000k/hls/mixed.m3u8"));
        assertFalse(ContentSafetyFilter.isBlockedMediaUrl("https://vod.ffzy-plays50.com/20260830/index.m3u8"));
        assertFalse(ContentSafetyFilter.isBlockedMediaUrl("https://avatar.example.com/java/video.m3u8"));
    }

    @Test
    public void blocksPoisonedSourceAndGamblingOnly() {
        assertTrue(ContentSafetyFilter.isBlockedSourceKey("myzy"));
        assertTrue(ContentSafetyFilter.isBlockedSourceKey("MYZY"));
        assertFalse(ContentSafetyFilter.isBlockedSourceKey("dyttzy"));

        // 内容分级过滤已按用户要求摘除（2026-12-13）：伦理/三级/写真/解说条目不再被拦截
        assertFalse(ContentSafetyFilter.isBlockedRecord("dyttzy", "伦理片", "某片"));
        assertFalse(ContentSafetyFilter.isBlockedRecord("dyttzy", "福利", "某片"));
        assertFalse(ContentSafetyFilter.isBlockedRecord("dyttzy", "三级片", "某片"));
        assertFalse(ContentSafetyFilter.isBlockedRecord("zuid", "写真热舞", "某片"));
        assertFalse(ContentSafetyFilter.isBlockedRecord("zuid", "港台三级", "某片"));
        assertFalse(ContentSafetyFilter.isBlockedRecord("zuid", "日本伦理", "某片"));
        assertFalse(ContentSafetyFilter.isBlockedRecord("mdzy", "里番动漫", "某片"));
        assertFalse(ContentSafetyFilter.isBlockedRecord("bfzy", "理论片", "某片"));
        assertFalse(ContentSafetyFilter.isBlockedRecord("rycj", "电影解说", "欢迎来龙餐馆[电影解说]"));

        // 投毒源与博彩引流仍然拦截
        assertTrue(ContentSafetyFilter.isBlockedRecord("myzy", "剧情片", "欢迎来龙餐馆"));
        assertTrue(ContentSafetyFilter.isBlockedRecord("ffzy", "福利彩票", "某片"));
        assertTrue(ContentSafetyFilter.isBlockedRecord("ffzy", "剧情片", "澳门XX官方网投"));

        assertFalse(ContentSafetyFilter.isBlockedRecord("dyttzy", "战争片", "欢迎来龙餐馆"));
        assertFalse(ContentSafetyFilter.isBlockedRecord("ffzy", "剧情片", "欢迎来龙餐馆"));
        assertFalse(ContentSafetyFilter.isBlockedRecord("bfzy", "欧美剧", "怪奇物语第二季"));
        assertFalse(ContentSafetyFilter.isBlockedRecord("ffzy", "国产剧", "两京十五日"));
        assertFalse(ContentSafetyFilter.isBlockedRecord("ffzy", "泰剧", "午夜规则"));
    }

    @Test
    public void blocksSuspectShortVodManifestAndAllowsNormalOrLive() {
        String shortPoison = "#EXTM3U\n"
                + "#EXT-X-TARGETDURATION:6\n"
                + "#EXTINF:6.0,\n1.ts\n"
                + "#EXTINF:6.0,\n2.ts\n"
                + "#EXTINF:6.0,\n3.ts\n"
                + "#EXTINF:6.0,\n4.ts\n"
                + "#EXT-X-ENDLIST\n";
        assertTrue(ContentSafetyFilter.isSuspectShortVodManifest(shortPoison, false));
        assertTrue(ContentSafetyFilter.isSuspectShortVodManifest(shortPoison, true));

        String shortDramaEp = "#EXTM3U\n"
                + "#EXTINF:25.0,\n1.ts\n"
                + "#EXTINF:25.0,\n2.ts\n"
                + "#EXT-X-ENDLIST\n";
        assertTrue(ContentSafetyFilter.isSuspectShortVodManifest(shortDramaEp, false));
        assertFalse(ContentSafetyFilter.isSuspectShortVodManifest(shortDramaEp, true));

        String normalMovie = "#EXTM3U\n"
                + "#EXTINF:60.0,\n1.ts\n"
                + "#EXTINF:60.0,\n2.ts\n"
                + "#EXT-X-ENDLIST\n";
        assertFalse(ContentSafetyFilter.isSuspectShortVodManifest(normalMovie, false));

        String liveStream = "#EXTM3U\n"
                + "#EXTINF:6.0,\n1.ts\n"
                + "#EXTINF:6.0,\n2.ts\n";
        assertFalse(ContentSafetyFilter.isSuspectShortVodManifest(liveStream, false));
    }
}
