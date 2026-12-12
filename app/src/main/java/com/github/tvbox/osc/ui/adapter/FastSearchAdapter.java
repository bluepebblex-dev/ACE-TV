package com.github.tvbox.osc.ui.adapter;

import android.text.TextUtils;
import android.widget.ImageView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.util.DefaultConfig;
import com.github.tvbox.osc.util.ImgUtil;

import java.util.ArrayList;

import me.jessyan.autosize.utils.AutoSizeUtils;

public class FastSearchAdapter extends BaseQuickAdapter<Movie.Video, BaseViewHolder> {
    private SearchAdapter.QualityLabelProvider qualityLabelProvider;
    private SearchAdapter.SpeedProvider speedProvider;

    public FastSearchAdapter() {
        super(R.layout.item_search, new ArrayList<>());
    }

    public void setQualityLabelProvider(SearchAdapter.QualityLabelProvider provider) {
        this.qualityLabelProvider = provider;
    }

    public void setSpeedProvider(SearchAdapter.SpeedProvider provider) {
        this.speedProvider = provider;
    }

    @Override
    protected void convert(BaseViewHolder helper, Movie.Video item) {
        // with preview
        SourceBean source = ApiConfig.get().getSource(item.sourceKey);
        String quality = qualityLabelProvider == null ? "" : qualityLabelProvider.getLabel(item);
        String note = item.note == null ? "" : item.note.trim();
        String badge = (!TextUtils.isEmpty(quality) && !TextUtils.isEmpty(note))
                ? (quality + " · " + note)
                : (!TextUtils.isEmpty(quality) ? quality : note);
        helper.setText(R.id.tvName, item.name);
        helper.setText(R.id.tvSite, source == null ? "" : source.getName());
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
        int kbps = speedProvider == null ? 0 : speedProvider.getKbps(item);
        SearchAdapter.bindSpeedBadge(helper, kbps);
    }
}
