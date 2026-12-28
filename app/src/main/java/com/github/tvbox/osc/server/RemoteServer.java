package com.github.tvbox.osc.server;

import static com.github.tvbox.osc.util.RegexUtils.getPattern;
import android.annotation.SuppressLint;
import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Environment;
import android.util.Base64;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.base.App;
import com.github.tvbox.osc.cast.CastIdentity;
import com.github.tvbox.osc.cast.CastProtocol;
import com.github.tvbox.osc.cast.CastStateHolder;
import com.github.tvbox.osc.cast.CastUdpResponder;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.event.ServerEvent;
import com.github.tvbox.osc.util.FileUtils;
import com.github.tvbox.osc.util.OkGoHelper;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.github.tvbox.osc.util.Proxy;
import org.greenrobot.eventbus.EventBus;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import com.github.tvbox.osc.util.LOG;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Comparator;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import fi.iki.elonen.NanoHTTPD;

/**
 * @author pj567
 * @date :2021/1/5
 * @description:
 */
public class RemoteServer extends NanoHTTPD {
    private Context mContext;
    public static int serverPort = 9978;
    private boolean isStarted = false;
    private DataReceiver mDataReceiver;
    private ArrayList < RequestProcess > getRequestList = new ArrayList < > ();
    private ArrayList < RequestProcess > postRequestList = new ArrayList < > ();
    private static final String PATTERN_ETH_STR = "^eth\\d+$";
    private static final Pattern ETH_PATTERN = Pattern.compile(PATTERN_ETH_STR);
    public static String m3u8Content;
    private static final int MAX_M3U8_ENTRIES = 16;
    private static final java.util.LinkedHashMap<String, String> M3U8_STORE =
            new java.util.LinkedHashMap<String, String>(MAX_M3U8_ENTRIES, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > MAX_M3U8_ENTRIES;
                }
            };
    private static long m3u8Seq = 0;
    public static String vodName;
    public static String artist;

    /** 存入去广告后的 M3U8 并返回唯一 token，消除并发切换时的内容串台。 */
    public static String putM3u8Content(String content) {
        m3u8Content = content;
        if (content == null) return null;
        synchronized (M3U8_STORE) {
            String token = "m" + (++m3u8Seq);
            M3U8_STORE.put(token, content);
            return token;
        }
    }

    public static String getM3u8Content(String token) {
        if (token != null && !token.isEmpty()) {
            synchronized (M3U8_STORE) {
                String found = M3U8_STORE.get(token);
                if (found != null) return found;
            }
        }
        return m3u8Content;
    }

    public RemoteServer(int port, Context context) {
        // 监听全部网卡以支持同局域网手机扫码推送配置；入口 serve() 通过 isPrivateClient() 严格限制仅放行私有网段与回环
        super(port);
        mContext = context;
        addGetRequestProcess();
        addPostRequestProcess();
    }

    private void addGetRequestProcess() {
        getRequestList.add(new RawRequestProcess(this.mContext, "/", R.raw.index, NanoHTTPD.MIME_HTML));
        getRequestList.add(new RawRequestProcess(this.mContext, "/index.html", R.raw.index, NanoHTTPD.MIME_HTML));
        getRequestList.add(new RawRequestProcess(this.mContext, "/style.css", R.raw.style, "text/css"));
        getRequestList.add(new RawRequestProcess(this.mContext, "/ui.css", R.raw.ui, "text/css"));
        getRequestList.add(new RawRequestProcess(this.mContext, "/jquery.js", R.raw.jquery, "application/x-javascript"));
        getRequestList.add(new RawRequestProcess(this.mContext, "/script.js", R.raw.script, "application/x-javascript"));
        getRequestList.add(new RawRequestProcess(this.mContext, "/favicon.ico", R.drawable.app_icon, "image/x-icon"));
    }

    private void addPostRequestProcess() {
        postRequestList.add(new InputRequestProcess(this));
    }

    @Override
    public void start(int timeout, boolean daemon) throws IOException {
        isStarted = true;
        super.start(timeout, daemon);
        EventBus.getDefault().post(new ServerEvent(ServerEvent.SERVER_SUCCESS));
    }

    @Override
    public void stop() {
        super.stop();
        isStarted = false;
    }

    /** 仅放行回环与 RFC1918 私有网段，以及链路本地地址（部分盒子走 169.254.x.x） */
    private boolean isPrivateClient(IHTTPSession session) {
        try {
            String remote = session.getRemoteIpAddress();
            if (remote == null || remote.isEmpty()) return false;
            InetAddress addr = InetAddress.getByName(remote);
            return addr.isLoopbackAddress()
                    || addr.isSiteLocalAddress()
                    || addr.isLinkLocalAddress()
                    || addr.isAnyLocalAddress();
        } catch (Throwable th) {
            // 解析不出来就当作不可信
            return false;
        }
    }

    /**
     * 确保拼接出的路径没有逃出根目录。
     *
     * <p>zip 条目名与 URL 片段都可能含 {@code ../}，直接字符串拼接会让调用方
     * 写到应用私有目录甚至覆盖自身文件。
     */
    static File resolveWithin(File root, String relative) throws IOException {
        if (relative == null) {
            throw new IOException("null relative path");
        }
        if (relative.indexOf('\0') >= 0 || relative.indexOf('\\') >= 0) {
            throw new IOException("illegal path characters: " + relative);
        }
        File target = new File(root, relative);
        String rootPath = root.getCanonicalPath();
        String targetPath = target.getCanonicalPath();
        if (!targetPath.equals(rootPath) && !targetPath.startsWith(rootPath + File.separator)) {
            throw new IOException("path escapes root: " + relative);
        }
        return target;
    }

    /** 校验单个文件名/目录名：不允许空、`.`、`..`、路径分隔符或空字节。 */
    static boolean isSafeFileName(String name) {
        if (name == null) return false;
        String trimmed = name.trim();
        if (trimmed.isEmpty() || ".".equals(trimmed) || "..".equals(trimmed)) return false;
        if (trimmed.indexOf('/') >= 0 || trimmed.indexOf('\\') >= 0 || trimmed.indexOf('\0') >= 0) {
            return false;
        }
        return !trimmed.contains("..");
    }

    /** 解析根目录或其内部子路径（允许 relative 为空，对应根目录本身）。 */
    static File resolveSubPath(File root, String relative) throws IOException {
        String normalized = (relative == null) ? "" : relative.trim();
        if (normalized.indexOf('\0') >= 0 || normalized.indexOf('\\') >= 0) {
            throw new IOException("illegal path characters: " + relative);
        }
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        return resolveWithin(root, normalized);
    }

    /** 在根目录内解析子目录 + 单个文件名，双重校验目录与文件名均不越界。 */
    static File resolveChildFile(File root, String relativeDir, String name) throws IOException {
        if (!isSafeFileName(name)) {
            throw new IllegalArgumentException("invalid file name: " + name);
        }
        File dir = resolveSubPath(root, relativeDir);
        File target = resolveWithin(dir, name.trim());
        String rootPath = root.getCanonicalPath();
        String targetPath = target.getCanonicalPath();
        if (!targetPath.startsWith(rootPath + File.separator)) {
            throw new IOException("path escapes root: " + name);
        }
        return target;
    }

    /** 解析待删除路径：必须严格位于 root 下，严禁删除根目录本身。 */
    static File resolveDeletablePath(File root, String relative) throws IOException {
        if (relative == null || relative.trim().isEmpty()) {
            throw new IllegalArgumentException("empty delete path");
        }
        File target = resolveSubPath(root, relative);
        String rootPath = root.getCanonicalPath();
        String targetPath = target.getCanonicalPath();
        if (targetPath.equals(rootPath) || !targetPath.startsWith(rootPath + File.separator)) {
            throw new SecurityException("cannot delete root directory");
        }
        return target;
    }

    private Response getProxy(Object[] rs){
        try {
            if (rs[0] instanceof NanoHTTPD.Response) return (NanoHTTPD.Response) rs[0];
            int code = (int) rs[0];
            String mime = (String) rs[1];
            InputStream stream = rs[2] != null ? (InputStream) rs[2] : null;
            Response response = NanoHTTPD.newChunkedResponse(
                    Response.Status.lookup(code),
                    mime,
                    stream
            );
            // 添加头部信息
            if (rs.length >= 4 && rs[3] instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, String> mapHeader = (Map<String, String>) rs[3];
                if(!mapHeader.isEmpty()){
                    for (String key : mapHeader.keySet()) {
                        response.addHeader(key, mapHeader.get(key));
                    }
                }
            }
            return response;
        } catch (Throwable th) {
            return NanoHTTPD.newFixedLengthResponse(Response.Status.INTERNAL_ERROR, NanoHTTPD.MIME_PLAINTEXT, "500");
        }
    }
    @Override
    public Response serve(IHTTPSession session) {
        // 该服务监听全部网卡且无鉴权，能读写外部存储。它的用途是局域网内的
        // 手机推送，因此不能绑回环——那会直接废掉这个功能。改为只接受来自
        // 私有网段的请求：局域网推送照常，设备拿到公网地址时不再对外可达。
        if (!isPrivateClient(session)) {
            return NanoHTTPD.newFixedLengthResponse(Response.Status.FORBIDDEN,
                    NanoHTTPD.MIME_PLAINTEXT, "forbidden");
        }
        EventBus.getDefault().post(new ServerEvent(ServerEvent.SERVER_CONNECTION));
        if (!session.getUri().isEmpty()) {
            String fileName = session.getUri().trim();
            if (fileName.indexOf('?') >= 0) {
                fileName = fileName.substring(0, fileName.indexOf('?'));
            }
            if (session.getMethod() == Method.GET) {
                for (RequestProcess process: getRequestList) {
                    if (process.isRequest(session, fileName)) {
                        return process.doResponse(session, fileName, session.getParms(), null);
                    }
                }
                if (fileName.equals(CastProtocol.PATH_HELLO)) {
                    // 投屏发现的能力确认：手机扫网段时靠它判断这台是不是 ACE TV
                    org.json.JSONObject hello = new org.json.JSONObject();
                    try {
                        hello.put("app", "ACE TV");
                        hello.put("name", CastUdpResponder.deviceName());
                        hello.put("model", android.os.Build.MODEL == null ? "" : android.os.Build.MODEL);
                        hello.put("port", serverPort);
                        hello.put("api", 1);
                        hello.put("casting", CastStateHolder.isCasting());
                        hello.put("id", CastIdentity.localId());
                    } catch (JSONException e) {
                        e.printStackTrace();
                    }
                    return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK,
                            "application/json; charset=utf-8", hello.toString());
                }
                if (fileName.equals(CastProtocol.PATH_STATE)) {
                    // 手机端轮询播放进度，用来画遥控面板
                    return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK,
                            "application/json; charset=utf-8", CastStateHolder.toJson());
                }
                if (fileName.equals("/media")) {
                    JSONObject jsonObject = new JSONObject();
                    try {
                        jsonObject.put("title", vodName);
                        jsonObject.put("artist", artist);
                    } catch (JSONException e) {
                        e.printStackTrace();
                    }
                    return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, NanoHTTPD.MIME_PLAINTEXT, jsonObject.toString());
                }
                if (fileName.equals("/proxy")) {
                    Map < String, String > params = session.getParms();
                    params.putAll(session.getHeaders());
                    params.put("request-headers", new Gson().toJson(session.getHeaders()));
                    if (params.containsKey("do")) {
                        Object[] rs = ApiConfig.get().proxyLocal(params);
                        return getProxy(rs);
                    }
                    if (params.containsKey("go")) {
                        Object[] rs = Proxy.proxy(params);
                        return getProxy(rs);
                    }
                } else if (fileName.startsWith("/file/")) {
                    try {
                        String f = fileName.substring(6);
                        String root = Environment.getExternalStorageDirectory().getAbsolutePath();
                        // URL 片段可能含 ../，原实现直接拼接可读取外部存储之外的文件
                        File localFile = resolveWithin(new File(root), f);
                        String file = localFile.getAbsolutePath();
                        if (localFile.exists()) {
                            if (localFile.isFile()) {
                                return NanoHTTPD.newChunkedResponse(NanoHTTPD.Response.Status.OK, "application/octet-stream", new FileInputStream(localFile));
                            } else {
                                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, NanoHTTPD.MIME_PLAINTEXT, fileList(root, f));
                            }
                        } else {
                            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, NanoHTTPD.MIME_PLAINTEXT, "File " + file + " not found!");
                        }
                    } catch (Throwable th) {
                        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, NanoHTTPD.MIME_PLAINTEXT, th.getMessage());
                    }
                } else if (fileName.equals("/dns-query")) {
                    String name = session.getParms().get("name");
                    byte[] rs = null;
                    try {
                        rs = OkGoHelper.dnsOverHttps.lookupHttpsForwardSync(name);
                    } catch (Throwable th) {
                        rs = new byte[0];
                    }
                    return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/dns-message", new ByteArrayInputStream(rs), rs.length);
                } else if (fileName.equals("/m3u8")) {
                    String token = session.getParms() == null ? null : session.getParms().get("id");
                    String body = getM3u8Content(token);
                    if (body == null) {
                        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NOT_FOUND, NanoHTTPD.MIME_PLAINTEXT, "");
                    }
                    return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/vnd.apple.mpegurl", body);
                } else if (fileName.startsWith("/dash/")) {
                    String dashData = App.getInstance().getDashData();
                    try {
                        String data = new String(Base64.decode(dashData, Base64.DEFAULT | Base64.NO_WRAP), "UTF-8");
                        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/dash+xml", data);
                    } catch (Throwable th) {
                        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, NanoHTTPD.MIME_PLAINTEXT, dashData);
                    }
                }
            } else if (session.getMethod() == Method.POST) {
                Map < String, String > files = new HashMap < String, String > ();
                try {
                    if (session.getHeaders().containsKey("content-type")) {
                        String hd = session.getHeaders().get("content-type");
                        if (hd != null) {
                            // cuke: 修正中文乱码问题
                            if (hd.toLowerCase().contains("multipart/form-data") && !hd.toLowerCase().contains("charset=")) {
                                Matcher matcher = getPattern("[ |\t]*(boundary[ |\t]*=[ |\t]*['|\"]?[^\"^'^;^,]*['|\"]?)", Pattern.CASE_INSENSITIVE).matcher(hd);
                                String boundary = matcher.find() ? matcher.group(1) : null;
                                if (boundary != null) {
                                    session.getHeaders().put("content-type", "multipart/form-data; charset=utf-8; " + boundary);
                                }
                            }
                        }
                    }
                    session.parseBody(files);
                } catch (IOException IOExc) {
                    return createPlainTextResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "SERVER INTERNAL ERROR: IOException: " + IOExc.getMessage());
                } catch (NanoHTTPD.ResponseException rex) {
                    return createPlainTextResponse(rex.getStatus(), rex.getMessage());
                }
                for (RequestProcess process: postRequestList) {
                    if (process.isRequest(session, fileName)) {
                        return process.doResponse(session, fileName, session.getParms(), files);
                    }
                }
                try {
                    Map < String, String > params = session.getParms();
                    File rootDir = Environment.getExternalStorageDirectory();
                    if (fileName.equals("/upload")) {
                        String path = params.get("path");
                        try {
                            File destDir = resolveSubPath(rootDir, path);
                            for (String k : files.keySet()) {
                                if (k.startsWith("files-")) {
                                    String fn = params.get(k);
                                    String tmpFile = files.get(k);
                                    if (tmpFile == null) continue;
                                    File tmp = new File(tmpFile);
                                    File file = resolveChildFile(rootDir, path, fn);
                                    if (file.exists()) file.delete();
                                    if (tmp.exists()) {
                                        if (fn.trim().toLowerCase().endsWith(".zip")) {
                                            unzip(tmp, destDir.getCanonicalPath());
                                        } else {
                                            File parent = file.getParentFile();
                                            if (parent != null && !parent.exists()) parent.mkdirs();
                                            FileUtils.copyFile(tmp, file);
                                        }
                                    }
                                }
                            }
                            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, NanoHTTPD.MIME_PLAINTEXT, "OK");
                        } finally {
                            for (String k : files.keySet()) {
                                if (k.startsWith("files-")) {
                                    String tmpPath = files.get(k);
                                    if (tmpPath != null) {
                                        File tmp = new File(tmpPath);
                                        if (tmp.exists()) tmp.delete();
                                    }
                                }
                            }
                        }
                    } else if (fileName.equals("/newFolder")) {
                        String path = params.get("path");
                        String name = params.get("name");
                        File file = resolveChildFile(rootDir, path, name);
                        if (!file.exists()) {
                            file.mkdirs();
                            File flag = new File(file, ".tvbox_folder");
                            if (!flag.exists()) flag.createNewFile();
                        }
                        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, NanoHTTPD.MIME_PLAINTEXT, "OK");
                    } else if (fileName.equals("/delFolder")) {
                        String path = params.get("path");
                        File file = resolveDeletablePath(rootDir, path);
                        if (file.exists()) {
                            FileUtils.recursiveDelete(file);
                        }
                        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, NanoHTTPD.MIME_PLAINTEXT, "OK");
                    } else if (fileName.equals("/delFile")) {
                        String path = params.get("path");
                        File file = resolveDeletablePath(rootDir, path);
                        if (file.exists() && file.isFile()) {
                            file.delete();
                        }
                        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, NanoHTTPD.MIME_PLAINTEXT, "OK");
                    }
                } catch (Throwable th) {
                    return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, NanoHTTPD.MIME_PLAINTEXT, "OK");
                }
            }
        }
        //default page: index.html
        return getRequestList.get(0).doResponse(session, "", null, null);
    }

    public void setDataReceiver(DataReceiver receiver) {
        mDataReceiver = receiver;
    }

    public DataReceiver getDataReceiver() {
        return mDataReceiver;
    }

    public boolean isStarting() {
        return isStarted;
    }

    public String getServerAddress() {
        String ipAddress = getLocalIPAddress(mContext);
        return "http://" + ipAddress + ":" + RemoteServer.serverPort + "/";
    }

    public String getLoadAddress() {
        return "http://127.0.0.1:" + RemoteServer.serverPort + "/";
    }

    public static Response createPlainTextResponse(Response.IStatus status, String text) {
        return newFixedLengthResponse(status, NanoHTTPD.MIME_PLAINTEXT, text);
    }

    public static Response createJSONResponse(Response.IStatus status, String text) {
        return newFixedLengthResponse(status, "application/json", text);
    }

    @SuppressLint("DefaultLocale")
    public static String getLocalIPAddress(Context context) {
        // 先枚举网卡：不依赖定位权限（Android 13+ getConnectionInfo 会退化），
        // 也能避开蜂窝/VPN 地址，避免扫描网段算错导致「一台设备都发现不了」。
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            String fallback = null;
            while (nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getDisplayName() == null ? "" : ni.getDisplayName();
                for (Enumeration<InetAddress> addrs = ni.getInetAddresses(); addrs.hasMoreElements(); ) {
                    InetAddress a = addrs.nextElement();
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
                    if (!a.isSiteLocalAddress()) continue;
                    String ip = a.getHostAddress();
                    if ("wlan0".equals(name) || ETH_PATTERN.matcher(name).matches()) return ip;
                    if (fallback == null) fallback = ip;
                }
            }
            if (fallback != null) return fallback;
        } catch (Throwable ignored) {
        }
        try {
            WifiManager wifiManager = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
            int ipAddress = wifiManager.getConnectionInfo().getIpAddress();
            if (ipAddress != 0) {
                return String.format("%d.%d.%d.%d", (ipAddress & 0xff), (ipAddress >> 8 & 0xff), (ipAddress >> 16 & 0xff), (ipAddress >> 24 & 0xff));
            }
        } catch (Throwable ignored) {
        }
        return "0.0.0.0";
    }

    String fileTime(long time, String fmt) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(time);
        Date date = calendar.getTime();
        SimpleDateFormat sdf = new SimpleDateFormat(fmt);
        return sdf.format(date);
    }

    String fileList(String root, String path) {
        File file = new File(root + "/" + path);
        File[] list = file.listFiles();
        JsonObject info = new JsonObject();
        info.addProperty("remote", getServerAddress().replace("http://", "clan://"));
        info.addProperty("del", 0);
        if (path.isEmpty()) {
            info.addProperty("parent", ".");
        } else {
            info.addProperty("parent", file.getParentFile().getAbsolutePath().replace(root + "/", "").replace(root, ""));
        }
        if (list == null || list.length == 0) {
            info.add("files", new JsonArray());
            return info.toString();
        }
        Arrays.sort(list, new Comparator<File>() {
            @Override
            public int compare(File o1, File o2) {
                if (o1.isDirectory() && o2.isFile()) return -1;
                return o1.isFile() && o2.isDirectory() ? 1 : o1.getName().compareTo(o2.getName());
            }
        });
        JsonArray result = new JsonArray();
        for (File f: list) {
            if (f.getName().startsWith(".")) {
                if (f.getName().equals(".tvbox_folder")) {
                    info.addProperty("del", 1);
                }
                continue;
            }
            JsonObject fileObj = new JsonObject();
            fileObj.addProperty("name", f.getName());
            fileObj.addProperty("path", f.getAbsolutePath().replace(root + "/", ""));
            fileObj.addProperty("time", fileTime(f.lastModified(), "yyyy/MM/dd aHH:mm:ss"));
            fileObj.addProperty("dir", f.isDirectory() ? 1 : 0);
            result.add(fileObj);
        }
        info.add("files", result);
        return info.toString();
    }

    void unzip(File zipFilePath, String destDirectory) throws Throwable {
        File destDir = new File(destDirectory);
        if (!destDir.exists()) {
            destDir.mkdirs();
        }
        ZipFile zip = new ZipFile(zipFilePath);
        Enumeration < ZipEntry > iter = (Enumeration < ZipEntry > ) zip.entries();
        while (iter.hasMoreElements()) {
            ZipEntry entry = iter.nextElement();
            InputStream is = zip.getInputStream(entry);
            // zip 条目名可能含 ../，直接拼接会让上传方写到目标目录之外
            File target;
            try {
                target = resolveWithin(destDir, entry.getName());
            } catch (IOException e) {
                LOG.e("Skip zip entry escaping destination: " + entry.getName());
                continue;
            }
            if (target.getCanonicalPath().equals(destDir.getCanonicalPath())) {
                LOG.e("Skip zip entry targeting destination root: " + entry.getName());
                continue;
            }
            if (!entry.isDirectory()) {
                File parent = target.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                extractFile(is, target.getAbsolutePath());
            } else {
                if (!target.exists()) target.mkdirs();
                File flag = new File(target, ".tvbox_folder");
                if (!flag.exists()) flag.createNewFile();
            }
        }
    }

    void extractFile(InputStream inputStream, String destFilePath) throws Throwable {
        File dst = new File(destFilePath);
        if (dst.exists()) dst.delete();
        BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(destFilePath));
        byte[] bytesIn = new byte[2048];
        int len = inputStream.read(bytesIn);
        while (len > 0) {
            bos.write(bytesIn, 0, len);
            len = inputStream.read(bytesIn);
        }
        bos.close();
    }

}
