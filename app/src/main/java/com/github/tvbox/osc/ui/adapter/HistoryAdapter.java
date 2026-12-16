package com.github.tvbox.osc.ui.adapter;

import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.bean.VodInfo;
import com.github.tvbox.osc.cache.CacheManager;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.MD5;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/**
 * 播放历史行（桌面端 HistoryView 风格）：
 * 片名 + 集数进度条 + 集数 + 站点 + 上次观看时间。
 * 删除模式沿用 HawkConfig.hotVodDelete 全局开关。
 */
public class HistoryAdapter extends BaseQuickAdapter<VodInfo, BaseViewHolder> {
    private static final SimpleDateFormat LAST_SEEN_FMT =
            new SimpleDateFormat("M-d HH:mm", Locale.getDefault());

    public HistoryAdapter() {
        super(R.layout.item_history_row, new ArrayList<>());
    }

    @Override
    protected void convert(BaseViewHolder helper, VodInfo item) {
        // 删除模式遮罩
        FrameLayout tvDel = helper.getView(R.id.delFrameLayout);
        tvDel.setVisibility(HawkConfig.hotVodDelete ? View.VISIBLE : View.GONE);

        helper.setText(R.id.tvName, item.name);

        // 进度：优先用真实播放进度（CacheManager 存的 position/duration，与桌面端 pos/dur 算法一致）
        // 旧逻辑错把 playGroupCount（分组大小，通常是20/30）当成总集数，导致：
        //   ①电影被当成"20集"显示"第2集"
        //   ②真实看了 50% 却按"第1集/20集=5%"显示
        View fill = helper.getView(R.id.progressFill);
        View track = helper.getView(R.id.progressTrack);
        TextView tvProgress = helper.getView(R.id.tvProgressText);
        TextView tvPercent = helper.getView(R.id.tvPercent);

        long[] real = realProgress(item);   // [positionMs, durationMs]，无记录时 duration=0
        long posMs = real[0];
        long durMs = real[1];
        boolean isSeries = looksLikeSeries(item);   // 剧集（播放备注形如"第N集"）

        if (durMs > 0 && posMs > 0) {
            // 有真实时长：按时间百分比（电影/剧集通用，这是主修复）
            track.setVisibility(View.VISIBLE);
            tvProgress.setVisibility(View.VISIBLE);
            tvPercent.setVisibility(View.VISIBLE);
            final float ratio = Math.min(1f, Math.max(0f, (float) posMs / (float) durMs));
            final View fillRef = fill;
            track.post(() -> {
                int w = track.getWidth();
                if (w > 0) {
                    ViewGroup.LayoutParams lp = fillRef.getLayoutParams();
                    if (lp != null) {
                        lp.width = (int) (w * ratio);
                        fillRef.setLayoutParams(lp);
                    }
                }
            });
            tvPercent.setText(String.format(Locale.getDefault(), "%d%%", Math.round(ratio * 100)));
            if (isSeries) {
                tvProgress.setText(episodeLabel(item));
            } else {
                long min = posMs / 60000L;
                long dmin = durMs / 60000L;
                tvProgress.setText(String.format(Locale.getDefault(), "%d/%d 分钟", min, dmin));
            }
        } else if (isSeries && item.playGroupCount > 0) {
            // 无真实时长但确认是剧集：退回集数进度（老数据兼容）
            int total = item.playGroupCount;
            int cur = item.playIndex + 1;
            track.setVisibility(View.VISIBLE);
            tvProgress.setVisibility(View.VISIBLE);
            tvPercent.setVisibility(View.VISIBLE);
            final float ratio = Math.min(1f, Math.max(0f, (float) cur / (float) total));
            final View fillRef = fill;
            track.post(() -> {
                int w = track.getWidth();
                if (w > 0) {
                    ViewGroup.LayoutParams lp = fillRef.getLayoutParams();
                    if (lp != null) {
                        lp.width = (int) (w * ratio);
                        fillRef.setLayoutParams(lp);
                    }
                }
            });
            tvProgress.setText(String.format(Locale.getDefault(), "第%d集 / %d集", cur, total));
            tvPercent.setText(String.format(Locale.getDefault(), "%d%%", Math.round(ratio * 100)));
        } else {
            // 电影且无真实进度：不再显示假的"第2集/20集"，只留"继续观看"
            track.setVisibility(View.GONE);
            tvProgress.setVisibility(View.GONE);
            tvPercent.setVisibility(View.GONE);
        }

        // 站点
        SourceBean source = ApiConfig.get().getSource(item.sourceKey);
        String site = source == null ? "" : source.getName();
        TextView tvSite = helper.getView(R.id.tvSite);
        if (TextUtils.isEmpty(site)) {
            tvSite.setVisibility(View.GONE);
        } else {
            tvSite.setVisibility(View.VISIBLE);
            tvSite.setText(site);
        }

        // 上次观看时间（真实时间戳；无记录时退回当前时间）
        TextView tvLast = helper.getView(R.id.tvLastSeen);
        long ts = item.recordUpdateMs > 0 ? item.recordUpdateMs : System.currentTimeMillis();
        tvLast.setText("上次 " + relativeTime(ts));
    }

    /** 取真实播放进度 [positionMs, durationMs]；无记录时 duration=0。
     *  key 必须与 PlayFragment 里 progressKey 的拼法完全一致。 */
    private static long[] realProgress(VodInfo item) {
        long[] empty = new long[]{0L, 0L};
        try {
            if (item == null || item.id == null) return empty;
            String playKey = item.sourceKey + item.id + item.playFlag + item.getplayIndex();
            Object pos = CacheManager.getCache(MD5.string2MD5(playKey));
            Object dur = CacheManager.getCache(MD5.string2MD5(playKey + "_dur"));
            if (!(pos instanceof Long) || !(dur instanceof Long)) return empty;
            long p = (Long) pos;
            long d = (Long) dur;
            if (p <= 0 || d <= 0) return empty;
            return new long[]{p, d};
        } catch (Throwable t) {
            return empty;
        }
    }

    /** 是否剧集：播放备注形如"第N集/更新至N集"，或 note 含"共N集"。电影绝不算剧集。 */
    private static boolean looksLikeSeries(VodInfo item) {
        if (item == null) return false;
        String note = item.playNote != null ? item.playNote : item.note;
        if (note == null) return false;
        return note.contains("集") || note.contains("剧集") || note.matches("(?s).*第\\s*\\d+\\s*[集话].*");
    }

    /** 剧集标签：优先用保存的播放备注，否则退回集数 */
    private static String episodeLabel(VodInfo item) {
        String note = item.playNote != null ? item.playNote : "";
        if (!note.isEmpty()) return note.length() > 12 ? note.substring(0, 12) : note;
        return String.format(Locale.getDefault(), "第%d集", item.playIndex + 1);
    }

    static String relativeTime(long epochMs) {
        long diff = System.currentTimeMillis() - epochMs;
        if (diff < 0) diff = 0;
        long min = diff / 60000L;
        if (min < 1) return "刚刚";
        if (min < 60) return min + "分钟前";
        long hour = min / 60;
        if (hour < 24) return hour + "小时前";
        long day = hour / 24;
        if (day < 7) return day + "天前";
        return LAST_SEEN_FMT.format(new Date(epochMs));
    }
}
