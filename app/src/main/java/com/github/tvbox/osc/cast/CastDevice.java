package com.github.tvbox.osc.cast;

/** 被发现的一台接收端设备 */
public class CastDevice {

    /** 装了 ACE TV 的设备：走自建协议，免广告、可拖进度、可遥控 */
    public static final String TYPE_ACE = "ace";
    /** 电视自带的 DLNA 接收端：不用装 App，但有电视自己的启动广告 */
    public static final String TYPE_DLNA = "dlna";

    public String name = "";
    public String ip = "";
    public String model = "";
    /** 设备唯一标识，用于把本机从发现列表里剔除 */
    public String id = "";
    public int port = 9978;
    /** 发现方式：udp 广播 / tcp 扫描 / dlna / 手动填写 */
    public String via = "udp";

    public String type = TYPE_ACE;

    // ---- DLNA 专用 ----
    public String location = "";
    public String avControlUrl = "";
    public String rcControlUrl = "";
    public String udn = "";
    /** DLNA 没有「当前在播什么」的查询接口，自己记住推过去的内容 */
    public String castTitle = "";
    public String castSub = "";

    public CastDevice() {
    }

    public CastDevice(String name, String ip, int port, String via) {
        this.name = name;
        this.ip = ip;
        this.port = port;
        this.via = via;
    }

    public boolean isDlna() {
        return TYPE_DLNA.equals(type);
    }

    public String key() {
        if (isDlna()) return "dlna:" + (udn != null && udn.length() > 0 ? udn : ip);
        return ip + ":" + port;
    }

    /** 显示名，没名字时退回 IP */
    public String displayName() {
        if (name != null && name.length() > 0) return name;
        return ip;
    }

    /** 列表里第二行的小字：让用户一眼知道这台要不要装 App、会不会有广告 */
    public String badge() {
        return isDlna() ? "电视自带接收 · 有启动广告" : "ACE TV · 免广告";
    }

    @Override
    public String toString() {
        return displayName() + " (" + ip + ":" + port + ")";
    }
}
