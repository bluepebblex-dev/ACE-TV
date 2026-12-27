package com.github.tvbox.osc.manga;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 漫画统一模型 + JS 返回值解析 + 章节自然排序。
 * 与桌面端 ACE-TV/Sources/AceTV/MangaModels.swift 保持同一契约。
 */
public final class MangaModels {
    private MangaModels() {}

    public static final class Comic {
        public String id = "";
        public String title = "";
        public String subtitle = "";
        public String cover = "";
        public List<String> tags = new ArrayList<>();
        public String description = "";
        public double stars;
        public String sourceKey = "";
        public Integer maxPage;

        public String displayTitle() { return title.isEmpty() ? subtitle : title; }

        public JSONObject toJSON() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id); o.put("title", title); o.put("subtitle", subtitle);
                o.put("cover", cover); o.put("description", description);
                o.put("stars", stars); o.put("sourceKey", sourceKey);
                if (maxPage != null) o.put("maxPage", maxPage);
                JSONArray a = new JSONArray();
                for (String t : tags) a.put(t);
                o.put("tags", a);
            } catch (Exception ignored) {}
            return o;
        }

        public static Comic fromJSON(JSONObject o) {
            Comic c = new Comic();
            if (o == null) return c;
            c.id = str(o.opt("id"));
            c.title = str(o.opt("title"));
            c.subtitle = str(o.opt("subtitle"));
            if (c.subtitle.isEmpty()) c.subtitle = str(o.opt("subTitle"));
            c.cover = str(o.opt("cover"));
            c.description = str(o.opt("description"));
            c.stars = num(o.opt("stars"));
            c.sourceKey = str(o.opt("sourceKey"));
            if (o.has("maxPage") && !o.isNull("maxPage")) c.maxPage = (int) num(o.opt("maxPage"));
            c.tags = strings(o.opt("tags"));
            if (c.tags.isEmpty() && (o.opt("tags") instanceof JSONObject)) {
                JSONObject tm = (JSONObject) o.opt("tags");
                List<String> keyOrder = sortedKeys(tm);
                for (String k : keyOrder) c.tags.addAll(strings(tm.opt(k)));
            }
            return c;
        }

        public String key() { return sourceKey + "|" + id; }
    }

    public static final class Chapter {
        public String group = "";
        public String epId = "";
        public String title = "";
        public boolean reverse; // 供 UI 记录倒序标记

        public Chapter() {}
        public Chapter(String group, String epId, String title) {
            this.group = group; this.epId = epId; this.title = title;
        }
        public String id() { return group + "|" + epId; }
        public String display() { return title.isEmpty() ? epId : title; }
    }

    public static final class Details {
        public String sourceKey = "";
        public String id = "";
        public String title = "";
        public String subtitle = "";
        public String cover = "";
        public String description = "";
        public List<String> tags = new ArrayList<>();
        public List<Chapter> chapters = new ArrayList<>();
        public String updateTime = "";
        public String url = "";
        public List<Comic> recommend = new ArrayList<>();
    }

    public static final class Page {
        public String url = "";
        public Map<String, String> headers = new HashMap<>();

        public Page() {}
        public Page(String url, Map<String, String> headers) {
            this.url = url;
            if (headers != null) this.headers = headers;
        }
    }

    public static final class ExploreSection {
        public String title = "";
        public List<Comic> comics = new ArrayList<>();

        public ExploreSection(String title, List<Comic> comics) {
            this.title = title; this.comics = comics;
        }
    }

    public static final class SourceEntry {
        public String name = "";
        public String fileName = "";
        public String key = "";
        public String version = "";
        public String description = "";
        public boolean custom;
        public boolean enabled = true;
        public String url = "";

        public JSONObject toJSON() {
            JSONObject o = new JSONObject();
            try {
                o.put("name", name); o.put("fileName", fileName); o.put("key", key);
                o.put("version", version); o.put("description", description);
                o.put("custom", custom); o.put("enabled", enabled); o.put("url", url);
            } catch (Exception ignored) {}
            return o;
        }

        public static SourceEntry fromJSON(JSONObject o) {
            SourceEntry e = new SourceEntry();
            if (o == null) return e;
            e.name = o.optString("name", "");
            e.fileName = o.optString("fileName", "");
            e.key = o.optString("key", "");
            e.version = o.optString("version", "");
            e.description = o.optString("description", "");
            e.custom = o.optBoolean("custom", false);
            e.enabled = o.optBoolean("enabled", true);
            e.url = o.optString("url", "");
            return e;
        }
    }

    // ------------------------------------------------------------------
    // 基础 JSON 工具
    // ------------------------------------------------------------------

    public static String str(Object v) {
        if (v == null || v == JSONObject.NULL) return "";
        if (v instanceof String) return (String) v;
        if (v instanceof Boolean) return ((Boolean) v) ? "true" : "false";
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (d == Math.rint(d) && !Double.isInfinite(d) && Math.abs(d) < 1e15) {
                return String.valueOf((long) d);
            }
            return String.valueOf(d);
        }
        return String.valueOf(v);
    }

    public static double num(Object v) {
        if (v == null || v == JSONObject.NULL) return 0;
        if (v instanceof Number) return ((Number) v).doubleValue();
        try { return Double.parseDouble(str(v)); } catch (Exception e) { return 0; }
    }

    public static Integer intOrNull(Object v) {
        if (v == null || v == JSONObject.NULL) return null;
        if (v instanceof Number) return ((Number) v).intValue();
        try { return Integer.parseInt(str(v)); } catch (Exception e) { return null; }
    }

    public static JSONObject dict(Object v) {
        return v instanceof JSONObject ? (JSONObject) v : null;
    }

    public static JSONArray array(Object v) {
        return v instanceof JSONArray ? (JSONArray) v : null;
    }

    public static List<String> strings(Object v) {
        List<String> out = new ArrayList<>();
        JSONArray a = array(v);
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            String s = str(a.opt(i));
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    public static Map<String, String> stringMap(Object v) {
        Map<String, String> out = new HashMap<>();
        JSONObject d = dict(v);
        if (d == null) return out;
        for (String k : sortedKeys(d)) {
            String s = str(d.opt(k));
            if (!s.isEmpty()) out.put(k, s);
        }
        return out;
    }

    public static List<String> sortedKeys(JSONObject o) {
        List<String> keys = new ArrayList<>();
        if (o == null) return keys;
        java.util.Iterator<String> it = o.keys();
        while (it.hasNext()) keys.add(it.next());
        Collections.sort(keys);
        return keys;
    }

    public static List<Comic> comics(Object raw, String sourceKey) {
        List<Comic> out = new ArrayList<>();
        JSONArray a = array(raw);
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject d = dict(a.opt(i));
            if (d == null) continue;
            Comic c = Comic.fromJSON(d);
            if (!c.id.isEmpty() || !c.title.isEmpty() || !c.subtitle.isEmpty()) {
                c.sourceKey = sourceKey;
                out.add(c);
            }
        }
        return out;
    }

    public static List<Comic> comicsFromMapValues(Object raw, String sourceKey) {
        List<Comic> out = new ArrayList<>();
        JSONObject d = dict(raw);
        if (d == null) return out;
        for (String k : sortedKeys(d)) out.addAll(comics(d.opt(k), sourceKey));
        return out;
    }

    /** 把 {comics, maxPage} 或 数组 规整成统一结果 */
    public static Object[] comicPage(Object raw, String sourceKey) {
        JSONObject d = dict(raw);
        if (d != null) {
            List<Comic> list = comics(d.opt("comics"), sourceKey);
            if (list.isEmpty()) list = comicsFromMapValues(d.opt("comics"), sourceKey);
            Integer mp = intOrNull(d.opt("maxPage"));
            return new Object[]{list, mp == null ? 1 : mp};
        }
        JSONArray a = array(raw);
        if (a != null) return new Object[]{comics(a, sourceKey), 1};
        return new Object[]{new ArrayList<Comic>(), 1};
    }

    // ------------------------------------------------------------------
    // 章节解析与自然排序
    // ------------------------------------------------------------------

    public static List<Chapter> chapters(Object raw) {
        List<Chapter> out = new ArrayList<>();
        JSONArray arr = array(raw);
        if (arr != null && arr.length() > 0) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject d = dict(arr.opt(i));
                if (d == null) continue;
                String epId = str(d.opt("epId"));
                if (epId.isEmpty()) epId = str(d.opt("id"));
                String title = str(d.opt("title"));
                if (title.isEmpty()) title = str(d.opt("name"));
                String group = str(d.opt("group"));
                if (!epId.isEmpty() || !title.isEmpty()) out.add(new Chapter(group, epId, title));
            }
            return orderedChapters(out, false);
        }
        JSONObject d = dict(raw);
        if (d == null) return out;
        for (String groupRaw : sortedKeys(d)) {
            String group = "default".equals(groupRaw) ? "" : groupRaw;
            Object value = d.opt(groupRaw);
            JSONObject sub = dict(value);
            JSONArray subArr = array(value);
            if (sub != null && sub.length() > 0) {
                if (sub.has("id") || sub.has("title")) {
                    String epId = str(sub.has("id") ? sub.opt("id") : sub.opt("epId"));
                    String title = str(sub.has("title") ? sub.opt("title") : sub.opt("name"));
                    out.add(new Chapter(group, epId, title));
                } else {
                    for (String epId : sortedKeys(sub)) {
                        out.add(new Chapter(group, epId, str(sub.opt(epId))));
                    }
                }
            } else if (subArr != null) {
                for (int i = 0; i < subArr.length(); i++) {
                    JSONObject sd = dict(subArr.opt(i));
                    if (sd == null) continue;
                    String epId = str(sd.has("id") ? sd.opt("id") : sd.opt("epId"));
                    String title = str(sd.has("title") ? sd.opt("title") : sd.opt("name"));
                    out.add(new Chapter(group, epId, title));
                }
            } else {
                String title = str(value);
                if (!title.isEmpty() || group.startsWith("ep")) {
                    out.add(new Chapter("", group, title));
                }
            }
        }
        return orderedChapters(out, true);
    }

    /** 取字符串中第一段连续阿拉伯数字 */
    public static Integer firstNumber(String text) {
        String digits = "";
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '0' && c <= '9') digits += c;
            else if (!digits.isEmpty()) break;
        }
        if (digits.isEmpty()) return null;
        try { return Integer.parseInt(digits); } catch (Exception e) { return null; }
    }

    /** 自然序：数字段按数值比较，其余忽略大小写 */
    public static int naturalCompare(String a, String b) {
        String ca = a.toLowerCase(), cb = b.toLowerCase();
        int i = 0, j = 0;
        while (i < ca.length() && j < cb.length()) {
            boolean da = Character.isDigit(ca.charAt(i));
            boolean db = Character.isDigit(cb.charAt(j));
            if (da && db) {
                int i2 = i, j2 = j;
                while (i2 < ca.length() && Character.isDigit(ca.charAt(i2))) i2++;
                while (j2 < cb.length() && Character.isDigit(cb.charAt(j2))) j2++;
                String sa = ca.substring(i, i2), sb = cb.substring(j, j2);
                String ta = stripLeadingZeros(sa), tb = stripLeadingZeros(sb);
                if (ta.length() != tb.length()) return ta.length() < tb.length() ? -1 : 1;
                if (!ta.equals(tb)) return ta.compareTo(tb);
                if (sa.length() != sb.length()) return sa.length() < sb.length() ? -1 : 1;
                i = i2; j = j2;
            } else {
                if (ca.charAt(i) != cb.charAt(j)) return ca.charAt(i) < cb.charAt(j) ? -1 : 1;
                i++; j++;
            }
        }
        return Integer.compare(ca.length() - i, cb.length() - j);
    }

    private static String stripLeadingZeros(String s) {
        int i = 0;
        while (i < s.length() && s.charAt(i) == '0') i++;
        return s.substring(i);
    }

    public static List<Chapter> orderedChapters(final List<Chapter> list, final boolean shuffleUnnumbered) {
        final List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) idx.add(i);
        Collections.sort(idx, new Comparator<Integer>() {
            @Override public int compare(Integer ia, Integer ib) {
                Chapter a = list.get(ia), b = list.get(ib);
                if (!a.group.equals(b.group)) {
                    if (a.group.isEmpty() != b.group.isEmpty()) return a.group.isEmpty() ? -1 : 1;
                    int c = naturalCompare(a.group, b.group);
                    return c != 0 ? c : a.group.compareTo(b.group);
                }
                Integer na = firstNumber(a.title), nb = firstNumber(b.title);
                if (na != null && nb != null) {
                    if (!na.equals(nb)) return na < nb ? -1 : 1;
                    int c = naturalCompare(a.title, b.title);
                    return c != 0 ? c : ia - ib;
                }
                if (na != null) return -1;
                if (nb != null) return 1;
                if (shuffleUnnumbered) {
                    int c = naturalCompare(a.title, b.title);
                    if (c != 0) return c;
                }
                return ia - ib;
            }
        });
        List<Chapter> out = new ArrayList<>();
        for (int i : idx) out.add(list.get(i));
        return out;
    }

    /** 分组自然序：无分组排最前，Volume 1 → Volume 2 → Volume 10 */
    public static List<String> sortedChapterGroups(List<Chapter> chapters) {
        Map<String, Boolean> seen = new LinkedHashMap<>();
        for (Chapter c : chapters) seen.put(c.group, true);
        List<String> keys = new ArrayList<>(seen.keySet());
        Collections.sort(keys, (a, b) -> {
            if (a.isEmpty() != b.isEmpty()) return a.isEmpty() ? -1 : 1;
            int c = naturalCompare(a, b);
            return c != 0 ? c : a.compareTo(b);
        });
        return keys;
    }

    public static Details details(Object raw, String sourceKey, String fallbackId) {
        JSONObject d = dict(raw);
        if (d == null) return null;
        String title = str(d.opt("title"));
        String subtitle = str(d.opt("subtitle"));
        if (subtitle.isEmpty()) subtitle = str(d.opt("subTitle"));
        if (title.isEmpty() && subtitle.isEmpty()) return null;
        Details x = new Details();
        x.sourceKey = sourceKey;
        x.id = str(d.opt("id"));
        if (x.id.isEmpty()) x.id = fallbackId;
        x.title = title;
        x.subtitle = subtitle;
        x.cover = str(d.opt("cover"));
        x.description = str(d.opt("description"));
        x.tags = strings(d.opt("tags"));
        if (x.tags.isEmpty() && (d.opt("tags") instanceof JSONObject)) {
            for (String k : sortedKeys((JSONObject) d.opt("tags"))) {
                x.tags.addAll(strings(((JSONObject) d.opt("tags")).opt(k)));
            }
        }
        x.chapters = chapters(d.opt("chapters"));
        x.updateTime = str(d.opt("updateTime"));
        x.url = str(d.opt("url"));
        x.recommend = comics(d.opt("recommend"), sourceKey);
        return x;
    }

    public static List<Page> pages(Object raw) {
        List<Page> out = new ArrayList<>();
        JSONObject d = dict(raw);
        if (d == null) return out;
        JSONArray list = array(d.opt("images"));
        if (list == null) return out;
        for (int i = 0; i < list.length(); i++) {
            Object item = list.opt(i);
            if (item instanceof String) {
                String s = (String) item;
                if (!s.isEmpty()) out.add(new Page(s, null));
            } else {
                JSONObject od = dict(item);
                if (od != null) {
                    String url = str(od.opt("url"));
                    if (!url.isEmpty()) out.add(new Page(url, stringMap(od.opt("headers"))));
                }
            }
        }
        return out;
    }

    public static Page imageConfig(Object raw, String fallbackURL) {
        if (raw instanceof String) {
            String s = (String) raw;
            return new Page(s.isEmpty() ? fallbackURL : s, null);
        }
        JSONObject d = dict(raw);
        if (d == null) return new Page(fallbackURL, null);
        String url = str(d.opt("url"));
        return new Page(url.isEmpty() ? fallbackURL : url, stringMap(d.opt("headers")));
    }
}
