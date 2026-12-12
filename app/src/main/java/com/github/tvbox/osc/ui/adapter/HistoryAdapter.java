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
import com.github.tvbox.osc.util.HawkConfig;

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

        // 进度：按「当前集 / 总集数」；电影（无集数）隐藏进度条
        int total = item.playGroupCount;
        int cur = item.playIndex + 1;
        View fill = helper.getView(R.id.progressFill);
        View track = helper.getView(R.id.progressTrack);
        TextView tvProgress = helper.getView(R.id.tvProgressText);
        TextView tvPercent = helper.getView(R.id.tvPercent);
        if (total > 0 && cur >= 1) {
            track.setVisibility(View.VISIBLE);
            tvProgress.setVisibility(View.VISIBLE);
            tvPercent.setVisibility(View.VISIBLE);
            final float ratio = Math.min(1f, Math.max(0f, (float) cur / total));
            final View fillRef = fill;
            // 首帧 track 宽度可能还是 -1(weight 未测量)，post 到测量完成后再设置填充宽度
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
