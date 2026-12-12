package com.github.tvbox.osc.server;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import com.github.tvbox.osc.bean.VodInfo;
import com.github.tvbox.osc.cast.CastControlEvent;
import com.github.tvbox.osc.cast.CastProtocol;
import com.github.tvbox.osc.cast.CastStateHolder;
import com.github.tvbox.osc.cast.CastUdpResponder;
import com.github.tvbox.osc.event.RefreshEvent;
import com.github.tvbox.osc.receiver.DetailReceiver;
import com.github.tvbox.osc.receiver.SearchReceiver;
import com.github.tvbox.osc.ui.activity.PlayActivity;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.LOG;
import com.orhanobut.hawk.Hawk;

import org.greenrobot.eventbus.EventBus;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/**
 * @author pj567
 * @date :2021/1/4
 * @description:
 */
public class ControlManager {
    private static ControlManager instance;
    private RemoteServer mServer = null;
    private CastUdpResponder mUdpResponder = null;
    public static Context mContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private ControlManager() {

    }

    public static ControlManager get() {
        if (instance == null) {
            synchronized (ControlManager.class) {
                if (instance == null) {
                    instance = new ControlManager();
                }
            }
        }
        return instance;
    }

    public static void init(Context context) {
        mContext = context;
    }

    public String getAddress(boolean local) {
        return local ? mServer.getLoadAddress() : mServer.getServerAddress();
    }

    public void startServer() {
        if (mServer != null) {
            return;
        }
        do {
            mServer = new RemoteServer(RemoteServer.serverPort, mContext);
            mServer.setDataReceiver(new DataReceiver() {
                @Override
                public void onTextReceived(String text) {
                    if (!TextUtils.isEmpty(text)) {
                        Intent intent = new Intent();
                        Bundle bundle = new Bundle();
                        bundle.putString("title", text);
                        intent.setAction(SearchReceiver.action);
                        intent.setPackage(mContext.getPackageName());
                        intent.setComponent(new ComponentName(mContext, SearchReceiver.class));
                        intent.putExtras(bundle);
                        mContext.sendBroadcast(intent);
                    }
                }

                @Override
                public void onApiReceived(String url) {
                    EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_API_URL_CHANGE, url));
                }

                @Override
                public void onLiveReceived(String url) {
                    EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_LIVE_URL_CHANGE, url));
                }

                @Override
                public void onEpgReceived(String url) {
                    EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_EPG_URL_CHANGE, url));
                }

                @Override
                public void onProxysReceived(String url) {
                    EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_PROXYS_CHANGE, url));
                }

                @Override
                public void onPushReceived(String url) {
                    EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_PUSH_URL, url));
                }

                @Override
                public void onMirrorReceived(String id, String sourceKey) {
                    if (!TextUtils.isEmpty(id) && !TextUtils.isEmpty(sourceKey)) {
                        Intent intent = new Intent();
                        Bundle bundle = new Bundle();
                        bundle.putString("id", id);
                        bundle.putString("sourceKey", sourceKey);
                        intent.setAction(DetailReceiver.action);
                        intent.setPackage(mContext.getPackageName());
                        intent.setComponent(new ComponentName(mContext, DetailReceiver.class));
                        intent.putExtras(bundle);
                        mContext.sendBroadcast(intent);
                    }
                }

                @Override
                public void onCastReceived(String url, String title, String episode, long positionMs, String headersJson) {
                    launchCastPlayback(url, title, episode, positionMs, headersJson);
                }

                @Override
                public void onCtlReceived(String cmd, String value) {
                    EventBus.getDefault().post(new CastControlEvent(cmd, value));
                }
            });
            try {
                mServer.start();
                IjkMediaPlayer.setDotPort(Hawk.get(HawkConfig.DOH_URL, 0) > 0, RemoteServer.serverPort);
                break;
            } catch (IOException ex) {
                RemoteServer.serverPort++;
                mServer.stop();
            }
        } while (RemoteServer.serverPort < 9999);

        // 投屏发现应答器：手机靠它自动找到这台设备
        startUdpResponder();
    }

    private void startUdpResponder() {
        if (mUdpResponder != null && mUdpResponder.isRunning()) return;
        mUdpResponder = new CastUdpResponder(RemoteServer.serverPort);
        mUdpResponder.start();
    }

    /**
     * 手机投屏：构造一个只有单集直链的 VodInfo，交给播放页直接起播。
     *
     * <p>不走源站解析，所以手机上解析到什么，电视就播什么——这才是「投屏」而不是
     * 「把片名推过去让对方重查」。
     */
    private void launchCastPlayback(String url, String title, String episode, long positionMs, String headersJson) {
        try {
            VodInfo info = new VodInfo();
            info.id = "cast-" + System.currentTimeMillis();
            info.name = TextUtils.isEmpty(title) ? "手机投屏" : title;
            info.playFlag = CastProtocol.FLAG_CAST;
            info.playIndex = 0;
            info.playGroup = 0;
            info.playGroupCount = 1;
            info.playNote = episode == null ? "" : episode;
            info.sourceKey = CastProtocol.FLAG_CAST;
            info.playerCfg = "";

            String seriesName = TextUtils.isEmpty(episode) ? info.name : episode;
            List<VodInfo.VodSeries> series = new ArrayList<>();
            series.add(new VodInfo.VodSeries(seriesName, url));
            info.seriesMap = new LinkedHashMap<>();
            info.seriesMap.put(CastProtocol.FLAG_CAST, series);
            info.seriesFlags = new ArrayList<>();
            info.seriesFlags.add(new VodInfo.VodSeriesFlag(CastProtocol.FLAG_CAST));

            CastStateHolder.setTitle(info.name, seriesName);
            CastStateHolder.setCasting(true);

            final Intent intent = new Intent();
            intent.setComponent(new ComponentName(mContext, PlayActivity.class));
            intent.putExtra("VodInfo", info);
            intent.putExtra("sourceKey", CastProtocol.FLAG_CAST);
            intent.putExtra("castPosition", Math.max(0, positionMs));
            if (!TextUtils.isEmpty(headersJson)) intent.putExtra("castHeaders", headersJson);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

            // 已有投屏在播时，先让旧播放页关掉，再开新的，避免两个播放器同时出声
            if (CastStateHolder.isCasting()) {
                EventBus.getDefault().post(new CastControlEvent(CastProtocol.CMD_STOP, ""));
                mainHandler.postDelayed(() -> {
                    try {
                        mContext.startActivity(intent);
                    } catch (Throwable th) {
                        LOG.e("launchCastPlayback: " + th);
                    }
                }, 400);
            } else {
                mContext.startActivity(intent);
            }
        } catch (Throwable th) {
            LOG.e("launchCastPlayback: " + th);
        }
    }

    public void stopServer() {
        if (mServer != null && mServer.isStarting()) {
            mServer.stop();
        }
        if (mUdpResponder != null) {
            mUdpResponder.stop();
            mUdpResponder = null;
        }
    }
}
