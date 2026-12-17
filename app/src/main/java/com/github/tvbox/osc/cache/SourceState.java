package com.github.tvbox.osc.cache;

import androidx.annotation.NonNull;
import androidx.room.ColumnInfo;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

/**
 * 点播源运行时状态（2026-12-17）。
 *
 * 内置 default_config_fast.json 只是「出厂基线」；这张表才是运行时生效配置。
 * 验源结果、备用源顶替、回滚都写这里。origin=builtin 的行可作回滚基准。
 */
@Entity(tableName = "sourceState")
public class SourceState {
    @NonNull
    @PrimaryKey
    @ColumnInfo(name = "siteKey")
    public String siteKey;

    @ColumnInfo(name = "name")
    public String name;

    @ColumnInfo(name = "api")
    public String api;

    /** API host，用于域名级聚合：21 个内置源共用 tv2.910501.xyz，换源必须跨域名。 */
    @ColumnInfo(name = "domain")
    public String domain;

    /** 1=参与选源，0=停用 */
    @ColumnInfo(name = "enabled")
    public int enabled;

    /** builtin / verified / manual */
    @ColumnInfo(name = "origin")
    public String origin;

    /** 上次验源时间（秒） */
    @ColumnInfo(name = "lastCheck")
    public long lastCheck;

    /** 1=上次验源成功，0=失败 */
    @ColumnInfo(name = "lastOk")
    public int lastOk;

    @ColumnInfo(name = "latencyMs")
    public int latencyMs;

    @ColumnInfo(name = "vodCount")
    public int vodCount;

    /** 连续验源失败次数，达阈值才触发顶替，防网络抖动误伤 */
    @ColumnInfo(name = "failStreak")
    public int failStreak;

    @ColumnInfo(name = "ts")
    public long ts;

    public static SourceState create(String key, String name, String api, long ts) {
        SourceState s = new SourceState();
        s.siteKey = key;
        s.name = name;
        s.api = api;
        s.domain = domainOf(api);
        s.enabled = 1;
        s.origin = "builtin";
        s.lastOk = 1;
        s.ts = ts;
        return s;
    }

    public static String domainOf(String api) {
        if (api == null) return "";
        try {
            java.net.URL u = new java.net.URL(api);
            String h = u.getHost();
            return h == null ? "" : h;
        } catch (Exception e) {
            return "";
        }
    }
}
