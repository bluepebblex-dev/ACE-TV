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
            ctx.setConsole(s -> {});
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
            callOwner("__mangaPlugin", "init", "[]", false);
            // 5) 插件声明的默认 API 域名，供 http 桥 DNS 失败兜底
            Matcher hm = DEFAULT_HOST_RE.matcher(js);
            if (!hm.find()) hm = STATIC_HOST_RE.matcher(js);
            if (hm.find()) bridge.setDefaultAPIHost(hm.group(1));
            return null;
        });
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
        return callPath(java.util.Arrays.asList("comic", "onImageLoad"),
                java.util.Collections.singletonList(url), true);
    }
}
