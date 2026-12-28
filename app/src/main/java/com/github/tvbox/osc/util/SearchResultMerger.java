package com.github.tvbox.osc.util;

import android.view.View;

import androidx.recyclerview.widget.RecyclerView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.github.tvbox.osc.bean.Movie;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 把新到的搜索结果按 {@link SourceRanker} 排序并入列表。
 * 获得焦点的条目及其之前的部分保持不动，新结果只在其后按分数插入，遥控器焦点不会被挤走。
 */
public final class SearchResultMerger {

    public static final SourceRanker.Keys<Movie.Video> VIDEO_KEYS = new SourceRanker.Keys<Movie.Video>() {
        @Override
        public String title(Movie.Video item) {
            return item.name;
        }

        @Override
        public String site(Movie.Video item) {
            return item.sourceKey;
        }
    };

    public static final PlaybackCandidates.IdOf<Movie.Video> VIDEO_ID = new PlaybackCandidates.IdOf<Movie.Video>() {
        @Override
        public String id(Movie.Video item) {
            return item.id;
        }
    };

    private SearchResultMerger() {
    }

    /** 卡片按季更新，使用稳定的季标识让遥控器焦点跟随原条目。 */
    public static boolean showSeasons(BaseQuickAdapter<Movie.Video, ?> adapter,
                                      String query, Map<String, Long> elapsed, PlayableStreamFilter filter) {
        boolean verified = filter.isPlayableOnly();
        List<Movie.Video> source = verified ? filter.getVerifiedItems() : filter.getAllItems();
        List<Movie.Video> ranked = rankWithQuality(source, query, SiteQualityStore.quality(), elapsed,
                verified ? filter : null);
        SeasonResults result = new SeasonResults(query, ranked, !filter.isProbing());
        List<Movie.Video> old = new ArrayList<>(adapter.getData());
        List<Movie.Video> next = result.cards;
        if (old.isEmpty() || next.isEmpty()) {
            if (!old.isEmpty() || !next.isEmpty()) adapter.setNewData(next);
        } else if (!old.equals(next)) {
            androidx.recyclerview.widget.DiffUtil.DiffResult diff =
                    androidx.recyclerview.widget.DiffUtil.calculateDiff(new androidx.recyclerview.widget.DiffUtil.Callback() {
                        @Override public int getOldListSize() { return old.size(); }
                        @Override public int getNewListSize() { return next.size(); }
                        @Override public boolean areItemsTheSame(int a, int b) {
                            return SeasonResults.key(old.get(a)).equals(SeasonResults.key(next.get(b)));
                        }
                        @Override public boolean areContentsTheSame(int a, int b) {
                            return old.get(a) == next.get(b);
                        }
                    });
            adapter.getData().clear();
            adapter.getData().addAll(next);
            diff.dispatchUpdatesTo(adapter);
        }
        return result.related;
    }

    public static void putSeasonCandidates(android.os.Bundle bundle, PlayableStreamFilter filter,
                                            Movie.Video selected, Map<String, Long> elapsed) {
        List<Movie.Video> candidates = SeasonResults.candidates(selected, filter.getAllItems());
        putCandidates(bundle, rankWithQuality(candidates, selected.name, SiteQualityStore.quality(),
                elapsed, filter), selected);
    }

    /** @return 合并后列表是否从空变为非空 */
    public static boolean merge(BaseQuickAdapter<Movie.Video, ?> adapter, RecyclerView list,
                                List<Movie.Video> incoming, String query, Map<String, Long> elapsed) {
        return merge(adapter, list, incoming, query, elapsed, null);
    }

    /** 按片名匹配度、实测清晰度档位与试播测速延迟综合排序并入列表 */
    public static boolean merge(BaseQuickAdapter<Movie.Video, ?> adapter, RecyclerView list,
                                List<Movie.Video> incoming, String query, Map<String, Long> elapsed,
                                PlayableStreamFilter filter) {
        if (incoming == null || incoming.isEmpty()) return false;
        SourceRanker.Quality quality = SiteQualityStore.quality();
        List<Movie.Video> data = adapter.getData();
        if (data.isEmpty()) {
            adapter.setNewData(rankWithQuality(incoming, query, quality, elapsed, filter));
            return true;
        }
        int keep = 0;
        View focused = list == null ? null : list.getFocusedChild();
        if (focused != null) {
            int pos = list.getChildAdapterPosition(focused) - adapter.getHeaderLayoutCount();
            keep = pos + 1;
        }
        keep = Math.max(0, Math.min(keep, data.size()));
        int oldTail = data.size() - keep;
        List<Movie.Video> tail = new ArrayList<>(data.subList(keep, data.size()));
        tail.addAll(incoming);
        List<Movie.Video> rankedTail = rankWithQuality(tail, query, quality, elapsed, filter);
        data.subList(keep, data.size()).clear();
        data.addAll(rankedTail);
        int start = keep + adapter.getHeaderLayoutCount();
        if (oldTail > 0) adapter.notifyItemRangeChanged(start, oldTail);
        adapter.notifyItemRangeInserted(start + oldTail, rankedTail.size() - oldTail);
        return false;
    }

    /** 按片名匹配度 → 实测清晰度档位 → 实测试播延迟 → 站点质量分排序 */
    public static List<Movie.Video> rankWithQuality(List<Movie.Video> items, String query,
                                                    SourceRanker.Quality quality, Map<String, Long> elapsed,
                                                    PlayableStreamFilter filter) {
        if (filter == null) {
            return SourceRanker.rank(items, VIDEO_KEYS, query, quality, elapsed);
        }
        List<Movie.Video> out = new ArrayList<>(items);
        final java.util.Comparator<Movie.Video> baseCmp = SourceRanker.comparator(VIDEO_KEYS, query, quality, elapsed);
        java.util.Collections.sort(out, (a, b) -> {
            int m = Integer.compare(SourceRanker.titleMatch(query, b.name), SourceRanker.titleMatch(query, a.name));
            if (m != 0) return m;
            int qr = Integer.compare(filter.getQualityRank(b), filter.getQualityRank(a));
            if (qr != 0) return qr;
            long la = filter.getLatencyMs(a);
            long lb = filter.getLatencyMs(b);
            if (la != lb) return Long.compare(la, lb);
            return baseCmp.compare(a, b);
        });
        return out;
    }

    /** 生成同名候选 token 并放进 bundle */
    public static void putCandidates(android.os.Bundle bundle, List<Movie.Video> ranked, Movie.Video selected) {
        String token = PlaybackCandidates.put(ranked, VIDEO_KEYS, VIDEO_ID, selected);
        if (token != null) bundle.putString(PlaybackCandidates.EXTRA_TOKEN, token);
    }
}
