package com.github.tvbox.osc.live;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 更新只增补合法条目，保留已缓存的分组、请求头和备用线路。 */
public final class LiveCatalog {
    private static final int LIMIT = 4 * 1024 * 1024;

    private LiveCatalog() {}

    public static String merge(String previous, String incoming) {
        String text = LiveSourceParser.stripBom(incoming).trim();
        if (text.length() > LIMIT || !text.startsWith("#EXTM3U")) return null;
        List<LiveSourceParser.Entry> parsed = LiveSourceParser.parse(text);
        if (parsed.isEmpty() || parsed.size() != countEntries(text)) return null;
        String old = LiveSourceParser.stripBom(previous).trim();
        List<LiveSourceParser.Entry> saved = LiveSourceParser.parse(old);
        if (!old.startsWith("#EXTM3U") || saved.isEmpty() || saved.size() != countEntries(old)) {
            return text + "\n";
        }
        Set<String> seen = new HashSet<>();
        for (LiveSourceParser.Entry e : parsed) seen.add(key(e));
        StringBuilder out = new StringBuilder(text).append('\n');
        String[] rows = old.split("(?m)(?=^#EXTINF:)");
        if (rows.length != saved.size() + 1) return null;
        for (int i = 0; i < saved.size(); i++) {
            if (seen.add(key(saved.get(i)))) out.append(rows[i + 1].trim()).append('\n');
            if (out.length() > LIMIT) return null;
        }
        return out.toString();
    }

    private static int countEntries(String text) {
        int n = 0;
        for (String line : text.split("\n")) if (line.startsWith("#EXTINF:")) n++;
        return n;
    }

    private static String key(LiveSourceParser.Entry e) {
        return e.group + "\n" + e.name + "\n" + e.url;
    }
}
