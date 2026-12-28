package com.github.tvbox.osc.util;

import com.github.tvbox.osc.bean.VodInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 卡顿换线前的「同集 + 可播 + 低延迟」候选核验（吸收自上游 StallAdvisor 的探测思想）。
 *
 * <p>只在当前详情的其它线路里找，不打断播放、不自动改状态；最多实测 3 条，
 * 只有 {@link EpisodeMatcher#verifiedEpisode} 确认同一集且实测可播、延迟 ≤2s 才返回。
 */
public final class StallLineProber {
    public static final long MAX_LATENCY_MS = 2000L;
    private static final int MAX_CHECKS = 3;

    public interface Probe {
        StreamProbe.Result check(String url, String sourceKey, AtomicBoolean cancelled);
    }

    public static final class Hit {
        public final String flag;
        public final int index;
        public final String url;
        public final long latencyMs;

        Hit(String flag, int index, String url, long latencyMs) {
            this.flag = flag;
            this.index = index;
            this.url = url;
            this.latencyMs = latencyMs;
        }
    }

    private StallLineProber() {
    }

    public static Hit findBetter(VodInfo current, Set<String> excludedFlags,
                                 AtomicBoolean cancelled, Probe probe) {
        if (current == null || current.seriesMap == null || current.seriesFlags == null
                || cancelled == null || probe == null) return null;
        List<VodInfo.VodSeries> from = current.seriesMap.get(current.playFlag);
        int curIdx = current.getplayIndex();
        if (from == null || curIdx < 0 || curIdx >= from.size()) return null;
        List<String> fromNames = names(from);
        int checked = 0;
        Hit best = null;
        for (VodInfo.VodSeriesFlag f : current.seriesFlags) {
            if (cancelled.get() || checked >= MAX_CHECKS) break;
            if (f.name == null || f.name.equals(current.playFlag)
                    || (excludedFlags != null && excludedFlags.contains(f.name))) continue;
            List<VodInfo.VodSeries> to = current.seriesMap.get(f.name);
            if (to == null) continue;
            int index = EpisodeMatcher.verifiedEpisode(current.name, fromNames,
                    current.name, names(to), curIdx);
            if (index < 0) continue;
            String url = to.get(index).url;
            if (url == null || url.equals(from.get(curIdx).url)
                    || !StreamProbe.isDirectStreamUrl(url)) continue;
            checked++;
            StreamProbe.Result res = probe.check(url, current.sourceKey, cancelled);
            if (res == null || !res.isPlayable() || res.latencyMs > MAX_LATENCY_MS || cancelled.get()) continue;
            if (best == null || res.latencyMs < best.latencyMs) {
                best = new Hit(f.name, index, url, res.latencyMs);
            }
        }
        return best;
    }

    private static List<String> names(List<VodInfo.VodSeries> series) {
        List<String> out = new ArrayList<>(series.size());
        for (VodInfo.VodSeries s : series) out.add(s.name);
        return out;
    }
}
