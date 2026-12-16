package com.github.tvbox.osc.cast;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.github.tvbox.osc.server.RemoteServer;
import com.github.tvbox.osc.util.LOG;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 发送端：发现接收端、推送播放、下发遥控指令。
 *
 * <p>发现走两条路并行：
 * <ul>
 *   <li>UDP 广播：快（几十毫秒），但部分路由器拦广播；</li>
 *   <li>TCP 扫网段：慢一点（1~3 秒），只要同网段就一定能找到，作为兜底。</li>
 * </ul>
 * 结果按 ip:port 去重，先到先显示。
 */
public class CastSender {

    public interface DiscoverCallback {
        /** 每发现一台就回调一次，用于列表增量刷新 */
        void onFound(CastDevice device);

        /** 全部结束（含超时），devices 为最终去重结果 */
        void onFinished(List<CastDevice> devices);
    }

    public interface ResultCallback {
        void onResult(boolean ok, String message);
    }

    public interface StateCallback {
        void onState(JSONObject state);
    }

    private static final int HTTP_TIMEOUT_MS = 4000;
    /** 手机经 Wi-Fi 打到电视，350ms 太紧（省电模式下首包常超过这个值），会误判为「没有设备」 */
    private static final int TCP_PROBE_TIMEOUT_MS = 900;
    private static final int TCP_THREADS = 32;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());

    public CastSender(Context context) {
        this.context = context.getApplicationContext();
    }

    // ---------------------------------------------------------------- 发现

    public void discover(DiscoverCallback callback) {
        final Map<String, CastDevice> found = Collections.synchronizedMap(new LinkedHashMap<>());
        final AtomicBoolean finished = new AtomicBoolean(false);
        final Object lock = new Object();

        Thread udp = new Thread(() -> {
            DatagramSocket socket = null;
            try {
                socket = new DatagramSocket();
                socket.setBroadcast(true);
                socket.setSoTimeout(400);
                byte[] probe = CastProtocol.DISCOVERY_PROBE.getBytes("UTF-8");
                String ip = RemoteServer.getLocalIPAddress(context);
                List<InetAddress> targets = new ArrayList<>();
                targets.add(InetAddress.getByName("255.255.255.255"));
                // 定向广播到本网段，部分路由器只认这个
                try {
                    int dot = ip.lastIndexOf('.');
                    if (dot > 0) targets.add(InetAddress.getByName(ip.substring(0, dot + 1) + "255"));
                } catch (Throwable ignored) {
                }
                for (int round = 0; round < 3; round++) {
                    for (InetAddress t : targets) {
                        try {
                            socket.send(new DatagramPacket(probe, probe.length, t, CastProtocol.DISCOVERY_PORT));
                        } catch (Throwable ignored) {
                        }
                    }
                    long end = System.currentTimeMillis() + 500;
                    while (System.currentTimeMillis() < end) {
                        try {
                            DatagramPacket in = new DatagramPacket(new byte[1024], 1024);
                            socket.receive(in);
                            String text = new String(in.getData(), 0, in.getLength(), "UTF-8").trim();
                            if (!text.startsWith(CastProtocol.DISCOVERY_REPLY_PREFIX)) continue;
                            JSONObject info = new JSONObject(text.substring(CastProtocol.DISCOVERY_REPLY_PREFIX.length()).trim());
                            String devIp = in.getAddress().getHostAddress();
                            // 广播会绕回本机：本机 9979 同样在监听，会应答自己一次。
                            // 不过滤就会出现「本机」并把用户投到自己身上。
                            if (CastIdentity.isSelf(info.optString("id", ""))) continue;
                            if (devIp.equals(ip)) continue;
                            CastDevice dev = new CastDevice(
                                    info.optString("name", ""),
                                    devIp,
                                    info.optInt("port", 9978),
                                    "udp");
                            dev.model = info.optString("model", "");
                            dev.id = info.optString("id", "");
                            if (found.put(dev.key(), dev) == null) {
                                main.post(() -> callback.onFound(dev));
                            }
                        } catch (Throwable ignored) {
                            // 超时就进入下一轮广播
                        }
                    }
                }
            } catch (Throwable th) {
                LOG.e("CastSender.discover udp: " + th);
            } finally {
                if (socket != null) socket.close();
                synchronized (lock) {
                    lock.notifyAll();
                }
            }
        }, "CastDiscoverUdp");

        Thread scan = new Thread(() -> {
            ExecutorService pool = Executors.newFixedThreadPool(TCP_THREADS);
            String ip = RemoteServer.getLocalIPAddress(context);
            int dot = ip.lastIndexOf('.');
            if (dot > 0) {
                String prefix = ip.substring(0, dot + 1);
                CountDownLatch latch = new CountDownLatch(254);
                for (int i = 1; i <= 254; i++) {
                    final String host = prefix + i;
                    pool.execute(() -> {
                        try {
                            if (!host.equals(ip)) {
                                CastDevice dev = hello(host, 9978);
                                if (dev != null && found.put(dev.key(), dev) == null) {
                                    main.post(() -> callback.onFound(dev));
                                }
                            }
                        } finally {
                            latch.countDown();
                        }
                    });
                }
                try {
                    latch.await(8, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                }
            }
            pool.shutdownNow();
            synchronized (lock) {
                lock.notifyAll();
            }
        }, "CastDiscoverScan");

        // 第三条路：DLNA 组播。电视自带接收端（不用装 ACE TV）只能走这个
        Thread dlna = new Thread(() -> {
            try {
                DlnaControl.discover(dev -> {
                    if (found.put(dev.key(), dev) == null) {
                        main.post(() -> callback.onFound(dev));
                    }
                });
            } catch (Throwable th) {
                LOG.e("CastSender.discover dlna: " + th);
            } finally {
                synchronized (lock) {
                    lock.notifyAll();
                }
            }
        }, "CastDiscoverDlna");

        udp.start();
        scan.start();
        dlna.start();

        new Thread(() -> {
            // UDP 三条广播轮次约 3 秒，扫描最多 8 秒，DLNA 组播+拉描述约 6 秒；以最慢的为准
            try {
                scan.join(9000);
                udp.join(4000);
                dlna.join(9000);
            } catch (InterruptedException ignored) {
            }
            if (finished.compareAndSet(false, true)) {
                List<CastDevice> all = new ArrayList<>(found.values());
                main.post(() -> callback.onFinished(all));
            }
        }, "CastDiscoverJoin").start();
    }

    /** 通过 HTTP 问候确认某 IP 是不是 ACE TV 接收端 */
    private CastDevice hello(String host, int port) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://" + host + ":" + port + CastProtocol.PATH_HELLO);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(TCP_PROBE_TIMEOUT_MS);
            conn.setReadTimeout(TCP_PROBE_TIMEOUT_MS);
            conn.setRequestMethod("GET");
            if (conn.getResponseCode() != 200) return null;
            String body = readAll(conn);
            JSONObject o = new JSONObject(body);
            if (!"ACE TV".equals(o.optString("app"))) return null;
            CastDevice dev = new CastDevice(o.optString("name", host), host, port, "tcp");
            dev.model = o.optString("model", "");
            dev.id = o.optString("id", "");
            if (CastIdentity.isSelf(dev.id)) return null;
            return dev;
        } catch (Throwable th) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ---------------------------------------------------------------- 推送

    /**
     * 把当前播放内容推到远端起播。
     *
     * @param positionMs 从手机的播放进度接续，0 表示从头
     */
    public void cast(CastDevice device, String url, String title, String episode,
                     long positionMs, String sourceKey, String vodId, String headersJson,
                     ResultCallback callback) {
        if (device != null && device.isDlna()) {
            // 电视自带接收端：说不了我们的私有协议，走标准 UPnP
            DlnaControl.cast(device, url, title, episode, positionMs, callback);
            return;
        }
        Map<String, String> params = new LinkedHashMap<>();
        params.put("do", CastProtocol.DO_CAST);
        params.put("url", url);
        params.put("title", title == null ? "" : title);
        params.put("sub", episode == null ? "" : episode);
        params.put("position", String.valueOf(Math.max(0, positionMs)));
        params.put("sourceKey", sourceKey == null ? "" : sourceKey);
        params.put("id", vodId == null ? "" : vodId);
        if (headersJson != null && headersJson.length() > 0) params.put("headers", headersJson);
        post(device, params, callback);
    }

    /** 遥控：pause/resume/stop/seek/next/prev */
    public void control(CastDevice device, String cmd, String value, ResultCallback callback) {
        if (device != null && device.isDlna()) {
            DlnaControl.control(device, cmd, value, callback);
            return;
        }
        Map<String, String> params = new LinkedHashMap<>();
        params.put("do", CastProtocol.DO_CTL);
        params.put("cmd", cmd);
        if (value != null) params.put("value", value);
        post(device, params, callback);
    }

    public void stopCast(CastDevice device, ResultCallback callback) {
        control(device, CastProtocol.CMD_STOP, null, callback);
    }

    /** 轮询接收端状态，回调在主线程 */
    public void state(CastDevice device, StateCallback callback) {
        if (device != null && device.isDlna()) {
            // DlnaControl 自己会回主线程
            DlnaControl.state(device, callback);
            return;
        }
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL("http://" + device.ip + ":" + device.port + CastProtocol.PATH_STATE);
                conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(1500);
                conn.setReadTimeout(1500);
                if (conn.getResponseCode() != 200) {
                    main.post(() -> callback.onState(null));
                    return;
                }
                JSONObject o = new JSONObject(readAll(conn));
                main.post(() -> callback.onState(o));
            } catch (Throwable th) {
                main.post(() -> callback.onState(null));
            } finally {
                if (conn != null) conn.disconnect();
            }
        }, "CastState").start();
    }

    // ---------------------------------------------------------------- 内部

    private void post(CastDevice device, Map<String, String> params, ResultCallback callback) {
        new Thread(() -> {
            HttpURLConnection conn = null;
            boolean ok = false;
            String msg = "";
            try {
                StringBuilder body = new StringBuilder();
                for (Map.Entry<String, String> e : params.entrySet()) {
                    if (body.length() > 0) body.append('&');
                    body.append(URLEncoder.encode(e.getKey(), "UTF-8"))
                            .append('=')
                            .append(URLEncoder.encode(e.getValue(), "UTF-8"));
                }
                URL url = new URL("http://" + device.ip + ":" + device.port + CastProtocol.PATH_ACTION);
                conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(HTTP_TIMEOUT_MS);
                conn.setReadTimeout(HTTP_TIMEOUT_MS);
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8");
                OutputStream os = conn.getOutputStream();
                os.write(body.toString().getBytes("UTF-8"));
                os.flush();
                os.close();
                int code = conn.getResponseCode();
                msg = readAll(conn);
                ok = code == 200;
            } catch (Throwable th) {
                msg = th.getMessage() == null ? "连接失败" : th.getMessage();
            } finally {
                if (conn != null) conn.disconnect();
            }
            final boolean result = ok;
            final String message = msg;
            main.post(() -> callback.onResult(result, message));
        }, "CastPost").start();
    }

    private static String readAll(HttpURLConnection conn) {
        try {
            BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            return sb.toString();
        } catch (Throwable th) {
            return "";
        }
    }
}
