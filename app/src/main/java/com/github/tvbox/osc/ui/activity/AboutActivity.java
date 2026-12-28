package com.github.tvbox.osc.ui.activity;

import android.app.AlertDialog;
import android.content.Intent;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import com.github.tvbox.osc.BuildConfig;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.commercial.MonetizationManager;
import com.github.tvbox.osc.live.LiveRepository;
import com.github.tvbox.osc.server.ControlManager;
import com.github.tvbox.osc.ui.dialog.ApiDialog;
import com.github.tvbox.osc.ui.dialog.TipDialog;
import com.github.tvbox.osc.ui.tv.Motion;
import com.github.tvbox.osc.util.DeviceBenchmark;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.MD5;
import com.orhanobut.hawk.Hawk;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 关于页：应用名、版本和 about_content（简介、内容声明、隐私、开源说明）。
 * 设置页整体移除后由它承载使用声明、检查更新、自定义配置源与匿名统计开关。
 */
public class AboutActivity extends BaseActivity {

    private View resetSourceBtn;
    private TextView sourceStatusView;
    private TextView hlsParallelBtn;
    private TextView deviceBenchBtn;
    private View sourceCheckBtn;
    private static final ExecutorService BENCH_EXECUTOR = Executors.newSingleThreadExecutor();

    @Override
    protected int getLayoutResID() {
        return R.layout.activity_about;
    }

