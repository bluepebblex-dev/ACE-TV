package com.github.tvbox.osc.manga;

import android.content.Context;
import android.view.ContextThemeWrapper;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.load.model.LazyHeaders;
import com.bumptech.glide.request.RequestOptions;

import java.util.List;
import java.util.Map;

/** 漫画模块公共 UI 工具 + 带 headers 的图片加载器（Glide） */
public final class MangaUI {
    public static final int BG = 0xFF0E1118;
    public static final int PANEL = 0xFF171C26;
    public static final int FOCUS = 0xFF2E7CF6;
    public static final int TEXT = 0xFFF2F5FA;
    public static final int SUB = 0xFF9AA6BC;
    public static final int ACCENT = 0xFF4C9BFF;
    public static final int WARN = 0xFFFF9F43;

    private MangaUI() {}

    /** 以 1080p 电视为设计基准等比缩放，规避 App 关闭 dp 自适应后的尺寸漂移 */
    public static int dp(Context c, float v) {
        float base = c.getResources().getDisplayMetrics().heightPixels / 1080f;
        return Math.max(1, (int) (v * Math.max(0.5f, base)));
    }


    /** 遥控器焦点高亮背景（普通 / 聚焦双态） */
    public static StateListDrawable focusBg(Context c, int normalColor, int radiusDp) {
        StateListDrawable sld = new StateListDrawable();
        GradientDrawable focused = new GradientDrawable();
        focused.setColor(FOCUS);
        focused.setCornerRadius(dp(c, radiusDp));
        focused.setStroke(dp(c, 2), 0xFFB9D8FF);
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(normalColor);
        normal.setCornerRadius(dp(c, radiusDp));
        sld.addState(new int[]{android.R.attr.state_focused}, focused);
        sld.addState(new int[]{android.R.attr.state_pressed}, focused);
        sld.addState(new int[]{}, normal);
        return sld;
    }

    /** AppTheme 无 parent，直接 new View 会解析 android:textAppearance 失败，必须包一层带默认样式的主题 */
    public static Context themed(Context c) {
        return new ContextThemeWrapper(c, com.github.tvbox.osc.R.style.MangaTheme);
    }

    public static TextView button(Context c, String text, int widthDp, int heightDp) {
        TextView tv = new TextView(themed(c));
        tv.setText(text);
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(TEXT);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(c, 18));
        tv.setFocusable(true);
        tv.setBackground(focusBg(c, PANEL, 8));
        ViewGroup.LayoutParams lp = new ViewGroup.LayoutParams(dp(c, widthDp), dp(c, heightDp));
        tv.setLayoutParams(lp);
        return tv;
    }

    public static TextView label(Context c, String text, int sizeDp, int color) {
        TextView tv = new TextView(themed(c));
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(c, sizeDp));
        return tv;
    }

    public static String join(List<String> items, String sep) {
        if (items == null || items.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String s : items) {
            if (sb.length() > 0) sb.append(sep);
            sb.append(s);
        }
        return sb.toString();
    }

    public static void toast(Context c, String msg) {
        if (c == null || msg == null || msg.isEmpty()) return;
        Toast.makeText(c, msg, Toast.LENGTH_LONG).show();
    }

    public static GlideUrl glideUrl(MangaModels.Page page) {
        LazyHeaders.Builder b = new LazyHeaders.Builder();
        if (page.headers != null) {
            for (Map.Entry<String, String> e : page.headers.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) b.addHeader(e.getKey(), e.getValue());
            }
        }
        return new GlideUrl(page.url, b.build());
    }

    /** 加载漫画图片；失败时按 onImageLoad 配置兜底重试一次 */
    public static void loadImage(final Context c, final ImageView iv, final MangaModels.Page page,
                                 final String sourceKey, final Runnable onDone) {
        if (iv == null || page == null || page.url == null || page.url.isEmpty()) {
            if (onDone != null) onDone.run();
            return;
        }
        final RequestOptions opt = new RequestOptions()
                .fitCenter()
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .placeholder(new ColorDrawable(0xFF1C2230))
                .error(new ColorDrawable(0xFF3A2024));
        Glide.with(c).load(glideUrl(page)).apply(opt)
                .listener(new com.bumptech.glide.request.RequestListener<android.graphics.drawable.Drawable>() {
                    @Override
                    public boolean onResourceReady(android.graphics.drawable.Drawable r, Object model,
                                                   com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> target,
                                                   com.bumptech.glide.load.DataSource ds, boolean first) {
                        if (onDone != null) onDone.run();
                        return false;
                    }

                    @Override
                    public boolean onLoadFailed(com.bumptech.glide.load.engine.GlideException e, Object model,
                                                com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> target,
                                                boolean isFirstResource) {
                        new Thread(() -> {
                            final MangaModels.Page cfg = MangaService.get().imageConfig(sourceKey, page.url);
                            if (c instanceof android.app.Activity) {
                                ((android.app.Activity) c).runOnUiThread(() -> retry(c, iv, cfg, opt, onDone));
                            }
                        }).start();
                        return true;
                    }
                }).into(iv);
    }

    private static void retry(Context c, ImageView iv, MangaModels.Page cfg,
                              RequestOptions opt, Runnable onDone) {
        Glide.with(c).load(glideUrl(cfg)).apply(opt)
                .listener(new com.bumptech.glide.request.RequestListener<android.graphics.drawable.Drawable>() {
                    @Override
                    public boolean onResourceReady(android.graphics.drawable.Drawable r, Object model,
                                                   com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> target,
                                                   com.bumptech.glide.load.DataSource ds, boolean first) {
                        if (onDone != null) onDone.run();
                        return false;
                    }
                    @Override
                    public boolean onLoadFailed(com.bumptech.glide.load.engine.GlideException e, Object model,
                                                com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> target,
                                                boolean isFirstResource) {
                        iv.setImageDrawable(new ColorDrawable(0xFF3A2024));
                        if (onDone != null) onDone.run();
                        return true;
                    }
                }).into(iv);
    }

    public static void preload(Context c, MangaModels.Page page) {
        if (c == null || page == null || page.url == null || page.url.isEmpty()) return;
        Glide.with(c).load(glideUrl(page))
                .diskCacheStrategy(DiskCacheStrategy.ALL).preload();
    }
}
