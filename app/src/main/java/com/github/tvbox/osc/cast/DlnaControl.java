package com.github.tvbox.osc.cast;

import android.os.Handler;
import android.os.Looper;

import com.github.tvbox.osc.util.LOG;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DLNA / UPnP AVTransport 投屏（手机 -> 电视自带接收端）。
 *
 * <p>和自建协议的区别：这条路不需要电视装任何东西，只要是台支持「投屏」的国产电视/盒子就行
 * （TCL、海信、创维、小米、索尼都带 DMR）。代价是走电视自己的播放器，会有它的启动广告，
 * 而且 Seek / 音量在很多机型上是空实现。
 *
 * <p>协议流程：SSDP 组播找 MediaRenderer → 拉 description.xml 找 AVTransport 控制地址
 * → SOAP 调 SetAVTransportURI + Play → 轮询 GetTransportInfo / GetPositionInfo。
 */
public class DlnaControl {

    private static final String SSDP_HOST = "239.255.255.250";
    private static final int SSDP_PORT = 1900;
    private static final String ST_RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1";

    private static final String SVC_AVT = "urn:schemas-upnp-org:service:AVTransport:1";
    private static final String SVC_RCS = "urn:schemas-upnp-org:service:RenderingControl:1";

    private static final int HTTP_TIMEOUT = 3500;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final Pattern P_FRIENDLY = Pattern.compile("<friendlyName>(.*?)</friendlyName>", Pattern.DOTALL);
    private static final Pattern P_MODEL = Pattern.compile("<modelName>(.*?)</modelName>", Pattern.DOTALL);
    private static final Pattern P_UDN = Pattern.compile("<UDN>(.*?)</UDN>", Pattern.DOTALL);
    private static final Pattern P_SERVICE = Pattern.compile("<service>(.*?)</service>", Pattern.DOTALL);
    private static final Pattern P_STYPE = Pattern.compile("<serviceType>(.*?)</serviceType>", Pattern.DOTALL);
    private static final Pattern P_CURL = Pattern.compile("<controlURL>(.*?)</controlURL>", Pattern.DOTALL);

    private DlnaControl() {
    }

    // ------------------------------------------------------------------ 发现

    public interface DiscoverCallback {
        void onFound(CastDevice device);
    }

    /**
     * SSDP 组播发现局域网里的 DLNA 接收端。阻塞调用，需在子线程执行。
     */
    public static void discover(DiscoverCallback callback) {
        Set<String> locations = new LinkedHashSet<>();
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.setBroadcast(true);
            socket.setSoTimeout(500);
            String[] sts = new String[]{ST_RENDERER, "ssdp:all"};
            for (int round = 0; round < 3; round++) {
                for (String st : sts) {
                    byte[] probe = buildMsearch(st).getBytes("UTF-8");
                    try {
                        socket.send(new DatagramPacket(probe, probe.length,
                                InetAddress.getByName(SSDP_HOST), SSDP_PORT));
                    } catch (Throwable ignored) {
                    }
                }
                long end = System.currentTimeMillis() + 520;
                while (System.currentTimeMillis() < end) {
                    try {
                        DatagramPacket in = new DatagramPacket(new byte[2048], 2048);
                        socket.receive(in);
                        String text = new String(in.getData(), 0, in.getLength(), "UTF-8");
                        String loc = headerValue(text, "location");
                        if (loc != null && loc.length() > 0) locations.add(loc.trim());
                    } catch (Throwable ignored) {
                        // 超时进入下一轮
                    }
                }
            }
        } catch (Throwable th) {
            LOG.e("DlnaControl.discover ssdp: " + th);
        } finally {
            if (socket != null) socket.close();
        }

