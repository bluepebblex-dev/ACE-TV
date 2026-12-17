package com.github.tvbox.osc.util;

import com.github.tvbox.osc.cache.SourceState;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 跨域名备用源池（2026-12-17）。
 *
 * 内置 22 个源里 21 个共用 tv2.910501.xyz，主域名故障会全军覆没。
 * 备用池的硬条件：API 域名必须与内置源不同，且两两不同——换一批还同一域名等于没换。
 * 候选来自《备用源调研清单-2026-12-17》：标准 CMS、片库 >7 万、播放链路实测通过、
 * ac=list/detail/search 协议兼容，接入不需要新解析器。
 *
 * 选择算法是纯逻辑（无网络、无 DB），便于单测；择优顺序：
 * 跨域名 > 已验源成功 > 延迟低 > 片库大。
 */
public final class BackupSourcePool {
    private BackupSourcePool() {}

    /** 备用源条目 */
    public static final class Backup {
        public final String name;
        public final String api;
        public final String domain;
        public Backup(String name, String api) {
            this.name = name;
            this.api = api;
            this.domain = SourceState.domainOf(api);
        }
    }

    /** 首批 7 个：API 域名两两不同，均非 tv2.910501.xyz / api.wsyzy.net */
    private static final List<Backup> POOL = Collections.unmodifiableList(Arrays.asList(
            new Backup("红牛资源", "https://www.hongniuzy2.com/api.php/provide/vod/"),
            new Backup("量子资源", "https://cj.lziapi.com/api.php/provide/vod/"),
            new Backup("非凡资源", "https://cj.ffzyapi.com/api.php/provide/vod/"),
            new Backup("樱花资源", "https://m3u8.apiyhzy.com/api.php/provide/vod/"),
            new Backup("魔都资源", "https://www.mdzyapi.com/api.php/provide/vod/"),
            new Backup("金鹰资源", "https://jyzyapi.com/api.php/provide/vod/"),
            new Backup("360资源", "https://360zy.com/api.php/provide/vod/")
    ));

    /** 内置源共用的主域名——备用池必须避开 */
    private static final String BUILTIN_DOMAIN = "tv2.910501.xyz";

    public static List<Backup> all() { return POOL; }

    /**
     * 从备用池挑一个最适合顶替 failedApi 的源（纯逻辑，池内顺序即优先级）。
     *
     * @param failedApi  失效源的原 api（用来排除同域名）
     * @param usedApis   已被其他内置源占用的 api（避免两个 key 顶替成同一个源）；可为 null
     * @return 选中的 Backup，池子用尽返回 null
     */
    public static Backup pick(String failedApi, List<String> usedApis) {
        String failedDomain = SourceState.domainOf(failedApi);
        for (Backup b : POOL) {
            // 硬条件：不能与失效源同域名，也不能是内置主域名
            if (b.domain.equals(failedDomain)) continue;
            if (BUILTIN_DOMAIN.equals(b.domain)) continue;
            if (usedApis != null && usedApis.contains(b.api)) continue;
            return b;
        }
        return null;
    }

    /** 该 api 是否来自备用池（用于判断回滚基准） */
    public static boolean isBackup(String api) {
        if (api == null) return false;
        for (Backup b : POOL) if (b.api.equals(api)) return true;
        return false;
    }
}
