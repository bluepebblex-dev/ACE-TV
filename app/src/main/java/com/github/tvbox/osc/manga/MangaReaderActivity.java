package com.github.tvbox.osc.manga;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 电视端漫画阅读器：单页 / 双页 / 长条三模式 + 遥控器导航 + 三区点击翻页 */
public final class MangaReaderActivity extends Activity {
    private static final int MODE_SINGLE = 0, MODE_DOUBLE = 1, MODE_SCROLL = 2;

    private String sourceKey, comicId, comicTitle, epId, chapterTitle;
    private List<MangaModels.Chapter> chapters = new ArrayList<>();
    private int chapterPos = -1;
    private List<MangaModels.Page> pages = new ArrayList<>();
    private int pageIndex = 0;
    private int mode;
    private boolean fitScreen;
    private boolean loading, chapterLoading;
    private int scrollLoaded = 0;
    private boolean scrollReady;

    private LinearLayout root, topBar, statusBar;
    private TextView titleView, pageView, modeButton, fitButton, prevEpButton, nextEpButton, statusView;
    private FrameLayout content;
    private ImageView singleImage, originImage, leftImage, rightImage;
    private LinearLayout singleLoading, leftLoading, rightLoading;
    private ScrollView singleScroll, longScroll;
    private LinearLayout longList;
    private ProgressBar bar;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MangaStore.init(getApplicationContext());
        sourceKey = getIntent().getStringExtra("sourceKey");
        comicId = getIntent().getStringExtra("comicId");
        comicTitle = getIntent().getStringExtra("comicTitle");
        epId = getIntent().getStringExtra("epId");
        chapterTitle = getIntent().getStringExtra("chapterTitle");
        String chJson = getIntent().getStringExtra("chapters");
        if (chJson != null) {
            try {
                JSONArray a = new JSONArray(chJson);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o == null) continue;
                    MangaModels.Chapter c = new MangaModels.Chapter(
                            o.optString("group"), o.optString("epId"), o.optString("title"));
                    chapters.add(c);
                    if (c.epId.equals(epId)) chapterPos = i;
                }
            } catch (Exception ignored) {}
        }
        mode = MangaStore.get().getReaderMode();
        fitScreen = MangaStore.get().getFitScreen();
        buildUI();
        loadChapter();
    }

    private void buildUI() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);

        topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(0xFF141922);
        topBar.setPadding(MangaUI.dp(this, 16), MangaUI.dp(this, 8), MangaUI.dp(this, 16), MangaUI.dp(this, 8));
        root.addView(topBar, new LinearLayout.LayoutParams(-1, MangaUI.dp(this, 56)));

        TextView back = MangaUI.button(this, "← 返回", 84, 36);
        back.setOnClickListener(v -> finish());
        topBar.addView(back);

        titleView = MangaUI.label(this, chapterTitle == null ? "" : chapterTitle, 17, MangaUI.TEXT);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2, 1);
        tp.leftMargin = MangaUI.dp(this, 14);
        titleView.setLayoutParams(tp);
        topBar.addView(titleView);

        pageView = MangaUI.label(this, "", 14, MangaUI.SUB);
        pageView.setMinWidth(MangaUI.dp(this, 100));
        pageView.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        topBar.addView(pageView);

        modeButton = MangaUI.button(this, modeName(), 88, 36);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-2, -2);
        mp.leftMargin = MangaUI.dp(this, 10);
        modeButton.setLayoutParams(mp);
        modeButton.setOnClickListener(v -> showModeDialog());
        topBar.addView(modeButton);

        fitButton = MangaUI.button(this, fitScreen ? "适应窗口" : "原图", 96, 36);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-2, -2);
        fp.leftMargin = MangaUI.dp(this, 8);
        fitButton.setLayoutParams(fp);
        fitButton.setOnClickListener(v -> {
            if (mode != MODE_SINGLE) return;
            fitScreen = !fitScreen;
            MangaStore.get().setFitScreen(fitScreen);
            fitButton.setText(fitScreen ? "适应窗口" : "原图");
            renderCurrent();
        });
        topBar.addView(fitButton);

        prevEpButton = MangaUI.button(this, "上一话", 84, 36);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-2, -2);
        pp.leftMargin = MangaUI.dp(this, 8);
        prevEpButton.setLayoutParams(pp);
        prevEpButton.setOnClickListener(v -> switchChapter(-1));
        topBar.addView(prevEpButton);

        nextEpButton = MangaUI.button(this, "下一话", 84, 36);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-2, -2);
        np.leftMargin = MangaUI.dp(this, 8);
        nextEpButton.setLayoutParams(np);
        nextEpButton.setOnClickListener(v -> switchChapter(1));
        topBar.addView(nextEpButton);

        statusBar = new LinearLayout(this);
        statusBar.setGravity(Gravity.CENTER_VERTICAL);
        statusBar.setBackgroundColor(0xFF1B212D);
        statusBar.setPadding(MangaUI.dp(this, 16), MangaUI.dp(this, 4), MangaUI.dp(this, 16), MangaUI.dp(this, 4));
        statusBar.setVisibility(View.GONE);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        bar.setIndeterminate(true);
        statusBar.addView(bar);
        statusView = MangaUI.label(this, "", 13, MangaUI.WARN);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.leftMargin = MangaUI.dp(this, 10);
        statusView.setLayoutParams(sp);
        statusBar.addView(statusView);
        root.addView(statusBar, new LinearLayout.LayoutParams(-1, MangaUI.dp(this, 32)));

        content = new FrameLayout(this);
        content.setBackgroundColor(Color.BLACK);
        content.setOnTouchListener((v, ev) -> {
            if (ev.getAction() != MotionEvent.ACTION_UP || mode == MODE_SCROLL
                    || loading || chapterLoading || pages.isEmpty()) return false;
            float ratio = ev.getX() / Math.max(1, v.getWidth());
            if (ratio < 1f / 3f) { turnPage(-1); return true; }
            if (ratio > 2f / 3f) { turnPage(1); return true; }
            return true; // 中间 1/3 忽略
        });
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));

        // 单页：适应窗口 + 原图滚动
        singleImage = new ImageView(this);
        singleImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        originImage = new ImageView(this);
        originImage.setScaleType(ImageView.ScaleType.CENTER);
        originImage.setAdjustViewBounds(true);
        singleLoading = loadingOverlay();
        FrameLayout singleFit = new FrameLayout(this);
        singleFit.addView(singleImage, new FrameLayout.LayoutParams(-1, -1));
        singleFit.addView(singleLoading, new FrameLayout.LayoutParams(-1, -1));

        singleScroll = new ScrollView(this);
        singleScroll.setBackgroundColor(Color.BLACK);
        singleScroll.addView(originImage, new ScrollView.LayoutParams(-2, -2));

        singleScroll.setVisibility(View.GONE);
        content.addView(singleFit, new FrameLayout.LayoutParams(-1, -1));
        content.addView(singleScroll, new FrameLayout.LayoutParams(-1, -1));
        singleFit.setTag("fit");

        // 双页
        LinearLayout doubleView = new LinearLayout(this);
        doubleView.setBackgroundColor(Color.BLACK);
        doubleView.setWeightSum(2);
        leftImage = new ImageView(this);
        leftImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        rightImage = new ImageView(this);
        rightImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        leftLoading = loadingOverlay();
        rightLoading = loadingOverlay();
        FrameLayout leftCell = new FrameLayout(this);
        leftCell.addView(leftImage, new FrameLayout.LayoutParams(-1, -1));
        leftCell.addView(leftLoading, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout rightCell = new FrameLayout(this);
        rightCell.addView(rightImage, new FrameLayout.LayoutParams(-1, -1));
        rightCell.addView(rightLoading, new FrameLayout.LayoutParams(-1, -1));
        doubleView.addView(leftCell, new LinearLayout.LayoutParams(0, -1, 1));
        doubleView.addView(rightCell, new LinearLayout.LayoutParams(0, -1, 1));
        doubleView.setVisibility(View.GONE);
        content.addView(doubleView, new FrameLayout.LayoutParams(-1, -1));
        doubleView.setTag("double");

        // 长条
        longScroll = new ScrollView(this);
        longScroll.setBackgroundColor(Color.BLACK);
        longList = new LinearLayout(this);
        longList.setOrientation(LinearLayout.VERTICAL);
        longScroll.addView(longList, new ScrollView.LayoutParams(-1, -2));
        longScroll.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
            if (!scrollReady || mode != MODE_SCROLL || pages.isEmpty()) return;
            scrollReady = false;
            int visible = y + longScroll.getHeight();
            int idx = Math.min(pages.size() - 1, y / Math.max(1, longScroll.getHeight()));
            pageIndex = idx;
            updatePageLabel();
            saveProgress();
            if (visible >= longList.getHeight() - MangaUI.dp(this, 200) && scrollLoaded < pages.size()) {
                appendLongPages(4);
            }
            longScroll.postDelayed(() -> scrollReady = true, 120);
        });
        longScroll.setVisibility(View.GONE);
        content.addView(longScroll, new FrameLayout.LayoutParams(-1, -1));
    }

    private LinearLayout loadingOverlay() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(0xFF121720);
        ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyle);
        pb.setIndeterminate(true);
        box.addView(pb, new LinearLayout.LayoutParams(-2, -2));
        TextView t = MangaUI.label(this, "正在加载…", 14, MangaUI.SUB);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.topMargin = MangaUI.dp(this, 10);
        box.addView(t, tp);
        box.setTag(t);
        return box;
    }

    private void setOverlay(LinearLayout box, boolean show, String text) {
        if (box == null) return;
        box.setVisibility(show ? View.VISIBLE : View.GONE);
        if (text != null) ((TextView) box.getTag()).setText(text);
    }

    private void setStatus(final String s, final boolean spin) {
        runOnUiThread(() -> {
            statusView.setText(s == null ? "" : s);
            statusBar.setVisibility(s == null || s.isEmpty() ? View.GONE : View.VISIBLE);
            bar.setVisibility(spin ? View.VISIBLE : View.GONE);
        });
    }

    private String modeName() {
        return mode == MODE_SINGLE ? "单页" : mode == MODE_DOUBLE ? "双页" : "长条";
    }

    private int pageStep() { return mode == MODE_DOUBLE ? 2 : 1; }

    private void showModeDialog() {
        String[] items = {"单页", "双页", "长条"};
        new AlertDialog.Builder(this).setTitle("阅读模式").setSingleChoiceItems(items, mode, (d, which) -> {
            mode = which;
            MangaStore.get().setReaderMode(mode);
            modeButton.setText(modeName());
            renderCurrent();
            d.dismiss();
        }).show();
    }

    // ------------------------------------------------------------------
    // 章节与页面加载
    // ------------------------------------------------------------------

    private void loadChapter() {
        chapterLoading = true;
        setStatus("正在获取章节图片…", true);
        new Thread(() -> {
            try {
                List<MangaModels.Page> ps = MangaService.get().pages(sourceKey, comicId, epId);
                runOnUiThread(() -> {
                    pages = ps;
                    chapterLoading = false;
                    JSONObject prog = MangaStore.get().getProgress(sourceKey + "|" + comicId);
                    pageIndex = 0;
                    if (prog != null && epId.equals(prog.optString("epId"))) {
                        pageIndex = Math.max(0, Math.min(pages.size() - 1, prog.optInt("pageIndex", 0)));
                    }
                    renderCurrent();
                    saveProgress();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    chapterLoading = false;
                    setStatus("章节加载失败: " + e.getMessage(), false);
                });
            }
        }).start();
    }

    private void renderCurrent() {
        if (pages.isEmpty()) {
            setStatus("暂无章节图片", false);
            return;
        }
        pageIndex = Math.max(0, Math.min(pageIndex, pages.size() - 1));
        for (int i = 0; i < content.getChildCount(); i++) {
            content.getChildAt(i).setVisibility(View.GONE);
        }
        updatePageLabel();
        updateEpButtons();
        if (mode == MODE_SCROLL) {
            longScroll.setVisibility(View.VISIBLE);
            longList.removeAllViews();
            scrollLoaded = 0;
            scrollReady = false;
            appendLongPages(Math.min(pages.size(), 4));
            longScroll.postDelayed(() -> {
                scrollReady = true;
                if (pageIndex > 0 && pageIndex < pages.size()) {
                    int target = Math.max(0, pageIndex - 1);
                    longScroll.scrollTo(0, target * longScroll.getHeight());
                }
            }, 150);
            setStatus("", false);
        } else if (mode == MODE_DOUBLE) {
            content.findViewWithTag("double").setVisibility(View.VISIBLE);
            renderDouble();
        } else {
            content.findViewWithTag("fit").setVisibility(fitScreen ? View.VISIBLE : View.GONE);
            singleScroll.setVisibility(fitScreen ? View.GONE : View.VISIBLE);
            renderSingle();
        }
    }

    private void renderSingle() {
        loading = true;
        final int idx = pageIndex;
        setOverlay(singleLoading, true, "正在加载第 " + (idx + 1) + " / " + pages.size() + " 页…");
        singleImage.setImageDrawable(null);
        originImage.setImageDrawable(null);
        if (!fitScreen) singleScroll.scrollTo(0, 0);
        final MangaModels.Page p = pages.get(idx);
        final ImageView target = fitScreen ? singleImage : originImage;
        MangaUI.loadImage(this, target, p, sourceKey, comicId, epId, () -> runOnUiThread(() -> {
            if (pageIndex != idx || mode != MODE_SINGLE) return;
            loading = false;
            setOverlay(singleLoading, false, null);
            setStatus("", false);
            if (!fitScreen && originImage.getDrawable() != null) {
                originImage.getLayoutParams().width = originImage.getDrawable().getIntrinsicWidth();
                originImage.getLayoutParams().height = originImage.getDrawable().getIntrinsicHeight();
                originImage.requestLayout();
            }
            prefetch(idx);
        }));
    }

    private void renderDouble() {
        loading = true;
        final int first = pageIndex;
        final int second = pageIndex + 1;
        setOverlay(leftLoading, true, "第 " + (first + 1) + " 页加载中…");
        leftImage.setImageDrawable(null);
        MangaUI.loadImage(this, leftImage, pages.get(first), sourceKey, comicId, epId, () -> runOnUiThread(() -> {
            if (pageIndex != first || mode != MODE_DOUBLE) return;
            setOverlay(leftLoading, false, null);
            loading = false;
            setStatus("", false);
            prefetch(first);
        }));
        if (second < pages.size()) {
            setOverlay(rightLoading, true, "第 " + (second + 1) + " 页加载中…");
            rightImage.setImageDrawable(null);
            MangaUI.loadImage(this, rightImage, pages.get(second), sourceKey, comicId, epId, () ->
                    runOnUiThread(() -> {
                        if (pageIndex != first || mode != MODE_DOUBLE) return;
                        setOverlay(rightLoading, false, null);
                        prefetch(second);
                    }));
        } else {
            rightImage.setImageDrawable(null);
            setOverlay(rightLoading, false, null);
        }
    }

    private void appendLongPages(int count) {
        final int start = scrollLoaded;
        final int end = Math.min(pages.size(), start + count);
        if (start >= end) return;
        scrollLoaded = end;
        for (int i = start; i < end; i++) {
            final int idx = i;
            final ImageView iv = new ImageView(this);
            iv.setAdjustViewBounds(true);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = MangaUI.dp(this, 6);
            longList.addView(iv, lp);
            final LinearLayout ov = loadingOverlay();
            setOverlay(ov, true, "第 " + (idx + 1) + " 张图加载中…");
            longList.addView(ov, new LinearLayout.LayoutParams(-1, MangaUI.dp(this, 320)));
            MangaUI.loadImage(this, iv, pages.get(idx), sourceKey, comicId, epId, () ->
                    runOnUiThread(() -> setOverlay(ov, false, null)));
        }
    }

    private void prefetch(int idx) {
        for (int d : new int[]{-pageStep(), pageStep()}) {
            int n = idx + d;
            if (n >= 0 && n < pages.size()) MangaUI.preload(this, pages.get(n));
        }
    }

    private void turnPage(int delta) {
        if (pages.isEmpty() || chapterLoading) return;
        int next = pageIndex + delta * pageStep();
        if (next < 0 || next >= pages.size()) {
            if (delta < 0) switchChapter(-1);
            else switchChapter(1);
            return;
        }
        pageIndex = next;
        renderCurrent();
        saveProgress();
    }

    private void switchChapter(int delta) {
        if (chapterPos < 0 || chapters.isEmpty()) return;
        int next = chapterPos + delta;
        if (next < 0 || next >= chapters.size()) return;
        chapterPos = next;
        MangaModels.Chapter c = chapters.get(next);
        epId = c.epId;
        chapterTitle = c.display();
        titleView.setText(chapterTitle);
        pageIndex = 0;
        loadChapter();
    }

    private void updatePageLabel() {
        if (pages.isEmpty()) { pageView.setText(""); return; }
        int shown = Math.min(pageIndex + pageStep(), pages.size());
        pageView.setText((pageIndex + 1) + " / " + pages.size()
                + (mode == MODE_DOUBLE && shown > pageIndex + 1 ? " (" + shown + ")" : ""));
    }

    private void updateEpButtons() {
        prevEpButton.setEnabled(chapterPos > 0);
        nextEpButton.setEnabled(chapterPos >= 0 && chapterPos < chapters.size() - 1);
    }

    private void saveProgress() {
        if (pages.isEmpty()) return;
        MangaStore.get().setProgress(sourceKey + "|" + comicId, epId, pageIndex, pages.size(), modeName());
    }

    @Override protected void onPause() { super.onPause(); saveProgress(); }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) { saveProgress(); finish(); return true; }
        if (keyCode == KeyEvent.KEYCODE_MENU) { showModeDialog(); return true; }
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (mode == MODE_SCROLL) return false;
            turnPage(-1); return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (mode == MODE_SCROLL) return false;
            turnPage(1); return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP && mode == MODE_SCROLL) {
            longScroll.scrollBy(0, -MangaUI.dp(this, 180)); return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && mode == MODE_SCROLL) {
            longScroll.scrollBy(0, MangaUI.dp(this, 180)); return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            topBar.setVisibility(topBar.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
