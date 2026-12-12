package com.github.tvbox.osc.ui.adapter;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.ImgUtil;
import com.github.tvbox.osc.util.SpeedBadge;
import com.orhanobut.hawk.Hawk;

import java.util.ArrayList;
import me.jessyan.autosize.utils.AutoSizeUtils;
public class SearchAdapter extends BaseQuickAdapter<Movie.Video, BaseViewHolder> {
    public interface QualityLabelProvider {
        String getLabel(Movie.Video item);
    }

    /** 首段吞吐速标数据源：返回该条实测 KB/s（0 = 未测到，不显示）。 */
    public interface SpeedProvider {
        int getKbps(Movie.Video item);
    }

    private QualityLabelProvider qualityLabelProvider;
    private SpeedProvider speedProvider;

    public SearchAdapter() {
        super(Hawk.get(HawkConfig.SEARCH_VIEW, 0) == 0 ? R.layout.item_search_lite : R.layout.item_search, new ArrayList<>());
    }

    public void setQualityLabelProvider(QualityLabelProvider provider) {
        this.qualityLabelProvider = provider;
    }

    public void setSpeedProvider(SpeedProvider provider) {
        this.speedProvider = provider;
    }

    @Override
    protected void convert(BaseViewHolder helper, Movie.Video item) {
        SourceBean source = ApiConfig.get().getSource(item.sourceKey);
        String sourceName = source == null ? "" : source.getName();
        String quality = qualityLabelProvider == null ? "" : qualityLabelProvider.getLabel(item);
        String note = item.note == null ? "" : item.note.trim();
        String badge = (!TextUtils.isEmpty(quality) && !TextUtils.isEmpty(note))
                ? (quality + " · " + note)
                : (!TextUtils.isEmpty(quality) ? quality : note);
        int kbps = speedProvider == null ? 0 : speedProvider.getKbps(item);
        // lite（纯文字列表）：把速标并进标题尾巴
        if (Hawk.get(HawkConfig.SEARCH_VIEW, 0) == 0) {
            String speedTail = SpeedBadge.textForLite(kbps);
            helper.setText(R.id.tvName, String.format("%s  %s %s %s%s", sourceName, item.name,
                    item.type == null ? "" : item.type, badge, speedTail));
            return;
        }
        // with preview（海报卡）：右上角独立速标
        helper.setText(R.id.tvName, item.name);
        helper.setText(R.id.tvSite, sourceName);
        helper.setVisible(R.id.tvNote, !TextUtils.isEmpty(badge));
        if (!TextUtils.isEmpty(badge)) {
            helper.setText(R.id.tvNote, badge);
        }
        ImageView ivThumb = helper.getView(R.id.ivThumb);
        if (!TextUtils.isEmpty(item.pic)) {
            // takagen99 : Use Glide instead
            ImgUtil.load(item.pic, ivThumb, 14);
        } else {
            ivThumb.setImageResource(R.drawable.img_loading_placeholder);
        }
        bindSpeedBadge(helper, kbps);
    }

    /**
     * 右上角红黄绿速标：未测到（kbps<=0）隐藏，避免空徽标占位。
     * 静态方法，FastSearchAdapter 等同布局的 adapter 直接复用。
     */
    public static void bindSpeedBadge(BaseViewHolder helper, int kbps) {
        TextView tvSpeed = helper.getView(R.id.tvSpeed);
        if (tvSpeed == null) return;
        if (kbps <= 0) {
            tvSpeed.setVisibility(View.GONE);
            return;
        }
        tvSpeed.setVisibility(View.VISIBLE);
        tvSpeed.setText(SpeedBadge.textOf(kbps));
        int c = SpeedBadge.colorOf(kbps);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(c);
        float r = AutoSizeUtils.dp2px(tvSpeed.getContext(), 4f);
        bg.setCornerRadius(r);
        tvSpeed.setBackground(bg);
        tvSpeed.setTextColor(Color.BLACK);
        tvSpeed.setContentDescription(SpeedBadge.describe(kbps, 0));
    }
}
