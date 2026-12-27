package com.github.tvbox.osc.manga;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 漫画数据门面：源运行时缓存、失败自动切源、结果规范化（对齐桌面端 MangaService.swift） */
public final class MangaService {
    private static final MangaService INSTANCE = new MangaService();
    private final Map<String, MangaJSRuntime> runtimes = Collections.synchronizedMap(new HashMap<>());

    private MangaService() {}

    public static MangaService get() { return INSTANCE; }

    public MangaJSRuntime runtime(String key) {
        MangaJSRuntime rt = runtimes.get(key);
        if (rt != null) return rt;
        MangaModels.SourceEntry entry = null;
        for (MangaModels.SourceEntry e : MangaSourceIndex.allEntries(false)) {
            if (e.key.equals(key)) { entry = e; break; }
        }
        if (entry == null) throw new IllegalArgumentException("找不到漫画源: " + key);
        String js = MangaSourceIndex.pluginJS(entry);
        try {
            rt = new MangaJSRuntime(key, js, MangaStore.get());
            runtimes.put(key, rt);
            return rt;
        } catch (Exception e) {
            throw new RuntimeException("初始化漫画源 " + key + " 失败: " + e.getMessage(), e);
        }
    }

    public void resetRuntime(String key) {
        MangaJSRuntime old = runtimes.remove(key);
        if (old != null) old.destroy();
    }

    public void resetAll() {
        synchronized (runtimes) {
            for (MangaJSRuntime rt : runtimes.values()) rt.destroy();
            runtimes.clear();
        }
    }

    private List<MangaModels.SourceEntry> candidates(String preferred) {
        List<MangaModels.SourceEntry> enabled = MangaSourceIndex.enabledEntries(false);
        List<MangaModels.SourceEntry> out = new ArrayList<>();
        for (MangaModels.SourceEntry e : enabled) if (e.key.equals(preferred)) { out.add(e); break; }
        for (MangaModels.SourceEntry e : enabled) if (!e.key.equals(preferred)) out.add(e);
        return out;
    }

    public static final class FallbackResult<T> {
        public T data;
        public String usedKey;
        public List<String> failures = new ArrayList<>();
    }

    public FallbackResult<List<MangaModels.ExploreSection>> exploreSectionsWithFallback(String preferred, int maxAttempts) {
        FallbackResult<List<MangaModels.ExploreSection>> res = new FallbackResult<>();
        res.usedKey = preferred;
        int n = 0;
        for (MangaModels.SourceEntry e : candidates(preferred)) {
            if (n++ >= Math.max(1, maxAttempts)) break;
            try {
                List<MangaModels.ExploreSection> secs = exploreSections(e.key, 1);
                if (!secs.isEmpty()) { res.data = secs; res.usedKey = e.key; return res; }
                res.failures.add(e.key + ": 返回空结果");
            } catch (Exception ex) {
                res.failures.add(e.key + ": " + shortError(ex));
            }
        }
        res.data = Collections.emptyList();
        return res;
    }

    public FallbackResult<Object[]> searchWithFallback(String preferred, String keyword, int maxAttempts) {
        FallbackResult<Object[]> res = new FallbackResult<>();
        res.usedKey = preferred;
        int n = 0;
        for (MangaModels.SourceEntry e : candidates(preferred)) {
            if (n++ >= Math.max(1, maxAttempts)) break;
            try {
                Object[] r = search(e.key, keyword, 1);
                List<MangaModels.Comic> list = (List<MangaModels.Comic>) r[0];
                if (!list.isEmpty()) { res.data = r; res.usedKey = e.key; return res; }
                res.failures.add(e.key + ": 返回空结果");
            } catch (Exception ex) {
                res.failures.add(e.key + ": " + shortError(ex));
            }
        }
        res.data = new Object[]{Collections.emptyList(), 1};
        return res;
    }

    private static String shortError(Exception e) {
        String s = e.getMessage();
        if (s == null || s.isEmpty()) s = e.getClass().getSimpleName();
        return s.length() > 120 ? s.substring(0, 120) : s;
    }