    @Override
    protected void init() {
        // 版本号从 BuildConfig 取，避免每次发版手改 strings.xml 造成版本漂移
        TextView version = findViewById(R.id.aboutVersion);
        version.setText(getString(R.string.about_version, BuildConfig.VERSION_NAME));
        findViewById(R.id.aboutScroll).requestFocus();

        View disclaimerBtn = findViewById(R.id.aboutDisclaimer);
        View updateBtn = findViewById(R.id.aboutUpdate);
        View customSourceBtn = findViewById(R.id.aboutCustomSource);
        resetSourceBtn = findViewById(R.id.aboutResetSource);
        sourceStatusView = findViewById(R.id.aboutSourceStatus);
        TextView analytics = findViewById(R.id.aboutAnalytics);
        View.OnFocusChangeListener buttonFocus = (v, hasFocus) -> {
            if (hasFocus) Motion.focusButton(v);
            else Motion.unfocus(v);
        };
        disclaimerBtn.setOnFocusChangeListener(buttonFocus);
        updateBtn.setOnFocusChangeListener(buttonFocus);
        customSourceBtn.setOnFocusChangeListener(buttonFocus);
        resetSourceBtn.setOnFocusChangeListener(buttonFocus);
        analytics.setOnFocusChangeListener(buttonFocus);
        TextView playStatsBtn = findViewById(R.id.aboutPlayStats);
        hlsParallelBtn = findViewById(R.id.aboutHlsParallel);
        deviceBenchBtn = findViewById(R.id.aboutDeviceBench);
        sourceCheckBtn = findViewById(R.id.aboutSourceCheck);
        playStatsBtn.setOnFocusChangeListener(buttonFocus);
        hlsParallelBtn.setOnFocusChangeListener(buttonFocus);
        deviceBenchBtn.setOnFocusChangeListener(buttonFocus);

        disclaimerBtn.setOnClickListener(v -> {
            FastClickCheckUtil.check(v);
            com.github.tvbox.osc.ui.dialog.DisclaimerDialog.showReadOnly(this);
        });

        updateBtn.setOnClickListener(v -> {
            FastClickCheckUtil.check(v);
            com.github.tvbox.osc.update.UpdateManager.checkManually(this);
        });

        refreshSourceStatus();
        customSourceBtn.setOnClickListener(v -> {
            FastClickCheckUtil.check(v);
            try {
                ControlManager.get().startServer();
            } catch (Throwable ignored) {
            }
            ApiDialog dialog = new ApiDialog(this);
            dialog.setOnListener(api -> {
                if (TextUtils.isEmpty(api)) return;
                Hawk.put(HawkConfig.API_URL, api);
                Hawk.put(HawkConfig.HOME_API, "");
                Toast.makeText(this, R.string.about_source_updated, Toast.LENGTH_SHORT).show();
                reloadAppWithNewConfig();
            });
            dialog.setOnSavedListener(this::refreshSourceStatus);
            dialog.show();
        });

        resetSourceBtn.setOnClickListener(v -> {
            FastClickCheckUtil.check(v);
            final TipDialog[] holder = new TipDialog[1];
            holder[0] = new TipDialog(this,
                    getString(R.string.about_reset_source_confirm),
                    getString(R.string.about_reset_source),
                    getString(R.string.hm_cancel),
                    new TipDialog.OnListener() {
                        @Override
                        public void left() {
                            holder[0].dismiss();
                            String defaultUrl = getString(R.string.app_source);
                            Hawk.put(HawkConfig.API_URL, defaultUrl);
                            Hawk.put(HawkConfig.HOME_API, "");
                            Hawk.put(HawkConfig.LIVE_URL, "");
                            LiveRepository.get().markStale();
                            try {
                                File cache = new File(getFilesDir().getAbsolutePath() + "/" + MD5.encode(defaultUrl));
                                if (cache.exists()) cache.delete();
                            } catch (Throwable ignored) {
                            }
                            Toast.makeText(AboutActivity.this, R.string.about_source_updated, Toast.LENGTH_SHORT).show();
                            reloadAppWithNewConfig();
                        }

                        @Override
                        public void right() {
                            holder[0].dismiss();
                        }

                        @Override
                        public void cancel() {
                        }
                    });
            holder[0].show();
        });

        // 播放统计浮层：点击切换开关，文字即时反映状态
        updatePlayStatsText(playStatsBtn);
        playStatsBtn.setOnClickListener(v -> {
            FastClickCheckUtil.check(v);
            com.github.tvbox.osc.util.HawkUtils.nextStatsOverlay();
            updatePlayStatsText(playStatsBtn);
        });

        // HLS 预取并发：点击 1→2→...→6→1 循环，文字即时反映
        updateHlsParallelText(hlsParallelBtn);
        hlsParallelBtn.setOnClickListener(v -> {
            FastClickCheckUtil.check(v);
            com.github.tvbox.osc.util.HawkUtils.nextHlsPrefetchParallel();
            updateHlsParallelText(hlsParallelBtn);
        });

        // 设备性能评测：TV 基准跑分 → 评分/分项/并发建议 → 一键应用
        updateDeviceBenchText(DeviceBenchmark.load());
        sourceCheckBtn.setOnClickListener(v -> {
            FastClickCheckUtil.check(v);
            startActivity(new Intent(this, SourceCheckActivity.class));
        });
        deviceBenchBtn.setOnClickListener(v -> {
            FastClickCheckUtil.check(v);
            final AlertDialog[] waiting = new AlertDialog[1];
            waiting[0] = new AlertDialog.Builder(this)
                    .setTitle(R.string.about_device_bench_title)
                    .setMessage(R.string.about_device_bench_running)
                    .setCancelable(false)
                    .show();
            BENCH_EXECUTOR.execute(() -> {
                final DeviceBenchmark.Score s = DeviceBenchmark.run(this);
                runOnUiThread(() -> {
                    waiting[0].dismiss();
                    updateDeviceBenchText(s);
                    showDeviceBenchResult(s);
                });
            });
        });

        updateAnalyticsText(analytics);
        analytics.setOnClickListener(v -> {
            FastClickCheckUtil.check(v);
            if (MonetizationManager.analyticsAllowed()) {
                MonetizationManager.get().setAnalyticsConsent(false);
                updateAnalyticsText(analytics);
                return;
            }
            // 开启前必须展示采集说明并由用户确认，与原设置页行为一致
            final TipDialog[] holder = new TipDialog[1];
            holder[0] = new TipDialog(this,
                    getString(R.string.dia_analytics_desc),
                    getString(R.string.mn_analytics_on),
                    getString(R.string.hm_cancel),
                    new TipDialog.OnListener() {
                        @Override
                        public void left() {
                            MonetizationManager.get().setAnalyticsConsent(true);
                            updateAnalyticsText(analytics);
                            holder[0].dismiss();
                        }

                        @Override
                        public void right() {
                            holder[0].dismiss();
                        }

                        @Override
                        public void cancel() {
                        }
                    });
            holder[0].show();
        });
    }

