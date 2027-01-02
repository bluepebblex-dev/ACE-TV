package com.github.tvbox.osc.manga;

import com.github.tvbox.osc.util.js.QuickJsRuntime;
import com.whl.quickjs.wrapper.QuickJSContext;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 单个 Venera 漫画插件的 QuickJS 运行时。
 * QuickJS 要求创建与调用在同一线程，这里用单线程 executor 序列化全部访问。
 */
public final class MangaJSRuntime {
    private static final Pattern CLASS_RE =
            Pattern.compile("class\\s+([A-Za-z_$][A-Za-z0-9_$]*)\\s+extends\\s+ComicSource");
    private static final Pattern DEFAULT_HOST_RE =
            Pattern.compile("base_url\\s*:\\s*\\{[^}]*default\\s*:\\s*['\"]([A-Za-z0-9.-]+)['\"]");
    private static final Pattern STATIC_HOST_RE =
            Pattern.compile("defaultApiUrl\\s*=\\s*['\"]([A-Za-z0-9.-]+)['\"]");
    /** 与桌面端 VeneraJSRuntime 同款：JS 侧展开 onImageLoad 回退链与缩略图请求头
     *  （onLoadFailed 是函数，JSON 序列化会丢，必须在 JS 侧展开） */
    private static final String HOST_HELPERS =
        "globalThis.__aceImageChain = function (url, comicId, epId) {\n" +
        "  if (!__mangaPlugin.comic || typeof __mangaPlugin.comic.onImageLoad !== 'function') {\n" +
        "    return Promise.resolve([]);\n" +
        "  }\n" +
        "  return Promise.resolve(__mangaPlugin.comic.onImageLoad(url, comicId, epId)).then(function (cfg) {\n" +
        "    var out = [];\n" +
        "    var n = 0;\n" +
        "    while (cfg && n < 4) {\n" +
        "      out.push({ url: cfg.url || url, headers: cfg.headers || {} });\n" +
        "      if (typeof cfg.onLoadFailed !== 'function') break;\n" +
        "      cfg = cfg.onLoadFailed();\n" +
        "      n++;\n" +
        "    }\n" +
        "    return out;\n" +
        "  });\n" +
        "};\n" +
        "globalThis.__aceThumbConfig = function (url) {\n" +
        "  if (!__mangaPlugin.comic || typeof __mangaPlugin.comic.onThumbnailLoad !== 'function') {\n" +
        "    return Promise.resolve({});\n" +
        "  }\n" +
        "  return Promise.resolve(__mangaPlugin.comic.onThumbnailLoad(url)).then(function (cfg) {\n" +
        "    return cfg ? { url: cfg.url || url, headers: cfg.headers || {} } : { url: url, headers: {} };\n" +
        "  });\n" +
        "};\n" +
        "globalThis.__aceSearchDefaultOptions = function () {\n" +
        "  var list = (__mangaPlugin.search && __mangaPlugin.search.optionList) || __mangaPlugin.optionList || [];\n" +
        "  return list.map(function (it) {\n" +
        "    if (typeof it === 'string') return it.split('-')[0];\n" +
        "    if (it && typeof it === 'object') {\n" +
        "      if (typeof it.default === 'string') return it.default;\n" +
        "      var opts = it.options || [];\n" +
        "      var first = opts[0];\n" +
        "      if (typeof first === 'string') return first.split('-')[0];\n" +
        "      if (first && typeof first === 'object' && first.value !== undefined) return String(first.value);\n" +
        "    }\n" +
        "    return '';\n" +
        "  });\n" +
        "};";

    private final String key;
    private final ExecutorService executor;
    private QuickJSContext ctx;
    private MangaJSBridge bridge;

