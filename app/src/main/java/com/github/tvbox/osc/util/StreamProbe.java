package com.github.tvbox.osc.util;

import com.github.tvbox.osc.bean.VodInfo;
import com.github.tvbox.osc.util.hls.HlsAdRules;
import com.github.tvbox.osc.util.hls.PlaylistFilter;
import com.github.tvbox.osc.util.media.PictureSizeParser;
import com.github.tvbox.osc.util.media.VideoQuality;
import com.github.tvbox.osc.util.net.SharedHttpClients;
import com.github.tvbox.osc.util.stream.SharedSegmentStream;
import com.github.tvbox.osc.util.stream.WarmMediaCache;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 视频流可播性探测、首片 SPS 真实画质解析与首片流共享预热引擎。
 *
 * <p>两种模式：
 * <ul>
 *     <li>{@link ProbeMode#LIGHT}：用于搜索页批量筛选，仅拉清单 + 64KB Range 探测可播性与 SPS，不建共享流；</li>
 *     <li>{@link ProbeMode#WARM_SHARE}：用于 SmartSourceResolver 与详情页线路探测，预热清单与 AES-128 Key 至
 *         {@link WarmMediaCache}，并对首个正片分片发起无 Range 全量流式下载写入 {@link SharedSegmentStream}，
 *         拿到真实宽高即立刻返回，后台继续补完首片供 ExoPlayer 零重复拉流直接接管。</li>
 * </ul>
 */
public final class StreamProbe {

    public enum Status {
        PLAYABLE,
        FAILED,
        UNVERIFIABLE
    }

    public enum ProbeMode {
        LIGHT,
        WARM_SHARE
    }

    public static final class Result {
        public final Status status;
        public final long latencyMs;
        public final String reason;
        public final String matchedFlag;
        public final VideoQuality quality;
        public final String resolvedPlayUrl;
        public final String warmedSegmentUrl;
        /** 首分片实测吞吐（KB/s）。0 表示未知（非分片流 / 未测到）。用于搜索结果红黄绿速标。 */
        public final int kbps;

        public Result(Status status, long latencyMs, String reason, String matchedFlag) {
            this(status, latencyMs, reason, matchedFlag, VideoQuality.UNKNOWN, null, null, 0);
        }

        public Result(Status status, long latencyMs, String reason, String matchedFlag,
                      VideoQuality quality, String resolvedPlayUrl, String warmedSegmentUrl) {
            this(status, latencyMs, reason, matchedFlag, quality, resolvedPlayUrl, warmedSegmentUrl, 0);
        }

        public Result(Status status, long latencyMs, String reason, String matchedFlag,
                      VideoQuality quality, String resolvedPlayUrl, String warmedSegmentUrl, int kbps) {
            this.status = status;
            this.latencyMs = latencyMs;
            this.reason = reason;
            this.matchedFlag = matchedFlag;
            this.quality = quality == null ? VideoQuality.UNKNOWN : quality;
            this.resolvedPlayUrl = resolvedPlayUrl;
            this.warmedSegmentUrl = warmedSegmentUrl;
            this.kbps = kbps;
        }

        public boolean isPlayable() {
            return status == Status.PLAYABLE;
        }

        public Result withFlag(String flag) {
            return new Result(status, latencyMs, reason, flag, quality, resolvedPlayUrl, warmedSegmentUrl, kbps);
        }
    }

    private static final class CacheEntry {
        final Result result;
        final long expireAt;

        CacheEntry(Result result, long expireAt) {
            this.result = result;
            this.expireAt = expireAt;
        }
    }

    private static final String DEFAULT_UA = "okHttp/Mod-1.5.0.0";
    private static final int MAX_MANIFEST_BYTES = 512 * 1024;
    private static final int LIGHT_PROBE_SEGMENT_BYTES = 64 * 1024;
    private static final int SPS_PROBE_MAX_BYTES = 192 * 1024;
    private static final int SPS_PROBE_STEP_BYTES = 16 * 1024;
    private static final long CACHE_TTL_PLAYABLE_MS = 10L * 60 * 1000;
    private static final long CACHE_TTL_FAILED_MS = 3L * 60 * 1000;
    private static final int MAX_CACHE_SIZE = 500;

    private static final Pattern RES_PATTERN = Pattern.compile("RESOLUTION=(\\d+)x(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern BW_PATTERN = Pattern.compile("BANDWIDTH=(\\d+)", Pattern.CASE_INSENSITIVE);

    private static final ConcurrentHashMap<String, CacheEntry> CACHE = new ConcurrentHashMap<>();

    private static final ExecutorService DRAIN_POOL = Executors.newFixedThreadPool(4, new ThreadFactory() {
        private int seq = 0;

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "warm-seg-drain-" + (++seq));
            t.setDaemon(true);
            return t;
        }
    });

    private StreamProbe() {
    }

    private static OkHttpClient httpClient() {
        return SharedHttpClients.streamProbeClient();
    }

    /** 判断 URL 是否是可直接探测的 HTTP(S) 媒体直链 */
    public static boolean isDirectStreamUrl(String url) {
        if (url == null) return false;
        String u = url.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://")) return false;
        String lower = stripQueryAndFragment(u).toLowerCase(Locale.ROOT);
        if (lower.endsWith(".m3u8") || lower.endsWith(".m3u")
                || lower.endsWith(".mp4") || lower.endsWith(".mkv")
                || lower.endsWith(".flv") || lower.endsWith(".ts")
                || lower.endsWith(".webm") || lower.endsWith(".mov")) {
            return true;
        }
        return u.toLowerCase(Locale.ROOT).contains(".m3u8");
    }

    public static boolean isHlsUrl(String url) {
        if (url == null) return false;
        String lower = url.trim().toLowerCase(Locale.ROOT);
        String clean = stripQueryAndFragment(lower);
        return clean.endsWith(".m3u8") || clean.endsWith(".m3u") || lower.contains(".m3u8");
    }

    /** 探测单条播放 URL 的真实可播性（默认 LIGHT 模式） */
    public static Result probeUrl(String url, Map<String, String> headers, AtomicBoolean cancelled) {
        return probeUrl(url, headers, null, ProbeMode.LIGHT, null, cancelled);
    }

    /** 探测单条播放 URL，支持指定 LIGHT / WARM_SHARE 模式与探源分组 ID。 */
    public static Result probeUrl(String url, Map<String, String> headers, String sourceKey,
                                  ProbeMode mode, String probeGroupId, AtomicBoolean cancelled) {
        return probe(url, headers, sourceKey, mode, probeGroupId, cancelled, false);
    }

    /** 绕过缓存做一次新鲜探测（卡顿换线建议用，避免旧缓存误判）。 */
    public static Result probeFresh(String url, String site, AtomicBoolean cancelled) {
        return probe(url, null, site, ProbeMode.LIGHT, null, cancelled, true);
    }

    private static Result probe(String url, Map<String, String> headers, String sourceKey,
                                ProbeMode mode, String probeGroupId, AtomicBoolean cancelled, boolean fresh) {
        if (cancelled != null && cancelled.get()) {
            return new Result(Status.FAILED, 0, "cancelled", null);
        }
        if (url == null || url.trim().isEmpty()) {
            return new Result(Status.FAILED, 0, "empty url", null);
        }
        if (ContentSafetyFilter.isBlockedMediaUrl(url)) {
            return new Result(Status.FAILED, 0, "blocked adult host", null);
        }
        String trimmed = url.trim();
        if (!isDirectStreamUrl(trimmed)) {
            return new Result(Status.UNVERIFIABLE, 0, "not direct stream", null);
        }

        // LIGHT 模式命中缓存直接返回；WARM_SHARE 模式若缓存已失效或未预热则继续预热
        long now = System.currentTimeMillis();
        CacheEntry cached = fresh ? null : CACHE.get(trimmed);
        if (cached != null && cached.expireAt > now) {
            if (mode == ProbeMode.LIGHT || !cached.result.isPlayable()) {
                return cached.result;
            }
            if (WarmMediaCache.get().getWarmed(trimmed, false) != null) {
                return cached.result;
            }
        }

        long start = System.currentTimeMillis();
        Result res = isHlsUrl(trimmed)
                ? probeHls(trimmed, headers, sourceKey, mode, probeGroupId, cancelled, start)
                : probeDirectBinary(trimmed, headers, cancelled, start);

        if (cancelled == null || !cancelled.get()) {
            putCache(trimmed, res);
        }
        return res;
    }

    public static Result probeVod(VodInfo vodInfo, String sourceKey, int maxLinesToTry, AtomicBoolean cancelled) {
        return probeVod(vodInfo, sourceKey, maxLinesToTry, ProbeMode.LIGHT, null, cancelled);
    }

    /**
     * 探测一部影片的线路列表（应先经 LineOrder.apply 排序）。
     * 最多顺次探测 maxLinesToTry 条直链线路，一旦有线路测通立即返回 PLAYABLE + 命中线路名 + 实测画质。
     */
    public static Result probeVod(VodInfo vodInfo, String sourceKey, int maxLinesToTry,
                                  ProbeMode mode, String probeGroupId, AtomicBoolean cancelled) {
        if (vodInfo == null || vodInfo.seriesFlags == null || vodInfo.seriesMap == null
                || vodInfo.seriesFlags.isEmpty()) {
            return new Result(Status.FAILED, 0, "empty playlist", null);
        }
        int tried = 0;
        boolean sawUnverifiable = false;
        String firstUnverifiableFlag = null;
        Result lastFailure = null;

        for (VodInfo.VodSeriesFlag flag : vodInfo.seriesFlags) {
            if (cancelled != null && cancelled.get()) {
                return new Result(Status.FAILED, 0, "cancelled", null);
            }
            List<VodInfo.VodSeries> list = vodInfo.seriesMap.get(flag.name);
            if (list == null || list.isEmpty()) continue;
            String url = list.get(0).url;
            if (!isDirectStreamUrl(url)) {
                if (!sawUnverifiable) {
                    sawUnverifiable = true;
                    firstUnverifiableFlag = flag.name;
                }
                continue;
            }
            if (tried >= maxLinesToTry) break;
            tried++;

            Result r = probeUrl(url, null, sourceKey, mode, probeGroupId, cancelled);
            if (r.isPlayable()) {
                if (sourceKey != null) {
                    SiteQualityStore.recordProbeSuccess(sourceKey, r.latencyMs, r.quality);
                    SiteQualityStore.recordProbeSuccess(SiteQualityStore.lineKey(sourceKey, flag.name), r.latencyMs, r.quality);
                }
                return r.withFlag(flag.name);
            } else if (r.status == Status.FAILED && (cancelled == null || !cancelled.get())) {
                lastFailure = r;
                if (sourceKey != null) {
                    SiteQualityStore.recordProbeFailure(SiteQualityStore.lineKey(sourceKey, flag.name));
                }
            }
        }

        if (tried > 0 && !sawUnverifiable) {
            if (sourceKey != null && (cancelled == null || !cancelled.get())) {
                SiteQualityStore.recordProbeFailure(sourceKey);
            }
            return lastFailure != null ? lastFailure : new Result(Status.FAILED, 0, "all direct lines failed", null);
        }
        if (sawUnverifiable) {
            return new Result(Status.UNVERIFIABLE, 0, "needs parser", firstUnverifiableFlag);
        }
        return new Result(Status.FAILED, 0, "no playable line", null);
    }

    private static Result probeHls(String url, Map<String, String> headers, String sourceKey,
                                   ProbeMode mode, String probeGroupId, AtomicBoolean cancelled, long startMs) {
        try {
            FetchResult manifest = fetchBytes(url, headers, MAX_MANIFEST_BYTES, false, cancelled);
            if (manifest == null) {
                return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "manifest unreachable", null);
            }
            String text = stripBom(new String(manifest.bytes, StandardCharsets.UTF_8));
            if (!text.startsWith("#EXTM3U")) {
                return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "not m3u8", null);
            }

            WarmMediaCache warmCache = WarmMediaCache.get();
            boolean preserveTimeline = false;
            String mediaText = text;
            String mediaBase = manifest.finalUrl;
            String mediaReqUrl = url;

            if (mode == ProbeMode.WARM_SHARE) {
                warmCache.putWarmed(url, manifest.finalUrl, manifest.contentType, manifest.bytes, true);
                warmCache.registerContext(url, sourceKey, false);
                warmCache.registerContext(manifest.finalUrl, sourceKey, false);
            }

            // Master Playlist：检测分离音轨/字幕轨，并按 RESOLUTION/BANDWIDTH 优选最接近 1080P 的子清单
            if (isMasterPlaylist(text)) {
                preserveTimeline = PlaylistFilter.hasSynchronizedTracks(text);
                String subUri = selectBestVariantUri(text, manifest.finalUrl);
                if (subUri == null) {
                    return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "empty master playlist", null);
                }
                FetchResult sub = fetchBytes(subUri, headers, MAX_MANIFEST_BYTES, false, cancelled);
                if (sub == null) {
                    return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "sub-playlist unreachable", null);
                }
                mediaText = stripBom(new String(sub.bytes, StandardCharsets.UTF_8));
                mediaBase = sub.finalUrl;
                mediaReqUrl = subUri;
                if (!mediaText.startsWith("#EXTM3U")) {
                    return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "sub-playlist invalid", null);
                }
                if (mode == ProbeMode.WARM_SHARE) {
                    warmCache.putWarmed(subUri, sub.finalUrl, sub.contentType, sub.bytes, true);
                    warmCache.registerContext(subUri, sourceKey, preserveTimeline);
                    warmCache.registerContext(sub.finalUrl, sourceKey, preserveTimeline);
                }
            }

            // 先用 PlaylistFilter 过滤广告，确保探测和预热的是真正的首个正片分片
            HlsAdRules.SiteRule rule = HlsAdRules.matchRule(sourceKey, mediaBase);
            List<String> hostRegex = HlsAdRules.getHostRegexRules(mediaBase);
            PlaylistFilter.FilterResult filtered = PlaylistFilter.filterPlaylist(
                    mediaText, mediaBase, rule, hostRegex, preserveTimeline);
            String effectivePlaylist = filtered.modified ? filtered.text : mediaText;

            // 超短 VOD 假片拦截（如 24 秒色情引流片/占位提示视频，直播流不受影响）
            boolean allowShortDrama = sourceKey != null && sourceKey.toLowerCase(Locale.ROOT).contains("wwzy");
            if (ContentSafetyFilter.isSuspectShortVodManifest(effectivePlaylist, allowShortDrama)) {
                return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "suspect short vod", null);
            }

            PlaylistFilter.FirstSegment firstSeg = PlaylistFilter.extractFirstSegment(effectivePlaylist, mediaBase);
            if (firstSeg == null || firstSeg.url == null || firstSeg.url.isEmpty()) {
                return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "no segment in m3u8", null);
            }
            if (ContentSafetyFilter.isBlockedMediaUrl(firstSeg.url)) {
                return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "blocked adult segment host", null);
            }

            // 若首片是 AES-128 加密，拉取 16B Key 供 SPS 解密并预热进缓存
            byte[] aesKeyBytes = null;
            if (!firstSeg.sealed && firstSeg.aesKeyUrl != null) {
                FetchResult keyRes = fetchBytes(firstSeg.aesKeyUrl, headers, 64, false, cancelled);
                if (keyRes != null && keyRes.bytes.length == 16) {
                    aesKeyBytes = keyRes.bytes;
                    if (mode == ProbeMode.WARM_SHARE) {
                        warmCache.putWarmed(firstSeg.aesKeyUrl, keyRes.finalUrl, keyRes.contentType, keyRes.bytes, true);
                    }
                }
            }

            if (mode == ProbeMode.WARM_SHARE) {
                return probeAndWarmSegment(firstSeg, aesKeyBytes, headers, mediaReqUrl, probeGroupId, cancelled, startMs);
            }

            // LIGHT 模式：仅 Range 拉前 64KB 校验非 HTML 并解析 SPS
            FetchResult seg = fetchBytes(firstSeg.url, headers, LIGHT_PROBE_SEGMENT_BYTES, true, cancelled);
            if (seg == null || seg.bytes.length == 0) {
                return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "segment unreachable", null);
            }
            if (looksLikeHtmlPage(seg.contentType, seg.bytes)) {
                return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "segment is html", null);
            }
            VideoQuality quality = parseSegmentQuality(seg.bytes, seg.bytes.length, aesKeyBytes, firstSeg.aesIv);
            int kbps = kbpsOf(seg.bytes.length, seg.elapsedMs);
            return new Result(Status.PLAYABLE, System.currentTimeMillis() - startMs, "ok", null,
                    quality, mediaReqUrl, null, kbps);
        } catch (Throwable t) {
            return new Result(Status.FAILED, System.currentTimeMillis() - startMs, t.getClass().getSimpleName(), null);
        }
    }

    /**
     * WARM_SHARE 模式核心：对首片发无 Range 全量 GET，边写 SharedSegmentStream 边在前 192KB 增量解析 SPS，
     * 拿到真实画质或达上限后立即返回 PLAYABLE，剩余字节交后台线程继续补完供 ExoPlayer 接管。
     */
    private static Result probeAndWarmSegment(PlaylistFilter.FirstSegment firstSeg, byte[] aesKey,
                                              Map<String, String> headers, String resolvedPlayUrl,
                                              String probeGroupId, AtomicBoolean cancelled, long startMs) throws IOException {
        if (cancelled != null && cancelled.get()) {
            return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "cancelled", null);
        }
        Request req = buildRequest(firstSeg.url, headers, -1);
        final Call call = httpClient().newCall(req);
        final Response resp = call.execute();
        boolean handoffToBackground = false;
        try {
            if (cancelled != null && cancelled.get()) {
                return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "cancelled", null);
            }
            int code = resp.code();
            if (code < 200 || code >= 300) {
                return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "http " + code, null);
            }
            final ResponseBody body = resp.body();
            if (body == null) {
                return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "empty body", null);
            }
            final String finalUrl = resp.request().url().toString();
            final String contentType = resp.header("Content-Type", "");
            final long contentLength = body.contentLength();
            final InputStream is = body.byteStream();

            final SharedSegmentStream shared = new SharedSegmentStream(firstSeg.url, finalUrl, contentType, contentLength);
            shared.setCancelHook(call::cancel);
            WarmMediaCache.get().registerShared(firstSeg.url, probeGroupId, shared, call);

            ByteArrayOutputStream headBuf = new ByteArrayOutputStream(32 * 1024);
            byte[] chunk = new byte[8192];
            int nextSpsThreshold = SPS_PROBE_STEP_BYTES;
            VideoQuality quality = VideoQuality.UNKNOWN;
            boolean eof = false;
            boolean sharedStopped = false;

            while (headBuf.size() < SPS_PROBE_MAX_BYTES) {
                if (cancelled != null && cancelled.get()) {
                    shared.abort();
                    WarmMediaCache.get().unregisterShared(firstSeg.url, shared);
                    return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "cancelled", null);
                }
                int n = is.read(chunk);
                if (n < 0) {
                    eof = true;
                    break;
                }
                if (n == 0) continue;

                // 首包检查 HTML 错误页
                if (headBuf.size() == 0 && looksLikeHtmlPage(contentType, slice(chunk, n))) {
                    shared.abort();
                    WarmMediaCache.get().unregisterShared(firstSeg.url, shared);
                    return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "segment is html", null);
                }
                headBuf.write(chunk, 0, n);
                if (!shared.write(chunk, 0, n)) {
                    WarmMediaCache.get().unregisterShared(firstSeg.url, shared);
                    sharedStopped = true;
                    break;
                }
                if (headBuf.size() >= nextSpsThreshold) {
                    byte[] snap = headBuf.toByteArray();
                    quality = parseSegmentQuality(snap, snap.length, aesKey, firstSeg.aesIv);
                    if (quality.isKnown()) {
                        break;
                    }
                    nextSpsThreshold += SPS_PROBE_STEP_BYTES;
                }
            }

            if (headBuf.size() == 0) {
                shared.abort();
                WarmMediaCache.get().unregisterShared(firstSeg.url, shared);
                return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "empty segment", null);
            }

            if (sharedStopped || shared.isFailed()) {
                if (cancelled != null && cancelled.get()) {
                    return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "cancelled", null);
                }
                if (!quality.isKnown()) {
                    byte[] snap = headBuf.toByteArray();
                    quality = parseSegmentQuality(snap, snap.length, aesKey, firstSeg.aesIv);
                }
                return new Result(Status.PLAYABLE, System.currentTimeMillis() - startMs, "ok", null,
                        quality, resolvedPlayUrl, null);
            }

            if (!quality.isKnown()) {
                byte[] snap = headBuf.toByteArray();
                quality = parseSegmentQuality(snap, snap.length, aesKey, firstSeg.aesIv);
            }

            if (eof) {
                byte[] completed = shared.end();
                if (completed != null && completed.length > 0) {
                    WarmMediaCache.get().putWarmed(firstSeg.url, finalUrl, contentType, completed, false);
                }
                WarmMediaCache.get().unregisterShared(firstSeg.url, shared);
            } else {
                // 后台继续补完该首片，播放器可立即通过 SharedSegmentStream 接管
                handoffToBackground = true;
                DRAIN_POOL.execute(() -> drainSharedStream(firstSeg.url, finalUrl, contentType, resp, is, shared));
            }

            return new Result(Status.PLAYABLE, System.currentTimeMillis() - startMs, "ok", null,
                    quality, resolvedPlayUrl, firstSeg.url);
        } finally {
            if (!handoffToBackground) {
                try {
                    resp.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void drainSharedStream(String url, String finalUrl, String contentType,
                                          Response resp, InputStream is, SharedSegmentStream shared) {
        try {
            byte[] buf = new byte[16384];
            while (true) {
                int n = is.read(buf);
                if (n < 0) {
                    byte[] completed = shared.end();
                    if (completed != null && completed.length > 0) {
                        WarmMediaCache.get().putWarmed(url, finalUrl, contentType, completed, false);
                    }
                    break;
                }
                if (n > 0 && !shared.write(buf, 0, n)) {
                    break;
                }
            }
        } catch (Throwable t) {
            shared.fail(t);
        } finally {
            WarmMediaCache.get().unregisterShared(url, shared);
            try {
                resp.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static Result probeDirectBinary(String url, Map<String, String> headers, AtomicBoolean cancelled, long startMs) {
        try {
            FetchResult data = fetchBytes(url, headers, LIGHT_PROBE_SEGMENT_BYTES, true, cancelled);
            if (data == null || data.bytes.length == 0) {
                return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "stream unreachable", null);
            }
            if (looksLikeHtmlPage(data.contentType, data.bytes)) {
                return new Result(Status.FAILED, System.currentTimeMillis() - startMs, "html response", null);
            }
            VideoQuality quality = PictureSizeParser.parse(data.bytes, data.bytes.length);
            return new Result(Status.PLAYABLE, System.currentTimeMillis() - startMs, "ok", null,
                    quality, data.finalUrl, null);
        } catch (Throwable t) {
            return new Result(Status.FAILED, System.currentTimeMillis() - startMs, t.getClass().getSimpleName(), null);
        }
    }

    private static VideoQuality parseSegmentQuality(byte[] bytes, int len, byte[] aesKey, byte[] aesIv) {
        if (bytes == null || len < 16) return VideoQuality.UNKNOWN;
        if (aesKey != null && aesIv != null) {
            byte[] clear = PictureSizeParser.clearHead(bytes, len, aesKey, aesIv);
            if (clear != null) {
                return PictureSizeParser.parse(clear, clear.length);
            }
            return VideoQuality.UNKNOWN;
        }
        return PictureSizeParser.parse(bytes, len);
    }

    private static final class FetchResult {
        final String finalUrl;
        final String contentType;
        final byte[] bytes;
        /** 本次下载耗时（毫秒），用于换算首分片吞吐 KB/s */
        final long elapsedMs;

        FetchResult(String finalUrl, String contentType, byte[] bytes) {
            this(finalUrl, contentType, bytes, 0L);
        }

        FetchResult(String finalUrl, String contentType, byte[] bytes, long elapsedMs) {
            this.finalUrl = finalUrl;
            this.contentType = contentType;
            this.bytes = bytes;
            this.elapsedMs = elapsedMs;
        }
    }

    /** 由「拉到的字节数 + 耗时」换算吞吐 KB/s；耗时 0 或字节 0 时返回 0（未知）。 */
    static int kbpsOf(int byteCount, long elapsedMs) {
        if (byteCount <= 0 || elapsedMs <= 0) return 0;
        return (int) ((byteCount / 1024.0) / (elapsedMs / 1000.0));
    }

    private static Request buildRequest(String url, Map<String, String> headers, int rangeMaxBytes) {
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("User-Agent", DEFAULT_UA);
        if (rangeMaxBytes > 0) {
            builder.header("Range", "bytes=0-" + (rangeMaxBytes - 1));
        }
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    builder.header(e.getKey(), e.getValue());
                }
            }
        }
        return builder.build();
    }

    private static FetchResult fetchBytes(String url, Map<String, String> headers, int maxBytes,
                                          boolean useRange, AtomicBoolean cancelled) throws IOException {
        if (cancelled != null && cancelled.get()) return null;
        Request req = buildRequest(url, headers, useRange ? maxBytes : -1);
        Call call = httpClient().newCall(req);
        long t0 = android.os.SystemClock.elapsedRealtime();
        try (Response resp = call.execute()) {
            if (cancelled != null && cancelled.get()) return null;
            int code = resp.code();
            if (code < 200 || code >= 300) return null;
            ResponseBody body = resp.body();
            if (body == null) return null;
            byte[] bytes = readUpTo(body.byteStream(), maxBytes, cancelled);
            String finalUrl = resp.request().url().toString();
            String ct = resp.header("Content-Type", "");
            long elapsed = android.os.SystemClock.elapsedRealtime() - t0;
            return new FetchResult(finalUrl, ct, bytes, elapsed);
        }
    }

    private static byte[] readUpTo(InputStream is, int maxBytes, AtomicBoolean cancelled) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.min(maxBytes, 8192));
        byte[] buf = new byte[4096];
        int remaining = maxBytes;
        while (remaining > 0) {
            if (cancelled != null && cancelled.get()) break;
            int n = is.read(buf, 0, Math.min(buf.length, remaining));
            if (n <= 0) break;
            bos.write(buf, 0, n);
            remaining -= n;
        }
        return bos.toByteArray();
    }

    private static byte[] slice(byte[] buf, int len) {
        byte[] out = new byte[len];
        System.arraycopy(buf, 0, out, 0, len);
        return out;
    }

    // ---- 纯逻辑工具方法（直接由单元测试覆盖） ----

    static boolean isMasterPlaylist(String text) {
        return text != null && text.contains("#EXT-X-STREAM-INF");
    }

    static String stripBom(String text) {
        if (text == null) return "";
        String s = text;
        if (s.startsWith("\uFEFF")) s = s.substring(1);
        return s.trim();
    }

    /**
     * 从 Master Playlist 解析全部 #EXT-X-STREAM-INF，优选最接近 1080P 的子清单。
     * 无 RESOLUTION/BANDWIDTH 属性时退回第一条子清单 URI。
     */
    public static String selectBestVariantUri(String masterText, String baseUrl) {
        if (masterText == null || masterText.isEmpty()) return null;
        String[] lines = masterText.split("\\r?\\n");
        String bestUri = null;
        int bestScore = Integer.MIN_VALUE;
        long bestBandwidth = -1;

        boolean expectUri = false;
        int curScore = 0;
        long curBw = 0;

        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                expectUri = true;
                curScore = 0;
                curBw = 0;
                Matcher rm = RES_PATTERN.matcher(line);
                if (rm.find()) {
                    try {
                        int w = Integer.parseInt(rm.group(1));
                        int h = Integer.parseInt(rm.group(2));
                        VideoQuality.Tier tier = VideoQuality.classify(w, h);
                        curScore = variantScore(tier);
                    } catch (NumberFormatException ignored) {
                    }
                }
                Matcher bm = BW_PATTERN.matcher(line);
                if (bm.find()) {
                    try {
                        curBw = Long.parseLong(bm.group(1));
                    } catch (NumberFormatException ignored) {
                    }
                }
                continue;
            }
            if (line.startsWith("#")) continue;
            if (expectUri) {
                expectUri = false;
                String resolved = resolveUrl(baseUrl, line);
                if (bestUri == null || curScore > bestScore || (curScore == bestScore && curBw > bestBandwidth)) {
                    bestUri = resolved;
                    bestScore = curScore;
                    bestBandwidth = curBw;
                }
            }
        }
        return bestUri != null ? bestUri : extractFirstMediaUri(masterText, baseUrl);
    }

    private static int variantScore(VideoQuality.Tier tier) {
        switch (tier) {
            case FHD_1080P:
                return 40;
            case UHD_4K:
                return 35;
            case HD_720P:
                return 30;
            case SD_LOW:
                return 10;
            default:
                return 20;
        }
    }

    /** 从 m3u8 文本提取第一条非注释 URI，并按 baseUrl 解析相对路径 */
    public static String extractFirstMediaUri(String playlistText, String baseUrl) {
        if (playlistText == null || playlistText.isEmpty()) return null;
        String[] lines = playlistText.split("\\r?\\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            return resolveUrl(baseUrl, line);
        }
        return null;
    }

    static String resolveUrl(String baseUrl, String target) {
        if (target == null || target.isEmpty()) return null;
        if (target.startsWith("http://") || target.startsWith("https://")) return target;
        if (baseUrl == null || baseUrl.isEmpty()) return target;
        try {
            return URI.create(baseUrl).resolve(target).toString();
        } catch (Throwable ignored) {
            return target;
        }
    }

    static boolean looksLikeHtmlPage(String contentType, byte[] bytes) {
        if (contentType != null && contentType.toLowerCase(Locale.ROOT).contains("text/html")) {
            return true;
        }
        if (bytes == null || bytes.length < 5) return false;
        int len = Math.min(bytes.length, 64);
        String head = new String(bytes, 0, len, StandardCharsets.UTF_8).trim().toLowerCase(Locale.ROOT);
        return head.startsWith("<!doctype html") || head.startsWith("<html") || head.startsWith("<head");
    }

    private static String stripQueryAndFragment(String url) {
        int q = url.indexOf('?');
        int h = url.indexOf('#');
        int cut = -1;
        if (q >= 0 && h >= 0) cut = Math.min(q, h);
        else if (q >= 0) cut = q;
        else if (h >= 0) cut = h;
        return cut >= 0 ? url.substring(0, cut) : url;
    }

    private static void putCache(String url, Result res) {
        if (CACHE.size() >= MAX_CACHE_SIZE) {
            CACHE.clear();
        }
        long ttl = res.isPlayable() ? CACHE_TTL_PLAYABLE_MS : CACHE_TTL_FAILED_MS;
        CACHE.put(url, new CacheEntry(res, System.currentTimeMillis() + ttl));
    }

    public static void clearCache() {
        CACHE.clear();
    }
}
