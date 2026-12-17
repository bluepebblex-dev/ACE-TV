package com.github.tvbox.osc.ui.activity;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.cache.SourceState;
import com.github.tvbox.osc.ui.dialog.TipDialog;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.SourceCheckService;
import com.github.tvbox.osc.util.SourceFailover;
import com.github.tvbox.osc.util.SourceStateStore;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 一键验源结果页（2026-12-17）。
 *
 * 快扫全部源 ac=list，逐条刷新（状态色 / 耗时 / 片库条数），
 * 域名级聚合置顶——21 内置源共用 tv2.910501.xyz，主域名挂了要一眼看穿。
 * 验源在后台线程跑，UI 全部 runOnUiThread 更新。
 */
public class SourceCheckActivity extends BaseActivity {

    private TextView actionBtn;
    private TextView progressView;
    private TextView failoverBtn;
    private TextView restoreBtn;
    private LinearLayout domainBox;
    private LinearLayout rowsBox;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private int doneCount = 0;
    private int totalCount = 0;
    /** 本轮验源评估出的顶替动作，供用户确认后执行 */
    private List<SourceFailover.Action> pendingActions;

    @Override
    protected int getLayoutResID() {
        return R.layout.activity_source_check;
    }

    @Override
    protected void init() {
        actionBtn = findViewById(R.id.sourceCheckAction);
        progressView = findViewById(R.id.sourceCheckProgress);
        failoverBtn = findViewById(R.id.sourceCheckFailover);
        restoreBtn = findViewById(R.id.sourceCheckRestore);
        domainBox = findViewById(R.id.sourceCheckDomains);
        rowsBox = findViewById(R.id.sourceCheckRows);
        rowsBox.removeAllViews();
        domainBox.removeAllViews();
        progressView.setText("");
        actionBtn.requestFocus();
        actionBtn.setOnClickListener(this::onActionClick);
        failoverBtn.setOnClickListener(v -> onFailoverClick());
        restoreBtn.setOnClickListener(v -> onRestoreClick());
        // 有被顶替过的源才显示「恢复默认」
        refreshRestoreVisibility();
    }

    private void onActionClick(View v) {
        FastClickCheckUtil.check(v);
        if (SourceCheckService.isRunning()) {
            SourceCheckService.cancel();
            return;
        }
        startCheck();
    }

    private void startCheck() {
        final List<SourceBean> sites = ApiConfig.get().getSourceBeanList();
        if (sites == null || sites.isEmpty()) {
            Toast.makeText(this, "没有可验的源", Toast.LENGTH_SHORT).show();
            return;
        }
        doneCount = 0;
        totalCount = 0;
        for (SourceBean b : sites) if (b != null && b.getType() == 1) totalCount++;
        rowsBox.removeAllViews();
        domainBox.removeAllViews();
        runOnUiThread(this::refreshActionText);

        worker.execute(() -> {
            runOnUiThread(() -> progressView.setText(
                    getString(R.string.about_source_check_progress, 0, totalCount)));
            SourceCheckService.CheckOutcome outcome = SourceCheckService.checkAll(sites, r ->
                    runOnUiThread(() -> {
                        doneCount++;
                        addResultRow(r);
                        progressView.setText(getString(R.string.about_source_check_progress, doneCount, totalCount));
                    }));
            // 评估顶替/回滚动作（纯逻辑，不写库不联网）
            Map<String, SourceCheckService.Result> byKey = new HashMap<>();
            for (SourceCheckService.Result r : outcome.results) byKey.put(r.key, r);
            final List<SourceFailover.Action> actions = SourceFailover.evaluate(
                    byKey, SourceStateStore.all(), SourceFailover.DEFAULT_FAIL_THRESHOLD);

            runOnUiThread(() -> {
                refreshActionText();
                renderDomains(outcome.domains);
                int ok = 0, fail = 0;
                for (SourceCheckService.Result r : outcome.results) { if (r.ok) ok++; else fail++; }
                progressView.setText(getString(R.string.about_source_check_done, ok, fail));
                if (outcome.results.isEmpty()) addEmptyRow();

                // 有可顶替动作 → 显示「顶替失效源(N)」按钮
                pendingActions = actions;
                int replaceCount = 0;
                if (actions != null) {
                    for (SourceFailover.Action a : actions) if (a.type == SourceFailover.Type.REPLACE) replaceCount++;
                }
                if (replaceCount > 0) {
                    failoverBtn.setText(getString(R.string.about_source_failover_count, replaceCount));
                    failoverBtn.setVisibility(View.VISIBLE);
                } else {
                    failoverBtn.setVisibility(View.GONE);
                }
            });
        });
    }

    private void refreshActionText() {
        actionBtn.setText(SourceCheckService.isRunning()
                ? R.string.about_source_check_stop
                : (doneCount > 0 ? R.string.about_source_check_again : R.string.about_source_check_start));
    }

    /** 有被顶替过的源（origin=verified）才显示「恢复默认」按钮 */
    private void refreshRestoreVisibility() {
        int verified = 0;
        for (SourceState s : SourceStateStore.all()) {
            if (s != null && "verified".equals(s.origin)) verified++;
        }
        restoreBtn.setVisibility(verified > 0 ? View.VISIBLE : View.GONE);
    }

