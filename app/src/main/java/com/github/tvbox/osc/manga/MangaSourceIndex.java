package com.github.tvbox.osc.manga;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Venera 源索引：官方 index.json + 内置快照 + 成人源硬过滤 + JSON 缓存 */
public final class MangaSourceIndex {
    private static final String[] MIRROR_BASES = {
        "https://cdn.jsdelivr.net/gh/venera-app/venera-configs@main/",
        "https://fastly.jsdelivr.net/gh/venera-app/venera-configs@main/",
        "https://gcore.jsdelivr.net/gh/venera-app/venera-configs@main/"
    };
    private static final String INDEX_CACHE_KEY = "manga:index";
    private static final Set<String> BLOCKED_KEYS = new HashSet<>(Arrays.asList(
        "nhentai", "ehentai", "jm", "hitomi", "mh18", "wnacg", "hcomic", "hot_manga", "picacg",
        // 2026-12-28 实测：搜索"海贼王"返回成人同人，纳入硬过滤（与桌面端一致）
        "manwaba", "jcomic"
    ));
    private static final String[] BLOCKED_WORDS = {
        "18漫画", "紳士", "禁漫", "热辣", "成人", "hentai", "porn"
    };
    /** 2026-12-28 实测当前环境不可用/不完整的源，默认停用（源管理面板仍可手动开启） */
    private static final Set<String> DEFAULT_DISABLED_KEYS = new HashSet<>(Arrays.asList(
        "baozi", "ikmmh", "shonen_jump_plus", "ykmh", "manhuagui",
        "mh1234", "ccc", "mxs", "manhuaren", "comic_walker", "happy",
        "komiic", "lanraragi", "komga", "kavita", "copy_manga_multi_accounts"
    ));
    /** 首选顺序（同时决定源选择器排序与失败自动切源顺序） */
    private static final List<String> PREFERRED_ORDER = Arrays.asList(
        "copy_manga", "mycomic", "goda", "comick", "zaimanhua", "manga_dex"
    );
    /** 默认启用源（也是全部停用时的兜底列表） */
    private static final Set<String> FIRST_BATCH = new HashSet<>(PREFERRED_ORDER);
    private static final Pattern SAFE_FILE = Pattern.compile("^[A-Za-z0-9_.-]+\\.js$");
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build();

    private MangaSourceIndex() {}

    public static boolean isAllowed(MangaModels.SourceEntry e) {
        if (BLOCKED_KEYS.contains(e.key.toLowerCase(Locale.ROOT))) return false;
        String lower = (e.name + " " + e.description).toLowerCase(Locale.ROOT);
        for (String w : BLOCKED_WORDS) if (lower.contains(w)) return false;
        return true;
    }

    public static boolean safeFileName(String fileName) {
        return fileName != null && SAFE_FILE.matcher(fileName).matches();
    }

    private static String fetchWithMirrors(String path) throws Exception {
        Exception last = null;
        for (String base : MIRROR_BASES) {
            try {
                Request req = new Request.Builder().url(base + path)
                        .header("User-Agent", "ACE-TV/Android").build();
                try (Response resp = HTTP.newCall(req).execute()) {
                    if (resp.code() != 200) { last = new RuntimeException("HTTP " + resp.code()); continue; }
                    ResponseBody b = resp.body();
                    if (b == null) continue;
                    String text = new String(b.bytes(), StandardCharsets.UTF_8);
                    if (!text.isEmpty()) return text;
                }
            } catch (Exception e) { last = e; }
        }
        throw last == null ? new RuntimeException("源索引不可达") : last;
    }

