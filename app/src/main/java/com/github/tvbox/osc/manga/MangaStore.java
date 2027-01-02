package com.github.tvbox.osc.manga;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * 漫画模块本地持久化：源索引/插件缓存、启停、自定义源、插件 data/setting、
 * 收藏、阅读进度、Cookie、阅读器偏好。全部走 SharedPreferences + 应用私有文件。
 */
public final class MangaStore {
    private static MangaStore instance;
    private final Context app;
    private final SharedPreferences prefs;
    private final File root;

    private MangaStore(Context context) {
        this.app = context.getApplicationContext();
        this.prefs = app.getSharedPreferences("ace_manga", Context.MODE_PRIVATE);
        this.root = new File(app.getFilesDir(), "ace_manga");
        root.mkdirs();
    }

    public static synchronized MangaStore init(Context context) {
        if (instance == null) instance = new MangaStore(context);
        return instance;
    }

    public static synchronized MangaStore get() {
        if (instance == null) throw new IllegalStateException("MangaStore 未初始化");
        return instance;
    }

    public Context context() { return app; }

    private static String safeName(String key) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '.') sb.append(c);
            else sb.append('_');
        }
        String s = sb.toString();
        if (s.length() > 120) {
            try {
                MessageDigest md = MessageDigest.getInstance("MD5");
                byte[] d = md.digest(key.getBytes(StandardCharsets.UTF_8));
                StringBuilder hex = new StringBuilder();
                for (byte b : d) hex.append(String.format("%02x", b));
                s = s.substring(0, 60) + "_" + hex;
            } catch (Exception ignored) {}
        }
        return s.isEmpty() ? "empty" : s;
    }

    private String readFile(String name) {
        File f = new File(root, safeName(name));
        if (!f.exists()) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int n = 0, r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
            return new String(buf, 0, n, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private void writeFile(String name, String text) {
        File f = new File(root, safeName(name));
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    private void removeFile(String name) {
        File f = new File(root, safeName(name));
        if (f.exists()) f.delete();
    }

    public String getCache(String key) { return readFile("cache_" + key); }
    public void setCache(String key, String text) { if (text != null) writeFile("cache_" + key, text); }

    // ------------------------------------------------------------------
    // 源启停 / 自定义源
    // ------------------------------------------------------------------

    public boolean hasSourceEnabled(String key) {
        return prefs.contains("src_on_" + key);
    }

    public boolean getSourceEnabled(String key) {
        return prefs.getBoolean("src_on_" + key, true);
    }

    public void setSourceEnabled(String key, boolean enabled) {
        prefs.edit().putBoolean("src_on_" + key, enabled).apply();
    }

    public String getPreferredSource() { return prefs.getString("preferred_source", "manga_dex"); }
    public void setPreferredSource(String key) { prefs.edit().putString("preferred_source", key).apply(); }

    public List<MangaModels.SourceEntry> getCustomSources() {
        List<MangaModels.SourceEntry> out = new ArrayList<>();
        String raw = prefs.getString("custom_sources", "[]");
        try {
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < a.length(); i++) {
                MangaModels.SourceEntry e = MangaModels.SourceEntry.fromJSON(a.optJSONObject(i));
                e.custom = true;
                out.add(e);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private void saveCustomSourceList(List<MangaModels.SourceEntry> list) {
        JSONArray a = new JSONArray();
        for (MangaModels.SourceEntry e : list) a.put(e.toJSON());
        prefs.edit().putString("custom_sources", a.toString()).apply();
    }

    public void saveCustomSource(MangaModels.SourceEntry e, String js) {
        List<MangaModels.SourceEntry> list = getCustomSources();
        list.removeIf(x -> x.key.equals(e.key));
        e.custom = true;
        list.add(0, e);
        saveCustomSourceList(list);
        writeFile("custom_js_" + e.key, js);
    }

    public void deleteCustomSource(String key) {
        List<MangaModels.SourceEntry> list = getCustomSources();
        list.removeIf(x -> x.key.equals(key));
        saveCustomSourceList(list);
        removeFile("custom_js_" + key);
    }

    public String getCustomJS(String key) { return readFile("custom_js_" + key); }

    // ------------------------------------------------------------------
    // 插件 data / setting（供 Venera ComicSource.loadData / loadSetting）
    // ------------------------------------------------------------------

    public String loadData(String key, String dataKey) {
        return readFile("data_" + key + "_" + dataKey);
    }

    public void saveData(String key, String dataKey, String json) {
        if (json == null) removeFile("data_" + key + "_" + dataKey);
        else writeFile("data_" + key + "_" + dataKey, json);
    }

    public void deleteData(String key, String dataKey) {
        removeFile("data_" + key + "_" + dataKey);
    }

    public String loadSetting(String key, String settingKey) {
        return prefs.getString("setting_" + key + "_" + settingKey, null);
    }

    public void saveSetting(String key, String settingKey, String json) {
        if (json == null) prefs.edit().remove("setting_" + key + "_" + settingKey).apply();
        else prefs.edit().putString("setting_" + key + "_" + settingKey, json).apply();
    }

    public boolean isLogged(String key) {
        String v = loadData(key, "_is_logged");
        return "true".equals(v);
    }

    // ------------------------------------------------------------------
    // 收藏与阅读进度
    // ------------------------------------------------------------------

    public List<MangaModels.Comic> getFavorites() {
        List<MangaModels.Comic> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("favorites", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null) out.add(MangaModels.Comic.fromJSON(o));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public boolean isFavorite(String key) {
        for (MangaModels.Comic c : getFavorites()) if (c.key().equals(key)) return true;
        return false;
    }

    public void setFavorite(MangaModels.Comic comic, boolean favorite) {
        List<MangaModels.Comic> list = getFavorites();
        list.removeIf(c -> c.key().equals(comic.key()));
        if (favorite) list.add(0, comic);
        JSONArray a = new JSONArray();
        for (MangaModels.Comic c : list) a.put(c.toJSON());
        prefs.edit().putString("favorites", a.toString()).apply();
    }

    public JSONObject getProgress(String key) {
        try {
            String raw = prefs.getString("progress_" + key, null);
            return raw == null ? null : new JSONObject(raw);
        } catch (Exception e) { return null; }
    }

    public void setProgress(String key, String epId, int pageIndex, int totalPages, String mode) {
        try {
            JSONObject o = new JSONObject();
            o.put("epId", epId);
            o.put("pageIndex", pageIndex);
            o.put("totalPages", totalPages);
            o.put("mode", mode);
            o.put("ts", System.currentTimeMillis());
            prefs.edit().putString("progress_" + key, o.toString()).apply();
        } catch (Exception ignored) {}
    }

    public int getReaderMode() { return prefs.getInt("reader_mode", 0); } // 0单页 1双页 2长条
    public void setReaderMode(int mode) { prefs.edit().putInt("reader_mode", mode).apply(); }
    public boolean getFitScreen() { return prefs.getBoolean("reader_fit", true); }
    public void setFitScreen(boolean fit) { prefs.edit().putBoolean("reader_fit", fit).apply(); }
    public boolean getReverseOrder() { return prefs.getBoolean("chapter_reverse", false); }
    public void setReverseOrder(boolean reverse) { prefs.edit().putBoolean("chapter_reverse", reverse).apply(); }

    // ------------------------------------------------------------------
    // Cookie（按 host 隔离）
    // ------------------------------------------------------------------

    public JSONArray getCookies(String host) {
        try {
            String raw = prefs.getString("cookies_" + safeName(host), "[]");
            return new JSONArray(raw);
        } catch (Exception e) { return new JSONArray(); }
    }

    public void setCookies(String host, JSONArray cookies) {
        prefs.edit().putString("cookies_" + safeName(host), cookies.toString()).apply();
    }

    public void deleteCookies(String host) {
        prefs.edit().remove("cookies_" + safeName(host)).apply();
    }
}