        // 逐个拉描述文件：只有带 AVTransport 服务的才是能投的接收端（DMS 服务器会在这里被过滤掉）
        if (locations.isEmpty()) return;
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(4, locations.size()));
        for (final String location : locations) {
            pool.execute(() -> {
                try {
                    CastDevice dev = parseDescription(location);
                    if (dev != null) MAIN.post(() -> callback.onFound(dev));
                } catch (Throwable th) {
                    LOG.e("DlnaControl.parse " + location + " : " + th);
                }
            });
        }
        pool.shutdown();
        try {
            pool.awaitTermination(6, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
    }

    private static String buildMsearch(String st) {
        return "M-SEARCH * HTTP/1.1\r\n"
                + "HOST: " + SSDP_HOST + ":" + SSDP_PORT + "\r\n"
                + "MAN: \"ssdp:discover\"\r\n"
                + "MX: 2\r\n"
                + "ST: " + st + "\r\n"
                + "USER-AGENT: Android/ACE-TV\r\n\r\n";
    }

    private static String headerValue(String response, String key) {
        String[] lines = response.split("\r\n");
        for (String line : lines) {
            int idx = line.indexOf(':');
            if (idx <= 0) continue;
            if (line.substring(0, idx).trim().equalsIgnoreCase(key)) {
                return line.substring(idx + 1).trim();
            }
        }
        return null;
    }

    private static CastDevice parseDescription(String location) throws Exception {
        URL u = new URL(location);
        String xml = httpGet(location, null);
        if (xml == null || xml.length() == 0) return null;

        String avt = null;
        String rcs = null;
        Matcher sm = P_SERVICE.matcher(xml);
        while (sm.find()) {
            String block = sm.group(1);
            Matcher tm = P_STYPE.matcher(block);
            if (!tm.find()) continue;
            String stype = tm.group(1).trim();
            Matcher cm = P_CURL.matcher(block);
            if (!cm.find()) continue;
            String curl = resolve(location, cm.group(1).trim());
            if (stype.startsWith(SVC_AVT)) avt = curl;
            else if (stype.startsWith(SVC_RCS)) rcs = curl;
        }
        if (avt == null) return null; // 不是 DMR，投不了

        CastDevice dev = new CastDevice();
        dev.type = CastDevice.TYPE_DLNA;
        dev.via = "dlna";
        dev.ip = u.getHost();
        dev.port = u.getPort() > 0 ? u.getPort() : 80;
        dev.location = location;
        dev.avControlUrl = avt;
        dev.rcControlUrl = rcs;

        Matcher fm = P_FRIENDLY.matcher(xml);
        dev.name = fm.find() ? unescape(fm.group(1).trim()) : dev.ip;
        Matcher mm = P_MODEL.matcher(xml);
        dev.model = mm.find() ? unescape(mm.group(1).trim()) : "";
        Matcher um = P_UDN.matcher(xml);
        dev.udn = um.find() ? um.group(1).trim() : "";
        if (dev.name.length() == 0) dev.name = dev.model.length() > 0 ? dev.model : dev.ip;
        return dev;
    }

    private static String resolve(String base, String path) {
        try {
            if (path.startsWith("http://") || path.startsWith("https://")) return path;
            URL b = new URL(base);
            if (path.startsWith("/")) return b.getProtocol() + "://" + b.getHost()
                    + (b.getPort() > 0 ? ":" + b.getPort() : "") + path;
            String dir = base.substring(0, base.lastIndexOf('/') + 1);
            return dir + path;
        } catch (Throwable th) {
            return path;
        }
    }

    // ------------------------------------------------------------------ 推送

    public static void cast(CastDevice device, String url, String title, String episode,
                            long positionMs, CastSender.ResultCallback callback) {
        new Thread(() -> {
            boolean ok = true;
            String msg = "";
            try {
                device.castTitle = title == null ? "" : title;
                device.castSub = episode == null ? "" : episode;

                // 有的电视不接受在播放态直接换片，先 Stop（失败无所谓）
                try {
                    soap(device.avControlUrl, SVC_AVT, "Stop", "<InstanceID>0</InstanceID>");
                } catch (Throwable ignored) {
                }

                String didl = buildDidl(url, device.castTitle);
                String set = soap(device.avControlUrl, SVC_AVT, "SetAVTransportURI",
                        "<InstanceID>0</InstanceID>"
                                + "<CurrentURI>" + escape(url) + "</CurrentURI>"
                                + "<CurrentURIMetaData>" + escape(didl) + "</CurrentURIMetaData>");
                if (set == null) {
                    ok = false;
                    msg = "电视不接受这个片源地址";
                } else {
                    String play = soap(device.avControlUrl, SVC_AVT, "Play",
                            "<InstanceID>0</InstanceID><Speed>1</Speed>");
                    if (play == null) {
                        ok = false;
                        msg = "电视拒绝起播";
                    } else if (positionMs > 1000) {
                        // 起播后再跳进度，太早发 Seek 有的机型会忽略
                        try {
                            Thread.sleep(1200);
                        } catch (InterruptedException ignored) {
                        }
                        soap(device.avControlUrl, SVC_AVT, "Seek",
                                "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit>"
                                        + "<Target>" + hhmmss(positionMs) + "</Target>");
                    }
                }
            } catch (Throwable th) {
                ok = false;
                msg = th.getMessage() == null ? "连接失败" : th.getMessage();
            }
            final boolean r = ok;
            final String m = msg;
            MAIN.post(() -> callback.onResult(r, m));
        }, "DlnaCast").start();
    }

    public static void control(CastDevice device, String cmd, String value, CastSender.ResultCallback callback) {
        new Thread(() -> {
            boolean ok = true;
            String msg = "";
            try {
                if (CastProtocol.CMD_PAUSE.equals(cmd)) {
                    ok = soap(device.avControlUrl, SVC_AVT, "Pause", "<InstanceID>0</InstanceID>") != null;
                } else if (CastProtocol.CMD_RESUME.equals(cmd)) {
                    ok = soap(device.avControlUrl, SVC_AVT, "Play",
                            "<InstanceID>0</InstanceID><Speed>1</Speed>") != null;
                } else if (CastProtocol.CMD_STOP.equals(cmd)) {
                    ok = soap(device.avControlUrl, SVC_AVT, "Stop", "<InstanceID>0</InstanceID>") != null;
                } else if (CastProtocol.CMD_SEEK.equals(cmd)) {
                    long target = 0;
                    try {
                        target = Long.parseLong(value);
                    } catch (Throwable ignored) {
                    }
                    ok = soap(device.avControlUrl, SVC_AVT, "Seek",
                            "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit>"
                                    + "<Target>" + hhmmss(target) + "</Target>") != null;
                } else {
                    // next / prev：DLNA 没有切集概念，只能整段换片
                    ok = false;
                    msg = "电视自带接收不支持切集";
                }
            } catch (Throwable th) {
                ok = false;
                msg = "指令没送到电视";
            }
            final boolean r = ok;
            final String m = msg;
            MAIN.post(() -> callback.onResult(r, m));
        }, "DlnaCtl").start();
    }

    /**
     * 读一次播放状态，转成和自建协议一致的 JSON，好让上层 UI 不用区分两种设备。
     */
    public static void state(CastDevice device, CastSender.StateCallback callback) {
        new Thread(() -> {
            JSONObject o = null;
            try {
                String info = soap(device.avControlUrl, SVC_AVT, "GetTransportInfo",
                        "<InstanceID>0</InstanceID>");
                String transport = tag(info, "CurrentTransportState");
                String pos = soap(device.avControlUrl, SVC_AVT, "GetPositionInfo",
                        "<InstanceID>0</InstanceID>");
                String rel = tag(pos, "RelTime");
                String dur = tag(pos, "TrackDuration");

                boolean stopped = transport == null
                        || "STOPPED".equalsIgnoreCase(transport)
                        || "NO_MEDIA_PRESENT".equalsIgnoreCase(transport);
                o = new JSONObject();
                o.put("casting", !stopped);
                o.put("playing", "PLAYING".equalsIgnoreCase(transport));
                o.put("pos", parseHhmmss(rel));
                o.put("dur", parseHhmmss(dur));
                o.put("title", device.castTitle == null ? "" : device.castTitle);
                o.put("sub", device.castSub == null ? "" : device.castSub);
            } catch (Throwable th) {
                o = null;
            }
            final JSONObject result = o;
            MAIN.post(() -> callback.onState(result));
        }, "DlnaState").start();
    }

    // ------------------------------------------------------------------ SOAP

    private static String soap(String controlUrl, String serviceType, String action, String inner) {
        String body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\""
                + " s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">"
                + "<s:Body><u:" + action + " xmlns:u=\"" + serviceType + "\">"
                + inner
                + "</u:" + action + "></s:Body></s:Envelope>";
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(controlUrl).openConnection();
            conn.setConnectTimeout(HTTP_TIMEOUT);
            conn.setReadTimeout(HTTP_TIMEOUT);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"");
            conn.setRequestProperty("SOAPACTION", "\"" + serviceType + "#" + action + "\"");
            OutputStream os = conn.getOutputStream();
            os.write(body.getBytes("UTF-8"));
            os.flush();
            os.close();
            int code = conn.getResponseCode();
            String resp = readAll(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            if (code != 200) {
                LOG.e("DlnaControl.soap " + action + " -> " + code + " " + resp);
                return null;
            }
            return resp;
        } catch (Throwable th) {
            LOG.e("DlnaControl.soap " + action + " : " + th);
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String buildDidl(String url, String title) {
        String proto = url.contains(".m3u8")
                ? "http-get:*:application/vnd.apple.mpegurl:*"
                : "http-get:*:video/mp4:*";
        return "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\""
                + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\""
                + " xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">"
                + "<item id=\"0\" parentID=\"-1\" restricted=\"1\">"
                + "<dc:title>" + escape(title) + "</dc:title>"
                + "<upnp:class>object.item.videoItem</upnp:class>"
                + "<res protocolInfo=\"" + proto + "\">" + escape(url) + "</res>"
                + "</item></DIDL-Lite>";
    }

    private static String httpGet(String url, String soapAction) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(HTTP_TIMEOUT);
            conn.setReadTimeout(HTTP_TIMEOUT);
            conn.setRequestMethod("GET");
            if (soapAction != null) conn.setRequestProperty("SOAPACTION", soapAction);
            if (conn.getResponseCode() != 200) return null;
            return readAll(conn.getInputStream());
        } catch (Throwable th) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAll(InputStream in) {
        if (in == null) return "";
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable th) {
            return "";
        }
    }

    private static String tag(String xml, String name) {
        if (xml == null) return null;
        Matcher m = Pattern.compile("<" + name + ">(.*?)</" + name + ">", Pattern.DOTALL).matcher(xml);
        return m.find() ? m.group(1).trim() : null;
    }

    private static String hhmmss(long ms) {
        long total = Math.max(0, ms) / 1000;
        return String.format(Locale.US, "%02d:%02d:%02d", total / 3600, (total % 3600) / 60, total % 60);
    }

    private static long parseHhmmss(String s) {
        if (s == null || s.length() == 0) return 0;
        try {
            String[] p = s.split(":");
            if (p.length == 3) {
                return (Long.parseLong(p[0].trim()) * 3600
                        + Long.parseLong(p[1].trim()) * 60
                        + Math.round(Double.parseDouble(p[2].trim()))) * 1000;
            }
            if (p.length == 2) {
                return (Long.parseLong(p[0].trim()) * 60 + Math.round(Double.parseDouble(p[1].trim()))) * 1000;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    private static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&amp;", "&");
    }

    /** 给手动填 IP 的兜底路径用：按标准 49152 端口试一次设备描述，成功即当 DLNA 设备 */
    public static CastDevice probe(String host) {
        List<String> candidates = new ArrayList<>();
        candidates.add("http://" + host + ":49152/description.xml");
        candidates.add("http://" + host + ":9197/description.xml");
        candidates.add("http://" + host + ":80/description.xml");
        for (String c : candidates) {
            try {
                CastDevice dev = parseDescription(c);
                if (dev != null) return dev;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Throwable th) {
            return s;
        }
    }
}
