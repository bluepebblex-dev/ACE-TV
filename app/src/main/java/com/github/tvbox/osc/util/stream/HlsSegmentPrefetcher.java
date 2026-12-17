package com.github.tvbox.osc.util.stream;

import android.app.ActivityManager;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.res.Configuration;

import androidx.annotation.Nullable;

import com.github.tvbox.osc.util.LOG;
import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * HLS 分片 6 并发滚动预取器（点播 + 直播统一）。
 *
 * <p>背景：移动 IPTV 对单连接限速（36M 4K 流单连接实测 27Mbps 必卡）。
 * 多连接并行拉分片可突破单连接限速（实测 4 连接 82Mbps；点播 4 连接吞吐 3.7 倍）。
 * 本预取器用独立连接提前把「播放位置之后」的 6 片拉进内存缓存，
 * 播放到该片时 {@link #take(String, int, int)} 直接命中，消除边播边下的带宽竞争。
 *
 * <p>并发数是唯一可调参数 {@link #PREFETCH_PARALLEL}（第一版写死 6；后续可提为 Hawk 配置）。
 *
 * <p>直播分片 URL 循环复用（同一 URL 不同时间内容不同），因此每个流维护一个
 * 「代际 seq 集合」：只有「本代 playlist 里、播放位置之后」的分片才允许命中缓存，
 * 防止拿到上一代旧分片；新 playlist 提交时旧代自动作废。
 */
public final class HlsSegmentPrefetcher {

    /** 默认并发（点播+直播统一）。第一版写死 6；默认值不改。 */
    public static final int PREFETCH_PARALLEL = 6;

    /** 用户可配置的最大并发（UI 1-10）。线程池按此建，否则选 10 实际仍被 6 个线程卡住。 */
    public static final int MAX_PREFETCH_PARALLEL = 10;

    /** 每流预取的片数（播放位置之后的片）。 */
    public static final int PREFETCH_TAIL = 6;

    /** 内存缓存上限：运行时内存 1/8、封顶 128MB（老 v7a 电视内存小，避免固定 512MB 直接 OOM）。 */
    private static final int CACHE_MAX_BYTES_CAP = 128 * 1024 * 1024;

    /** 单片缓存上限 32MB（超限整片丢弃，不缓存截断数据）。 */
    private static final int SEG_MAX_BYTES = 32 * 1024 * 1024;

    /** 清单文本上限 2MB（超限返回 null,与 fetchWithRetry 一致,避免截断出半份 playlist）。 */
    private static final int PLAYLIST_MAX_BYTES = 2 * 1024 * 1024;

    /** 直播分片接近代尾时,触发重新拉清单的节流间隔。 */
    private static final long REFRESH_THROTTLE_MS = 3000L;

    private static volatile HlsSegmentPrefetcher sInstance;

    private final ExecutorService pool;
    private final Map<String, Boolean> pending = new ConcurrentHashMap<>();
    /** uri -> (写入序号, 字节)。ConcurrentHashMap + synchronized 配合做 LRU 逐出。 */
    private final Map<String, byte[]> cache = new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicLong cacheBytes = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong seqGen = new java.util.concurrent.atomic.AtomicLong();
    private final Map<String, Long> cacheSeq = new ConcurrentHashMap<>();
    /** 可见内存缓存上限,由 configureMemoryBudget 按运行时内存设置。 */
    private final java.util.concurrent.atomic.AtomicInteger cacheMaxBytes =
            new java.util.concurrent.atomic.AtomicInteger(CACHE_MAX_BYTES_CAP);
    /** 流代际表：flowKey -> 当前有效 seq 集合（提交新代时整体替换,旧代自然作废）。 */
    private final Map<String, Map<Integer, String>> generations = new ConcurrentHashMap<>();
    /** flowKey -> 上一次 trigger 时间（毫秒），防直播 list 尾部刷新风暴。 */
    private final Map<String, Long> lastTriggerMs = new ConcurrentHashMap<>();
    /** flowKey -> 最近一次 trigger 的清单 URL / UA（刷新复用,避免重新构造）。 */
    private final Map<String, String> triggerUrls = new ConcurrentHashMap<>();
    private final Map<String, String> triggerUas = new ConcurrentHashMap<>();
    /** flowKey -> 播放侧关键 header(Referer/UA 等),拉清单和分片时透传。 */
    private final Map<String, Map<String, String>> triggerHeaders = new ConcurrentHashMap<>();
    /** 直播流（清单无 #EXT-X-ENDLIST）集合：只有直播才做代尾刷新,点播不重复拉静态清单。 */
    private final java.util.Set<String> liveFlows = ConcurrentHashMap.newKeySet();

    // ── 统计浮层取数（旁路,不影响预取逻辑）──
    private final java.util.concurrent.atomic.AtomicLong statHits = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong statMisses = new java.util.concurrent.atomic.AtomicLong();
    /** 直播流独立命中率（liveFlows 中的流）。点播/直播混在一个总数里看不出直播预取是否真正生效。 */
    private final java.util.concurrent.atomic.AtomicLong statLiveHits = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong statLiveMisses = new java.util.concurrent.atomic.AtomicLong();
    private volatile String statLastFlowKey = "-";
    private volatile int statLastGeneration = 0;

        // ── 自适应读因子：在途下载数(permit)，线程池按 MAX 建，不随配置重建 ──
        private final java.util.concurrent.atomic.AtomicInteger inFlight = new java.util.concurrent.atomic.AtomicInteger();

        private HlsSegmentPrefetcher() {
            pool = Executors.newFixedThreadPool(MAX_PREFETCH_PARALLEL, r -> {
            Thread t = new Thread(r, "hls-prefetch");
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * 按运行时内存配置缓存上限（maxMemory/8,封顶 128MB,下限 8MB）。
     * 需在进程启动时调用一次（App.onCreate）；未调用时默认封顶值。
     */
    public void configureMemoryBudget(Context context) {
        if (context == null) return;
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return;
            long maxMb = am.getMemoryClass(); // API 1,老设备可用
            long bytes = Math.min((long) CACHE_MAX_BYTES_CAP, maxMb * 1024L * 1024L / 8L);
            cacheMaxBytes.set((int) Math.max(8L * 1024L * 1024L, bytes));
            LOG.i("HlsPrefetch cache budget " + (cacheMaxBytes.get() / 1024 / 1024) + "MB (mem=" + maxMb + "MB)");
        } catch (Throwable ignored) {
        }
    }

    /** 注册低内存回调：系统 trim 时清空分片内存缓存,避免被系统杀进程。 */
    public void registerTrimMemory(Context context) {
        if (context == null) return;
        try {
            context.getApplicationContext().registerComponentCallbacks(new ComponentCallbacks2() {
                @Override public void onConfigurationChanged(Configuration newConfig) { }

                @Override public void onLowMemory() { clearCache(); }

                @Override public void onTrimMemory(int level) {
                    if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) clearCache();
                }
            });
        } catch (Throwable ignored) {
        }
    }

    /** 清空全部分片缓存（低内存/换源时可主动调用）。 */
    public void clearCache() {
        synchronized (cache) {
            cache.clear();
            cacheSeq.clear();
            cacheBytes.set(0);
        }
    }

    public static HlsSegmentPrefetcher get() {
        if (sInstance == null) {
            synchronized (HlsSegmentPrefetcher.class) {
                if (sInstance == null) sInstance = new HlsSegmentPrefetcher();
            }
        }
        return sInstance;
    }

    /**
     * 提交一代 playlist 的分片列表并预取 tail。
     *
     * @param flowKey   流标识（直播=master m3u8 URL，点播=master URL）
     * @param uris      本代全部分片绝对 URL（顺序）
     * @param startSeq  当前播放位置对应的 seq（从 0 开始）；预取 [startSeq, startSeq+TAIL)
     */
    public void submitGeneration(String flowKey, List<String> uris, int startSeq) {
        if (flowKey == null || uris == null || uris.isEmpty()) return;
        Map<Integer, String> gen = new java.util.LinkedHashMap<>();
        for (int i = 0; i < uris.size(); i++) {
            String u = uris.get(i);
            if (u == null || !u.startsWith("http")) continue;
            gen.put(i, u);
        }
        if (gen.isEmpty()) return;
        Map<Integer, String> old = generations.put(flowKey, gen);
        if (old != null) {
            for (int s : old.keySet()) {
                String u = old.get(s);
                pending.remove(u);
                evict(u); // 旧代分片失效,按 key 精确逐出
            }
        }
        // 只预取播放位置之后的 TAIL 片；点播播放器推进时再由 take() 继续往后滚。
        // submitSeqRange 按 seq 取，自动跳过 seq 空洞（gen.get(s) == null）。
        submitSeqRange(flowKey, gen, startSeq, PREFETCH_TAIL);
    }

    /**
     * 播放请求取分片。
     *
     * @return 命中返回字节；未命中返回 null（调用方走正常下载）。
     *         仅当该 URL 属于 flowKey「当前代」才允许命中（防直播 URL 复用到旧内容）。
     */
    @Nullable
    public byte[] take(String flowKey, String url) {
        byte[] data = cache.get(url);
        Map<Integer, String> gen = flowKey == null ? null : generations.get(flowKey);
        int seq = -1;
        if (gen != null && url != null) {
            for (Map.Entry<Integer, String> e : gen.entrySet()) {
                if (url.equals(e.getValue())) { seq = e.getKey(); break; }
            }
        }
        boolean hit = data != null && seq >= 0;
        boolean live = flowKey != null && liveFlows.contains(flowKey);
        if (hit) {
            statHits.incrementAndGet();
            if (live) statLiveHits.incrementAndGet();
            statLastFlowKey = flowKey;
            statLastGeneration = seqGen.get() > 0 ? (int) (seqGen.get() % 10000) : gen.size();
        } else {
            // 缓存未命中 / 旧代 URL 都算真实 miss，必须计入分母（修复历史虚高 100%）。
            statMisses.incrementAndGet();
            if (live) statLiveMisses.incrementAndGet();
        }
        // 点播滚动预取：播放器推进到第 seq 片 → 异步补后续 TAIL 片。
        // 点播清单静态、全量 URL 已在 generations 里，不必重拉清单；
        // 直播走 refreshOnTail 重拉滚动清单（新 URL 不在旧代），两套机制隔离，避免打架。
        if (seq >= 0 && gen != null && flowKey != null) {
            int from = rollFrom(seq, live, gen.size());
            if (from >= 0) submitSeqRange(flowKey, gen, from, PREFETCH_TAIL);
        }
        return hit ? data : null;
    }

    /** 纯函数（便于单测）：点播从当前片往后的滚动起点；直播 / 越界 / 无清单返回 -1（不滚动）。 */
    static int rollFrom(int currentSeq, boolean live, int genSize) {
        if (live || currentSeq < 0 || genSize <= 0) return -1;
        int from = currentSeq + 1;
        return from < genSize ? from : -1;
    }

    /** 提交 [from, from+count) 区间内的分片下载（去重 / 并发闸门 / 内存水位全复用）。 */
    private void submitSeqRange(String flowKey, Map<Integer, String> gen, int from, int count) {
        Map<String, String> headers = triggerHeaders.get(flowKey);
        String ua = triggerUas.get(flowKey);
        for (int s = from, n = 0; s < gen.size() && n < count; s++, n++) {
            String uri = gen.get(s);
            if (uri == null) continue;
            if (cache.get(uri) != null) continue;
            if (pending.putIfAbsent(uri, Boolean.TRUE) != null) continue;
            // 队列长度刻意不随并发放大：固定 24，防止 10 路时在途分片把低内存盒子堆 OOM。
            if (pending.size() >= PREFETCH_PARALLEL * 4) { pending.remove(uri); break; }
            // 自适应读因子：在途数 >= 当前档位允许并发时不提交（放行交由已完成任务释放 permit）。
            if (inFlight.get() >= allowedParallel()) { pending.remove(uri); continue; }
            inFlight.incrementAndGet();
            try {
                pool.submit(() -> download(uri, ua, headers));
            } catch (Throwable t) {
                inFlight.decrementAndGet();   // submit 失败(池关闭)时归还 permit，防泄漏
                pending.remove(uri);
            }
        }
    }

    /** url 是否属于 flowKey 当前代的末尾 PREFETCH_TAIL 片（播放到代尾时用于触发清单刷新）。 */
    public boolean isTailSegment(String flowKey, String url) {
        if (flowKey == null || url == null) return false;
        Map<Integer, String> gen = generations.get(flowKey);
        if (gen == null || gen.isEmpty()) return false;
        int tailStart = Math.max(0, gen.size() - PREFETCH_TAIL);
        int idx = 0;
        for (String u : gen.values()) {
            if (idx >= tailStart && url.equals(u)) return true;
            idx++;
        }
        return false;
    }

    /**
     * 触发预取：独立 okhttp 拉媒体清单（与播放管线解耦），解析分片后提交预取。
     * 直播在换台/起播时调用；点播在加载 m3u8 时调用。
     *
     * @param flowKey 流标识（用入口 m3u8 URL）
     * @param url     媒体清单 URL
     * @param ua      User-Agent
     */
    public void trigger(String flowKey, String url, String ua) {
        triggerInternal(flowKey, url, ua, null, true, null);
    }

    /** 带播放侧 header 的触发（透传 Referer/UA 等,分片下载也会带上）。 */
    public void trigger(String flowKey, String url, String ua, Map<String, String> headers) {
        triggerInternal(flowKey, url, ua, headers, true, null);
    }

    /** 点播页起播触发：强制按点播处理，避免无 ENDLIST 的 VOD 源被误判成直播而不滚动。 */
    public void triggerVod(String flowKey, String url, String ua, Map<String, String> headers) {
        triggerInternal(flowKey, url, ua, headers, true, Boolean.FALSE);
    }

    /** 直播页起播触发：强制按直播处理（tail 刷新清单），不依赖 ENDLIST 标记。 */
    public void triggerLive(String flowKey, String url, String ua, Map<String, String> headers) {
        triggerInternal(flowKey, url, ua, headers, true, Boolean.TRUE);
    }

    /**
     * 真正拉取清单；remember=false 表示内部刷新（不重置节流时间戳）。
     * forceLive 由播放页面上下文显式指定：点播=false、直播=true；null 时退回 ENDLIST 猜测（兼容旧调用）。
     */
    private void triggerInternal(String flowKey, String url, String ua, Map<String, String> headers, boolean remember, Boolean forceLive) {
        if (flowKey == null || url == null) return;
        if (remember) rememberTrigger(lastTriggerMs, triggerUrls, triggerUas, triggerHeaders, flowKey, url, ua, headers);
        pool.submit(() -> {
            try {
                HttpResponse text = httpGetText(url, ua, headers);
                if (text == null) return;
                // 直播属性优先用调用方上下文；仅未指定时才退回 ENDLIST 猜测。
                // 修复：大量 VOD/回放源清单不带 #EXT-X-ENDLIST，旧逻辑一律判成直播 →
                // take() 的 rollFrom 对 live 返回 -1 → 点播永不滚动预取，命中率暴跌到 1%。
                boolean live = forceLive != null ? forceLive
                        : (text.body != null && !text.body.contains("#EXT-X-ENDLIST"));
                if (live) liveFlows.add(flowKey); else liveFlows.remove(flowKey);
                String base = text.finalUrl != null ? text.finalUrl : url; // 302 后按最终 URL 拼接相对分片
                List<String> segs = extractSegments(text.body, base);
                if (segs.size() > 1) {
                    submitGeneration(flowKey, segs, 0);
                    LOG.i("HlsPrefetch trigger " + segs.size() + " segs " + tail(base));
                    return;
                }
                // 入口是 master/variant（全 .m3u8）：选最高带宽变体再拉一层
                String variant = pickHighestBandwidthVariant(text.body, base);
                if (variant != null) {
                    HttpResponse vtext = httpGetText(variant, ua, headers);
                    if (vtext == null) return;
                    String vbase = vtext.finalUrl != null ? vtext.finalUrl : variant;
                    List<String> vsegs = extractSegments(vtext.body, vbase);
                    if (vsegs.size() > 1) {
                        submitGeneration(flowKey, vsegs, 0);
                        LOG.i("HlsPrefetch trigger(variant) " + vsegs.size() + " segs " + tail(vbase));
                    }
                }
            } catch (Throwable t) {
                LOG.e("HlsPrefetch trigger fail: " + t.getMessage());
            }
        });
    }

    /**
     * 播放请求发现当前分片已接近本代尾部时调用：带 3s 节流地异步重拉清单，
     * 让直播 playlist 滚动后继续往下预取。remember=false 避免刷新再刷新形成递归风暴。
     */
    public void refreshOnTail(String flowKey) {
        if (flowKey == null || !liveFlows.contains(flowKey)) return; // 点播静态清单无需刷新,防无效重复拉取
        Long last = lastTriggerMs.get(flowKey);
        long now = System.currentTimeMillis();
        if (last != null && now - last < REFRESH_THROTTLE_MS) return;
        lastTriggerMs.put(flowKey, now); // 先更新节流戳（内部刷新不再改它,避免递归风暴）
        String url = triggerUrls.get(flowKey);
        if (url == null) return;
        // 能走到这里的只可能是 liveFlows 里的直播流：强制沿用直播属性，避免刷新时清单恰好带 ENDLIST 被翻成点播
        triggerInternal(flowKey, url, triggerUas.get(flowKey), triggerHeaders.get(flowKey), false, Boolean.TRUE);
    }

    private static String tail(String s) {
        return s.substring(Math.max(0, s.length() - 30));
    }

    /** 清单响应：body 文本 + 跟随 302 后的最终 URL（用于拼接相对分片 URL）。 */
    private static final class HttpResponse {
        final String body;
        final String finalUrl;
        HttpResponse(String body, String finalUrl) { this.body = body; this.finalUrl = finalUrl; }
    }

    private HttpResponse httpGetText(String url, String ua, Map<String, String> headers) throws IOException {
        Request.Builder builder = new Request.Builder().url(url);
        applyHeaders(builder, ua, headers);
        Request req = builder.build();
        try (Response resp = client().newCall(req).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) return null;
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = resp.body().byteStream().read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > PLAYLIST_MAX_BYTES) return null; // 超限整份丢弃,不要截断清单
            }
            String finalUrl = resp.request().url().toString();
            return new HttpResponse(new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8), finalUrl);
        }
    }

    /** 从 master/variant 清单选 BANDWIDTH 最高的变体（绝对 URL）。 */
    private static String pickHighestBandwidthVariant(String text, String baseUri) {
        String dir;
        int slash = baseUri.lastIndexOf('/');
        dir = slash > 0 ? baseUri.substring(0, slash + 1) : baseUri;
        long best = -1;
        String bestUrl = null;
        String[] lines = text.split("\r?\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.startsWith("#EXT-X-STREAM-INF") && i + 1 < lines.length) {
                long bw = 0;
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("BANDWIDTH=(\\d+)").matcher(line);
                if (m.find()) {
                    try { bw = Long.parseLong(m.group(1)); } catch (Exception ignore) {}
                }
                String v = lines[i + 1].trim();
                if (v.startsWith("http")) {
                    if (bw > best) { best = bw; bestUrl = v; }
                } else if (!v.startsWith("#") && !v.isEmpty()) {
                    String abs = dir + v;
                    if (bw > best) { best = bw; bestUrl = abs; }
                }
            }
        }
        return bestUrl;
    }

    /** 从 HLS 媒体清单提取分片绝对 URL（去注释、绝对化、去重保序）。 */
    public static List<String> extractSegments(String playlistText, String baseUri) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        if (playlistText == null || baseUri == null) return java.util.Collections.emptyList();
        String base = baseUri;
        int slash = base.lastIndexOf('/');
        String dir = slash > 0 ? base.substring(0, slash + 1) : base;
        for (String raw : playlistText.split("\r?\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (line.toLowerCase().contains(".m3u8")) continue; // 变体清单不是分片
            String abs = line.startsWith("http://") || line.startsWith("https://")
                    ? line : dir + line;
            out.add(abs);
        }
        return new java.util.ArrayList<>(out);
    }

    public long cacheSize() {
        return cacheBytes.get();
    }

    /** 统计浮层：预取命中率（0~100，-1 表示尚无请求）。 */
    public int hitRatePercent() {
        long h = statHits.get(), m = statMisses.get();
        long total = h + m;
        return total == 0 ? -1 : (int) (h * 100 / total);
    }
    public long hitCount() { return statHits.get(); }
    /** 统计浮层：直播流独立预取命中率（0~100，-1 表示直播流尚无分片请求）。 */
    public int liveHitRatePercent() {
        long h = statLiveHits.get(), m = statLiveMisses.get();
        long total = h + m;
        return total == 0 ? -1 : (int) (h * 100 / total);
    }
    public long liveHitCount() { return statLiveHits.get(); }
    public String lastFlowKey() { return statLastFlowKey; }
    public int lastGeneration() { return statLastGeneration; }
    /** 当前缓存水位档位：0=饥饿 1=稳态 2=饱满（供浮层显示；自适应读因子接入后复用同档位）。 */
    public int currentTier() {
        long max = cacheMaxBytes.get();
        return tierOf(cacheBytes.get(), max);
    }

    /** 纯函数（便于单测）：缓存字节 / 上限 → 水位档位 0饥饿 / 1稳态 / 2饱满。 */
    static int tierOf(long bytes, long max) {
        if (max <= 0) return 0;
        double r = (double) bytes / max;
        return r < 0.3 ? 0 : (r < 0.8 ? 1 : 2);
    }

    /** 自适应读因子：当前缓存水位档位允许的在途下载数。
     *  饥饿(0)→配置上限（激进）；稳态(1)→2/3；饱满(2)→1/3，向下取整至少 1。
     *  降档不打断已在途任务，只影响新提交。 */
    public int allowedParallel() {
        return allowedParallel(configuredParallelCap(), currentTier());
    }

    /** 纯函数（便于单测）：给定并发上限与水位档位，返回允许的在途数。 */
    static int allowedParallel(int cap, int tier) {
        int capped = Math.max(1, Math.min(MAX_PREFETCH_PARALLEL, cap));
        int allowed = tier == 0 ? capped : (tier == 1 ? capped * 2 / 3 : capped / 3);
        return Math.max(1, Math.min(MAX_PREFETCH_PARALLEL, allowed));
    }

    /** 并发上限（激进档），走 Hawk 可配，1-10，默认 6；超出范围 clamp。 */
    public int configuredParallelCap() {
        try {
            int v = Hawk.get(HawkConfig.HLS_PREFETCH_PARALLEL, PREFETCH_PARALLEL);
            return Math.max(1, Math.min(MAX_PREFETCH_PARALLEL, v));
        } catch (Throwable t) {
            return PREFETCH_PARALLEL;
        }
    }

    /** 按 key 逐出单片（同步扣减计数与 LRU 序号）。 */
    private void evict(String uri) {
        byte[] removed = cache.remove(uri);
        if (removed != null) {
            cacheBytes.addAndGet(-removed.length);
            cacheSeq.remove(uri);
        }
    }

    /** 超上限时按写序最旧逐出，直到降到上限以内（不再整清）。持 cache 锁保证计数一致。 */
    private void evictLruIfNeeded() {
        synchronized (cache) {
            int limit = cacheMaxBytes.get();
            while (cacheBytes.get() > limit && !cache.isEmpty()) {
                String oldest = null;
                long min = Long.MAX_VALUE;
                for (String u : cache.keySet()) {
                    Long s = cacheSeq.get(u);
                    long seq = s == null ? 0 : s;
                    if (seq < min) { min = seq; oldest = u; }
                }
                if (oldest == null) break;
                evict(oldest);
            }
        }
    }

    private void download(String uri, String ua, Map<String, String> headers) {
        try {
            byte[] data = fetchWithRetry(uri, ua, headers);
            if (data != null) {
                cache.put(uri, data);
                cacheSeq.put(uri, seqGen.incrementAndGet());
                cacheBytes.addAndGet(data.length);
                evictLruIfNeeded(); // 按 LRU 逐出,不再整清
                LOG.i("HlsPrefetch OK " + (data.length / 1024) + "KB " + uri.substring(Math.max(0, uri.length() - 40)));
            } else {
                LOG.e("HlsPrefetch FAIL " + uri);
            }
        } catch (Throwable t) {
            LOG.e("HlsPrefetch error: " + t.getMessage());
        } finally {
            pending.remove(uri);
            inFlight.decrementAndGet();   // 自适应读因子：释放 permit
        }
    }

    private byte[] fetchWithRetry(String uri, String ua, Map<String, String> headers) {
        for (int i = 0; i < 3; i++) {
            try {
                Request.Builder builder = new Request.Builder().url(uri);
                applyHeaders(builder, ua, headers);
                Request req = builder.build();
                try (Response resp = client().newCall(req).execute()) {
                    if (!resp.isSuccessful() || resp.body() == null) return null;
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    byte[] buf = new byte[32 * 1024];
                    int n;
                    while ((n = resp.body().byteStream().read(buf)) > 0) {
                        bos.write(buf, 0, n);
                        if (bos.size() > SEG_MAX_BYTES) return null; // 超限整片丢弃,绝不返回截断数据
                    }
                    return bos.size() > 0 ? bos.toByteArray() : null;
                }
            } catch (IOException e) {
                try { Thread.sleep(500L * (i + 1)); } catch (InterruptedException ignore) { return null; }
            }
        }
        return null;
    }

    private static OkHttpClient client;
    private static OkHttpClient client() {
        if (client == null) {
            client = new OkHttpClient.Builder()
                    .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
                    .retryOnConnectionFailure(true)
                    .build();
        }
        return client;
    }

    private static String uaDefault() {
        return "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36";
    }

    /** null-safe 写入：null 值等价于删除，杜绝 ConcurrentHashMap.put(null) 的主线程 NPE。包内可见供单测直接验证。 */
    static <K, V> void putOrRemove(Map<K, V> map, K key, V value) {
        if (value == null) map.remove(key); else map.put(key, value);
    }

    /** trigger 记忆段的纯逻辑（抽出来可直接单测）：UA/headers 允许为 null。 */
    static void rememberTrigger(Map<String, Long> lastTriggerMs, Map<String, String> triggerUrls,
                                Map<String, String> triggerUas,
                                Map<String, Map<String, String>> triggerHeaders,
                                String flowKey, String url, String ua, Map<String, String> headers) {
        lastTriggerMs.put(flowKey, System.currentTimeMillis());
        triggerUrls.put(flowKey, url);
        putOrRemove(triggerUas, flowKey, ua);
        putOrRemove(triggerHeaders, flowKey, headers);
    }

    /** 给请求套用 UA（优先显式 ua）+ 播放侧透传的关键 header（Referer/Origin 等）。 */
    private static void applyHeaders(Request.Builder builder, String ua, Map<String, String> headers) {
        builder.header("User-Agent", ua != null && !ua.isEmpty() ? ua : uaDefault());
        if (headers == null) return;
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey() == null || e.getValue() == null) continue;
            // 只透传关键 header，避免 Cookie/Host 等被覆盖引发签名问题
            String k = e.getKey().toLowerCase();
            if ("user-agent".equals(k) || "referer".equals(k) || "origin".equals(k)) {
                if (k.equals("user-agent") && ua != null && !ua.isEmpty()) continue; // 显式 ua 优先
                builder.header(e.getKey(), e.getValue());
            }
        }
    }
}
