package com.github.tvbox.osc.util;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 作品标题规范化、多季防串季、非正片过滤、综艺日期配对与年番集数双向对齐引擎（纯 Java，无 Android 依赖）。
 */
public final class EpisodeMatcher {

    public static final class EpisodeRange {
        public final int first;
        public final int last;

        public EpisodeRange(int first, int last) {
            this.first = first;
            this.last = last;
        }

        public boolean contains(int ep) {
            return ep >= first && ep <= last;
        }
    }

    public static final class TitleKey {
        public final String raw;
        public final String base;
        public final int season;        // 0 表示未显式标注季号
        public final boolean dubbed;    // 是否带国语/粤语等配音后缀
        public final boolean annual;    // 是否带“年番”标记
        public final EpisodeRange range; // 标题中携带的集数区间（如 第77-124集）

        public TitleKey(String raw, String base, int season, boolean dubbed, boolean annual, EpisodeRange range) {
            this.raw = raw;
            this.base = base;
            this.season = season;
            this.dubbed = dubbed;
            this.annual = annual;
            this.range = range;
        }

        public String canonicalKey() {
            if (base.isEmpty()) return "";
            if (season > 0) return base + "#s" + season;
            return base;
        }
    }

    public static final class EpisodeInfo {
        public final String raw;
        public final boolean isExtra;
        public final int season;       // 0 表示未指定
        public final int number;       // -1 表示未解析出集号
        public final int rangeEnd;     // 合并集结束号，-1 表示非合并集
        public final boolean absolute; // 是否显式“总第N集”
        public final String dateKey;   // 综艺 YYYYMMDD，null 表示非日期
        public final String dateSuffix; // 去除日期后的剩余期名（如 上/下/加更）

        public EpisodeInfo(String raw, boolean isExtra, int season, int number, int rangeEnd,
                           boolean absolute, String dateKey, String dateSuffix) {
            this.raw = raw;
            this.isExtra = isExtra;
            this.season = season;
            this.number = number;
            this.rangeEnd = rangeEnd;
            this.absolute = absolute;
            this.dateKey = dateKey;
            this.dateSuffix = dateSuffix == null ? "" : dateSuffix;
        }

        public boolean hasNumber() {
            return number > 0;
        }

        public boolean hasDate() {
            return dateKey != null && !dateKey.isEmpty();
        }
    }

    private static final Pattern ZERO_WIDTH = Pattern.compile("[\\u200B-\\u200D\\uFEFF]");
    private static final Pattern TITLE_RANGE = Pattern.compile(
            "(?:第)?\\s*(\\d{1,4})\\s*[-~至到]\\s*(\\d{1,4})\\s*[集话期]?");
    private static final Pattern TITLE_SEASON_CN = Pattern.compile(
            "第\\s*([一二三四五六七八九十百零两\\d]+)\\s*[季部]");
    private static final Pattern TITLE_SEASON_EN = Pattern.compile(
            "(?i)(?:\\bseason\\s*(\\d{1,2})\\b|\\bs(\\d{1,2})\\b(?!e\\d))");
    private static final Pattern TITLE_TRAILING_SEASON = Pattern.compile(
            "(?:\\s+|(?<=[\\u4E00-\\u9FA5]))(\\d{1,2})$");
    private static final Pattern TITLE_DUBBED = Pattern.compile(
            "(?i)(国语版|粤语版|国粤双语|国语|粤语|普通话版)");
    private static final Pattern TITLE_SUFFIX_NOISE = Pattern.compile(
            "(?i)(?:\\(|（|\\[|【)?\\s*(?:国语版|粤语版|国粤双语|国语|粤语|普通话版|中字|中文字幕|双语字幕|高清版|超清版|蓝光版|完整版|未删减版|无删减版|修复版|加长版|导演剪辑版|HDR|4K|2160P|1080P|720P|HD|BD)\\s*(?:\\)|）|\\]|】)?");

