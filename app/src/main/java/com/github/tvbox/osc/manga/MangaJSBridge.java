package com.github.tvbox.osc.manga;

import com.whl.quickjs.wrapper.Function;
import com.whl.quickjs.wrapper.QuickJSContext;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Venera 插件宿主桥（sendMessage 的 Android 实现），与桌面端 VeneraJSBridge.swift 同一契约。
 * 通过 __nativeSync / __nativeAsync 两个 JSON-in JSON-out 入口与 QuickJS 通信，
 * 复用桌面端原封不动的 venera_host.js。
 */
public final class MangaJSBridge {
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build();

    private final QuickJSContext ctx;
    private final String sourceKey;
    private final MangaStore store;
    private final MangaHtmlBridge html = new MangaHtmlBridge();
    private volatile String defaultAPIHost;

    public MangaJSBridge(QuickJSContext ctx, String sourceKey, MangaStore store) {
        this.ctx = ctx;
        this.sourceKey = sourceKey;
        this.store = store;
    }

    public void setDefaultAPIHost(String host) { this.defaultAPIHost = host; }

    /** 绑定 Java 入口并覆盖 venera_host.js 中的桥函数（宿主库加载后调用） */
    public void installAdapter() {
        ctx.getGlobalObject().bind(new NativeBinding());
        ctx.evaluate(
            "__sync = function(method, payload) {" +
            "  const raw = __nativeSync(method, JSON.stringify(__normalize(payload)));" +
            "  return raw == null ? null : JSON.parse(raw);" +
            "};" +
            "__resolveAsync = function(method, payload, resolve, reject) {" +
            "  try { const raw = __nativeAsync(method, JSON.stringify(__normalize(payload)));" +
            "        resolve(raw == null ? null : JSON.parse(raw)); }" +
            "  catch (e) { reject(String(e)); }" +
            "};"
        );
    }

    public final class NativeBinding {
        @Function(name = "__nativeSync")
        public String sync(String method, String payloadJson) {
            try {
                JSONObject p = new JSONObject(payloadJson == null ? "{}" : payloadJson);
                Object value = MangaJSBridge.this.sync(method, p);
                return jsonEncode(value);
            } catch (Throwable t) {
                android.util.Log.w("MangaBridge", "sync " + method + " failed: " + t);
                return "null";
            }
        }

        @Function(name = "__nativeAsync")
        public String async(String method, String payloadJson) {
            try {
                JSONObject p = new JSONObject(payloadJson == null ? "{}" : payloadJson);
                Object value = MangaJSBridge.this.async(method, p);
                return value == null ? "null" : jsonEncode(value);
            } catch (Throwable t) {
                android.util.Log.w("MangaBridge", "async " + method + " failed: " + t);
                throw new RuntimeException(t.getMessage() == null ? String.valueOf(t) : t.getMessage());
            }
        }
    }

    private static String jsonEncode(Object v) throws Exception {
        if (v == null) return "null";
        if (v instanceof JSONObject || v instanceof JSONArray) return v.toString();
        if (v instanceof String) return JSONObject.quote((String) v);
        if (v instanceof Number || v instanceof Boolean) return String.valueOf(v);
        if (v instanceof byte[]) {
            JSONArray a = new JSONArray();
            for (byte b : (byte[]) v) a.put(b & 0xFF);
            return a.toString();
        }
        if (v instanceof int[]) {
            JSONArray a = new JSONArray();
            for (int n : (int[]) v) a.put(n);
            return a.toString();
        }
        if (v instanceof List) {
            JSONArray a = new JSONArray();
            for (Object o : (List<?>) v) a.put(o instanceof byte[] ? toIntArray((byte[]) o) : o);
            return a.toString();
        }
        return JSONObject.quote(String.valueOf(v));
    }

    private static JSONArray toIntArray(byte[] bytes) {
        JSONArray a = new JSONArray();
        for (byte b : bytes) a.put(b & 0xFF);
        return a;
    }

    // ------------------------------------------------------------------
    // 同步方法
    // ------------------------------------------------------------------

