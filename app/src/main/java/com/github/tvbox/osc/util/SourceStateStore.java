package com.github.tvbox.osc.util;

import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.cache.SourceState;
import com.github.tvbox.osc.data.AppDataManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 点播源运行时状态的唯一入口（2026-12-17）。
 *
 * 内置 JSON 是「出厂基线」，Room 的 sourceState 表是「运行时生效配置」。
 * 首次加载把 SourceBean 灌进库（INSERT OR IGNORE，不覆盖已有验源/顶替结果）；
 * 之后源码以库为准——验源、备用源顶替、回滚都落库，重启仍生效。
 */
public final class SourceStateStore {
    private SourceStateStore() {}

    /** 首次灌库：只补不存在的 key，不动已有状态（保住验源/顶替结果）。 */
    public static void seed(List<SourceBean> sites) {
        if (sites == null || sites.isEmpty()) return;
        long ts = System.currentTimeMillis() / 1000;
        try {
            for (SourceBean b : sites) {
                if (b == null || b.getKey() == null || b.getKey().isEmpty()) continue;
                SourceState s = SourceState.create(b.getKey(), b.getName(), b.getApi(), ts);
                AppDataManager.get().getSourceStateDao().insertIfAbsent(s);
            }
        } catch (Throwable t) {
            LOG.e("SourceStateStore.seed: " + t.getMessage());
        }
    }

    /** 库里有没有源记录 */
    public static boolean hasAny() {
        try {
            return !AppDataManager.get().getSourceStateDao().getAll().isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 把库里的覆盖应用到 SourceBean 列表：
     * 只对 origin!='builtin' 的源改写 api/name（即被备用源顶替过的）。
     * 这样自定义配置 / 远程配置的新源不会被库里旧记录误伤。
     */
    public static void applyOverrides(List<SourceBean> sites) {
        if (sites == null || sites.isEmpty()) return;
        try {
            Map<String, SourceState> db = new HashMap<>();
            for (SourceState s : AppDataManager.get().getSourceStateDao().getAll()) {
                db.put(s.siteKey, s);
            }
            for (SourceBean b : sites) {
                SourceState s = db.get(b.getKey());
                if (s == null) continue;
                if (s.enabled == 0) {
                    b.setHide(1);
                } else if (s.origin != null && !"builtin".equals(s.origin)
                        && s.api != null && !s.api.isEmpty()) {
                    b.setApi(s.api);
                    if (s.name != null && !s.name.isEmpty()) b.setName(s.name);
                }
            }
        } catch (Throwable t) {
            LOG.e("SourceStateStore.applyOverrides: " + t.getMessage());
        }
    }

    /** 验源结果回写 */
    public static void recordCheck(String key, boolean ok, int latencyMs, int vodCount) {
        try {
            AppDataManager.get().getSourceStateDao().recordCheck(
                    key, System.currentTimeMillis() / 1000, ok ? 1 : 0,
                    Math.max(0, latencyMs), Math.max(0, vodCount));
        } catch (Throwable t) {
            LOG.e("SourceStateStore.recordCheck: " + t.getMessage());
        }
    }

    /** 备用源顶替 */
    public static void replaceWith(String key, String name, String api) {
        try {
            AppDataManager.get().getSourceStateDao().replaceWith(
                    key, name, api, SourceState.domainOf(api),
                    System.currentTimeMillis() / 1000);
        } catch (Throwable t) {
            LOG.e("SourceStateStore.replaceWith: " + t.getMessage());
        }
    }

    /** 回滚到内置基线 */
    public static void restoreBuiltin(String key, String name, String api) {
        try {
            AppDataManager.get().getSourceStateDao().restoreBuiltin(
                    key, name, api, SourceState.domainOf(api),
                    System.currentTimeMillis() / 1000);
        } catch (Throwable t) {
            LOG.e("SourceStateStore.restoreBuiltin: " + t.getMessage());
        }
    }

    public static List<SourceState> all() {
        try {
            return new ArrayList<>(AppDataManager.get().getSourceStateDao().getAll());
        } catch (Throwable t) {
            return new ArrayList<>();
        }
    }
}