    private static final Pattern EP_NOISE = Pattern.compile(
            "(?i)(?:4K|2160P|1080P|720P|480P|360P|60FPS|30FPS|HDR\\d*|HEVC|H\\.?264|H\\.?265|10BIT|8BIT|国语|粤语|中字|双语|蓝光|超清|高清|HD|BD)");
    private static final Pattern EP_EXTRA = Pattern.compile(
            "(?i)(预告|先导|花絮|彩蛋|特辑|幕后|解说|抢先|纯享|超前|番外|访谈|剧场版|总集篇|(?<![a-z])(?:PV|CM|SP|OVA|OAD|MV|OP|ED)(?![a-z]))");
    private static final Pattern EP_TOTAL = Pattern.compile("总第\\s*(\\d{1,4})\\s*[集话期]?");
    private static final Pattern EP_SEASON_EP = Pattern.compile(
            "(?i)(?:S(\\d{1,2})E(\\d{1,4})|第\\s*([一二三四五六七八九十\\d]+)\\s*季\\s*第\\s*(\\d{1,4})\\s*[集话]?)");
    private static final Pattern EP_DATE = Pattern.compile(
            "(20\\d{2}|19\\d{2})[-./年]?([01]\\d)[-./月]?([0-3]\\d)日?");
    private static final Pattern EP_RANGE = Pattern.compile("(\\d{1,4})\\s*[-~至]\\s*(\\d{1,4})");
    private static final Pattern EP_EXPLICIT_NUM = Pattern.compile(
            "(?i)(?:第\\s*(\\d{1,4})\\s*[集话期]?|EP?\\.?\\s*(\\d{1,4}))");
    private static final Pattern EP_CN_NUM = Pattern.compile(
            "第\\s*([一二三四五六七八九十百零两]+)\\s*[集话期]");
    private static final Pattern EP_PLAIN_NUM = Pattern.compile("(\\d{1,4})");

    private EpisodeMatcher() {
    }

    /** 规范化作品标题，提取基础片名、季号、配音与年番区间。 */
    public static TitleKey titleKey(String rawTitle) {
        if (rawTitle == null) {
            return new TitleKey("", "", 0, false, false, null);
        }
        String s = Normalizer.normalize(rawTitle, Normalizer.Form.NFKC);
        s = ZERO_WIDTH.matcher(s).replaceAll("").trim();
        if (s.isEmpty()) {
            return new TitleKey(rawTitle, "", 0, false, false, null);
        }

        boolean dubbed = TITLE_DUBBED.matcher(s).find();
        boolean annual = s.contains("年番");

        // 提取年番/分段集数区间
        EpisodeRange range = null;
        Matcher rm = TITLE_RANGE.matcher(s);
        if (rm.find()) {
            int f = safeParseInt(rm.group(1), -1);
            int l = safeParseInt(rm.group(2), -1);
            if (f > 0 && l >= f && !(f >= 1900 && l <= 2099 && (l - f) <= 5)) {
                range = new EpisodeRange(f, l);
                s = (s.substring(0, rm.start()) + " " + s.substring(rm.end())).trim();
            }
        }

        // 剥离尾部修饰词
        s = TITLE_SUFFIX_NOISE.matcher(s).replaceAll(" ").trim();
        s = s.replace("年番", " ").trim();

        // 提取季号
        int season = 0;
        Matcher smCn = TITLE_SEASON_CN.matcher(s);
        if (smCn.find()) {
            season = parseChineseOrArabic(smCn.group(1));
            s = (s.substring(0, smCn.start()) + " " + s.substring(smCn.end())).trim();
        } else {
            Matcher smEn = TITLE_SEASON_EN.matcher(s);
            if (smEn.find()) {
                String g = smEn.group(1) != null ? smEn.group(1) : smEn.group(2);
                season = safeParseInt(g, 0);
                s = (s.substring(0, smEn.start()) + " " + s.substring(smEn.end())).trim();
            } else {
                Matcher smTail = TITLE_TRAILING_SEASON.matcher(s);
                if (smTail.find()) {
                    int n = safeParseInt(smTail.group(1), 0);
                    if (n >= 1 && n <= 20) {
                        season = n;
                        s = s.substring(0, smTail.start()).trim();
                    }
                }
            }
        }

        String base = normalizeLettersDigits(s);
        return new TitleKey(rawTitle, base, season, dubbed, annual, range);
    }

