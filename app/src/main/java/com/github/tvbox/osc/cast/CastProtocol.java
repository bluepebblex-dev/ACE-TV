package com.github.tvbox.osc.cast;

/**
 * 投屏协议常量。
 *
 * <p>设计目标：手机与电视都是本 App，协议自建、无需第三方 SDK、无启动广告。
 *
 * <pre>
 * 发现（UDP）
 *   手机 -> 255.255.255.255:9979   "ACE_TV_DISCOVER_V1"
 *   电视 -> 手机源端口              "ACE_TV_HERE_V1 {json}"
 *
 * 能力确认（HTTP）
 *   GET  /cast/hello             {"app":"ACE TV","name":"客厅","model":"...","port":9978}
 *   GET  /cast/state             {"casting":true,"playing":true,"pos":12345,"dur":600000,"title":"..."}
 *
 * 推送（HTTP POST /action）
 *   do=cast   url, title, sub, position, sourceKey, id, headers(可选，JSON)
 *   do=ctl    cmd=pause|resume|stop|seek|next|prev|volume, value
 * </pre>
 */
public final class CastProtocol {

    /** UDP 发现端口，与 HTTP 的 9978 相邻便于记忆 */
    public static final int DISCOVERY_PORT = 9979;
    /** 端口被占用时向上试探的上限 */
    public static final int DISCOVERY_PORT_MAX = 9989;

    public static final String DISCOVERY_PROBE = "ACE_TV_DISCOVER_V1";
    public static final String DISCOVERY_REPLY_PREFIX = "ACE_TV_HERE_V1 ";

    public static final String PATH_HELLO = "/cast/hello";
    public static final String PATH_STATE = "/cast/state";
    public static final String PATH_ACTION = "/action";

    public static final String DO_CAST = "cast";
    public static final String DO_CTL = "ctl";

    public static final String CMD_PAUSE = "pause";
    public static final String CMD_RESUME = "resume";
    public static final String CMD_STOP = "stop";
    public static final String CMD_SEEK = "seek";
    public static final String CMD_NEXT = "next";
    public static final String CMD_PREV = "prev";
    public static final String CMD_VOLUME = "volume";

    /** 播放器里用来标记「这条是投屏直链，不需要走源站解析」的 playFlag */
    public static final String FLAG_CAST = "cast";

    private CastProtocol() {
    }
}
