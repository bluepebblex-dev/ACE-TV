package com.github.tvbox.osc.manga;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 漫画详情与章节列表：分组自然序、倒序开关、收藏、继续阅读 */
public final class MangaDetailActivity extends Activity {
    private String sourceKey, comicId, title, cover, description;
    private MangaModels.Details details;
    private List<String> groups = new ArrayList<>();
    private List<MangaModels.Chapter> shown = new ArrayList<>();
    private int groupIndex = 0;
    private boolean reverse;
    private MangaModels.Comic comicStub;

    private TextView titleView, favButton, reverseButton, progressButton, statusView;
    private LinearLayout groupBar, statusBar;
    private GridView grid;
    private ChapterAdapter adapter;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MangaStore.init(getApplicationContext());
        sourceKey = getIntent().getStringExtra("sourceKey");
        comicId = getIntent().getStringExtra("comicId");
        title = getIntent().getStringExtra("title");
        cover = getIntent().getStringExtra("cover");
        description = getIntent().getStringExtra("description");
        reverse = MangaStore.get().getReverseOrder();
        buildUI();
        loadDetail();
    }

    private void buildUI() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(MangaUI.BG);
        setContentView(root);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(MangaUI.PANEL);
        top.setPadding(MangaUI.dp(this, 24), MangaUI.dp(this, 10), MangaUI.dp(this, 24), MangaUI.dp(this, 10));
        root.addView(top, new LinearLayout.LayoutParams(-1, MangaUI.dp(this, 58)));

        TextView back = MangaUI.button(this, "← 返回", 96, 38);
        back.setOnClickListener(v -> finish());
        top.addView(back);

        titleView = MangaUI.label(this, title == null ? "" : title, 20, MangaUI.TEXT);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2, 1);
        tp.leftMargin = MangaUI.dp(this, 20);
        titleView.setLayoutParams(tp);
        top.addView(titleView);

        favButton = MangaUI.button(this, "☆ 收藏", 100, 38);
        favButton.setOnClickListener(v -> toggleFavorite());
        top.addView(favButton);
        reverseButton = MangaUI.button(this, reverse ? "倒序 ✓" : "正序", 100, 38);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-2, -2);
        rp.leftMargin = MangaUI.dp(this, 10);
        reverseButton.setLayoutParams(rp);
        reverseButton.setOnClickListener(v -> {
            reverse = !reverse;
            MangaStore.get().setReverseOrder(reverse);
            reverseButton.setText(reverse ? "倒序 ✓" : "正序");
            buildChapterList();
        });
        top.addView(reverseButton);

        progressButton = MangaUI.button(this, "继续阅读", 130, 38);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-2, -2);
        pp.leftMargin = MangaUI.dp(this, 10);
        progressButton.setLayoutParams(pp);
        progressButton.setVisibility(View.GONE);
        progressButton.setOnClickListener(v -> openContinue());
        top.addView(progressButton);

        TextView desc = MangaUI.label(this, "", 14, MangaUI.SUB);
        desc.setMaxLines(2);
        desc.setEllipsize(TextUtils.TruncateAt.END);
        desc.setPadding(MangaUI.dp(this, 24), MangaUI.dp(this, 10), MangaUI.dp(this, 24), MangaUI.dp(this, 6));
        root.addView(desc, new LinearLayout.LayoutParams(-1, MangaUI.dp(this, 56)));
        desc.setText(description == null ? "" : description);

        groupBar = new LinearLayout(this);
        groupBar.setPadding(MangaUI.dp(this, 24), 0, MangaUI.dp(this, 24), MangaUI.dp(this, 6));
        root.addView(groupBar, new LinearLayout.LayoutParams(-1, MangaUI.dp(this, 44)));

        statusBar = new LinearLayout(this);
        statusBar.setPadding(MangaUI.dp(this, 24), 0, MangaUI.dp(this, 24), 0);
        statusBar.setVisibility(View.GONE);
        statusView = MangaUI.label(this, "", 14, MangaUI.WARN);
        statusBar.addView(statusView);
        root.addView(statusBar, new LinearLayout.LayoutParams(-1, MangaUI.dp(this, 30)));

        grid = new GridView(this);
        grid.setNumColumns(6);
        grid.setHorizontalSpacing(MangaUI.dp(this, 12));
        grid.setVerticalSpacing(MangaUI.dp(this, 12));
        grid.setPadding(MangaUI.dp(this, 24), MangaUI.dp(this, 6), MangaUI.dp(this, 24), MangaUI.dp(this, 24));
        grid.setGravity(Gravity.CENTER_HORIZONTAL);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        adapter = new ChapterAdapter();
        grid.setAdapter(adapter);
        // 同漫画首页：章节按钮直接挂 click，不依赖 GridView onItemClick
        root.addView(grid, new LinearLayout.LayoutParams(-1, -1));
    }

    private void setStatus(final String s) {
        runOnUiThread(() -> {
            statusView.setText(s);
            statusBar.setVisibility(TextUtils.isEmpty(s) ? View.GONE : View.VISIBLE);
        });
    }

    private void loadDetail() {
        setStatus("正在加载漫画详情与章节…");
        new Thread(() -> {
            try {
                android.util.Log.d("MangaDetail", "loadDetail start " + sourceKey + " / " + comicId);
                details = MangaService.get().detail(sourceKey, comicId);
                android.util.Log.d("MangaDetail", "loadDetail ok title=" + details.title + " chapters=" + details.chapters.size());
                runOnUiThread(() -> {
                    if (!TextUtils.isEmpty(details.title)) titleView.setText(details.title);
                    comicStub = new MangaModels.Comic();
                    comicStub.id = details.id;
                    comicStub.sourceKey = sourceKey;
                    comicStub.title = details.title;
                    comicStub.subtitle = details.subtitle;
                    comicStub.cover = TextUtils.isEmpty(details.cover) ? cover : details.cover;
                    comicStub.description = details.description;
                    refreshFav();
                    buildChapterList();
                    setupContinue();
                    setStatus(details.chapters.isEmpty() ? "该源没有返回章节" : "");
                    grid.requestFocus();
                });
            } catch (Exception e) {
                android.util.Log.w("MangaDetail", "loadDetail FAILED", e);
                runOnUiThread(() -> setStatus("详情加载失败: " + e.getMessage()));
            }
        }).start();
    }

    private void refreshFav() {
        boolean fav = comicStub != null && MangaStore.get().isFavorite(comicStub.key());
        favButton.setText(fav ? "★ 已收藏" : "☆ 收藏");
    }

    private void toggleFavorite() {
        if (comicStub == null) return;
        boolean fav = !MangaStore.get().isFavorite(comicStub.key());
        MangaStore.get().setFavorite(comicStub, fav);
        refreshFav();
    }

    private void buildChapterList() {
        if (details == null) return;
        groups = MangaModels.sortedChapterGroups(details.chapters);
        if (reverse) Collections.reverse(groups);
        groupIndex = 0;
        renderGroupBar();
        applyGroup();
    }

    private void renderGroupBar() {
        groupBar.removeAllViews();
        for (int i = 0; i < groups.size(); i++) {
            final int idx = i;
            String label = groups.get(i).isEmpty() ? "正文" : groups.get(i);
            TextView b = MangaUI.button(this, label, 160, 30);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
            p.rightMargin = MangaUI.dp(this, 8);
            b.setLayoutParams(p);
            b.setTextColor(idx == groupIndex ? MangaUI.TEXT : MangaUI.SUB);
            b.setOnClickListener(v -> { groupIndex = idx; renderGroupBar(); applyGroup(); });
            groupBar.addView(b);
        }
    }

    private void applyGroup() {
        if (groups.isEmpty()) { shown = new ArrayList<>(); adapter.notifyDataSetChanged(); return; }
        String g = groups.get(Math.min(groupIndex, groups.size() - 1));
        shown = new ArrayList<>();
        for (MangaModels.Chapter c : details.chapters) if (c.group.equals(g)) shown.add(c);
        if (reverse) Collections.reverse(shown);
        adapter.notifyDataSetChanged();
        grid.post(() -> {
            if (!isFinishing() && grid.getChildCount() > 0 && grid.findFocus() == null)
                grid.getChildAt(0).requestFocus();
        });
    }

    private void setupContinue() {
        JSONObject p = MangaStore.get().getProgress(sourceKey + "|" + comicId);
        if (p == null) return;
        String epId = p.optString("epId", "");
        if (epId.isEmpty() || details == null) return;
        for (MangaModels.Chapter c : details.chapters) {
            if (c.epId.equals(epId)) {
                progressButton.setText("继续: " + c.display());
                progressButton.setVisibility(View.VISIBLE);
                return;
            }
        }
    }

    private void openContinue() {
        JSONObject p = MangaStore.get().getProgress(sourceKey + "|" + comicId);
        if (p == null || details == null) return;
        String epId = p.optString("epId", "");
        for (MangaModels.Chapter c : details.chapters) {
            if (c.epId.equals(epId)) { openChapter(c); return; }
        }
    }

    private void openChapter(MangaModels.Chapter c) {
        if (c == null || details == null) return;
        JSONArray arr = new JSONArray();
        for (MangaModels.Chapter x : details.chapters) {
            try {
                JSONObject o = new JSONObject();
                o.put("group", x.group); o.put("epId", x.epId); o.put("title", x.title);
                arr.put(o);
            } catch (Exception ignored) {}
        }
        Intent i = new Intent(this, MangaReaderActivity.class);
        i.putExtra("sourceKey", sourceKey);
        i.putExtra("comicId", details.id);
        i.putExtra("comicTitle", details.title);
        i.putExtra("epId", c.epId);
        i.putExtra("chapterTitle", c.display());
        i.putExtra("chapters", arr.toString());
        startActivity(i);
    }

    private final class ChapterAdapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int pos) { return shown.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override public View getView(int pos, View reuse, ViewGroup parent) {
            TextView v = reuse instanceof TextView ? (TextView) reuse
                    : MangaUI.button(MangaDetailActivity.this, "", 220, 44);
            MangaModels.Chapter c = shown.get(pos);
            v.setText(c.display());
            v.setGravity(Gravity.CENTER);
            v.setTag(pos);
            v.setOnClickListener(vv -> {
                int p = (Integer) vv.getTag();
                if (p >= 0 && p < shown.size()) openChapter(shown.get(p));
            });
            return v;
        }
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) { finish(); return true; }
        return super.onKeyDown(keyCode, event);
    }
}