    /**
     * 判断两个标题是否属于同一部作品且兼容换源（防串季、兼容年番与全集站）。
     */
    public static boolean isCompatibleWork(TitleKey a, TitleKey b) {
        if (a == null || b == null || a.base.isEmpty() || b.base.isEmpty()) return false;
        if (!a.base.equals(b.base)) return false;
        // 都有明确季号时必须严格一致
        if (a.season > 0 && b.season > 0) {
            return a.season == b.season;
        }
        // 一方显式第 2 季及以上，另一方既无季号又无年番/区间标记 → 不混为一季（通常无季号为第 1 季）
        if (a.season >= 2 && b.season == 0 && !b.annual && b.range == null) {
            return false;
        }
        if (b.season >= 2 && a.season == 0 && !a.annual && a.range == null) {
            return false;
        }
        return true;
    }

    /** 标题匹配度（带季号防串季与非正片降权）：2=精确匹配，1=包含/兼容，0=不匹配或串季。 */
    public static int titleMatchScore(String query, String candidateTitle) {
        if (query == null || candidateTitle == null) return 0;
        TitleKey qk = titleKey(query);
        TitleKey ck = titleKey(candidateTitle);
        if (qk.base.isEmpty() || ck.base.isEmpty()) return 0;

        // 明确串季直接降为 0
        if (qk.season > 0 && ck.season > 0 && qk.season != ck.season) {
            return 0;
        }
        if (qk.season >= 2 && ck.season == 0 && !ck.annual && ck.range == null) {
            return 0;
        }
        if (ck.season >= 2 && qk.season == 0 && !qk.annual && qk.range == null) {
            return 0;
        }

        String qNorm = normalizeLettersDigits(query);
        String cNorm = normalizeLettersDigits(candidateTitle);
        if (qNorm.equals(cNorm)) return 2;
        if (qk.base.equals(ck.base)) {
            // 非正片关键词（如 预告/花絮/番外）降为 1 档
            if (EP_EXTRA.matcher(candidateTitle).find() && !EP_EXTRA.matcher(query).find()) {
                return 1;
            }
            return 2;
        }
        if (ck.base.contains(qk.base) || (ck.base.length() >= 2 && qk.base.contains(ck.base))) {
            return 1;
        }
        return 0;
    }

    /**
     * 判断一条搜索结果是否与用户查询相关（过滤采集站查无结果时兜底吐出的无关最新列表，以及多季搜索的明确串季）。
     */
    public static boolean isRelevantSearchResult(String query, String candidateTitle) {
        if (query == null || candidateTitle == null) return false;
        String trimmedQuery = query.trim();
        if (trimmedQuery.isEmpty()) return true;
        TitleKey qk = titleKey(trimmedQuery);
        TitleKey ck = titleKey(candidateTitle);
        if (qk.base.isEmpty() || ck.base.isEmpty()) {
            String qNorm = normalizeLettersDigits(trimmedQuery);
            String cNorm = normalizeLettersDigits(candidateTitle);
            return !qNorm.isEmpty() && cNorm.contains(qNorm);
        }
        boolean baseMatches = ck.base.contains(qk.base)
                || (ck.base.length() >= 2 && qk.base.contains(ck.base));
        if (!baseMatches) {
            return false;
        }
        if (qk.season > 0) {
            if (ck.season > 0 && ck.season != qk.season) {
                return false;
            }
            if (qk.season >= 2 && ck.season == 0 && !ck.annual && ck.range == null) {
                return false;
            }
        }
        return true;
    }

    /**
     * 构造搜索词列表：始终保留原词；若用户搜索带季号（如「怪奇物语第二季」），
     * 追加去季号后的核心剧名（如「怪奇物语」），解决部分站点因空格/阿拉伯数字差异查不到的问题。
     */
    public static List<String> buildSearchQueries(String rawQuery) {
        List<String> queries = new ArrayList<>();
        if (rawQuery == null) return queries;
        String trimmed = rawQuery.trim();
        if (trimmed.isEmpty()) return queries;
        queries.add(trimmed);

        TitleKey qk = titleKey(trimmed);
        if (qk.season > 0) {
            String stripped = Normalizer.normalize(trimmed, Normalizer.Form.NFKC);
            stripped = ZERO_WIDTH.matcher(stripped).replaceAll("").trim();
            stripped = TITLE_SEASON_CN.matcher(stripped).replaceAll(" ").trim();
            stripped = TITLE_SEASON_EN.matcher(stripped).replaceAll(" ").trim();
            stripped = TITLE_TRAILING_SEASON.matcher(stripped).replaceAll("").trim();
            stripped = stripped.replaceAll("\\s+", " ").trim();
            if (stripped.length() >= 2 && !stripped.equalsIgnoreCase(trimmed)) {
                queries.add(stripped);
            }
        }
        return queries;
    }