    private static List<MangaModels.SourceEntry> parseEntries(String text) throws Exception {
        JSONArray a = new JSONArray(text);
        List<MangaModels.SourceEntry> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            MangaModels.SourceEntry e = new MangaModels.SourceEntry();
            e.name = o.optString("name", "");
            e.fileName = o.optString("fileName", "");
            e.key = o.optString("key", "");
            e.version = o.optString("version", "");
            e.description = o.optString("description", "");
            if (!e.key.isEmpty()) out.add(e);
        }
        return out;
    }

    private static String asset(String name) {
        try (InputStream in = MangaStore.get().context().getAssets().open(name);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }

    public static List<MangaModels.SourceEntry> bundledEntries() {
        try {
            List<MangaModels.SourceEntry> out = parseEntries(asset("manga/manga_index_snapshot.json"));
            out.removeIf(e -> !isAllowed(e));
            return out;
        } catch (Exception e) { return new ArrayList<>(); }
    }

    private static List<MangaModels.SourceEntry> cachedEntries() {
        String raw = MangaStore.get().getCache(INDEX_CACHE_KEY);
        if (raw == null || raw.isEmpty()) return null;
        try {
            List<MangaModels.SourceEntry> out = parseEntries(raw);
            out.removeIf(e -> !isAllowed(e));
            return out.isEmpty() ? null : out;
        } catch (Exception e) { return null; }
    }

    public static List<MangaModels.SourceEntry> entries(boolean refresh) {
        if (!refresh) {
            List<MangaModels.SourceEntry> cached = cachedEntries();
            if (cached != null) return cached;
        }
        try {
            List<MangaModels.SourceEntry> allowed = parseEntries(fetchWithMirrors("index.json"));
            allowed.removeIf(e -> !isAllowed(e));
            if (!allowed.isEmpty()) {
                JSONArray a = new JSONArray();
                for (MangaModels.SourceEntry e : allowed) a.put(e.toJSON());
                MangaStore.get().setCache(INDEX_CACHE_KEY, a.toString());
                return allowed;
            }
        } catch (Exception ignored) {}
        List<MangaModels.SourceEntry> cached = cachedEntries();
        return cached != null ? cached : bundledEntries();
    }

    public static List<MangaModels.SourceEntry> allEntries(boolean refresh) {
        List<MangaModels.SourceEntry> custom = MangaStore.get().getCustomSources();
        Set<String> customKeys = new HashSet<>();
        for (MangaModels.SourceEntry e : custom) customKeys.add(e.key);
        List<MangaModels.SourceEntry> out = new ArrayList<>(custom);
        for (MangaModels.SourceEntry e : entries(refresh)) if (!customKeys.contains(e.key)) out.add(e);
        return out;
    }

    /** 显式设置优先；未显式设置过的官方源按 defaultDisabledKeys 默认停用（与桌面端一致） */
    public static boolean isEnabled(MangaModels.SourceEntry e) {
        MangaStore store = MangaStore.get();
        if (store.hasSourceEnabled(e.key)) return store.getSourceEnabled(e.key);
        return e.custom || !DEFAULT_DISABLED_KEYS.contains(e.key.toLowerCase(Locale.ROOT));
    }

    /** 排序：preferredOrder 依次在前 → 自定义源 → 其余官方源（保持原相对顺序） */
    public static <T extends MangaModels.SourceEntry> List<T> sortByPreference(List<T> list) {
        int tail = PREFERRED_ORDER.size();
        List<T> out = new ArrayList<>(list);
        out.sort((a, b) -> {
            int ia = PREFERRED_ORDER.indexOf(a.key);
            int ib = PREFERRED_ORDER.indexOf(b.key);
            int ra = ia >= 0 ? ia : (a.custom ? tail : tail + 1);
            int rb = ib >= 0 ? ib : (b.custom ? tail : tail + 1);
            return Integer.compare(ra, rb);
        });
        return out;
    }

    public static List<MangaModels.SourceEntry> enabledEntries(boolean refresh) {
        List<MangaModels.SourceEntry> all = allEntries(refresh);
        List<MangaModels.SourceEntry> on = new ArrayList<>();
        for (MangaModels.SourceEntry e : all) if (isEnabled(e)) on.add(e);
        if (!on.isEmpty()) return sortByPreference(on);
        for (MangaModels.SourceEntry e : all) if (FIRST_BATCH.contains(e.key)) on.add(e);
        return sortByPreference(on);
    }

    public static List<MangaModels.SourceEntry> allItems() {
        MangaStore store = MangaStore.get();
        List<MangaModels.SourceEntry> custom = store.getCustomSources();
        Set<String> customKeys = new HashSet<>();
        for (MangaModels.SourceEntry e : custom) {
            e.enabled = isEnabled(e);
            customKeys.add(e.key);
        }
        List<MangaModels.SourceEntry> out = new ArrayList<>(custom);
        for (MangaModels.SourceEntry e : entries(false)) {
            if (customKeys.contains(e.key)) continue;
            e.enabled = isEnabled(e);
            out.add(e);
        }
        return sortByPreference(out);
    }

    public static String className(String js) {
        Matcher m = Pattern.compile("class\\s+([A-Za-z_$][A-Za-z0-9_$]*)\\s+extends\\s+ComicSource")
                .matcher(js);
        return m.find() ? m.group(1) : null;
    }

    private static String extractField(String name, String js) {
        Pattern p = Pattern.compile("(?m)^\\s*(?:static\\s+)?" + name + "\\s*=\\s*[\"']([^\"']+)[\"']");
        Matcher m = p.matcher(js);
        return m.find() ? m.group(1).trim() : null;
    }

    public static MangaModels.SourceEntry parseCustomPlugin(String js) {
        if (js.getBytes(StandardCharsets.UTF_8).length > 2 * 1024 * 1024)
            throw new IllegalArgumentException("插件过大（>2MB）");
        if (className(js) == null) throw new IllegalArgumentException("找不到 extends ComicSource 的插件类");
        String key = extractField("key", js);
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("插件缺少 key 字段");
        if (!key.matches("[A-Za-z0-9_-]+")) throw new IllegalArgumentException("key 含非法字符: " + key);
        MangaModels.SourceEntry e = new MangaModels.SourceEntry();
        e.key = key;
        e.name = extractField("name", js);
        if (e.name == null || e.name.isEmpty()) e.name = key;
        e.version = extractField("version", js);
        if (e.version == null || e.version.isEmpty()) e.version = "1.0";
        e.fileName = key + ".js";
        e.description = "自定义源";
        e.custom = true;
        if (!isAllowed(e)) throw new IllegalArgumentException("该源不在允许范围内（成人向源不接入）");
        return e;
    }

    private static String fetchPluginJS(String urlString) {
        if (!urlString.startsWith("http://") && !urlString.startsWith("https://"))
            throw new IllegalArgumentException("插件地址需为 http/https");
        try {
            Request req = new Request.Builder().url(urlString)
                    .header("User-Agent", "ACE-TV/Android").build();
            try (Response resp = HTTP.newCall(req).execute()) {
                ResponseBody b = resp.body();
                if (resp.code() != 200 || b == null) throw new IllegalArgumentException("下载插件失败 HTTP " + resp.code());
                byte[] bytes = b.bytes();
                if (bytes.length > 2 * 1024 * 1024) throw new IllegalArgumentException("插件过大（>2MB）");
                return new String(bytes, StandardCharsets.UTF_8);
            }
        } catch (IllegalArgumentException e) { throw e; }
        catch (Exception e) { throw new RuntimeException("下载插件失败: " + e.getMessage(), e); }
    }

    public static MangaModels.SourceEntry importCustomSource(String input) {
        String text = input == null ? "" : input.trim();
        if (text.isEmpty()) throw new IllegalArgumentException("请输入插件 URL 或 JS");
        boolean isJS = text.contains("extends ComicSource");
        boolean isURL = text.startsWith("http://") || text.startsWith("https://");
        String js, url = "";
        if (isJS) js = text;
        else if (isURL) { url = text; js = fetchPluginJS(text); }
        else throw new IllegalArgumentException("请粘贴 http(s):// 插件地址，或完整插件 JS");
        MangaModels.SourceEntry e = parseCustomPlugin(js);
        e.url = url;
        e.description = url.isEmpty() ? "自定义源（本地 JS）" : "自定义源（" + url + "）";
        MangaStore.get().saveCustomSource(e, js);
        return e;
    }

    public static MangaModels.SourceEntry refreshCustomSource(String key) {
        MangaModels.SourceEntry found = null;
        for (MangaModels.SourceEntry e : MangaStore.get().getCustomSources()) if (e.key.equals(key)) found = e;
        if (found == null) throw new IllegalArgumentException("找不到自定义源 " + key);
        if (found.url.isEmpty()) throw new IllegalArgumentException("本地粘贴的插件没有来源 URL");
        String js = fetchPluginJS(found.url);
        MangaModels.SourceEntry e = parseCustomPlugin(js);
        if (!e.key.equals(key)) throw new IllegalArgumentException("新插件 key 与当前源不一致，请删除后重新导入");
        e.url = found.url;
        e.description = found.description;
        e.enabled = found.enabled;
        MangaStore.get().saveCustomSource(e, js);
        return e;
    }

    public static void removeCustomSource(String key) {
        MangaStore.get().deleteCustomSource(key);
    }

    public static String pluginJS(MangaModels.SourceEntry entry) {
        MangaStore store = MangaStore.get();
        String local = store.getCustomJS(entry.key);
        if (local != null && !local.isEmpty()) return local;
        if (!safeFileName(entry.fileName)) throw new IllegalArgumentException("非法插件文件名 " + entry.fileName);
        String cacheKey = "manga:plugin:" + entry.key + ":" + entry.version;
        String cached = store.getCache(cacheKey);
        if (cached != null && !cached.isEmpty()) return cached;
        String js;
        try { js = fetchWithMirrors(entry.fileName); }
        catch (Exception e) { throw new RuntimeException("下载插件失败: " + e.getMessage(), e); }
        if (js.isEmpty()) throw new IllegalArgumentException("插件内容为空");
        store.setCache(cacheKey, js);
        return js;
    }
}
