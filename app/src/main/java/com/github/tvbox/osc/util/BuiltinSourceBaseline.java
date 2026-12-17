package com.github.tvbox.osc.util;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * 内置源出厂基线（2026-12-17）。
 *
 * 与 default_config_fast.json 的 22 个源一一对应，是「回滚原值」和「顶替白名单」的唯一来源：
 * - 顶替只针对基线内的 key（绝不碰用户自定义源）；
 * - 回滚时从这里取原始 name/api，精确恢复（库里原值已被 replaceWith 覆盖）。
 *
 * 基线固化在代码里而非运行时读 JSON，是为了让顶替/回滚不依赖配置文件是否可读——
 * 配置文件正是可能失效的那一层。
 */
public final class BuiltinSourceBaseline {
    private BuiltinSourceBaseline() {}

    /** key → {name, api} */
    private static final Map<String, String[]> B = new HashMap<>();
    static {
        B.put("dyttzy", new String[]{"电影天堂", "https://tv2.910501.xyz/clean/dyttzy/?ac=list"});
        B.put("bfzy", new String[]{"暴风资源", "https://tv2.910501.xyz/clean/bfzy/?ac=list"});
        B.put("tyyszy", new String[]{"天涯资源", "https://tv2.910501.xyz/clean/tyyszy/?ac=list"});
        B.put("ffzy", new String[]{"非凡影视", "https://tv2.910501.xyz/clean/ffzy/?ac=list"});
        B.put("zy360", new String[]{"360资源", "https://tv2.910501.xyz/clean/zy360/?ac=list"});
        B.put("jisu", new String[]{"极速资源", "https://tv2.910501.xyz/clean/jisu/?ac=list"});
        B.put("mdzy", new String[]{"魔都资源", "https://tv2.910501.xyz/clean/mdzy/?ac=list"});
        B.put("yinghua", new String[]{"樱花资源", "https://tv2.910501.xyz/clean/yinghua/?ac=list"});
        B.put("ikun", new String[]{"iKun资源", "https://tv2.910501.xyz/clean/ikun/?ac=list"});
        B.put("lzi", new String[]{"量子资源", "https://tv2.910501.xyz/clean/lzi/?ac=list"});
        B.put("hongniuzy", new String[]{"红牛资源", "https://tv2.910501.xyz/clean/hongniuzy/?ac=list"});
        B.put("xinlangaa", new String[]{"新浪资源", "https://tv2.910501.xyz/clean/xinlangaa/?ac=list"});
        B.put("ukuapi", new String[]{"U酷资源", "https://tv2.910501.xyz/clean/ukuapi/?ac=list"});
        B.put("1080zyk", new String[]{"1080资源", "https://tv2.910501.xyz/clean/1080zyk/?ac=list"});
        B.put("hhzyapi", new String[]{"豪华资源", "https://tv2.910501.xyz/clean/hhzyapi/?ac=list"});
        B.put("subocaiji", new String[]{"速博资源", "https://tv2.910501.xyz/clean/subocaiji/?ac=list"});
        B.put("aqyzy", new String[]{"爱奇艺", "https://tv2.910501.xyz/clean/aqyzy/?ac=list"});
        B.put("yzzy", new String[]{"优质资源", "https://tv2.910501.xyz/clean/yzzy/?ac=list"});
        B.put("rycj", new String[]{"如意资源", "https://tv2.910501.xyz/clean/rycj/?ac=list"});
        B.put("jinyingzy", new String[]{"金鹰点播", "https://tv2.910501.xyz/clean/jinyingzy/?ac=list"});
        B.put("guangsuapi", new String[]{"光速资源", "https://tv2.910501.xyz/clean/guangsuapi/?ac=list"});
        B.put("nfzy", new String[]{"奈飞影视", "https://api.wsyzy.net/api.php/provide/vod"});
    }

    public static boolean isBuiltin(String key) { return key != null && B.containsKey(key); }
    public static String name(String key) { String[] v = B.get(key); return v == null ? null : v[0]; }
    public static String api(String key) { String[] v = B.get(key); return v == null ? null : v[1]; }
    public static Map<String, String[]> all() { return Collections.unmodifiableMap(B); }
}