    private void updateAnalyticsText(TextView view) {
        view.setText(getString(R.string.about_analytics,
                MonetizationManager.analyticsAllowed() ? "已开启" : "已关闭"));
    }

    private void updatePlayStatsText(TextView view) {
        String[] states = getResources().getStringArray(R.array.media_content_General_StatsOverlay);
        boolean on = com.github.tvbox.osc.util.HawkUtils.getStatsOverlay();
        view.setText(getString(R.string.about_play_stats, states[on ? 1 : 0]));
    }

    private void updateHlsParallelText(TextView view) {
        int n = com.github.tvbox.osc.util.HawkUtils.getHlsPrefetchParallel();
        view.setText(getString(R.string.about_hls_parallel, String.valueOf(n)));
    }

    private void updateDeviceBenchText(DeviceBenchmark.Score s) {
        if (s == null) deviceBenchBtn.setText(R.string.about_device_bench);
        else deviceBenchBtn.setText(getString(R.string.about_device_bench_score, s.total, s.grade));
    }

    private void showDeviceBenchResult(DeviceBenchmark.Score s) {
        StringBuilder b = new StringBuilder();
        b.append("综合 ").append(s.total).append(" / 100    评级 ").append(s.grade).append("\n\n");
        b.append("分项得分\n")
                .append("  CPU 单核      ").append(s.cpuSingle).append(" / 30\n")
                .append("  CPU 多核      ").append(s.cpuMulti).append(" / 20\n")
                .append("  硬解码能力   ").append(s.codec).append(" / 25\n")
                .append("  内存            ").append(s.memory).append(" / 15\n")
                .append("  平台特性      ").append(s.platform).append(" / 10\n\n");
        b.append("测试明细\n");
        for (String line : s.details) b.append("  · ").append(line).append("\n");
        b.append("\n拉切片线程建议\n").append(s.advice).append("\n");
        new AlertDialog.Builder(this)
                .setTitle(R.string.about_device_bench_title)
                .setMessage(b.toString())
                .setPositiveButton(getString(R.string.about_device_bench_apply, s.recommendedParallel),
                        (d, w) -> {
                            DeviceBenchmark.applyParallel(s);
                            updateHlsParallelText(hlsParallelBtn);
                            Toast.makeText(this, "已应用并发 " + s.recommendedParallel + " 路", Toast.LENGTH_SHORT).show();
                            d.dismiss();
                        })
                .setNegativeButton(android.R.string.cancel, (d, w) -> d.dismiss())
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        com.github.tvbox.osc.update.UpdateManager.resumePendingInstall(this);
        refreshSourceStatus();
    }

    private void refreshSourceStatus() {
        String defaultUrl = getString(R.string.app_source);
        String currentUrl = Hawk.get(HawkConfig.API_URL, defaultUrl);
        String customLiveUrl = Hawk.get(HawkConfig.LIVE_URL, "");
        if (customLiveUrl != null) customLiveUrl = customLiveUrl.trim();
        boolean isCustomApi = !TextUtils.isEmpty(currentUrl) && !currentUrl.equals(defaultUrl);
        boolean isCustomLive = !TextUtils.isEmpty(customLiveUrl);
        int siteCount = ApiConfig.get().getSourceBeanList() == null ? 0 : ApiConfig.get().getSourceBeanList().size();

        if (resetSourceBtn != null) {
            resetSourceBtn.setVisibility((isCustomApi || isCustomLive) ? View.VISIBLE : View.GONE);
        }
        if (sourceStatusView != null) {
            StringBuilder sb = new StringBuilder();
            if (isCustomApi) {
                sb.append(getString(R.string.about_custom_source_active_count, siteCount, currentUrl));
            } else {
                sb.append(getString(R.string.about_default_source_count, siteCount));
            }
            if (isCustomLive) {
                sb.append('\n').append(getString(R.string.about_custom_live_active, customLiveUrl));
            }
            sourceStatusView.setText(sb.toString());
        }
    }

    private void reloadAppWithNewConfig() {
        ApiConfig.get().clearLoader();
        Intent intent = new Intent(this, HomeActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        intent.putExtra("useCache", false);
        startActivity(intent);
        finish();
    }
}
