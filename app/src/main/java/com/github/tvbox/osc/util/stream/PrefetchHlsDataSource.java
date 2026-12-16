package com.github.tvbox.osc.util.stream;

import android.net.Uri;

import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.HttpDataSource;

import com.github.tvbox.osc.util.LOG;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 透明包装层（read 模式）：挂在现有 {@code WarmMediaDataSource} 之外，只做一件事——
 * HLS 分片请求先查 {@link HlsSegmentPrefetcher} 内存缓存，命中则以内存字节流零网络返回，
 * 未命中或非分片请求一律透传内层，行为与不挂预取时完全一致。
 *
 * <p>预取本身由 {@link HlsSegmentPrefetcher#trigger} 在起播/换台时独立发起（与播放管线解耦），
 * 本层不读清单、不重开流，对现有探源/去广告/302 session 机制零干扰。
 */
@UnstableApi
public final class PrefetchHlsDataSource extends BaseDataSource implements HttpDataSource {

    private final HttpDataSource inner;
    private final String flowKey;

    private boolean opened = false;
    private boolean innerOpened = false;  // 内层（真实网络流）是否已 open
    private byte[] hitBytes;   // 非 null = 本次 open 命中预取缓存，read 走内存
    private int hitPos;
    private Uri hitUri;

    private PrefetchHlsDataSource(HttpDataSource inner, String flowKey) {
        super(/* isNetwork= */ true);
        this.inner = inner;
        this.flowKey = flowKey;
    }

    @Override
    public long open(DataSpec dataSpec) throws HttpDataSourceException {
        opened = false;
        hitBytes = null;
        hitUri = null;
        transferInitializing(dataSpec); // TransferListener 挂在 wrapper 上,由本层上报,恢复带宽统计
        String url = dataSpec.uri != null ? dataSpec.uri.toString() : "";

        if (isSegmentUrl(url)) {
            HlsSegmentPrefetcher prefetcher = HlsSegmentPrefetcher.get();
            byte[] hit = prefetcher.take(flowKey, url);
            if (hit != null) {
                // 命中只服务 position==0 && 长度未知的请求:带 range 的切片读取必须用真实网络流,
                // 否则会把整片从头喂给播放器导致音画错位。
                if (dataSpec.position == 0 && dataSpec.length == C.LENGTH_UNSET) {
                    hitBytes = hit;
                    hitPos = 0;
                    hitUri = dataSpec.uri;
                    opened = true;
                    transferStarted(dataSpec);
                    LOG.i("PrefetchHls HIT " + (hit.length / 1024) + "KB");
                    return 0;
                }
                // 有 position/length 的分片:分片接近代尾时触发刷新,让直播继续预取后续片
                maybeRefreshTail(prefetcher, flowKey, url);
            } else if (isNearGenerationTail(prefetcher, flowKey, url)) {
                // 未命中且本片是代尾:异步重拉清单,避免直播预取一次就停
                maybeRefreshTail(prefetcher, flowKey, url);
            }
        }

        long pos = inner.open(dataSpec);
        opened = true;
        innerOpened = true;
        transferStarted(dataSpec);
        return pos;
    }

    /** 当前分片是否落在本代最后 PREFETCH_TAIL 片内（直播滚动清单的尾巴）。 */
    private static boolean isNearGenerationTail(HlsSegmentPrefetcher prefetcher, String flowKey, String url) {
        return prefetcher.isTailSegment(flowKey, url);
    }

    private static void maybeRefreshTail(HlsSegmentPrefetcher prefetcher, String flowKey, String url) {
        if (isNearGenerationTail(prefetcher, flowKey, url)) {
            prefetcher.refreshOnTail(flowKey); // 内部 3s 节流,防递归/风暴
        }
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws HttpDataSourceException {
        if (length == 0) return 0;
        if (hitBytes != null) {
            if (hitPos >= hitBytes.length) return C.RESULT_END_OF_INPUT;
            int toCopy = Math.min(length, hitBytes.length - hitPos);
            System.arraycopy(hitBytes, hitPos, buffer, offset, toCopy);
            hitPos += toCopy;
            bytesTransferred(toCopy);
            return toCopy;
        }
        int n = inner.read(buffer, offset, length);
        if (n > 0) bytesTransferred(n);
        return n;
    }

    @Override
    public void close() {
        hitBytes = null;
        hitPos = 0;
        hitUri = null;
        boolean wasOpened = opened;
        opened = false;
        boolean wasInner = innerOpened;
        innerOpened = false;
        if (wasOpened) transferEnded();
        if (wasInner) {
            try {
                inner.close();
            } catch (Exception ignored) {
            }
        }
    }

    @Nullable
    @Override
    public Uri getUri() {
        if (hitUri != null) return hitUri;
        return innerOpened ? inner.getUri() : null;
    }

    @Override
    public int getResponseCode() {
        if (hitBytes != null) return 200;
        return innerOpened ? inner.getResponseCode() : 200;
    }

    @Override
    public Map<String, List<String>> getResponseHeaders() {
        if (hitBytes != null) return Collections.emptyMap();
        return innerOpened ? inner.getResponseHeaders() : Collections.emptyMap();
    }

    // ---- HttpDataSource 请求属性：转发内层 ----
    @Override public void setRequestProperty(String name, String value) { inner.setRequestProperty(name, value); }
    @Override public void clearRequestProperty(String name) { inner.clearRequestProperty(name); }
    @Override public void clearAllRequestProperties() { inner.clearAllRequestProperties(); }

    private static boolean isSegmentUrl(String url) {
        String u = url.toLowerCase();
        if (u.contains("m3u8")) return false;
        return u.contains(".ts") || u.contains(".m4s") || u.contains(".m4a") || u.contains(".aac");
    }

    /** 包装内层 {@link HttpDataSource.Factory}（已带 UA/Header/代理）。HlsMediaSource.Factory 接受 DataSource.Factory。 */
    public static final class Factory implements DataSource.Factory {
        private final HttpDataSource.Factory innerFactory;
        private final String flowKey;

        public Factory(HttpDataSource.Factory innerFactory, String flowKey) {
            this.innerFactory = innerFactory;
            this.flowKey = flowKey;
        }

        @Override
        public PrefetchHlsDataSource createDataSource() {
            return new PrefetchHlsDataSource(innerFactory.createDataSource(), flowKey);
        }
    }
}
