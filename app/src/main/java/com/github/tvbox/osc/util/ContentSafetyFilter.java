package com.github.tvbox.osc.util;

import java.net.URI;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 家庭大屏安全硬拦截器（纯 Java，无 Android 依赖）。
 *
 * <p>只保留「防投毒 / 防劫持」三层，<b>不再做内容分级过滤</b>（2026-12-13 按用户要求摘除）：
 * <ol>
 *     <li>已知投毒/不可信站点黑名单（如 {@code myzy}）；</li>
 *     <li>流地址色情/博彩域名硬拦截（如 {@code 18xav.cc}、{@code bet365.com}），防清单被投毒后跳转；</li>
 *     <li>点播 VOD 清单超短假片拦截（含 {@code #EXT-X-ENDLIST} 且总时长 &lt; 90 秒，防引流短片抢跑）。</li>
 * </ol>
 *
 * <p>已移除：伦理/成人/三级分类过滤、成人分类名剔除、电影解说条目过滤。
 * 这些属于「内容分级」判断，个人使用时只会误伤正常分类与条目，且关键词匹配本身拦不住真正的越界内容。
 */
public final class ContentSafetyFilter {

    /** 点播 VOD（非短剧）最小合理时长（秒）：24 秒引流片/占位提示片直接拦截 */
    public static final double MIN_VOD_DURATION_SECONDS = 90.0;
    /** 短剧单集最小合理时长（秒） */
    public static final double MIN_SHORT_DRAMA_DURATION_SECONDS = 30.0;

    private static final Set<String> BLOCKED_SOURCE_KEYS = new HashSet<>(Arrays.asList(
            "myzy"
    ));

    /** 精准匹配已知色情/成人域名特征，避免误伤正常域名（如 avatar / java） */
    private static final Pattern BLOCKED_HOST_PATTERN = Pattern.compile(
            "(?:^|[.-])(?:18xav|18av|99av|91porn|pornhub|xvideos|xnxx|sehuatang|caoliu|hentai|51cg|javdb|javbus|missav|jable|madou|avtb|avhd|sex8|porn|xxx|adult)(?:$|[.-]|\\d)",
            Pattern.CASE_INSENSITIVE
    );

    /**
     * 博彩/彩票/网投标题与分类特征（防源数据污染）。
     * 单列强特征词（博彩/六合彩/沙庭 等）直接命中；
     * 易误伤的词（澳门/龙虎/彩票直播）要求搭配赌投语境词，避免误伤正片片名。
     */
    private static final Pattern GAMBLING_TITLE_PATTERN = Pattern.compile(
            "博彩|賭博|賭場|赌场|赌博|六合彩|沙庭|沙廷|开元棋牌|网投|百家乐|轮盘|老虎机|"
                    + "真人娱乐|真人荷官|ag真人|ag真龙|bet365|bet168|888casino|888bet|kaiyun|kayun|"
                    + "彩票|开奖|龙虎(赌|投注|娱乐|直播)|澳门(赌场|娱乐|国际|彩票|开奖|投注|官网|皇冠|威尼斯|金沙)",
            Pattern.CASE_INSENSITIVE
    );

    /** 博彩/彩票/网投域名特征（流地址拦截，只留精确品牌，避免误伤 ag28/mg1234 等正常标签） */
    private static final Pattern GAMBLING_HOST_PATTERN = Pattern.compile(
            "(?:^|[.-])(?:bet[0-9]{1,3}|188bet|28bet|888bet|918kiss|kaiyun|kayun|casino|baccarat|mg888|ag888|ag88)(?:$|[.-])",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern EXTINF_PATTERN = Pattern.compile("#EXTINF:\\s*([0-9]+(?:\\.[0-9]+)?)");

    private ContentSafetyFilter() {
    }

    public static boolean isBlockedSourceKey(String sourceKey) {
        if (sourceKey == null || sourceKey.trim().isEmpty()) return false;
        return BLOCKED_SOURCE_KEYS.contains(sourceKey.trim().toLowerCase(Locale.ROOT));
    }

    /** 检查播放 URL 或清单内分片 URL 是否指向色情/成人/博彩域名 */
    public static boolean isBlockedMediaUrl(String url) {
        if (url == null || url.trim().isEmpty()) return false;
        String host = extractHost(url);
        if (host.isEmpty()) return false;
        return BLOCKED_HOST_PATTERN.matcher(host).find()
                || GAMBLING_HOST_PATTERN.matcher(host).find();
    }

    /** 检查条目标题/分类是否命中博彩引流特征（防源数据污染混入搜索结果） */
    public static boolean isBlockedGamblingRecord(String typeName, String vodName) {
        if (typeName != null && GAMBLING_TITLE_PATTERN.matcher(typeName).find()) {
            return true;
        }
        return vodName != null && GAMBLING_TITLE_PATTERN.matcher(vodName).find();
    }

    /**
     * 成人/伦理分类过滤已按用户要求摘除（2026-12-13）。
     * 保留方法签名仅为兼容既有调用点，恒返回 false；分类与条目不再被内容分级规则删除。
     *
     * @deprecated 不再做内容分级判断，调用方可直接删除该判断。
     */
    @Deprecated
    public static boolean isBlockedAdultCategory(String typeName) {
        return false;
    }

    /** 综合判定一条搜索/候选记录是否必须拦截：仅剩投毒源与博彩引流 */
    public static boolean isBlockedRecord(String sourceKey, String typeName, String vodName) {
        if (isBlockedSourceKey(sourceKey)) return true;
        return isBlockedGamblingRecord(typeName, vodName);
    }

    /**
     * 检查点播 VOD 清单（含 {@code #EXT-X-ENDLIST}）是否为异常超短假片（如 24 秒色情引流片）。
     * 直播流（无 {@code #EXT-X-ENDLIST}）或 Master Playlist 不受此拦截。
     */
    public static boolean isSuspectShortVodManifest(String m3u8Text, boolean allowShortDrama) {
        if (m3u8Text == null || m3u8Text.isEmpty()) return false;
        if (!m3u8Text.contains("#EXT-X-ENDLIST")) return false;
        if (m3u8Text.contains("#EXT-X-STREAM-INF:")) return false;
        double totalSec = 0.0;
        int segCount = 0;
        Matcher m = EXTINF_PATTERN.matcher(m3u8Text);
        while (m.find()) {
            try {
                double d = Double.parseDouble(m.group(1));
                if (d > 0 && Double.isFinite(d)) {
                    totalSec += d;
                    segCount++;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        if (segCount == 0) return false;
        double minDuration = allowShortDrama ? MIN_SHORT_DRAMA_DURATION_SECONDS : MIN_VOD_DURATION_SECONDS;
        return totalSec < minDuration;
    }

    static String extractHost(String url) {
        try {
            String trimmed = url.trim();
            if (trimmed.startsWith("//")) trimmed = "https:" + trimmed;
            URI uri = URI.create(trimmed);
            String host = uri.getHost();
            if (host != null && !host.isEmpty()) {
                return host.toLowerCase(Locale.ROOT);
            }
        } catch (Throwable ignored) {
        }
        // 容错处理含未编码特殊字符的 URL
        String lower = url.trim().toLowerCase(Locale.ROOT);
        int schemeIdx = lower.indexOf("://");
        if (schemeIdx >= 0) {
            String rest = lower.substring(schemeIdx + 3);
            int slash = rest.indexOf('/');
            String auth = slash >= 0 ? rest.substring(0, slash) : rest;
            int colon = auth.indexOf(':');
            return colon >= 0 ? auth.substring(0, colon) : auth;
        }
        return "";
    }
}