    /** explore[0].load 的 A/B/C 三种返回形态 */
    public static List<MangaModels.ExploreSection> parseExploreSections(Object raw, String sourceKey) {
        List<MangaModels.ExploreSection> sections = new ArrayList<>();
        org.json.JSONArray arr = MangaModels.array(raw);
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject d = MangaModels.dict(arr.opt(i));
                if (d == null) continue;
                String title = d.optString("title", "");
                List<MangaModels.Comic> list = MangaModels.comics(d.opt("comics"), sourceKey);
                if (list.isEmpty()) list = MangaModels.comicsFromMapValues(d.opt("comics"), sourceKey);
                if (!list.isEmpty()) {
                    sections.add(new MangaModels.ExploreSection(title.isEmpty() ? "推荐" : title, list));
                }
            }
            if (!sections.isEmpty()) return sections;
        }
        JSONObject d = MangaModels.dict(raw);
        if (d != null) {
            List<MangaModels.Comic> flat = MangaModels.comics(d.opt("comics"), sourceKey);
            if (flat.isEmpty()) flat = MangaModels.comicsFromMapValues(d.opt("comics"), sourceKey);
            if (!flat.isEmpty()) {
                sections.add(new MangaModels.ExploreSection("推荐", flat));
                return sections;
            }
            List<String> preferred = Arrays.asList("推荐", "热门", "最新", "完结", "今日排行", "本周排行", "本月排行");
            List<String> keys = MangaModels.sortedKeys(d);
            Collections.sort(keys, (a, b) -> {
                int ia = preferred.indexOf(a), ib = preferred.indexOf(b);
                if (ia >= 0 && ib >= 0) return Integer.compare(ia, ib);
                if (ia >= 0) return -1;
                if (ib >= 0) return 1;
                return a.compareTo(b);
            });
            for (String k : keys) {
                List<MangaModels.Comic> list = MangaModels.comics(d.opt(k), sourceKey);
                if (list.isEmpty()) list = MangaModels.comicsFromMapValues(d.opt(k), sourceKey);
                if (!list.isEmpty()) sections.add(new MangaModels.ExploreSection(k, list));
            }
        }
        return sections;
    }

    /** 返回 [List<Comic>, Integer maxPage] */
    public Object[] explore(String key, int page) {
        MangaJSRuntime rt = runtime(key);
        String raw = null;
        try { raw = rt.popular(page); }
        catch (Exception ignored) {
            try { raw = rt.recent(page); }
            catch (Exception ignored2) {
                try {
                    String er = rt.exploreLoad(page);
                    List<MangaModels.Comic> all = new ArrayList<>();
                    for (MangaModels.ExploreSection s : parseExploreSections(toObj(er), key)) all.addAll(s.comics);
                    if (all.isEmpty()) throw new RuntimeException("插件无结果: explore");
                    return new Object[]{all, 1};
                } catch (RuntimeException e) { throw e; }
                catch (Exception e) { throw new RuntimeException("插件无结果: explore", e); }
            }
        }
        Object[] pageRes = MangaModels.comicPage(toObj(raw), key);
        if (((List<?>) pageRes[0]).isEmpty()) throw new RuntimeException("插件无结果: explore");
        return pageRes;
    }

    public List<MangaModels.ExploreSection> exploreSections(String key, int page) {
        MangaJSRuntime rt = runtime(key);
        try {
            String raw = rt.exploreLoad(page);
            List<MangaModels.ExploreSection> secs = parseExploreSections(toObj(raw), key);
            if (!secs.isEmpty()) return secs;
        } catch (Exception ignored) {}
        Object[] r = explore(key, page);
        return Collections.singletonList(new MangaModels.ExploreSection("热门", (List<MangaModels.Comic>) r[0]));
    }

    /** 返回 [List<Comic>, Integer maxPage] */
    public Object[] search(String key, String keyword, int page) {
        MangaJSRuntime rt = runtime(key);
        String raw;
        try { raw = rt.search(keyword, Collections.emptyList(), page); }
        catch (Exception e) { throw new RuntimeException("搜索失败: " + shortError(e), e); }
        Object[] r = MangaModels.comicPage(toObj(raw), key);
        if (((List<?>) r[0]).isEmpty()) throw new RuntimeException("插件无结果: search");
        return r;
    }

    public MangaModels.Details detail(String key, String id) {
        MangaJSRuntime rt = runtime(key);
        String raw = null;
        try { raw = rt.comicInfo(id); } catch (Exception ignored) {}
        MangaModels.Details details = null;
        if (raw != null) details = MangaModels.details(toObj(raw), key, id);
        if (details == null) {
            JSONObject fallback = new JSONObject();
            try { fallback.put("id", id).put("title", id); } catch (Exception ignored) {}
            details = MangaModels.details(fallback, key, id);
        }
        if (details == null) throw new RuntimeException("插件无结果: detail");
        if (details.chapters.isEmpty()) {
            try {
                String ch = rt.chapters(id);
                if (ch != null) details.chapters = MangaModels.chapters(toObj(ch));
            } catch (Exception ignored) {}
        }
        return details;
    }

    public List<MangaModels.Page> pages(String key, String comicId, String epId) {
        MangaJSRuntime rt = runtime(key);
        String raw;
        try { raw = rt.ep(comicId, epId); }
        catch (Exception e) { throw new RuntimeException("获取章节失败: " + shortError(e), e); }
        List<MangaModels.Page> pages = MangaModels.pages(toObj(raw));
        if (pages.isEmpty()) throw new RuntimeException("插件无结果: chapter images");
        return pages;
    }

    public MangaModels.Page imageConfig(String key, String url) {
        try {
            String raw = runtime(key).imageConfig(url);
            return MangaModels.imageConfig(toObj(raw), url);
        } catch (Exception e) {
            return new MangaModels.Page(url, null);
        }
    }

    private static Object toObj(String json) {
        if (json == null || json.isEmpty() || "null".equals(json)) return null;
        try { return new org.json.JSONArray(json); } catch (Exception ignored) {}
        try { return new org.json.JSONObject(json); } catch (Exception ignored) {}
        if ("true".equals(json)) return Boolean.TRUE;
        if ("false".equals(json)) return Boolean.FALSE;
        try { return Double.parseDouble(json); } catch (Exception ignored) {}
        return json;
    }
}