    /** 解析单集名称中的正片/非正片属性、集号、季集、区间或综艺日期。 */
    public static EpisodeInfo parseEpisode(String rawName) {
        if (rawName == null) {
            return new EpisodeInfo("", false, 0, -1, -1, false, null, "");
        }
        String s = Normalizer.normalize(rawName, Normalizer.Form.NFKC);
        s = ZERO_WIDTH.matcher(s).replaceAll("").trim();
        if (s.isEmpty()) {
            return new EpisodeInfo(rawName, false, 0, -1, -1, false, null, "");
        }

        boolean isExtra = EP_EXTRA.matcher(s).find();
        // 先剥离画质/编码/语言标签，防止 "1080P第3集" 误提取 1080
        String cleaned = EP_NOISE.matcher(s).replaceAll(" ").trim();

        // 1. 总第 N 集
        Matcher mTotal = EP_TOTAL.matcher(cleaned);
        if (mTotal.find()) {
            int n = safeParseInt(mTotal.group(1), -1);
            if (n > 0) {
                return new EpisodeInfo(rawName, isExtra, 0, n, -1, true, null, "");
            }
        }

        // 2. 季集 SxxEyy / 第X季第Y集
        Matcher mSe = EP_SEASON_EP.matcher(cleaned);
        if (mSe.find()) {
            int season = mSe.group(1) != null
                    ? safeParseInt(mSe.group(1), 0)
                    : parseChineseOrArabic(mSe.group(3));
            int ep = mSe.group(2) != null
                    ? safeParseInt(mSe.group(2), -1)
                    : safeParseInt(mSe.group(4), -1);
            if (ep > 0) {
                return new EpisodeInfo(rawName, isExtra, season, ep, -1, false, null, "");
            }
        }

        // 3. 综艺 8 位日期 YYYYMMDD
        Matcher mDate = EP_DATE.matcher(cleaned);
        if (mDate.find()) {
            int month = safeParseInt(mDate.group(2), 0);
            int day = safeParseInt(mDate.group(3), 0);
            if (month >= 1 && month <= 12 && day >= 1 && day <= 31) {
                String dateKey = mDate.group(1) + mDate.group(2) + mDate.group(3);
                String rest = (cleaned.substring(0, mDate.start()) + " " + cleaned.substring(mDate.end())).trim();
                rest = rest.replace("期", "").trim();
                return new EpisodeInfo(rawName, isExtra, 0, -1, -1, false, dateKey, normalizeLettersDigits(rest));
            }
        }

        // 4. 区间合并集 01-02
        Matcher mRange = EP_RANGE.matcher(cleaned);
        if (mRange.find()) {
            int a = safeParseInt(mRange.group(1), -1);
            int b = safeParseInt(mRange.group(2), -1);
            if (a > 0 && b > a && (b - a) <= 5 && !(a >= 1900 && a <= 2099)) {
                return new EpisodeInfo(rawName, isExtra, 0, a, b, false, null, "");
            }
        }

        // 5. 显式集号 第N集 / EP N
        Matcher mExp = EP_EXPLICIT_NUM.matcher(cleaned);
        if (mExp.find()) {
            String g = mExp.group(1) != null ? mExp.group(1) : mExp.group(2);
            int n = safeParseInt(g, -1);
            if (n > 0) {
                return new EpisodeInfo(rawName, isExtra, 0, n, -1, false, null, "");
            }
        }

        // 6. 中文集号 第十二集
        Matcher mCn = EP_CN_NUM.matcher(cleaned);
        if (mCn.find()) {
            int n = parseChineseOrArabic(mCn.group(1));
            if (n > 0) {
                return new EpisodeInfo(rawName, isExtra, 0, n, -1, false, null, "");
            }
        }

        // 7. 常规纯数字（排除 1900..2099 年份）
        Matcher mPlain = EP_PLAIN_NUM.matcher(cleaned);
        while (mPlain.find()) {
            int n = safeParseInt(mPlain.group(1), -1);
            if (n > 0 && !(n >= 1900 && n <= 2099)) {
                return new EpisodeInfo(rawName, isExtra, 0, n, -1, false, null, "");
            }
        }

        return new EpisodeInfo(rawName, isExtra, 0, -1, -1, false, null, "");
    }