    private Object sync(String method, JSONObject p) {
        switch (method) {
            case "convert": return convert(p);
            case "load_data": {
                String v = store.loadData(MangaModels.str(p.opt("key")), MangaModels.str(p.opt("data_key")));
                return v == null ? null : parseJsonLoose(v);
            }
            case "load_setting": {
                String v = store.loadSetting(MangaModels.str(p.opt("key")), MangaModels.str(p.opt("setting_key")));
                return v == null ? null : parseJsonLoose(v);
            }
            case "save_data":
                store.saveData(MangaModels.str(p.opt("key")), MangaModels.str(p.opt("data_key")),
                        p.isNull("data") ? null : p.opt("data").toString());
                return null;
            case "save_setting":
                store.saveSetting(MangaModels.str(p.opt("key")), MangaModels.str(p.opt("setting_key")),
                        p.isNull("data") ? null : p.opt("data").toString());
                return null;
            case "delete_data":
                store.deleteData(MangaModels.str(p.opt("key")), MangaModels.str(p.opt("data_key")));
                return null;
            case "isLogged":
                return store.isLogged(MangaModels.str(p.opt("key")));
            case "random": {
                double min = MangaModels.num(p.opt("min")), max = MangaModels.num(p.opt("max"));
                if (max < min) return min;
                if ("double".equals(p.optString("type"))) return min + Math.random() * (max - min);
                return (long) (min + Math.floor(Math.random() * (max - min + 1)));
            }
            case "uuid": return UUID.randomUUID().toString().toLowerCase(Locale.ROOT);
            case "getLocale": return "zh_CN";
            case "getPlatform": return "android";
            case "log": return null;
            case "UI": return null;
            case "cookie": return cookie(p);
            case "setClipboard": return null;
            case "getClipboard": return "";
            case "html": return html.handle(p);
            case "compute": return compute(p);
            default: return null;
        }
    }

    private static Object parseJsonLoose(String s) {
        try { return new JSONArray(s); } catch (Exception ignored) {}
        try { return new JSONObject(s); } catch (Exception ignored) {}
        if ("true".equals(s)) return Boolean.TRUE;
        if ("false".equals(s)) return Boolean.FALSE;
        if ("null".equals(s)) return null;
        try { return Double.parseDouble(s); } catch (Exception ignored) {}
        return s;
    }

