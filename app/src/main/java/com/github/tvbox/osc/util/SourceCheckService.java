package com.github.tvbox.osc.util;

import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.cache.SourceState;
import com.github.tvbox.osc.util.urlhttp.OkHttpUtil;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 一键验源核心（2026-12-17）。
 *
 * L1 快扫：对每个源请求 `api?ac=list`，判定 HTTP / JSON 合法性 / 片库条数 / 耗时，
 * 结果逐条回写 Room sourceState 表（验源=UPDATE），并同步给播放选源质量分。
 * 只做「读接口 + 写库」，不碰播放器 / 预取 / 换源链路——隔离风险。
 *
 * 设计要点：
 * - 并发限 4：一次性并发会触发源站限流，造成大面积假失败。
 * - 逐条回调：完成一条刷一条。
 * - 可取消：AtomicBoolean 贯穿线程池，checkAll 在后台线程执行。
 * - 只验 type=1（标准 CMS）；py/js 爬虫源没有 ac=list 语义，快扫会误判。
 * - 域名聚合：21 个内置源共用 tv2.910501.xyz，主域名挂了要能一眼看穿。
 */
public final class SourceCheckService {
    private SourceCheckService() {}

    private static final String UA = "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36";

    private static volatile boolean running = false;
    private static volatile AtomicBoolean cancelFlag = null;

    public static boolean isRunning() { return running; }
    public static void cancel() { if (cancelFlag != null) cancelFlag.set(true); }

    /** 单源验源结果 */
    public static final class Result {
        public final String key, name, domain, reason;
        public final boolean ok;
        public final int latencyMs, vodCount;
        Result(String key, String name, String domain, boolean ok,
               int latencyMs, int vodCount, String reason) {
            this.key = key; this.name = name; this.domain = domain; this.ok = ok;
            this.latencyMs = latencyMs; this.vodCount = vodCount; this.reason = reason;
        }
    }

    /** 域名级聚合 */
    public static final class DomainSummary {
        public final String domain;
        public final int total, okCount;
        DomainSummary(String domain, int total, int okCount) {
            this.domain = domain; this.total = total; this.okCount = okCount;
        }
        public boolean allDown() { return okCount == 0; }
    }

    public static final class CheckOutcome {
        public List<Result> results = new ArrayList<>();
        public List<DomainSummary> domains = new ArrayList<>();
    }

    public interface Progress {
        void onResult(Result r);
    }

    /**
     * 对全部源做 L1 快扫。必须在后台线程调用（同步阻塞）。
     *
     * @param sites    待验源列表
     * @param progress 每条完成回调（在线程池线程上，UI 更新需自行 post 主线程）
     * @return 全部结果 + 域名聚合（全挂域名排最前）
     */
    public static CheckOutcome checkAll(List<SourceBean> sites, Progress progress) {
        CheckOutcome empty = new CheckOutcome();
        if (sites == null || sites.isEmpty() || running) return empty;
        running = true;
        final AtomicBoolean flag = new AtomicBoolean(false);
        cancelFlag = flag;

        ExecutorService pool = Executors.newFixedThreadPool(4);
        ExecutorCompletionService<Result> cs = new ExecutorCompletionService<>(pool);
        List<Future<Result>> futures = new ArrayList<>();
        try {
            for (final SourceBean b : sites) {
                if (flag.get()) break;
                if (b == null || b.getKey() == null || b.getApi() == null) continue;
                if (b.getType() != 1) continue;  // 只验标准 CMS
                futures.add(cs.submit(new Callable<Result>() {
                    @Override public Result call() { return checkOne(b, flag); }
                }));
            }

            CheckOutcome outcome = new CheckOutcome();
            for (int i = 0; i < futures.size(); i++) {
                if (flag.get()) break;
                Result r = null;
                try { r = cs.take().get(); } catch (Exception ignored) {}
                if (r == null) continue;
                outcome.results.add(r);

                // 回写 Room 源表（验源结果落盘，重启仍生效）
                SourceStateStore.recordCheck(r.key, r.ok, r.latencyMs, r.vodCount);
                // 同步播放选源质量分：探测权重低于真实播放
                if (r.ok) SiteQualityStore.recordProbeSuccess(r.key, r.latencyMs);
                else SiteQualityStore.recordProbeFailure(r.key);

                if (progress != null) {
                    try { progress.onResult(r); } catch (Throwable ignored) {}
                }
            }
            outcome.domains = aggregate(outcome.results);
            return outcome;
        } finally {
            pool.shutdownNow();
            running = false;
            cancelFlag = null;
        }
    }

