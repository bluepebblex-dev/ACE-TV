package com.github.tvbox.osc.util;

import java.net.URI;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 家庭大屏内容安全硬拦截器（纯 Java，无 Android 依赖）。
 *
 * <p>五重防线：
 * <ol>
 *     <li>已知投毒/不可信站点黑名单（如 {@code myzy}）；</li>
 *     <li>流地址成人/色情/博彩域名硬拦截（如 {@code 18xav.cc}、{@code bet365.com} 等）；</li>
 *     <li>搜索与选源记录的伦理/成人/电影解说/博彩分类拦截；</li>
 *     <li>点播 VOD 清单超短假片拦截（含 {@code #EXT-X-ENDLIST} 且总时长 &lt; 90 秒，防色情引流短片抢跑）；</li>
 *     <li>博彩/彩票/网投标题特征拦截（防源数据污染，如"澳门xx官方"引流条目混进搜索结果）。</li>
 * </ol>
 */
public final class ContentSafetyFilter {

    /** 点播 VOD（非短剧）最小合理时长（秒）：24 秒色情引流片/占位提示片直接拦截 */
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

    private static final Pattern ADULT_CATEGORY_PATTERN = Pattern.compile(
            "伦理|倫理|理论片|理論片|福利|三级|三級|港台三级|日本伦理|韩国伦理|西方伦理|情色|色情|成人|成人动漫|写真|寫真|写真热舞|里番|里番动漫|肉番|无码|無碼|有码|有碼|擦边|情欲|18禁|禁片|诱惑|(?<![a-z])av(?![a-z])",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern COMMENTARY_TYPE_PATTERN = Pattern.compile(
            "电影解说|影视解说|剧集解说|预告片|精彩片段"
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

    private static final Pattern COMMENTARY_TITLE_PATTERN = Pattern.compile(
            "\\[\\s*(?:电影解说|影视解说|解说)\\s*\\]|（\\s*(?:电影解说|解说)\\s*）"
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

    /** 检查分类名是否属于伦理/成人/色情分类 */
    public static boolean isBlockedAdultCategory(String typeName) {
        if (typeName == null || typeName.trim().isEmpty()) return false;
        return ADULT_CATEGORY_PATTERN.matcher(typeName.trim()).find();
    }

    /** 检查是否为「电影解说」等非正片条目（避免在自动选源时抢占正片） */
    public static boolean isBlockedCommentary(String typeName, String vodName) {
        if (typeName != null && COMMENTARY_TYPE_PATTERN.matcher(typeName).find()) {
            return true;
        }
        return vodName != null && COMMENTARY_TITLE_PATTERN.matcher(vodName).find();
    }

    /** 综合判定一条搜索/候选记录是否必须拦截 */
    public static boolean isBlockedRecord(String sourceKey, String typeName, String vodName) {
        if (isBlockedSourceKey(sourceKey)) return true;
        if (isBlockedAdultCategory(typeName)) return true;
        if (isBlockedGamblingRecord(typeName, vodName)) return true;
        return isBlockedCommentary(typeName, vodName);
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