    public MangaJSRuntime(final String key, final String js, final MangaStore store) throws Exception {
        this.key = key;
        this.executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "manga-js-" + key);
            t.setDaemon(true);
            return t;
        });
        run(() -> {
            QuickJsRuntime.ensureInitialized();
            ctx = QuickJSContext.create();
            ctx.setConsole(s -> android.util.Log.d("MangaJS", String.valueOf(s)));
            bridge = new MangaJSBridge(ctx, key, store);
            // 1) 绑定 __nativeSync / __nativeAsync
            bridge.installAdapter();
            // 2) 加载宿主库（与桌面端同一份 venera_host.js）
            String host = asset("manga/venera_host.js");
            ctx.evaluate(host, "venera_host.js");
            // 3) 覆盖 sendMessage 桥适配函数
            bridge.installAdapter();
            // 4) 加载插件并实例化
            Matcher m = CLASS_RE.matcher(js);
            if (!m.find()) throw new IllegalArgumentException("找不到 extends ComicSource 的插件类");
            String className = m.group(1);
            ctx.evaluate("var __mangaOut = null; var __mangaErr = null;", "manga_init.js");
            ctx.evaluate(js, key + ".js");
            ctx.evaluate("__mangaPlugin = new " + className + "();", "manga_new.js");
            ctx.evaluate(HOST_HELPERS, "manga_host_helpers.js");
            // 5) 插件声明的默认 API 域名，供 http 桥 DNS 失败兜底
            Matcher hm = DEFAULT_HOST_RE.matcher(js);
            if (!hm.find()) hm = STATIC_HOST_RE.matcher(js);
            if (hm.find()) bridge.setDefaultAPIHost(hm.group(1));
            return null;
        });
        // init 必须在 run() 之外调用：executor 是单线程，run 内再调 callOwner->run 会自等待死锁
        callOwner("__mangaPlugin", "init", "[]", false);
    }

    public String key() { return key; }

    public void destroy() {
        executor.execute(() -> {
            try { if (ctx != null) ctx.destroy(); } catch (Throwable ignored) {}
        });
        executor.shutdown();
    }

    private <T> T run(Callable<T> task) throws Exception {
        Future<T> f = executor.submit(task);
        try { return f.get(30, TimeUnit.SECONDS); }
        catch (java.util.concurrent.TimeoutException e) {
            f.cancel(true);
            throw new RuntimeException("JS 执行超时", e);
        }
    }

    private String asset(String name) throws Exception {
        InputStream in = MangaStore.get().context().getAssets().open(name);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }

    /** 调用插件对象上的方法，返回 JSON 字符串（null 表示无返回） */
    private String callOwner(final String owner, final String method, final String argsJson,
                             final boolean optional) throws Exception {
        return run(() -> {
            ctx.evaluate("__mangaOut = null; __mangaErr = null;", "manga_reset.js");
            String script =
                "if (!(" + owner + " && typeof " + owner + "." + method + " === 'function')) {" +
                "  __mangaErr = '__MISSING__';" +
                "} else {" +
                "  Promise.resolve(" + owner + "." + method + ".apply(" + owner + ", JSON.parse(" +
                JSONObject.quote(argsJson) + ")))" +
                "  .then(v => { __mangaOut = JSON.stringify(__normalize(v === undefined ? null : v)); })" +
                "  .catch(e => { __mangaErr = String(e); });" +
                "}";
            ctx.evaluate(script, "manga_call.js");
            String err = stringGlobal("__mangaErr");
            if ("__MISSING__".equals(err)) {
                if (optional) return null;
                throw new IllegalArgumentException("插件未实现: " + owner + "." + method);
            }
            if (err != null && !err.isEmpty() && !"null".equals(err)) {
                throw new RuntimeException(err);
            }
            String out = stringGlobal("__mangaOut");
            return ("null".equals(out) || out == null) ? null : out;
        });
    }

    private String stringGlobal(String name) {
        Object v = ctx.getGlobalObject().get(name);
        return v == null ? null : String.valueOf(v);
    }

    private String callPath(List<String> path, List<Object> args, boolean optional) throws Exception {
        if (path.isEmpty()) return null;
        String owner = "__mangaPlugin";
        for (int i = 0; i < path.size() - 1; i++) owner += "." + path.get(i);
        String argsJson = new org.json.JSONArray(args).toString();
        return callOwner(owner, path.get(path.size() - 1), argsJson, optional);
    }

    // ------------------------------------------------------------------
    // Venera 契约门面；全部返回 JSON 字符串或 null
    // ------------------------------------------------------------------

    public String exploreLoad(int page) throws Exception {
        return callOwner("__mangaPlugin.explore[0]", "load", "[" + page + "]", false);
    }

    public String popular(int page) throws Exception {
        return callPath(java.util.Arrays.asList("api", "getPopular"),
                java.util.Collections.singletonList(page), false);
    }

    public String recent(int page) throws Exception {
        return callPath(java.util.Arrays.asList("api", "getRecent"),
                java.util.Collections.singletonList(page), false);
    }

    public String search(String keyword, List<String> options, int page) throws Exception {
        List<Object> args = new ArrayList<>();
        args.add(keyword);
        args.add(options == null ? new ArrayList<String>() : options);
        args.add(page);
        return callPath(java.util.Arrays.asList("search", "load"), args, false);
    }

    public String comicInfo(String id) throws Exception {
        String raw = callPath(java.util.Arrays.asList("comic", "loadInfo"),
                java.util.Collections.singletonList(id), true);
        if (raw == null) {
            raw = callPath(java.util.Arrays.asList("comic", "getComic"),
                    java.util.Collections.singletonList(id), false);
        }
        return raw;
    }

    public String chapters(String id) throws Exception {
        return callPath(java.util.Arrays.asList("comic", "getChapters"),
                java.util.Collections.singletonList(id), false);
    }

    public String ep(String comicId, String epId) throws Exception {
        List<Object> args = new ArrayList<>();
        args.add(comicId); args.add(epId);
        return callPath(java.util.Arrays.asList("comic", "loadEp"), args, false);
    }

    public String callPathForVerify(String name) throws Exception {
        return callOwner("__mangaPlugin", name, "[]", false);
    }

    public String imageConfig(String url) throws Exception {
        return imageConfig(url, "", "");
    }

    public String imageConfig(String url, String comicId, String epId) throws Exception {
        return callPath(java.util.Arrays.asList("comic", "onImageLoad"),
                java.util.Arrays.asList(url, comicId, epId), true);
    }

    /** 搜索选项缺省值：取插件 search.optionList 每项首选项值，避免 undefined 拼进 URL 导致 400 */
    public List<String> searchDefaultOptions() {
        try {
            String raw = callOwner("globalThis", "__aceSearchDefaultOptions", "[]", true);
            if (raw == null || raw.isEmpty() || "null".equals(raw)) return new ArrayList<>();
            org.json.JSONArray a = new org.json.JSONArray(raw);
            List<String> out = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                String s = a.optString(i, "");
                out.add(s == null ? "" : s);
            }
            return out;
        } catch (Exception e) { return new ArrayList<>(); }
    }

    /** 展开 comic.onImageLoad 的完整回退链（首项 + onLoadFailed 逐档，最多 4 档） */
    public org.json.JSONArray imageConfigChain(String url, String comicId, String epId) {
        try {
            String args = new org.json.JSONArray(java.util.Arrays.asList(url, comicId, epId)).toString();
            String raw = callOwner("globalThis", "__aceImageChain", args, true);
            if (raw == null || raw.isEmpty() || "null".equals(raw)) return new org.json.JSONArray();
            return new org.json.JSONArray(raw);
        } catch (Exception e) { return new org.json.JSONArray(); }
    }

    /** 缩略图/封面请求头：优先 comic.onThumbnailLoad(url) */
    public JSONObject thumbnailConfig(String url) {
        try {
            String args = new org.json.JSONArray(java.util.Collections.singletonList(url)).toString();
            String raw = callOwner("globalThis", "__aceThumbConfig", args, true);
            if (raw == null || raw.isEmpty() || "null".equals(raw)) return new JSONObject();
            return new JSONObject(raw);
        } catch (Exception e) { return new JSONObject(); }
    }
}
