package com.github.tvbox.osc.server;

/**
 * @author pj567
 * @date :2021/1/5
 * @description:
 */
public interface DataReceiver {

    /**
     * @param text
     */
    void onTextReceived(String text);

    void onApiReceived(String url);

    void onLiveReceived(String url);

    void onEpgReceived(String url);

    void onProxysReceived(String url);

    void onPushReceived(String url);

    void onMirrorReceived(String id, String sourceKey);

    /**
     * 投屏：手机把已解析好的直链推过来，电视直接起播，不再回源站解析。
     *
     * @param url        可直接播放的地址（http/https，含 m3u8）
     * @param title      片名
     * @param episode    集数名，可为空
     * @param positionMs 起播位置，0 表示从头
     * @param headersJson 播放所需的请求头（Referer/UA 等）JSON，可为空
     */
    void onCastReceived(String url, String title, String episode, long positionMs, String headersJson);

    /**
     * 投屏遥控：pause/resume/stop/seek/next/prev，由接收端播放器执行。
     *
     * @param value seek 时为毫秒位置，其余可为空
     */
    void onCtlReceived(String cmd, String value);
}