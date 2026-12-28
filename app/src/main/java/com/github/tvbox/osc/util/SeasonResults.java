package com.github.tvbox.osc.util;

import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.util.media.VideoQuality;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 搜索展示只合并已确认的同季结果。选中时仍从完整的候选集合读取线路。 */
public final class SeasonResults {
    public final List<Movie.Video> cards = new ArrayList<>();
    public final boolean related;

    public static long qualityWaitMs(VideoQuality q) {
        return q != null && (q.tier == VideoQuality.Tier.UHD_4K
                || q.tier == VideoQuality.Tier.FHD_1080P) ? 0 : 1000;
    }

    public static boolean exact(String query, String name) {
        EpisodeMatcher.TitleKey q = EpisodeMatcher.titleKey(query);
        EpisodeMatcher.TitleKey v = EpisodeMatcher.titleKey(name);
        if (q.base.isEmpty() || !q.base.equals(v.base)) return false;
        if (q.season > 0 && v.season != q.season) return false;
        return !EpisodeMatcher.extraOnly(name) || EpisodeMatcher.extraOnly(query);
    }

    public static boolean sameWork(String a, String b) {
        EpisodeMatcher.TitleKey left = EpisodeMatcher.titleKey(a);
        EpisodeMatcher.TitleKey right = EpisodeMatcher.titleKey(b);
        return left.season == right.season && exact(a, b) && exact(b, a)
                && left.dubbed == right.dubbed;
    }

    public static String key(Movie.Video v) {
        EpisodeMatcher.TitleKey t = EpisodeMatcher.titleKey(v.name);
        if (t.season <= 0 || t.base.isEmpty() || EpisodeMatcher.extraOnly(v.name))
            return "item:" + v.sourceKey + ":" + v.id + ":" + v.name;
        return t.canonicalKey() + ":" + v.year + ":" + (t.dubbed ? "dub" : "");
    }

    public static List<Movie.Video> candidates(Movie.Video selected, List<Movie.Video> all) {
        List<Movie.Video> result = new ArrayList<>();
        for (Movie.Video v : all) {
            if (v == selected || !sameWork(selected.name, v.name)) continue;
            if (v.year > 0 && selected.year > 0 && v.year != selected.year) continue;
            result.add(v);
        }
        return result;
    }

    public SeasonResults(String query, List<Movie.Video> ranked, boolean complete) {
        List<Movie.Video> nearby = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Movie.Video v : ranked) {
            if (!EpisodeMatcher.isRelevantSearchResult(query, v.name)) continue;
            if (!seen.add(key(v))) continue;
            if (exact(query, v.name)) cards.add(v);
            else nearby.add(v);
        }
        related = cards.isEmpty() && complete && !nearby.isEmpty();
        if (related) cards.addAll(nearby);
        else Collections.sort(cards, (a,b) -> Integer.compare(
                EpisodeMatcher.titleKey(a.name).season, EpisodeMatcher.titleKey(b.name).season));
    }
}