    private Object compute(JSONObject p) {
        String src = p.optString("function", "");
        if (src.isEmpty()) return null;
        try {
            String js = "__mangaComputeFn = (" + src + ");";
            ctx.evaluate(js);
            Object fn = ctx.getGlobalObject().get("__mangaComputeFn");
            if (fn instanceof com.whl.quickjs.wrapper.JSFunction) {
                JSONArray args = p.optJSONArray("args");
                Object[] a = new Object[args == null ? 0 : args.length()];
                if (args != null) for (int i = 0; i < args.length(); i++) a[i] = args.opt(i);
                return ((com.whl.quickjs.wrapper.JSFunction) fn).call(a);
            }
            return fn;
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------
    // 异步方法（Java 侧同步执行，由 JS 适配层包成 Promise）
    // ------------------------------------------------------------------

    private Object async(String method, JSONObject p) throws Exception {
        switch (method) {
            case "http": return http(p);
            case "delay":
                long ms = (long) Math.max(0, Math.min(30000, MangaModels.num(p.opt("time"))));
                if (ms > 0) Thread.sleep(ms);
                return null;
            case "compute": return compute(p);
            default: throw new IllegalArgumentException("宿主桥不支持: " + method);
        }
    }

    private JSONObject http(JSONObject p) {
        String urlStr = MangaModels.str(p.opt("url"));
        String httpMethod = MangaModels.str(p.opt("http_method"));
        if (httpMethod.isEmpty()) httpMethod = "GET";
        httpMethod = httpMethod.toUpperCase(Locale.ROOT);
        boolean wantBytes = p.optBoolean("bytes", false);

        JSONObject result = new JSONObject();
        try {
            URL url = new URL(urlStr);
            String scheme = url.getProtocol().toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                throw new IllegalArgumentException("非法 URL: " + urlStr);
            }
            Headers.Builder hb = new Headers.Builder();
            JSONObject headers = MangaModels.dict(p.opt("headers"));
            if (headers != null) {
                java.util.Iterator<String> it = headers.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    String v = MangaModels.str(headers.opt(k));
                    if (!v.isEmpty()) hb.set(k, v);
                }
            }
            RequestBody body = null;
            Object data = p.opt("data");
            if (data != null && data != JSONObject.NULL && !"GET".equals(httpMethod) && !"HEAD".equals(httpMethod)) {
                JSONObject dj = MangaModels.dict(data);
                JSONArray da = MangaModels.array(data);
                if (dj != null) {
                    body = RequestBody.create(MediaType.parse("application/json; charset=utf-8"),
                            dj.toString().getBytes(StandardCharsets.UTF_8));
                    if (hb.get("Content-Type") == null) hb.set("Content-Type", "application/json");
                } else if (da != null) {
                    byte[] raw = new byte[da.length()];
                    for (int i = 0; i < da.length(); i++) raw[i] = (byte) ((int) MangaModels.num(da.opt(i)) & 0xFF);
                    body = RequestBody.create(null, raw);
                } else {
                    String s = MangaModels.str(data);
                    body = RequestBody.create(MediaType.parse("application/octet-stream"),
                            s.getBytes(StandardCharsets.UTF_8));
                }
            }
            Request req = new Request.Builder().url(url).headers(hb.build())
                    .method(httpMethod, body).build();

            Response resp = executeWithFallback(req, httpMethod);
            try {
                int status = resp.code();
                JSONObject respHeaders = new JSONObject();
                for (Map.Entry<String, List<String>> e : resp.headers().toMultimap().entrySet()) {
                    if (!e.getValue().isEmpty()) respHeaders.put(e.getKey(), String.join(", ", e.getValue()));
                }
                ResponseBody rb = resp.body();
                byte[] bytes = rb == null ? new byte[0] : rb.bytes();
                result.put("status", status);
                result.put("headers", respHeaders);
                if (wantBytes) result.put("body", toIntArray(bytes));
                else result.put("body", new String(bytes, StandardCharsets.UTF_8));
                result.put("error", JSONObject.NULL);
            } finally {
                resp.close();
            }
        } catch (Exception e) {
            try {
                result.put("status", 0);
                result.put("headers", new JSONObject());
                result.put("body", wantBytes ? new JSONArray() : "");
                result.put("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            } catch (Exception ignored) {}
        }
        return result;
    }

    private Response executeWithFallback(Request req, String method) throws IOException {
        try {
            return HTTP.newCall(req).execute();
        } catch (IOException first) {
            // GET/HEAD 幂等重试一次，覆盖源站 TLS 握手抖动
            if ("GET".equals(method) || "HEAD".equals(method)) {
                try { Thread.sleep(350); } catch (InterruptedException ignored) {}
                try { return HTTP.newCall(req).execute(); } catch (IOException ignored) {}
            }
            // 动态下发的 API 域名不可达时，回退到插件声明的默认域名
            String fallback = defaultAPIHost;
            if (fallback != null && !fallback.isEmpty()
                    && !fallback.equals(req.url().host())
                    && (first.getMessage() == null
                        || first.getMessage().toLowerCase(Locale.ROOT).contains("dns")
                        || first.getMessage().contains("Unable to resolve")
                        || first instanceof java.net.UnknownHostException)) {
                try {
                    String old = req.url().toString();
                    String replaced = old.replaceFirst("://" + java.util.regex.Pattern.quote(req.url().host()),
                            "://" + fallback);
                    Request retry = req.newBuilder().url(replaced).build();
                    return HTTP.newCall(retry).execute();
                } catch (Exception ignored) {}
            }
            throw first;
        }
    }

    // ------------------------------------------------------------------
    // convert
    // ------------------------------------------------------------------

    private byte[] bytes(Object v) {
        if (v == null || v == JSONObject.NULL) return new byte[0];
        if (v instanceof String) return ((String) v).getBytes(StandardCharsets.UTF_8);
        if (v instanceof JSONArray) {
            JSONArray a = (JSONArray) v;
            byte[] out = new byte[a.length()];
            for (int i = 0; i < a.length(); i++) out[i] = (byte) ((int) MangaModels.num(a.opt(i)) & 0xFF);
            return out;
        }
        if (v instanceof JSONObject) return v.toString().getBytes(StandardCharsets.UTF_8);
        if (v instanceof Number) return MangaModels.str(v).getBytes(StandardCharsets.UTF_8);
        return new byte[0];
    }

    private static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) sb.append(String.format("%02x", b & 0xFF));
        return sb.toString();
    }

    private static byte[] digest(byte[] data, String alg) {
        try {
            String name = "md5".equals(alg) ? "MD5" : "sha1".equals(alg) ? "SHA-1"
                    : "sha256".equals(alg) ? "SHA-256" : "sha512".equals(alg) ? "SHA-512" : null;
            return name == null ? null : MessageDigest.getInstance(name).digest(data);
        } catch (Exception e) { return null; }
    }

    private static byte[] hmac(byte[] key, byte[] data, String hash) {
        try {
            String alg = "hmac" + hash.toUpperCase(Locale.ROOT).replace("-", "");
            // HmacMD5 / HmacSHA1 / HmacSHA256 / HmacSHA512
            Mac mac = Mac.getInstance(alg);
            mac.init(new SecretKeySpec(key, alg));
            return mac.doFinal(data);
        } catch (Exception e) { return null; }
    }

