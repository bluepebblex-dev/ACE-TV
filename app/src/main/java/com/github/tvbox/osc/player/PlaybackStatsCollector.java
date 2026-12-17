package com.github.tvbox.osc.player;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.ColorInfo;
import androidx.media3.common.Format;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.analytics.PlaybackStats;
import androidx.media3.exoplayer.analytics.PlaybackStatsListener;
import androidx.media3.exoplayer.source.LoadEventInfo;
import androidx.media3.exoplayer.source.MediaLoadData;

import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 播放统计采集器（对应 YouTube「影片统计资料 / Stats for nerds」浮层的数据源）。
 *
 * <p>设计：挂一个 {@link PlaybackStatsListener} 做官方统计聚合（卡顿/丢帧率/缓冲时长），
 * 另挂一个 {@link AnalyticsListener} 拿实时 codec / 色彩 / 带宽估算 / 网络流量。
 * 全部在播放器侧旁路采集，不改动播放逻辑。
 *
 * <p>开关：{@link HawkConfig#PLAY_STATS_OVERLAY}（默认关）。
 */
public final class PlaybackStatsCollector {
    private final ExoPlayer player;
    private final PlaybackStatsListener statsListener;
    private final AtomicLong totalBytes = new AtomicLong();
    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile Format videoFormat;
    private volatile Format audioFormat;
    private volatile long bandwidthEstimateBps = -1;
    private volatile long lastLoadBytes = 0;
    private volatile long lastLoadTimeMs = 0;
    private volatile int width, height;
    private volatile float frameRate;
    private volatile int droppedFrames;
    private volatile long bufferedMs = -1;

    private PlaybackStatsCollector(ExoPlayer player) {
        this.player = player;
        this.statsListener = new PlaybackStatsListener(/* keepSessionData= */ true, callback);
        player.addAnalyticsListener(statsListener);
        player.addAnalyticsListener(analyticsListener);
    }

    /** 挂到 EXOmPlayer 持有的 ExoPlayer 上；重复调用只在首次生效。 */
    @Nullable
    private static PlaybackStatsCollector attached;

    public static synchronized PlaybackStatsCollector attach(ExoPlayer player) {
        if (player == null) return null;
        if (attached != null && attached.player == player) return attached;
        try {
            // 直播换源/重建播放器时，延迟绑定可能撞上正在释放的 player；
            // addAnalyticsListener 抛异常绝不能让主线程崩掉（TCL 上开浮层即退出的疑似路径）。
            attached = new PlaybackStatsCollector(player);
            return attached;
        } catch (Throwable t) {
            android.util.Log.e("PlaybackStats", "attach failed: " + t);
            return null;
        }
    }

    public static boolean enabled() {
        return Hawk.get(HawkConfig.PLAY_STATS_OVERLAY, false);
    }

    public static void setEnabled(boolean on) {
        Hawk.put(HawkConfig.PLAY_STATS_OVERLAY, on);
    }

    public void detach() {
        player.removeAnalyticsListener(statsListener);
        player.removeAnalyticsListener(analyticsListener);
        stopCpu();
        if (attached == this) attached = null;
    }

    /** 浮层开启时启动 CPU 后台采样；仅采集 float，主线程零 I/O。 */
    public void startCpu() { CpuUsage.get().start(); }

    /** 浮层关闭 / 页面退出时停采样，不留后台耗电。 */
    public void stopCpu() { CpuUsage.get().stop(); }

    // ---------------- 采集回调 ----------------

    private final PlaybackStatsListener.Callback callback = (session, stats) -> { /* 统计随取随算 */ };

    private final AnalyticsListener analyticsListener = new AnalyticsListener() {
        @Override
        public void onDownstreamFormatChanged(EventTime e, MediaLoadData d) {
            if (d.trackType == C.TRACK_TYPE_VIDEO && d.trackFormat != null) {
                videoFormat = d.trackFormat;
                width = d.trackFormat.width;
                height = d.trackFormat.height;
                frameRate = d.trackFormat.frameRate;
            } else if (d.trackType == C.TRACK_TYPE_AUDIO && d.trackFormat != null) {
                audioFormat = d.trackFormat;
            }
        }

        @Override
        public void onVideoSizeChanged(EventTime e, androidx.media3.common.VideoSize s) {
            width = s.width;
            height = s.height;
        }
        @Override
        public void onBandwidthEstimate(EventTime e, int totalLoadTimeMs, long totalBytesLoaded, long bitrateEstimate) {
            bandwidthEstimateBps = bitrateEstimate;
        }
        @Override
        public void onLoadCompleted(EventTime e, LoadEventInfo info, MediaLoadData d) {
            totalBytes.addAndGet(info.bytesLoaded);
            lastLoadBytes = info.bytesLoaded;
            lastLoadTimeMs = info.loadDurationMs > 0 ? info.loadDurationMs : 1;
        }
        @Override
        public void onDroppedVideoFrames(EventTime e, int dropped, long elapsedMs) {
            droppedFrames += dropped;
        }
    };

    // ---------------- 快照（给浮层显示）----------------

    /** 多线程安全：所有字段只在主线程读取/刷新。 */
    public String snapshot() {
        if (Looper.myLooper() == Looper.getMainLooper()) return buildSnapshot();
        final String[] out = new String[1];
        final Object lock = new Object();
        main.post(() -> { synchronized (lock) { out[0] = buildSnapshot(); lock.notifyAll(); } });
        synchronized (lock) {
            try { if (out[0] == null) lock.wait(300); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
        return out[0] == null ? "采集中…" : out[0];
    }

    /** 浮层 1Hz 调用：任何播放器/厂商 ROM 异常都降级为占位文字，绝不把异常抛到主线程。 */
    private String buildSnapshot() {
        try {
            return buildSnapshotUnsafe();
        } catch (Throwable t) {
            android.util.Log.e("PlaybackStats", "snapshot failed: " + t);
            return "统计采集中…";
        }
    }

    private String buildSnapshotUnsafe() {
        PlaybackStats st = statsListener.getCombinedPlaybackStats();
        StringBuilder b = new StringBuilder();
        b.append("── 播放统计 ──\n");

        // 分辨率 / 帧率 / 最佳分辨率（Media3 Format 直接给）
        // 帧率保护：Format 常不带 frameRate（回退 0），0/负/非有限一律显示「—」，不打印 @0 fps
        String fps = (frameRate > 0f && Float.isFinite(frameRate))
                ? String.format(Locale.ROOT, "@%.0f fps", frameRate) : "@— fps";
        b.append(String.format(Locale.ROOT, "分辨率     %dx%d %s\n",
                width > 0 ? width : 0, height > 0 ? height : 0, fps));

        // 编解码（codecs / color）
        String vcodec = videoFormat != null && videoFormat.codecs != null ? videoFormat.codecs : "?";
        String acodec = audioFormat != null && audioFormat.codecs != null ? audioFormat.codecs : "?";
        b.append("编解码     V:" + vcodec + " / A:" + acodec + "\n");
        b.append("色彩       " + colorName(videoFormat != null ? videoFormat.colorInfo : null) + "\n");

        // 连接速度：优先带宽估算，回退到最近一次加载吞吐
        long bps = bandwidthEstimateBps > 0 ? bandwidthEstimateBps : (lastLoadBytes * 8000 / lastLoadTimeMs);
        b.append(String.format(Locale.ROOT, "连接速度   %s\n", bps > 0 ? String.format(Locale.ROOT, "%.1f Mbps", bps / 1_000_000.0) : "—"));

        // 网络活动（累计流量）
        b.append(String.format(Locale.ROOT, "网络活动   %.1f MB\n", totalBytes.get() / 1024.0 / 1024.0));

        // 缓冲健康（Media3 Player.getTotalBufferedDuration，单位毫秒）
        long buf = player.getTotalBufferedDuration();
        b.append(String.format(Locale.ROOT, "缓冲健康   %.1f s\n", buf >= 0 ? buf / 1000.0 : -1));

        // 丢帧 / 卡顿 / 起播（PlaybackStats 官方聚合）
        b.append(String.format(Locale.ROOT, "丢帧       %d (%.2f/s)\n",
                droppedFrames, st != null ? st.getDroppedFramesRate() : 0f));
        b.append(String.format(Locale.ROOT, "卡顿       %.1f s / %d 次\n",
                st != null ? st.getTotalRebufferTimeMs() / 1000.0 : 0,
                st != null ? Math.round(st.getMeanRebufferCount()) : 0));
        // 起播耗时保护：getMeanJoinTimeMs() 无 join 样本时返回 Long.MIN_VALUE 哨兵值，
        // 直接打印就是 -9223372036854775807。负值/哨兵一律显示「—」。
        long joinMs = st != null ? st.getMeanJoinTimeMs() : -1;
        String join = (joinMs >= 0) ? (joinMs + " ms") : "—";
        b.append("起播耗时   " + join + "\n");

        // CPU 占用（本 App 进程口径：普通 app 拿不到全系统 CPU，不谎称）
        b.append("CPU(应用)  " + CpuUsage.get().display() + "\n");

        // 我们自己的排障指标（比 YouTube 私有 SABR 串更有用）
        com.github.tvbox.osc.util.stream.HlsSegmentPrefetcher pf =
                com.github.tvbox.osc.util.stream.HlsSegmentPrefetcher.get();
        b.append("── 预取排障 ──\n");
        b.append("flowKey    " + pf.lastFlowKey() + "\n");
        b.append("预取代际   #" + pf.lastGeneration() + "\n");
        int rate = pf.hitRatePercent();
        b.append(String.format(Locale.ROOT, "预取命中   %s (%d 次)\n",
                rate < 0 ? "—" : rate + "%", pf.hitCount()));
        int liveRate = pf.liveHitRatePercent();
        b.append(String.format(Locale.ROOT, "直播命中   %s (%d 次)\n",
                liveRate < 0 ? "—" : liveRate + "%", pf.liveHitCount()));
        b.append("缓存字节   " + pf.cacheSize() / 1024 + " KB\n");
        b.append("水位档位   " + tierName(pf.currentTier()) + "\n");

        // 诊断字段：源站/线路/卡顿自愈状态（测试员截图即可定性）
        b.append("── 诊断 ──\n");
        b.append("源站       ").append(com.github.tvbox.osc.player.PlaybackDiagnostics.getSourceName()).append("\n");
        b.append("线路       ").append(com.github.tvbox.osc.player.PlaybackDiagnostics.getLineName()).append("\n");
        b.append("播放域名   ").append(com.github.tvbox.osc.player.PlaybackDiagnostics.hostOf(
                com.github.tvbox.osc.player.PlaybackDiagnostics.getCurrentUrl())).append("\n");
        StallWatchdog wd = com.github.tvbox.osc.player.PlaybackDiagnostics.getWatchdog();
        b.append("卡顿自愈   ").append(wd == null ? "未启用" :
                (wd.isArmed() ? "监控中" : "待机") + " / 触发" + wd.stallCount() + "次").append("\n");
        long failAt = com.github.tvbox.osc.player.PlaybackDiagnostics.getLastFailAtMs();
        if (failAt > 0) {
            java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT);
            b.append("最近换源   ").append(sdf.format(new java.util.Date(failAt)))
                    .append(" ").append(com.github.tvbox.osc.player.PlaybackDiagnostics.getLastFailReason()).append("\n");
        }
        return b.toString();
    }

    private static String colorName(@Nullable ColorInfo ci) {
        if (ci == null || ci.colorSpace < 0) return "未知";
        StringBuilder s = new StringBuilder();
        if (ci.colorSpace == C.COLOR_SPACE_BT709) s.append("bt709");
        else if (ci.colorSpace == C.COLOR_SPACE_BT2020) s.append("bt2020");
        else s.append("space=").append(ci.colorSpace);
        s.append(" / ");
        if (ci.colorTransfer == C.COLOR_TRANSFER_SDR) s.append("SDR");
        else if (ci.colorTransfer == C.COLOR_TRANSFER_ST2084) s.append("HDR10");
        else if (ci.colorTransfer == C.COLOR_TRANSFER_HLG) s.append("HLG");
        else s.append("transfer=").append(ci.colorTransfer);
        return s.toString();
    }

    private static String tierName(int tier) {
        switch (tier) {
            case 0: return "0·饥饿";
            case 1: return "1·稳态";
            case 2: return "2·饱满";
            default: return "?";
        }
    }
}
