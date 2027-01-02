package com.github.tvbox.osc.manga;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;

import java.util.ArrayList;
import java.util.List;

/** 电视端漫画主页：探索 / 搜索 / 收藏 / 源管理 / 免责声明，遥控器焦点导航 */
public final class MangaActivity extends Activity {
    private static final int TAB_EXPLORE = 0, TAB_SEARCH = 1, TAB_FAVORITE = 2, TAB_SOURCE = 3, TAB_DISCLAIMER = 4;
    private final String[] TABS = {"探索", "搜索", "收藏", "源管理", "免责声明"};
    private final String[] DISCLAIMER = {
        "漫画模块免责声明",
        "",
        "1. 本模块仅作为个人本地阅读工具，通过加载用户配置的公开漫画插件索引获取内容，不存储、不分发、不传播任何漫画资源文件。",
        "2. 漫画版权归原作者及版权方所有，请在所在地区法律允许范围内使用，支持正版。",
        "3. 插件为第三方远程可执行 JS 脚本，本应用仅对官方 venera-configs 索引及用户显式导入的源执行；桥接层不暴露文件、进程或系统权限，网络请求限于 http/https。",
        "4. 已按安全策略硬过滤成人向源，且不提供开启开关。",
        "5. 源站可用性、内容准确性与网络链路质量由第三方提供，本应用不做保证。",
    };

    private int tab = TAB_EXPLORE;
    private String sourceKey;
    private String keyword = "";
    private List<MangaModels.ExploreSection> sections = new ArrayList<>();
    private int sectionIndex = 0;
    private List<MangaModels.Comic> comics = new ArrayList<>();
    private boolean busy;

