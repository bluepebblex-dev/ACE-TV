package com.github.tvbox.osc.cast;

/** 被发现的一台接收端设备 */
public class CastDevice {
    public String name = "";
    public String ip = "";
    public String model = "";
    /** 设备唯一标识，用于把本机从发现列表里剔除 */
    public String id = "";
    public int port = 9978;
    /** 发现方式：udp 广播 / tcp 扫描 / 手动填写 */
    public String via = "udp";

    public CastDevice() {
    }

    public CastDevice(String name, String ip, int port, String via) {
        this.name = name;
        this.ip = ip;
        this.port = port;
        this.via = via;
    }

    public String key() {
        return ip + ":" + port;
    }

    /** 显示名，没名字时退回 IP */
    public String displayName() {
        if (name != null && name.length() > 0) return name;
        return ip;
    }

    @Override
    public String toString() {
        return displayName() + " (" + ip + ":" + port + ")";
    }
}