    /** 顶替失效源：用户确认 → 后台现场探测备用源 → 可用才写库固化 */
    private void onFailoverClick() {
        FastClickCheckUtil.check(failoverBtn);
        if (pendingActions == null || pendingActions.isEmpty()) {
            Toast.makeText(this, R.string.about_source_no_failover, Toast.LENGTH_SHORT).show();
            return;
        }
        int replaceCount = 0;
        StringBuilder sb = new StringBuilder();
        for (SourceFailover.Action a : pendingActions) {
            if (a.type != SourceFailover.Type.REPLACE) continue;
            replaceCount++;
            if (sb.length() < 300) sb.append("• ").append(a.fromName).append(" → ").append(a.toName).append("\n");
        }
        final String detail = sb.toString();
        final TipDialog[] holder = new TipDialog[1];
        holder[0] = new TipDialog(this,
                getString(R.string.about_source_failover_confirm, replaceCount, detail),
                getString(R.string.about_source_failover),
                getString(R.string.hm_cancel),
                new TipDialog.OnListener() {
                    @Override public void left() {
                        holder[0].dismiss();
                        doFailover();
                    }
                    @Override public void right() { holder[0].dismiss(); }
                    @Override public void cancel() {}
                });
        holder[0].show();
    }

    private void doFailover() {
        worker.execute(() -> {
            SourceFailover.ApplyOutcome out = SourceFailover.applyWithProbe(pendingActions);
            runOnUiThread(() -> {
                Toast.makeText(this, getString(R.string.about_source_failover_done,
                        out.replaced, out.skipped), Toast.LENGTH_LONG).show();
                failoverBtn.setVisibility(View.GONE);
                pendingActions = null;
                refreshRestoreVisibility();
                // 顶替明细追加到结果列表顶部
                for (String note : out.notes) addNoteRow(note);
            });
        });
    }

    /** 恢复默认：所有顶替源回滚内置基线 */
    private void onRestoreClick() {
        FastClickCheckUtil.check(restoreBtn);
        final TipDialog[] holder = new TipDialog[1];
        holder[0] = new TipDialog(this,
                getString(R.string.about_source_restore_confirm),
                getString(R.string.about_source_restore),
                getString(R.string.hm_cancel),
                new TipDialog.OnListener() {
                    @Override public void left() {
                        holder[0].dismiss();
                        worker.execute(() -> {
                            SourceFailover.ApplyOutcome out = SourceFailover.restoreAll(SourceStateStore.all());
                            runOnUiThread(() -> {
                                Toast.makeText(SourceCheckActivity.this,
                                        getString(R.string.about_source_restore_done, out.restored),
                                        Toast.LENGTH_LONG).show();
                                refreshRestoreVisibility();
                            });
                        });
                    }
                    @Override public void right() { holder[0].dismiss(); }
                    @Override public void cancel() {}
                });
        holder[0].show();
    }

    private void addNoteRow(String note) {
        TextView row = new TextView(this);
        row.setText("↻ " + note);
        row.setTextSize(12);
        row.setTextColor(getResources().getColor(R.color.st_text_secondary, null));
        row.setPadding(0, 8, 0, 8);
        rowsBox.addView(row, 0);
    }

    private void addResultRow(final SourceCheckService.Result r) {
        TextView row = new TextView(this);
        String mark = r.ok ? "✓ " : "✗ ";
        String detail = r.ok
                ? getString(R.string.about_source_check_ok, r.latencyMs, r.vodCount)
                : r.reason;
        row.setText(mark + r.name + "  ·  " + detail);
        row.setTextSize(14);
        row.setTextColor(getResources().getColor(r.ok ? R.color.st_ok : R.color.st_error, null));
        row.setPadding(0, 8, 0, 8);
        rowsBox.addView(row, 0);
    }

    private void addEmptyRow() {
        TextView row = new TextView(this);
        row.setText(R.string.about_source_check_empty);
        row.setTextSize(14);
        row.setTextColor(getResources().getColor(R.color.st_text_secondary, null));
        row.setPadding(0, 8, 0, 8);
        rowsBox.addView(row);
    }

    private void renderDomains(List<SourceCheckService.DomainSummary> domains) {
        domainBox.removeAllViews();
        if (domains == null) return;
        for (SourceCheckService.DomainSummary d : domains) {
            TextView row = new TextView(this);
            String stat = getString(R.string.about_source_check_domain_stat, d.okCount, d.total);
            row.setText((d.allDown() ? "✗ " : "✓ ") + d.domain + "  " + stat);
            row.setTextSize(13);
            row.setTextColor(getResources().getColor(d.allDown() ? R.color.st_error : R.color.st_ok, null));
            row.setPadding(0, 6, 0, 6);
            domainBox.addView(row);
            if (d.allDown()) {
                TextView warn = new TextView(this);
                warn.setText(getString(R.string.about_source_check_domain_all_down, d.domain));
                warn.setTextSize(11);
                warn.setTextColor(getResources().getColor(R.color.st_warn, null));
                warn.setPadding(0, 0, 0, 8);
                domainBox.addView(warn);
            }
        }
    }

    @Override
    protected void onDestroy() {
        SourceCheckService.cancel();
        worker.shutdownNow();
        super.onDestroy();
    }
}