    private TextView statusText, sourceButton;
    private LinearLayout tabBar, sectionBar, statusBar;
    private ScrollView sourcePanel, disclaimerPanel;
    private GridView grid;
    private ComicAdapter adapter;
    private TextView[] tabViews;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MangaStore.init(getApplicationContext());
        sourceKey = MangaStore.get().getPreferredSource();
        buildUI();
        if (getIntent().getBooleanExtra("verify", false)) {
            new Thread(() -> MangaVerify.run(this)).start();
            return;
        }
        switchTab(TAB_EXPLORE);
    }

    @Override protected void onResume() {
        super.onResume();
        if (tab == TAB_FAVORITE) showFavorites();
    }

    private void buildUI() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(MangaUI.BG);
        setContentView(root);

        // 顶栏
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(MangaUI.PANEL);
        top.setPadding(MangaUI.dp(this, 24), MangaUI.dp(this, 10), MangaUI.dp(this, 24), MangaUI.dp(this, 10));
        root.addView(top, new LinearLayout.LayoutParams(-1, MangaUI.dp(this, 58)));

        TextView title = MangaUI.label(this, "漫画", 22, MangaUI.TEXT);
        top.addView(title);
        sourceButton = MangaUI.button(this, "漫画源", 180, 38);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
        slp.leftMargin = MangaUI.dp(this, 28);
        sourceButton.setLayoutParams(slp);
        sourceButton.setOnClickListener(v -> showSourcePicker());
        top.addView(sourceButton);

        TextView hint = MangaUI.label(this, "遥控器：方向键移动 · OK 确认 · 返回键退出", 13, MangaUI.SUB);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2, 1);
        hp.gravity = Gravity.RIGHT;
        hint.setLayoutParams(hp);
        top.addView(hint);

        // 子标签栏
        tabBar = new LinearLayout(this);
        tabBar.setGravity(Gravity.CENTER_VERTICAL);
        tabBar.setBackgroundColor(MangaUI.BG);
        tabBar.setPadding(MangaUI.dp(this, 24), MangaUI.dp(this, 8), MangaUI.dp(this, 24), MangaUI.dp(this, 8));
        root.addView(tabBar, new LinearLayout.LayoutParams(-1, MangaUI.dp(this, 52)));

        tabViews = new TextView[TABS.length];
        for (int i = 0; i < TABS.length; i++) {
            final int idx = i;
            TextView b = MangaUI.button(this, TABS[i], 112, 36);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
            p.rightMargin = MangaUI.dp(this, 10);
            b.setLayoutParams(p);
            b.setOnClickListener(v -> switchTab(idx));
            tabViews[i] = b;
            tabBar.addView(b);
        }

        // 分区栏
        sectionBar = new LinearLayout(this);
        sectionBar.setPadding(MangaUI.dp(this, 24), 0, MangaUI.dp(this, 24), MangaUI.dp(this, 6));
        root.addView(sectionBar, new LinearLayout.LayoutParams(-1, MangaUI.dp(this, 44)));

        // 状态条（加载 / 错误 / 重试）
        statusBar = new LinearLayout(this);
        statusBar.setGravity(Gravity.CENTER_VERTICAL);
        statusBar.setPadding(MangaUI.dp(this, 24), MangaUI.dp(this, 4), MangaUI.dp(this, 24), MangaUI.dp(this, 4));
        statusBar.setVisibility(View.GONE);
        statusText = MangaUI.label(this, "", 14, MangaUI.SUB);
        statusBar.addView(statusText);
        root.addView(statusBar, new LinearLayout.LayoutParams(-1, MangaUI.dp(this, 36)));

        // 内容区
        FrameLayout content = new FrameLayout(this);
        content.setBackgroundColor(MangaUI.BG);
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));

        grid = new GridView(this);
        grid.setNumColumns(6);
        grid.setHorizontalSpacing(MangaUI.dp(this, 14));
        grid.setVerticalSpacing(MangaUI.dp(this, 14));
        grid.setPadding(MangaUI.dp(this, 24), MangaUI.dp(this, 8), MangaUI.dp(this, 24), MangaUI.dp(this, 24));
        grid.setGravity(Gravity.CENTER_HORIZONTAL);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        adapter = new ComicAdapter();
        grid.setAdapter(adapter);
        // 不依赖 GridView 的 onItemClickListener：实测部分 TV ROM 上触摸/焦点均不触发，
        // 改为卡片自带点击监听（getView 里挂），遥控器 OK 与触摸都走同一条路。
        // grid.setOnItemClickListener 保留给可能存在的旧路径。
        content.addView(grid, new FrameLayout.LayoutParams(-1, -1));

        sourcePanel = new ScrollView(this);
        sourcePanel.setBackgroundColor(MangaUI.BG);
        sourcePanel.setVisibility(View.GONE);
        content.addView(sourcePanel, new FrameLayout.LayoutParams(-1, -1));

        disclaimerPanel = new ScrollView(this);
        disclaimerPanel.setBackgroundColor(MangaUI.BG);
        disclaimerPanel.setVisibility(View.GONE);
        LinearLayout dBox = new LinearLayout(this);
        dBox.setOrientation(LinearLayout.VERTICAL);
        dBox.setPadding(MangaUI.dp(this, 40), MangaUI.dp(this, 30), MangaUI.dp(this, 40), MangaUI.dp(this, 30));
        for (int i = 0; i < DISCLAIMER.length; i++) {
            TextView t = MangaUI.label(this, DISCLAIMER[i], i == 0 ? 22 : 16, i == 0 ? MangaUI.TEXT : MangaUI.SUB);
            t.setLineSpacing(MangaUI.dp(this, 6), 1.2f);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.bottomMargin = MangaUI.dp(this, i == 0 ? 20 : 10);
            dBox.addView(t, p);
        }
        disclaimerPanel.addView(dBox);
        content.addView(disclaimerPanel, new FrameLayout.LayoutParams(-1, -1));
    }

    private void switchTab(int t) {
        tab = t;
        for (int i = 0; i < tabViews.length; i++) {
            tabViews[i].setTextColor(i == tab ? MangaUI.TEXT : MangaUI.SUB);
        }
        boolean isExplore = tab == TAB_EXPLORE;
        boolean isGrid = tab == TAB_EXPLORE || tab == TAB_SEARCH || tab == TAB_FAVORITE;
        sectionBar.setVisibility(isExplore ? View.VISIBLE : View.GONE);
        grid.setVisibility(isGrid ? View.VISIBLE : View.GONE);
        sourcePanel.setVisibility(tab == TAB_SOURCE ? View.VISIBLE : View.GONE);
        disclaimerPanel.setVisibility(tab == TAB_DISCLAIMER ? View.VISIBLE : View.GONE);
        setStatus("", false);

        if (tab == TAB_EXPLORE) loadExplore();
        else if (tab == TAB_SEARCH) showSearchPrompt();
        else if (tab == TAB_FAVORITE) showFavorites();
        else if (tab == TAB_SOURCE) showSourcePanel();
        if (isGrid) grid.requestFocus();
    }

    private void setStatus(final String text, final boolean error) {
        runOnUiThread(() -> {
            statusText.setText(text);
            statusText.setTextColor(error ? MangaUI.WARN : MangaUI.SUB);
            statusBar.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
        });
    }

    private void runBg(final String loadingText, final Runnable work, final Runnable done) {
        if (busy) return;
        busy = true;
        setStatus(loadingText, false);
        new Thread(() -> {
            try { work.run(); }
            finally {
                runOnUiThread(() -> {
                    busy = false;
                    if (done != null) done.run();
                });
            }
        }).start();
    }

    // ------------------------------------------------------------------
    // 探索
    // ------------------------------------------------------------------

    private void loadExplore() {
        final String preferred = sourceKey;
        runBg("正在探索漫画源 " + preferred + "…", () -> {
            MangaService.FallbackResult<List<MangaModels.ExploreSection>> r =
                    MangaService.get().exploreSectionsWithFallback(preferred, 3);
            sections = r.data == null ? new ArrayList<>() : r.data;
            sectionIndex = 0;
            if (!sections.isEmpty() && !r.usedKey.equals(sourceKey)) {
                sourceKey = r.usedKey;
                MangaStore.get().setPreferredSource(sourceKey);
            }
            final String failMsg = r.failures.isEmpty() ? "" : " · 已切源: " + MangaUI.join(r.failures, " / ");
            StringBuilder dbg = new StringBuilder();
            for (MangaModels.ExploreSection sec : sections)
                dbg.append("[").append(sec.title).append(":").append(sec.comics == null ? -1 : sec.comics.size()).append("]");
            android.util.Log.d("MangaExplore", "loadExplore done source=" + sourceKey
                    + " sections=" + sections.size() + " " + dbg + " failures=" + r.failures);
            runOnUiThread(() -> {
                updateSourceLabel();
                renderSectionBar();
                applyCurrentSection();
                if (sections.isEmpty()) setStatus("探索失败" + failMsg, true);
                else if (!r.failures.isEmpty()) setStatus("自动切换到 " + sourceKey + failMsg, true);
                else if (!sections.isEmpty() && sections.get(0).comics != null && sections.get(0).comics.isEmpty())
                    setStatus("当前分区无结果，试试切换漫画源", true);
                else setStatus("", false);
            });
        }, null);
    }

    private void renderSectionBar() {
        sectionBar.removeAllViews();
        for (int i = 0; i < sections.size(); i++) {
            final int idx = i;
            TextView b = MangaUI.button(this, sections.get(i).title, 132, 30);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
            p.rightMargin = MangaUI.dp(this, 8);
            b.setLayoutParams(p);
            b.setTextColor(i == sectionIndex ? MangaUI.TEXT : MangaUI.SUB);
            b.setOnClickListener(v -> { sectionIndex = idx; renderSectionBar(); applyCurrentSection(); });
            sectionBar.addView(b);
        }
    }

    private void applyCurrentSection() {
        if (sections.isEmpty()) { comics = new ArrayList<>(); adapter.notifyDataSetChanged(); return; }
        int i = Math.min(sectionIndex, sections.size() - 1);
        sectionIndex = i;
        comics = sections.get(i).comics;
        adapter.notifyDataSetChanged();
        grid.post(() -> {
            if (!isFinishing() && grid.getChildCount() > 0 && grid.findFocus() == null)
                grid.getChildAt(0).requestFocus();
        });
        renderSectionBar();
        if (tab == TAB_EXPLORE && comics.isEmpty()) setStatus("当前分区无结果，试试切换漫画源", true);
    }

    // ------------------------------------------------------------------
    // 搜索
    // ------------------------------------------------------------------

    private void showSearchPrompt() {
        final EditText input = new EditText(MangaUI.themed(this));
        input.setText(keyword);
        input.setHint("输入漫画名（遥控器/鼠标输入）");
        input.setTextColor(MangaUI.TEXT);
        input.setHintTextColor(MangaUI.SUB);
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("搜索漫画 · 当前源 " + sourceKey)
                .setView(input)
                .setPositiveButton("搜索", (d, w) -> {
                    keyword = input.getText().toString().trim();
                    if (!keyword.isEmpty()) doSearch();
                    else showFavorites();
                })
                .setNegativeButton("取消", (d, w) -> switchTab(TAB_EXPLORE))
                .show();
    }

    private void doSearch() {
        final String kw = keyword;
        final String preferred = sourceKey;
        comics = new ArrayList<>();
        adapter.notifyDataSetChanged();
        runBg("正在搜索「" + kw + "」…", () -> {
            MangaService.FallbackResult<Object[]> r = MangaService.get().searchWithFallback(preferred, kw, 3);
            List<MangaModels.Comic> list = (List<MangaModels.Comic>) r.data[0];
            comics = list;
            if (!r.usedKey.equals(sourceKey)) { sourceKey = r.usedKey; MangaStore.get().setPreferredSource(sourceKey); }
            String failMsg = r.failures.isEmpty() ? "" : " · " + MangaUI.join(r.failures, " / ");
            runOnUiThread(() -> {
                updateSourceLabel();
                adapter.notifyDataSetChanged();
                if (list.isEmpty()) setStatus("搜索无结果" + failMsg, true);
                else if (!r.failures.isEmpty()) setStatus("已自动切源到 " + sourceKey + failMsg, true);
                else setStatus("找到 " + list.size() + " 部漫画", false);
            });
        }, null);
    }

    private void showFavorites() {
        comics = MangaStore.get().getFavorites();
        adapter.notifyDataSetChanged();
        setStatus(comics.isEmpty() ? "还没有收藏，在漫画详情页按「收藏」即可加入" : "", false);
    }

    // ------------------------------------------------------------------
    // 源选择与源管理
    // ------------------------------------------------------------------

    private void updateSourceLabel() {
        String name = sourceKey;
        for (MangaModels.SourceEntry e : MangaSourceIndex.allEntries(false)) {
            if (e.key.equals(sourceKey)) { name = e.name + " (" + e.key + ")"; break; }
        }
        sourceButton.setText(name);
    }

    private void showSourcePicker() {
        List<MangaModels.SourceEntry> list = MangaSourceIndex.enabledEntries(false);
        String[] names = new String[list.size()];
        int checked = 0;
        for (int i = 0; i < list.size(); i++) {
            names[i] = list.get(i).name + " · " + list.get(i).key;
            if (list.get(i).key.equals(sourceKey)) checked = i;
        }
        new AlertDialog.Builder(this).setTitle("选择漫画源")
                .setSingleChoiceItems(names, checked, (d, which) -> {
                    sourceKey = list.get(which).key;
                    MangaStore.get().setPreferredSource(sourceKey);
                    updateSourceLabel();
                    d.dismiss();
                    if (tab == TAB_EXPLORE) loadExplore();
                    else if (tab == TAB_SEARCH && !keyword.isEmpty()) doSearch();
                }).setNegativeButton("取消", null).show();
    }

    private void showSourcePanel() {
        sourcePanel.removeAllViews();
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(MangaUI.dp(this, 24), MangaUI.dp(this, 8), MangaUI.dp(this, 24), MangaUI.dp(this, 24));

        TextView bar = MangaUI.label(this, "漫画源管理：OK 启停 · 长按条目导入自定义源 / 刷新索引", 15, MangaUI.SUB);
        bar.setPadding(0, 0, 0, MangaUI.dp(this, 12));
        list.addView(bar);

        final List<MangaModels.SourceEntry> items = MangaSourceIndex.allItems();
        for (MangaModels.SourceEntry e : items) {
            String text = (e.enabled ? "✅ " : "⬜ ") + e.name + "  [" + e.key + " · v" + e.version + "]"
                    + (e.custom ? "  ★自定义" : "");
            TextView row = MangaUI.button(this, text, 900, 42);
            row.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
            row.setPadding(MangaUI.dp(this, 16), 0, MangaUI.dp(this, 16), 0);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.bottomMargin = MangaUI.dp(this, 6);
            row.setLayoutParams(p);
            final MangaModels.SourceEntry entry = e;
            row.setOnClickListener(v -> {
                MangaStore.get().setSourceEnabled(entry.key, !entry.enabled);
                MangaService.get().resetRuntime(entry.key);
                showSourcePanel();
                if (entry.key.equals(sourceKey)) updateSourceLabel();
            });
            row.setOnLongClickListener(v -> { showSourceActions(entry); return true; });
            list.addView(row);
        }
        sourcePanel.addView(list);
    }

    private void showSourceActions(final MangaModels.SourceEntry e) {
        List<String> actions = new ArrayList<>();
        actions.add("导入自定义源（插件 URL 或 JS）");
        actions.add("刷新官方源索引");
        if (e.custom) actions.add("删除自定义源：" + e.name);
        new AlertDialog.Builder(this).setTitle("源管理操作")
                .setItems(actions.toArray(new String[0]), (d, which) -> {
                    if (which == 0) promptImport();
                    else if (which == 1) refreshIndex();
                    else removeCustom(e.key);
                }).show();
    }

    private void promptImport() {
        final EditText input = new EditText(MangaUI.themed(this));
        input.setHint("粘贴插件 URL（https://.../xxx.js）或完整插件 JS");
        input.setTextColor(MangaUI.TEXT);
        input.setHintTextColor(MangaUI.SUB);
        new AlertDialog.Builder(this).setTitle("导入自定义漫画源")
                .setView(input)
                .setPositiveButton("导入", (d, w) -> {
                    final String text = input.getText().toString().trim();
                    runBg("正在校验并导入插件…", () -> {
                        try {
                            MangaModels.SourceEntry e = MangaSourceIndex.importCustomSource(text);
                            runOnUiThread(() -> {
                                MangaUI.toast(this, "已导入 " + e.name);
                                showSourcePanel();
                            });
                        } catch (Exception ex) {
                            runOnUiThread(() -> MangaUI.toast(this, "导入失败: " + ex.getMessage()));
                        }
                    }, null);
                }).setNegativeButton("取消", null).show();
    }

    private void refreshIndex() {
        runBg("正在刷新官方源索引…", () -> {
            MangaSourceIndex.entries(true);
            runOnUiThread(() -> { showSourcePanel(); MangaUI.toast(this, "索引已刷新"); });
        }, null);
    }

    private void removeCustom(final String key) {
        MangaSourceIndex.removeCustomSource(key);
        MangaService.get().resetRuntime(key);
        showSourcePanel();
    }

    private void openComic(int pos) {
        if (pos < 0 || pos >= comics.size()) return;
        MangaModels.Comic c = comics.get(pos);
        if (c == null) return;
        Intent i = new Intent(this, MangaDetailActivity.class);
        i.putExtra("sourceKey", c.sourceKey);
        i.putExtra("comicId", c.id);
        i.putExtra("title", c.displayTitle());
        i.putExtra("cover", c.cover);
        i.putExtra("description", c.description);
        startActivity(i);
    }

    // ------------------------------------------------------------------
    // 漫画卡片 Adapter
    // ------------------------------------------------------------------

    private final class ComicAdapter extends BaseAdapter {
        @Override public int getCount() { return comics.size(); }
        @Override public MangaModels.Comic getItem(int pos) { return comics.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override public View getView(int pos, View reuse, ViewGroup parent) {
            LinearLayout card = reuse instanceof LinearLayout ? (LinearLayout) reuse : new LinearLayout(MangaActivity.this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            card.setBackground(MangaUI.focusBg(MangaActivity.this, MangaUI.PANEL, 8));
            card.setPadding(MangaUI.dp(MangaActivity.this, 8), MangaUI.dp(MangaActivity.this, 8),
                    MangaUI.dp(MangaActivity.this, 8), MangaUI.dp(MangaActivity.this, 8));
            card.setFocusable(true);

            ImageView cover = null;
            TextView name;
            if (card.getChildCount() < 2) {
                card.removeAllViews();
                cover = new ImageView(MangaActivity.this);
                cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
                cover.setAdjustViewBounds(false);
                card.addView(cover, new LinearLayout.LayoutParams(MangaUI.dp(MangaActivity.this, 160),
                        MangaUI.dp(MangaActivity.this, 220)));
                name = MangaUI.label(MangaActivity.this, "", 14, MangaUI.TEXT);
                name.setGravity(Gravity.CENTER);
                name.setMaxLines(2);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2);
                np.topMargin = MangaUI.dp(MangaActivity.this, 6);
                card.addView(name, np);
            } else {
                cover = (ImageView) card.getChildAt(0);
                name = (TextView) card.getChildAt(1);
            }
            MangaModels.Comic c = getItem(pos);
            card.setTag(pos);
            card.setOnClickListener(v -> openComic((Integer) v.getTag()));
            name.setText(c.displayTitle());
            if (cover != null && !TextUtils.isEmpty(c.cover)) {
                Glide.with(MangaActivity.this).load(c.cover)
                        .apply(new RequestOptions().fitCenter()
                                .placeholder(new android.graphics.drawable.ColorDrawable(0xFF1C2230))
                                .error(new android.graphics.drawable.ColorDrawable(0xFF3A2024)))
                        .into(cover);
            }
            return card;
        }
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && tab != TAB_EXPLORE) {
            switchTab(TAB_EXPLORE);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
