package com.github.tvbox.osc.manga;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 漫画模块自检（通过 am start --ez verify 1 触发，仅输出 logcat，不影响正常启动）。
 * 覆盖：章节自然排序、QuickJS 宿主桥同步能力、真实插件加载与探索。
 */
public final class MangaVerify {
    private static final String TAG = "AceMangaVerify";
    private static int pass = 0, fail = 0;

    private MangaVerify() {}

    private static void check(String name, boolean ok, String detail) {
        if (ok) { pass++; Log.i(TAG, "PASS " + name + (detail == null ? "" : " | " + detail)); }
        else { fail++; Log.e(TAG, "FAIL " + name + (detail == null ? "" : " | " + detail)); }
    }

    public static void run(final Context c) {
        pass = 0; fail = 0;
        Log.i(TAG, "=== ACE MANGA TV VERIFY START ===");
        try {
            // 1. 自然序与章节排序
            check("naturalLess Volume2<Volume10",
                    MangaModels.naturalCompare("Volume 2", "Volume 10") < 0, null);
            JSONObject ch = new JSONObject();
            JSONObject v1 = new JSONObject().put("e2", "Chapter 2").put("e10", "Chapter 10").put("e1", "Chapter 1");
            JSONObject v2 = new JSONObject().put("e1", "Chapter 1");
            JSONObject v10 = new JSONObject().put("e1", "Chapter 1");
            ch.put("Volume 10", v10).put("Volume 2", v2).put("Volume 1", v1);
            List<MangaModels.Chapter> list = MangaModels.chapters(ch);
            StringBuilder order = new StringBuilder();
            for (MangaModels.Chapter x : list) order.append(x.group).append("/").append(x.title).append(" ");
            check("chapters sorted", list.size() == 5
                    && list.get(0).group.equals("Volume 1") && list.get(0).title.equals("Chapter 1")
                    && list.get(2).title.equals("Chapter 10")
                    && list.get(3).group.equals("Volume 2") && list.get(4).group.equals("Volume 10"),
                    order.toString().trim());
        } catch (Exception e) { check("models", false, String.valueOf(e)); }

        // 2. 最小插件测试 QuickJS 宿主桥（不依赖外网）
        String stub = "class Stub extends ComicSource {\n" +
                "  key = 'stub'; name = 'Stub'; version = '1.0';\n" +
                "  async init() { this.saveData('k', 'v'); }\n" +
                "  async probe() {\n" +
                "    let md5 = Convert.md5('abc');\n" +
                "    let hex = Convert.hexEncode(md5);\n" +
                "    let uuid = createUuid();\n" +
                "    let platform = APP.platform;\n" +
                "    let data = this.loadData('k');\n" +
                "    let doc = new HtmlDocument('<div class=\"t\">hello</div>');\n" +
                "    let txt = doc.querySelector('.t').text;\n" +
                "    return {hex, uuid, platform, data, txt};\n" +
                "  }\n" +
                "}";
        try {
            MangaJSRuntime rt = new MangaJSRuntime("stub", stub, MangaStore.get());
            String raw = rt.callPathForVerify("probe");
            JSONObject o = new JSONObject(raw);
            check("convert md5", "900150983cd24fb0d6963f7d28e17f72".equals(o.optString("hex")), o.optString("hex"));
            check("uuid", o.optString("uuid").length() == 36, o.optString("uuid"));
            check("platform", "android".equals(o.optString("platform")), o.optString("platform"));
            check("save/load_data", "v".equals(o.optString("data")), o.optString("data"));
            check("html bridge", "hello".equals(o.optString("txt")), o.optString("txt"));
            rt.destroy();
        } catch (Exception e) { check("quickjs bridge", false, String.valueOf(e)); }

        // 3. 真实源索引与插件探索（联网）
        try {
            List<MangaModels.SourceEntry> entries = MangaSourceIndex.entries(false);
            MangaModels.SourceEntry dex = null;
            for (MangaModels.SourceEntry e : entries) if (e.key.equals("manga_dex")) dex = e;
            check("index contains manga_dex", dex != null, "entries=" + entries.size());
            if (dex != null) {
                String js = MangaSourceIndex.pluginJS(dex);
                check("pluginJS downloaded", js != null && js.contains("extends ComicSource"), "bytes=" + (js == null ? 0 : js.length()));
                MangaJSRuntime rt = new MangaJSRuntime("manga_dex", js, MangaStore.get());
                String explore = rt.exploreLoad(1);
                List<MangaModels.ExploreSection> sections = MangaService.parseExploreSections(
                        explore != null ? new org.json.JSONArray(explore) : null, "manga_dex");
                int comics = 0;
                for (MangaModels.ExploreSection s : sections) comics += s.comics.size();
                check("manga_dex exploreLoad", !sections.isEmpty() && comics > 0,
                        "sections=" + sections.size() + " comics=" + comics);
                rt.destroy();
            }
        } catch (Exception e) { check("real source", false, String.valueOf(e)); }

        Log.i(TAG, "=== RESULT pass=" + pass + " fail=" + fail + " ===");
    }
}