    public static boolean extraOnly(String name) {
        return name != null && EP_EXTRA.matcher(name).find();
    }

    /** 自动切换必须能确认同一集，不用列表下标或纯标题包含关系猜测。 */
    public static int verifiedEpisode(String title, List<String> from, String other,
                                      List<String> to, int current) {
        if (from == null || to == null || current < 0 || current >= from.size()
                || titleMatchScore(title, other) != 2 || titleMatchScore(other, title) != 2) return -1;
        String name = from.get(current);
        int i = alignEpisode(title, from, other, to, name, current, from.size());
        if (i < 0 || i >= to.size()) return -1;
        EpisodeInfo a = parseEpisode(name), b = parseEpisode(to.get(i));
        if (a.isExtra != b.isExtra || (a.season > 0 && b.season > 0 && a.season != b.season)) return -1;
        if (a.hasDate() || b.hasDate())
            return a.hasDate() && a.dateKey.equals(b.dateKey) && a.dateSuffix.equals(b.dateSuffix) ? i : -1;
        if (a.hasNumber() || b.hasNumber()) {
            if (!a.hasNumber() || !b.hasNumber()) return -1;
            int x = a.absolute ? 0 : computeRangeOffset(titleKey(title).range, from);
            int y = b.absolute ? 0 : computeRangeOffset(titleKey(other).range, to);
            return a.number + x == b.number + y ? i : -1;
        }
        if (from.size() == 1 && to.size() == 1) return i;
        String normalized = normalizeLettersDigits(name);
        return !normalized.isEmpty() && normalized.equals(normalizeLettersDigits(to.get(i))) ? i : -1;
    }

    /** 兼容既有 SourceRanker.alignEpisode 签名。 */
    public static int alignEpisode(List<String> targetNames, String currentName, int currentIndex, int currentTotal) {
        return alignEpisode(null, null, null, targetNames, currentName, currentIndex, currentTotal);
    }

