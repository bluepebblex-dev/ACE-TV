package com.github.tvbox.osc.live;

import com.orhanobut.hawk.Hawk;

/** 频道失败次数只保存在本机，不随组内编号变化。 */
public final class LiveAvailability {
    private LiveAvailability() {}

    private static String key(String channel) {
        return "live.failure.v1." + channel;
    }

    public static boolean unavailable(String channel) {
        return Hawk.get(key(channel), 0) >= 2;
    }

    public static void failed(String channel) {
        String k = key(channel);
        Hawk.put(k, Math.min(2, Hawk.get(k, 0) + 1));
    }

    public static void recovered(String channel) {
        if (Hawk.contains(key(channel))) Hawk.delete(key(channel));
    }
}