    private Object convert(JSONObject p) {
        String type = MangaModels.str(p.opt("type"));
        boolean encode = p.optBoolean("isEncode", true);
        byte[] raw = bytes(p.opt("value"));
        switch (type) {
            case "utf8":
                return encode ? raw : new String(raw, StandardCharsets.UTF_8);
            case "gbk": {
                Charset gbk = Charset.forName("GBK");
                if (encode) {
                    Object v = p.opt("value");
                    if (v instanceof String) return ((String) v).getBytes(gbk);
                    return raw;
                }
                return new String(raw, gbk);
            }
            case "base64":
                if (encode) {
                    Object v = p.opt("value");
                    String s = v instanceof String ? (String) v : new String(raw, StandardCharsets.UTF_8);
                    return android.util.Base64.encode(s.getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
                }
                return android.util.Base64.decode(raw, android.util.Base64.DEFAULT);
            case "md5": case "sha1": case "sha256": case "sha512":
                return digest(raw, type);
            case "hmac": {
                byte[] out = hmac(bytes(p.opt("key")), raw, MangaModels.str(p.opt("hash")));
                if (out == null) return new byte[0];
                return p.optBoolean("isString", false) ? hex(out) : out;
            }
            case "aes-ecb": return aesDecrypt(raw, bytes(p.opt("key")), new byte[0], "AES/ECB/NoPadding");
            case "aes-cbc": return aesDecrypt(raw, bytes(p.opt("key")), bytes(p.opt("iv")), "AES/CBC/NoPadding");
            case "aes-cfb": return aesDecrypt(raw, bytes(p.opt("key")), bytes(p.opt("iv")), "AES/CFB/NoPadding");
            case "aes-ofb": return aesDecrypt(raw, bytes(p.opt("key")), bytes(p.opt("iv")), "AES/OFB/NoPadding");
            case "rsa": {
                try {
                    byte[] keyBytes = bytes(p.opt("key"));
                    String keyStr = new String(keyBytes, StandardCharsets.UTF_8).trim();
                    if (keyStr.contains("BEGIN")) {
                        keyStr = keyStr.replaceAll("-----[^-]+-----", "").replaceAll("\\s+", "");
                        keyBytes = android.util.Base64.decode(keyStr, android.util.Base64.DEFAULT);
                    }
                    Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
                    java.security.PrivateKey pk = java.security.KeyFactory.getInstance("RSA")
                            .generatePrivate(new java.security.spec.PKCS8EncodedKeySpec(keyBytes));
                    c.init(Cipher.DECRYPT_MODE, pk);
                    return c.doFinal(raw);
                } catch (Exception e) { return new byte[0]; }
            }
            default: return null;
        }
    }

    private static byte[] aesDecrypt(byte[] data, byte[] key, byte[] iv, String transformation) {
        if (data.length == 0 || key.length != 16 && key.length != 24 && key.length != 32) return new byte[0];
        try {
            Cipher c = Cipher.getInstance(transformation);
            if (transformation.contains("ECB")) c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"));
            else c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            return c.doFinal(data);
        } catch (Exception e) { return new byte[0]; }
    }

    // ------------------------------------------------------------------
    // cookie
    // ------------------------------------------------------------------

    private Object cookie(JSONObject p) {
        String fn = p.optString("function", "");
        String urlStr = p.optString("url", "");
        String host;
        try { host = new URL(urlStr).getHost(); } catch (Exception e) { return null; }
        if (host.isEmpty()) return null;
        if ("set".equals(fn)) {
            JSONArray list = p.optJSONArray("cookies");
            if (list == null) return null;
            JSONArray stored = store.getCookies(host);
            // 按 name 覆盖
            for (int i = 0; i < list.length(); i++) {
                JSONObject c = list.optJSONObject(i);
                if (c == null) continue;
                String name = c.optString("name", "");
                String value = c.optString("value", "");
                String domain = c.optString("domain", host);
                for (int j = stored.length() - 1; j >= 0; j--) {
                    JSONObject old = stored.optJSONObject(j);
                    if (old != null && name.equals(old.optString("name"))) stored.remove(j);
                }
                try {
                    JSONObject item = new JSONObject();
                    item.put("name", name).put("value", value).put("domain", domain);
                    stored.put(item);
                } catch (Exception ignored) {}
            }
            store.setCookies(host, stored);
            return null;
        } else if ("get".equals(fn)) {
            return store.getCookies(host);
        } else if ("delete".equals(fn)) {
            store.deleteCookies(host);
            return null;
        }
        return null;
    }
}