    /**
     * 跨线路/跨站点集数双向对齐（支持年番区间站 ↔ 全集累计站、综艺日期配对、非正片跳过）。
     *
     * <p>宁缺毋滥：若源集有明确集号或日期，但目标站不存在该集，明确返回 {@code -1}。
     */
    public static int alignEpisode(String sourceWorkTitle, List<String> sourceNames,
                                   String targetWorkTitle, List<String> targetNames,
                                   String currentName, int currentIndex, int currentTotal) {
        if (targetNames == null || targetNames.isEmpty()) return -1;

        TitleKey srcKey = sourceWorkTitle == null ? null : titleKey(sourceWorkTitle);
        TitleKey dstKey = targetWorkTitle == null ? null : titleKey(targetWorkTitle);
        EpisodeRange srcRange = srcKey == null ? null : srcKey.range;
        EpisodeRange dstRange = dstKey == null ? null : dstKey.range;

        EpisodeInfo curInfo = parseEpisode(currentName);
        int srcOffset = computeRangeOffset(srcRange, sourceNames);
        int dstOffset = computeRangeOffset(dstRange, targetNames);

        int targetAbsNum = -1;
        if (curInfo.hasNumber()) {
            targetAbsNum = curInfo.absolute ? curInfo.number : (curInfo.number + srcOffset);
        }

        // 1. 综艺日期精确匹配
        if (curInfo.hasDate()) {
            int dateOnlyFallback = -1;
            for (int i = 0; i < targetNames.size(); i++) {
                EpisodeInfo info = parseEpisode(targetNames.get(i));
                if (!curInfo.dateKey.equals(info.dateKey)) continue;
                if (info.isExtra && !curInfo.isExtra) continue;
                if (curInfo.dateSuffix.equals(info.dateSuffix)) {
                    return i;
                }
                if (dateOnlyFallback < 0) {
                    dateOnlyFallback = i;
                }
            }
            return dateOnlyFallback;
        }

        // 2. 集号（含年番绝对集号）匹配
        if (targetAbsNum > 0) {
            int exactExtraFallback = -1;
            int rangeMatchFallback = -1;
            for (int i = 0; i < targetNames.size(); i++) {
                EpisodeInfo info = parseEpisode(targetNames.get(i));
                if (!info.hasNumber()) continue;
                int candAbs = info.absolute ? info.number : (info.number + dstOffset);
                if (candAbs == targetAbsNum) {
                    if (!info.isExtra || curInfo.isExtra) {
                        return i;
                    }
                    if (exactExtraFallback < 0) exactExtraFallback = i;
                } else if (info.rangeEnd > info.number) {
                    int candEnd = info.absolute ? info.rangeEnd : (info.rangeEnd + dstOffset);
                    if (targetAbsNum >= candAbs && targetAbsNum <= candEnd && (!info.isExtra || curInfo.isExtra)) {
                        if (rangeMatchFallback < 0) rangeMatchFallback = i;
                    }
                }
            }
            if (rangeMatchFallback >= 0) return rangeMatchFallback;
            if (exactExtraFallback >= 0) return exactExtraFallback;
            // 有明确集号却越界或缺失：宁缺毋滥，返回 -1 交由外层切下一个候选站
            return -1;
        }

        // 3. 无集号时：标准化集名完全一致
        String curNorm = normalizeLettersDigits(currentName);
        if (!curNorm.isEmpty()) {
            for (int i = 0; i < targetNames.size(); i++) {
                if (curNorm.equals(normalizeLettersDigits(targetNames.get(i)))) {
                    return i;
                }
            }
        }

        // 4. 电影单集：返回第一个正片
        if (currentTotal <= 1) {
            for (int i = 0; i < targetNames.size(); i++) {
                if (!parseEpisode(targetNames.get(i)).isExtra) return i;
            }
            return 0;
        }

        // 5. 双方均无明确集号时，允许下标兜底
        if (currentIndex >= 0 && currentIndex < targetNames.size()) {
            return currentIndex;
        }
        return -1;
    }

    /**
     * 计算年番区间站的集号偏移量：
     * 例如标题为《凡人修仙传 第77-124集》，若其剧集名是从第 1 集开始编号，则偏移为 76；
     * 若其剧集名本身已从第 77 集开始编号，则偏移为 0。
     */
    private static int computeRangeOffset(EpisodeRange range, List<String> names) {
        if (range == null || range.first <= 1) return 0;
        if (names == null || names.isEmpty()) return 0;
        int minNum = Integer.MAX_VALUE;
        for (String name : names) {
            EpisodeInfo info = parseEpisode(name);
            if (!info.isExtra && info.hasNumber()) {
                if (info.number < minNum) minNum = info.number;
            }
        }
        if (minNum == Integer.MAX_VALUE) return 0;
        if (minNum <= 2) {
            return range.first - 1;
        }
        return 0;
    }

    static String normalizeLettersDigits(String s) {
        if (s == null) return "";
        String norm = Normalizer.normalize(s, Normalizer.Form.NFKC);
        StringBuilder sb = new StringBuilder(norm.length());
        for (int i = 0; i < norm.length(); i++) {
            char c = norm.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }

    static int parseChineseOrArabic(String text) {
        if (text == null || text.isEmpty()) return 0;
        int arabic = safeParseInt(text, -1);
        if (arabic > 0) return arabic;

        int result = 0;
        int current = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            int d = cnDigit(c);
            if (d >= 0) {
                current = d;
            } else if (c == '十') {
                result += (current == 0 ? 1 : current) * 10;
                current = 0;
            } else if (c == '百') {
                result += (current == 0 ? 1 : current) * 100;
                current = 0;
            }
        }
        result += current;
        return result;
    }

    private static int cnDigit(char c) {
        switch (c) {
            case '零':
            case '〇':
                return 0;
            case '一':
                return 1;
            case '二':
            case '两':
                return 2;
            case '三':
                return 3;
            case '四':
                return 4;
            case '五':
                return 5;
            case '六':
                return 6;
            case '七':
                return 7;
            case '八':
                return 8;
            case '九':
                return 9;
            default:
                return -1;
        }
    }

    private static int safeParseInt(String s, int fallback) {
        if (s == null || s.isEmpty()) return fallback;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
