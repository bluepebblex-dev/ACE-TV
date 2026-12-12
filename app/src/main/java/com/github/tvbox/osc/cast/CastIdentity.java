package com.github.tvbox.osc.cast;

import android.content.Context;
import android.provider.Settings;

import com.github.tvbox.osc.base.App;

/**
 * 本机投屏身份标识。
 *
 * <p>UDP 广播会回到自己：本机 9979 端口同样在监听，收到自己的广播后也会应答一次，
 * 于是「发现列表」里就出现了本机自己。用户点中它就会变成「自己投给自己」，
 * 手机原地切成接收端。这里用一个稳定 ID 把本机从候选设备里剔除。
 */
public final class CastIdentity {

    private static String cached;

    private CastIdentity() {
    }

    /** 本机设备标识，进程内缓存 */
    public static String localId() {
        if (cached != null) return cached;
        String raw = null;
        try {
            Context ctx = App.getInstance();
            if (ctx != null) {
                raw = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ANDROID_ID);
            }
        } catch (Throwable ignored) {
        }
        if (raw == null || raw.trim().length() == 0) {
            raw = "fp:" + android.os.Build.FINGERPRINT + ":" + android.os.Build.SERIAL;
        }
        cached = Integer.toHexString(raw.hashCode());
        return cached;
    }

    /** 返回的 id 是否就是本机 */
    public static boolean isSelf(String id) {
        return id != null && id.length() > 0 && id.equals(localId());
    }
}
