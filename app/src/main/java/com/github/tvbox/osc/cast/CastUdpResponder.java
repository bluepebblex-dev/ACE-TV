package com.github.tvbox.osc.cast;

import android.os.Build;

import com.github.tvbox.osc.util.LOG;
import com.orhanobut.hawk.Hawk;

import org.json.JSONObject;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;

/**
 * 接收端（电视/盒子）的 UDP 发现应答器。
 *
 * <p>手机广播 {@link CastProtocol#DISCOVERY_PROBE}，本服务回一个带设备名与 HTTP 端口的
 * JSON，手机据此拉起设备列表。用 UDP 广播而不是 mDNS，是为了不依赖组播可用性——
 * 很多家用路由器会拦 IGMP。
 *
 * <p>只应答私有网段来源，避免设备拿到公网地址时对外暴露。
 */
public class CastUdpResponder {

    public static final String PREF_DEVICE_NAME = "cast_device_name";

    private DatagramSocket socket;
    private Thread thread;
    private volatile boolean running;
    private int boundPort = -1;
    private int httpPort = 9978;

    public CastUdpResponder(int httpPort) {
        this.httpPort = httpPort;
    }

    public int getBoundPort() {
        return boundPort;
    }

    public boolean isRunning() {
        return running;
    }

    public void start() {
        if (running) return;
        for (int port = CastProtocol.DISCOVERY_PORT; port <= CastProtocol.DISCOVERY_PORT_MAX; port++) {
            try {
                socket = new DatagramSocket(null);
                socket.setReuseAddress(true);
                socket.setBroadcast(true);
                socket.bind(new InetSocketAddress(port));
                boundPort = port;
                break;
            } catch (Throwable th) {
                if (socket != null) socket.close();
                socket = null;
            }
        }
        if (socket == null) {
            LOG.e("CastUdpResponder: 无可绑定端口");
            return;
        }
        running = true;
        thread = new Thread(this::loop, "CastUdpResponder");
        thread.setDaemon(true);
        thread.start();
    }

    private void loop() {
        byte[] buf = new byte[512];
        while (running) {
            try {
                DatagramPacket in = new DatagramPacket(buf, buf.length);
                socket.receive(in);
                String msg = new String(in.getData(), 0, in.getLength(), "UTF-8").trim();
                if (!CastProtocol.DISCOVERY_PROBE.equals(msg)) continue;
                InetAddress from = in.getAddress();
                if (from == null || !(from.isSiteLocalAddress() || from.isLoopbackAddress())) continue;

                byte[] out = (CastProtocol.DISCOVERY_REPLY_PREFIX + infoJson()).getBytes("UTF-8");
                DatagramPacket reply = new DatagramPacket(out, out.length, from, in.getPort());
                socket.send(reply);
            } catch (Throwable th) {
                if (!running) break;
                // 单次收发异常不终止服务
            }
        }
    }

    public String infoJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("app", "ACE TV");
            o.put("name", deviceName());
            o.put("model", Build.MODEL == null ? "" : Build.MODEL);
            o.put("port", httpPort);
            o.put("api", 1);
            o.put("id", CastIdentity.localId());
        } catch (Throwable ignored) {
        }
        return o.toString();
    }

    /** 设备名：用户可改，默认取型号；用于手机端设备列表展示 */
    public static String deviceName() {
        String saved = null;
        try {
            saved = Hawk.get(PREF_DEVICE_NAME, "");
        } catch (Throwable ignored) {
        }
        if (saved != null && saved.trim().length() > 0) return saved.trim();
        String model = Build.MODEL == null ? "" : Build.MODEL.trim();
        return model.length() > 0 ? "ACE TV (" + model + ")" : "ACE TV";
    }

    public void stop() {
        running = false;
        if (socket != null) {
            try {
                socket.close();
            } catch (Throwable ignored) {
            }
            socket = null;
        }
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
        boundPort = -1;
    }
}