    /** 顶替前现场探测备用源：只用 name/api 构造轻量 Result，不依赖 SourceBean。 */
    public static Result probeApi(String key, String name, String api) {
        return checkOne(key, name, api, new AtomicBoolean(false));
    }

    /** 单源 L1 探测：ac=list → HTTP / JSON / 片库条数 / 耗时 */
    private static Result checkOne(SourceBean b, AtomicBoolean flag) {
        return checkOne(b.getKey(), b.getName() == null ? "" : b.getName(), b.getApi(), flag);
    }

    private static Result checkOne(String key, String name, String api, AtomicBoolean flag) {
        String domain = SourceState.domainOf(api);
        if (flag.get()) return new Result(key, name, domain, false, 0, 0, "已取消");

        String base = api.split("\\?")[0];
        String url = base + "?ac=list";
        long t0 = System.currentTimeMillis();
        try {
            Map<String, String> headers = new HashMap<>();
            headers.put("User-Agent", UA);
            headers.put("Connection", "close");
            String body = OkHttpUtil.string(url, headers);
            int ms = (int) (System.currentTimeMillis() - t0);
            if (body == null || body.trim().isEmpty()) {
                return new Result(key, name, domain, false, ms, 0, "空响应");
            }
            String text = body.trim().replace("\uFEFF", "");
            JsonObject jo = JsonParser.parseString(text).getAsJsonObject();
            if (jo == null) return new Result(key, name, domain, false, ms, 0, "JSON 非法");
            JsonArray list = jo.has("list") && jo.get("list").isJsonArray()
                    ? jo.getAsJsonArray("list") : null;
            int listN = list == null ? 0 : list.size();
            int total = 0;
            try { total = jo.has("total") ? jo.get("total").getAsInt() : 0; } catch (Throwable ignored) {}
            int count = Math.max(listN, total);
            if (count <= 0) return new Result(key, name, domain, false, ms, 0, "片库为空");
            return new Result(key, name, domain, true, ms, count, "正常");
        } catch (Throwable t) {
            int ms = (int) (System.currentTimeMillis() - t0);
            String reason = t instanceof java.net.SocketTimeoutException ? "超时" : "网络错误";
            return new Result(key, name, domain, false, ms, 0, reason);
        }
    }

    /** 域名级聚合：一挂全挂的域名一眼看穿 */
    private static List<DomainSummary> aggregate(List<Result> results) {
        Map<String, int[]> byDomain = new LinkedHashMap<>();
        for (Result r : results) {
            String d = r.domain.isEmpty() ? "(未知)" : r.domain;
            int[] v = byDomain.get(d);
            if (v == null) { v = new int[2]; byDomain.put(d, v); }
            v[0]++;
            if (r.ok) v[1]++;
        }
        List<DomainSummary> out = new ArrayList<>();
        for (Map.Entry<String, int[]> e : byDomain.entrySet()) {
            out.add(new DomainSummary(e.getKey(), e.getValue()[0], e.getValue()[1]));
        }
        Collections.sort(out, new Comparator<DomainSummary>() {
            @Override public int compare(DomainSummary a, DomainSummary b) {
                return Integer.compare(a.okCount, b.okCount);
            }
        });
        return out;
    }
}
