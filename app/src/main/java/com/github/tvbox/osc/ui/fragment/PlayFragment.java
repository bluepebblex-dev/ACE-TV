package com.github.tvbox.osc.ui.fragment;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Message;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;
import androidx.media3.common.Player;
import androidx.media3.common.text.Cue;
import androidx.recyclerview.widget.DiffUtil;

import com.github.catvod.crawler.Spider;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.base.App;
import com.github.tvbox.osc.base.BaseLazyFragment;
import com.github.tvbox.osc.bean.AbsXml;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.ParseBean;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.bean.SubtitleBean;
import com.github.tvbox.osc.bean.VodInfo;
import com.github.tvbox.osc.cast.CastDevice;
import com.github.tvbox.osc.cast.CastControlEvent;
import com.github.tvbox.osc.cast.CastProtocol;
import com.github.tvbox.osc.cast.CastStateHolder;
import com.github.tvbox.osc.cache.CacheManager;
import com.github.tvbox.osc.cache.RoomDataManger;
import com.github.tvbox.osc.event.RefreshEvent;
import com.github.tvbox.osc.player.EXOmPlayer;
import com.github.tvbox.osc.player.IjkmPlayer;
import com.github.tvbox.osc.player.MyVideoView;
import xyz.doikki.videoplayer.player.AndroidMediaPlayer;
import com.github.tvbox.osc.player.TrackInfo;
import com.github.tvbox.osc.player.TrackInfoBean;
import com.github.tvbox.osc.player.controller.VodController;
import com.github.tvbox.osc.player.danmu.Parser;
import com.github.tvbox.osc.player.thirdparty.Kodi;
import com.github.tvbox.osc.player.thirdparty.MXPlayer;
import com.github.tvbox.osc.player.thirdparty.ReexPlayer;
import com.github.tvbox.osc.server.ControlManager;
import com.github.tvbox.osc.server.RemoteServer;
import com.github.tvbox.osc.subtitle.model.Subtitle;
import com.github.tvbox.osc.ui.activity.DetailActivity;
import com.github.tvbox.osc.ui.adapter.SelectDialogAdapter;
import com.github.tvbox.osc.ui.dialog.CastDialog;
import com.github.tvbox.osc.ui.dialog.DanmuSettingDialog;
import com.github.tvbox.osc.ui.dialog.MediaSettingDialog;
import com.github.tvbox.osc.ui.dialog.SearchSubtitleDialog;
import com.github.tvbox.osc.ui.dialog.SelectDialog;
import com.github.tvbox.osc.ui.dialog.SubtitleDialog;
import com.github.tvbox.osc.util.AdBlocker;
import com.github.tvbox.osc.util.DefaultConfig;
import com.github.tvbox.osc.util.FileUtils;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.HawkUtils;
import com.github.tvbox.osc.util.LOG;
import com.github.tvbox.osc.util.M3U8;
import com.github.tvbox.osc.util.MD5;
import com.github.tvbox.osc.util.parser.SuperParse;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.github.tvbox.osc.util.PlaybackCompatProfile;
import com.github.tvbox.osc.util.PlayerHelper;
import com.github.tvbox.osc.util.LineOrder;
import com.github.tvbox.osc.util.PlaybackCandidates;
import com.github.tvbox.osc.util.SiteQualityStore;
import com.github.tvbox.osc.util.EpisodeMatcher;
import com.github.tvbox.osc.util.SourceRanker;
import com.github.tvbox.osc.util.StringUtils;
import com.github.tvbox.osc.util.SubtitleHelper;
import com.github.tvbox.osc.util.VideoParseRuler;
import com.github.tvbox.osc.util.XWalkUtils;
import com.github.tvbox.osc.util.thunder.Jianpian;
import com.github.tvbox.osc.util.thunder.Thunder;
import com.github.tvbox.osc.viewmodel.SourceViewModel;
import com.lzy.okgo.OkGo;
import com.lzy.okgo.callback.AbsCallback;
import com.lzy.okgo.model.HttpHeaders;
import com.lzy.okgo.model.Response;
import com.obsez.android.lib.filechooser.ChooserDialog;
import com.orhanobut.hawk.Hawk;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;
import org.jetbrains.annotations.NotNull;
import org.json.JSONException;
import org.json.JSONObject;
import org.xwalk.core.XWalkJavascriptResult;
import org.xwalk.core.XWalkResourceClient;
import org.xwalk.core.XWalkSettings;
import org.xwalk.core.XWalkUIClient;
import org.xwalk.core.XWalkView;
import org.xwalk.core.XWalkWebResourceRequest;
import org.xwalk.core.XWalkWebResourceResponse;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import master.flame.danmaku.danmaku.model.BaseDanmaku;
import master.flame.danmaku.danmaku.model.IDisplayer;
import master.flame.danmaku.danmaku.model.android.DanmakuContext;
import master.flame.danmaku.ui.widget.DanmakuView;
import me.jessyan.autosize.AutoSize;
import tv.danmaku.ijk.media.player.IMediaPlayer;
import tv.danmaku.ijk.media.player.IjkTimedText;
import xyz.doikki.videoplayer.player.AbstractPlayer;
import xyz.doikki.videoplayer.player.ProgressManager;
import xyz.doikki.videoplayer.player.VideoView;

/**
 * 点播播放器（UI 重构阶段 D：PlayActivity 与 PlayFragment 合并为这一份实现）。
 * 两种宿主：
 * 1. DetailActivity 的小窗预览 / 页内全屏：宿主稍后调用 {@link #setData(Bundle)} 开始播放；
 * 2. 独立全屏播放页 PlayActivity：通过 {@link #newStandalone(Bundle)} 创建，数据放在 arguments 里，
 *    初始化完成后自动开始播放；播完最后一集、解析彻底失败时关闭宿主页面，退出时保留磁力缓存。
 */
public class PlayFragment extends BaseLazyFragment {
    private static final String ARG_STANDALONE = "playFragmentStandalone";

    /** 创建独立全屏播放页使用的实例；extras 与原 PlayActivity 的 Intent extras 相同（VodInfo、sourceKey 等） */
    public static PlayFragment newStandalone(Bundle extras) {
        Bundle args = extras == null ? new Bundle() : new Bundle(extras);
        args.putBoolean(ARG_STANDALONE, true);
        PlayFragment fragment = new PlayFragment();
        fragment.setArguments(args);
        return fragment;
    }

    /** 宿主是独立全屏播放页（而不是详情页小窗） */
    private boolean isStandalone() {
        Bundle args = getArguments();
        return args != null && args.getBoolean(ARG_STANDALONE, false);
    }

    /** 独立全屏播放页需要随播放结束一起关闭；详情页宿主不受影响 */
    private void finishStandaloneHost() {
        if (isStandalone() && mActivity != null && !mActivity.isFinishing()) {
            mActivity.finish();
        }
    }

    public MyVideoView mVideoView;
    private com.github.tvbox.osc.player.StatsOverlayView statsOverlay;
    private TextView mPlayLoadTip;
    private ImageView mPlayLoadErr;
    private ProgressBar mPlayLoading;
    private VodController mController;
    private SourceViewModel sourceViewModel;
    private Handler mHandler;

    ExecutorService executorService;
    private DanmakuView mDanmuView;
    private DanmakuContext mDanmakuContext;
    private String danmuText;

    private String videoURL;
    private long videoDuration = -1;
    private List<String> videoSegmentationURL = new ArrayList<>();

    @Override
    protected int getLayoutResID() {
        return R.layout.activity_play;
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void refresh(RefreshEvent event) {
        if (event.type == RefreshEvent.TYPE_SUBTITLE_SIZE_CHANGE) {
            mController.mSubtitleView.setTextSize((int) event.obj);
        }
        if (event.type == RefreshEvent.TYPE_SET_DANMU_SETTINGS) {
            setDanmuViewSettings((Boolean) event.obj);
        }
    }

    @Override
    protected void init() {
        initView();
        initViewModel();
        initData();
        initDanmuView();
    }
    private void initDanmuView() {
        mDanmuView  = findViewById(R.id.danmaku);
        mDanmakuContext = DanmakuContext.create();
        mVideoView.setDanmuView(mDanmuView);
    }

    private void setDanmuViewSettings(boolean reload) {
        float speed = HawkUtils.getDanmuSpeed();
        float alpha = HawkUtils.getDanmuAlpha();
        float sizeScale = HawkUtils.getDanmuSizeScale();
        int maxLine = HawkUtils.getDanmuMaxLine();
        HashMap<Integer, Integer> maxLines = new HashMap<>();
        maxLines.put(BaseDanmaku.TYPE_FIX_TOP, maxLine);
        maxLines.put(BaseDanmaku.TYPE_SCROLL_RL, maxLine);
        maxLines.put(BaseDanmaku.TYPE_SCROLL_LR, maxLine);
        maxLines.put(BaseDanmaku.TYPE_FIX_BOTTOM, maxLine);
        mDanmakuContext.setMaximumLines(maxLines).setScrollSpeedFactor(speed).setDanmakuTransparency(alpha).setScaleTextSize(sizeScale);
        mDanmakuContext.setDanmakuStyle(IDisplayer.DANMAKU_STYLE_STROKEN, 3).setDanmakuMargin(8);
        if (reload){
            if (executorService != null){
                executorService.shutdownNow();
                executorService = null;
            }
            executorService = Executors.newSingleThreadExecutor();
            executorService.execute(() -> {
                mDanmuView.release();
                mDanmuView.prepare(new Parser(danmuText), mDanmakuContext);
                App.post(()->{
                    if(mVideoView!=null && mVideoView.isPlaying()){
                        mDanmuView.seekTo(mVideoView.getCurrentPosition());
                    }
                });
            });
        }
    }

    public VodController getVodController() {
        return mController;
    }

    /** 播放栏 ⓘ 按钮：一键切影片信息浮层，不必再进设置里翻开关。 */
    private void toggleStatsOverlay() {
        boolean on = !com.github.tvbox.osc.player.PlaybackStatsCollector.enabled();
        com.github.tvbox.osc.util.LOG.i("Vod stats toggle -> " + on);
        com.github.tvbox.osc.player.PlaybackStatsCollector.setEnabled(on);
        if (statsOverlay != null) statsOverlay.setEnabled(on);
        if (on) bindStatsCollector(); // 播放中才开浮层：此刻必须立即绑定，否则永远空框
        if (mController != null) mController.setStatsButtonState(on);
        android.widget.Toast.makeText(requireContext(),
                on ? R.string.play_stats_shown : R.string.play_stats_hidden,
                android.widget.Toast.LENGTH_SHORT).show();
    }

    /** 播放栏「选集」按钮：弹出当前线路剧集列表，选中即切集，无需返回详情页。 */
    private void showEpisodeDialog() {
        if (mActivity == null || mVodInfo == null || mVodInfo.seriesMap == null) return;
        final List<VodInfo.VodSeries> series = mVodInfo.seriesMap.get(mVodInfo.playFlag);
        if (series == null || series.isEmpty()) {
            android.widget.Toast.makeText(requireContext(), "当前线路暂无剧集", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        final List<String> names = episodeNames(series);
        SelectDialog<String> dialog = new SelectDialog<>(mActivity);
        dialog.setTip(getString(R.string.play_episode_title));
        dialog.setAdapter(null, new SelectDialogAdapter.SelectDialogInterface<String>() {
            @Override public void click(String value, int pos) {
                if (pos < 0 || pos >= series.size()) return;
                setEpisode(mVodInfo, pos, series.size());
                play(false);
                dialog.dismiss();
            }
            @Override public String getDisplay(String val) { return val; }
        }, SelectDialogAdapter.stringDiff, names, mVodInfo.getplayIndex());
        dialog.show();
    }

    private boolean bindStatsCollector() {
        try {
            if (statsOverlay != null && mVideoView != null
                    && mVideoView.getMediaPlayer() instanceof com.github.tvbox.osc.player.EXOmPlayer) {
                com.github.tvbox.osc.player.PlaybackStatsCollector c =
                        ((com.github.tvbox.osc.player.EXOmPlayer) mVideoView.getMediaPlayer()).attachStats();
                if (c != null) { statsOverlay.bind(c); return true; }
            }
        } catch (Throwable t) {
            com.github.tvbox.osc.util.LOG.e("vod bind stats failed: " + t);
        }
        return false;
    }

    private void initView() {
        EventBus.getDefault().register(this);
        mHandler = new Handler(new Handler.Callback() {
            @Override
            public boolean handleMessage(@NonNull Message msg) {
                if (msg.what == MSG_START_WATCHDOG) {
                    onStartWatchdog();
                } else if (msg.what == MSG_BLACK_SCREEN_CHECK) {
                    onBlackScreenCheck();
                } else if (msg.what == MSG_STABLE_PLAY) {
                    if (isAdvancing() && firstFrameRecorded) {
                        triedFlags.clear();
                        autoRetryCount = 0;
                        onStablePlayReached();
                    }
                } else if (msg.what == MSG_SITE_TIMEOUT) {
                    onFailoverSiteResult(null, true);
                } else if (msg.what == 100) {
                    stopParse();
                    errorWithRetry("嗅探错误", false);
                } else if (msg.what == 200) {
                    if (mHandler.hasMessages(100)) {
                        setTip("加载完成，嗅探视频中", true, false);
                    }
                } else if (msg.what == 300) {
                    setTip((String)msg.obj, false, true);
                }
                return false;
            }
        });
        mVideoView = findViewById(R.id.mVideoView);
        try {
            android.widget.FrameLayout root = (android.widget.FrameLayout) getView();
            if (root != null) {
                statsOverlay = new com.github.tvbox.osc.player.StatsOverlayView(root);
                statsOverlay.setEnabled(com.github.tvbox.osc.player.PlaybackStatsCollector.enabled());
                bindStatsCollector();
                mHandler.postDelayed(new Runnable() {
                    int tries = 0;
                    @Override public void run() {
                        if (statsOverlay == null || ++tries > 8) return;
                        if (bindStatsCollector()) return;
                        mHandler.postDelayed(this, 500);
                    }
                }, 300);
            }
        } catch (Throwable t) {
            com.github.tvbox.osc.util.LOG.e("stats overlay init failed: " + t);
        }
        mPlayLoadTip = findViewById(R.id.play_load_tip);
        mPlayLoading = findViewById(R.id.play_loading);
        mPlayLoadErr = findViewById(R.id.play_load_error);
        mController = new VodController(requireContext());
        mController.setCanChangePosition(true);
        mController.setEnableInNormal(true);
        mController.setGestureEnabled(true);
        ProgressManager progressManager = new ProgressManager() {
            @Override
            public void saveProgress(String url, long progress) {
                if (progress < 0) return; // 负值是无效值,忽略
                String key = MD5.string2MD5(url);
                if (progress == 0) {
                    // 播放完成(BaseVideoView.onCompletion 传 0):删除进度键和时长键,
                    // 否则历史页还会残留"看过"进度。同步清 position 与 _dur。
                    CacheManager.delete(key, 0L);
                    CacheManager.delete(MD5.string2MD5(url + "_dur"), 0L);
                    return;
                }
                CacheManager.save(key, progress);
                // 同时记录时长，供历史页算真实播放百分比（电影没有集数，只能靠时间进度）
                try {
                    long dur = mVideoView != null ? mVideoView.getDuration() : -1;
                    if (dur > 0) CacheManager.save(MD5.string2MD5(url + "_dur"), dur);
                } catch (Throwable ignored) {
                }
            }

            @Override
            public long getSavedProgress(String url) {
                int st = 0;
                try {
                    st = mVodPlayerCfg.getInt("st");
                } catch (JSONException e) {
                    e.printStackTrace();
                }
                long skip = st * 1000L;
                if (resumeAt >= 0 && url != null && url.equals(progressKey)) return Math.max(skip, resumeAt);
                if (CacheManager.getCache(MD5.string2MD5(url)) == null) {
                    return skip;
                }
                long rec = (long) CacheManager.getCache(MD5.string2MD5(url));
                if (rec < skip)
                    return skip;
                return rec;
            }
        };
        mVideoView.setProgressManager(progressManager);
        // ⓘ 影片信息按钮：点击直接切统计浮层，并同步高亮状态
        mController.setStatsToggleListener(new Runnable() {
            @Override public void run() { toggleStatsOverlay(); }
        });
        // 选集：弹出当前线路剧集列表，选中即切集
        mController.setEpisodeListener(new Runnable() {
            @Override public void run() { showEpisodeDialog(); }
        });
        // ⓘ 长按打开播放器设置（统计浮层开关 / HLS 预取并发）
        mController.setStatsLongClickListener(new Runnable() {
            @Override public void run() {
                if (mActivity != null) new MediaSettingDialog(mActivity).show();
            }
        });
        mController.setStatsButtonState(com.github.tvbox.osc.player.PlaybackStatsCollector.enabled());
        mController.setListener(new VodController.VodControlListener() {

            @Override
            public void showDanmuSetting() {
                DanmuSettingDialog dialog = new DanmuSettingDialog(mActivity, mDanmuView);
                dialog.show();
            }

            @Override
            public void openCast() {
                showCastDialog();
            }

            @Override
            public void playbackState(int state) {
                observePlayback(state);
            }

            @Override
            public void reportWrongSourceAndSwitch() {
                onReportWrongSourceAndSwitch();
            }

            @Override
            public void playNext(boolean rmProgress) {
                if (videoSegmentationURL.size() > 0) {
                    for (int i=0; i<videoSegmentationURL.size()-1; i++) {
                        if (videoSegmentationURL.get(i).equals(videoURL)) {
                            mVideoView.setPlayFromZeroPositionOnce(true);
                            startPlayUrl(videoSegmentationURL.get(i+1), new HashMap<>());//todo header
                            return;
                        }
                    }
                }
                String preProgressKey = progressKey;
                PlayFragment.this.playNext(rmProgress);
                if (rmProgress && preProgressKey != null)
                    CacheManager.delete(MD5.string2MD5(preProgressKey), 0);
            }

            @Override
            public void playPre() {
                if (videoSegmentationURL.size() > 0) {
                    for (int i=1; i<videoSegmentationURL.size(); i++) {
                        if (videoSegmentationURL.get(i).equals(videoURL)) {
                            mVideoView.setPlayFromZeroPositionOnce(true);
                            startPlayUrl(videoSegmentationURL.get(i-1), new HashMap<>());//todo header
                            return;
                        }
                    }
                }
                PlayFragment.this.playPrevious();
            }

            @Override
            public void changeParse(ParseBean pb) {
                autoRetryCount = 0;
                doParse(pb);
            }

            @Override
            public void updatePlayerCfg() {
                mVodInfo.playerCfg = mVodPlayerCfg.toString();
                if (playSwitched) {
                    // 换过线路 / 站点后详情页的 vodInfo 已过期，由本页直接写历史；必须已真出帧
                    if (!firstFrameRecorded) return;
                    savePlaySwitched();
                } else {
                    EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_REFRESH, mVodPlayerCfg));
                }
            }

            @Override
            public void replay(boolean replay) {
                autoRetryCount = 0;
                compatDowngraded = false;
                triedCompatModes.clear();
                if (stallWatchdog != null) stallWatchdog.disarm();
                play(replay);
            }

            @Override
            public void errReplay() {
                if (handlePlaybackCompatError()) {
                    return;
                }
                errorWithRetry("视频播放出错", false);
            }

            @Override
            public void selectSubtitle() {
                try {
                    selectMySubtitle();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }

            @Override
            public void selectAudioTrack() {
                selectMyAudioTrack();
            }

            @Override
            public void openVideo() {
                openMyVideo();
            }

            @Override
            public void prepared() {
                initSubtitleView();
                onCastPrepared();
            }

        });
        mVideoView.setVideoController(mController);
        mVideoView.setmHandler(mHandler);
    }

    //设置字幕
    void setSubtitle(String path) {
        if (path != null && path.length() > 0) {
            // 设置字幕
            mController.mSubtitleView.setVisibility(View.GONE);
            mController.mSubtitleView.setSubtitlePath(path);
            mController.mSubtitleView.setVisibility(View.VISIBLE);
        }
    }

    void selectMySubtitle() throws Exception {
        SubtitleDialog subtitleDialog = new SubtitleDialog(getActivity());

        subtitleDialog.setSubtitleViewListener(new SubtitleDialog.SubtitleViewListener() {
        	@Override
            public void setTextSize(int size) {
                mController.mSubtitleView.setTextSize(size);
            }@Override
            public void setSubtitleDelay(int milliseconds) {
                mController.mSubtitleView.setSubtitleDelay(milliseconds);
            }@Override
            public void selectInternalSubtitle() {
                selectMyInternalSubtitle();
            }@Override
            public void setTextStyle(int style) {
                setSubtitleViewTextStyle(style);
            }
        });
        subtitleDialog.setSearchSubtitleListener(new SubtitleDialog.SearchSubtitleListener() {
        	@Override
            public void openSearchSubtitleDialog() {
                SearchSubtitleDialog searchSubtitleDialog = new SearchSubtitleDialog(getActivity());
                searchSubtitleDialog.setSubtitleLoader(new SearchSubtitleDialog.SubtitleLoader() {
                	@Override
                    public void loadSubtitle(SubtitleBean subtitle) {
                    	if (!isAdded()) return;
                        requireActivity().runOnUiThread(new Runnable() {
                        	@Override
                            public void run() {
                                String zimuUrl = subtitle.getUrl();
                                LOG.i("Remote SubtitleBean Url: " + zimuUrl);
                                setSubtitle(zimuUrl); //设置字幕
                                if (searchSubtitleDialog != null) {
                                    searchSubtitleDialog.dismiss();
                                }
                            }
                        });
                    }
                });
              /*  EventBus.getDefault().register(searchSubtitleDialog);
                searchSubtitleDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
                	@Override
                    public void onDismiss(DialogInterface dialog) {
                        EventBus.getDefault().unregister(dialog);
                    }
                });*/
                if (mVodInfo.playFlag.contains("Ali") || mVodInfo.playFlag.contains("parse")) {
                    searchSubtitleDialog.setSearchWord(mVodInfo.playNote);
                } else {
                    searchSubtitleDialog.setSearchWord(mVodInfo.name);
                }
                searchSubtitleDialog.show();
            }
        });
        subtitleDialog.setLocalFileChooserListener(new SubtitleDialog.LocalFileChooserListener() {
        	@Override
            public void openLocalFileChooserDialog() {
                new ChooserDialog(getActivity())
                    .withFilter(false, false, "srt", "ass", "scc", "stl", "ttml")
                    .withStartFile("/storage/emulated/0/Download")
                    .withChosenListener(new ChooserDialog.Result() {
	                    @Override
	                    public void onChoosePath(String path, File pathFile) {
	                        LOG.i("Local SubtitleBean Path: " + path);
	                        setSubtitle(path); //设置字幕
	                    }
	                })
                    .build()
                    .show();
            }
        });
        subtitleDialog.show();
    }

    void setSubtitleViewTextStyle(int style) {
        SubtitleHelper.upTextStyle(mController.mSubtitleView,style);
    }

    void selectMyInternalSubtitle() {
        AbstractPlayer mediaPlayer = mVideoView.getMediaPlayer();
        TrackInfo trackInfo = null;

        if (mediaPlayer instanceof EXOmPlayer) {
            trackInfo = ((EXOmPlayer) mediaPlayer).getTrackInfo();
        }
        if (mediaPlayer instanceof IjkmPlayer) {
            trackInfo = ((IjkmPlayer) mediaPlayer).getTrackInfo();
        }

        if (trackInfo == null) {
            Toast.makeText(mContext, getString(R.string.vod_sub_na), Toast.LENGTH_SHORT).show();
            return;
        }

        List<TrackInfoBean> bean = trackInfo.getSubtitle();
        if (bean.size() < 1) {
            Toast.makeText(mContext, getString(R.string.vod_sub_na), Toast.LENGTH_SHORT).show();
            return;
        }
        SelectDialog<TrackInfoBean> dialog = new SelectDialog<>(getActivity());
        dialog.setTip(getString(R.string.vod_sub_sel));
        dialog.setAdapter(null, new SelectDialogAdapter.SelectDialogInterface<TrackInfoBean>() {
            @Override
            public void click(TrackInfoBean value, int pos) {
                mController.mSubtitleView.setVisibility(View.VISIBLE);
                try {
                    for (TrackInfoBean subtitle : bean) {
                        subtitle.selected = subtitle.trackId == value.trackId;
                    }
                    mediaPlayer.pause();
                    long progress = mediaPlayer.getCurrentPosition();//保存当前进度，ijk 切换轨道 会有快进几秒
                    if (mediaPlayer instanceof IjkmPlayer) {
                        mController.mSubtitleView.destroy();
                        mController.mSubtitleView.clearSubtitleCache();
                        mController.mSubtitleView.isInternal = true;
                        ((IjkmPlayer) mediaPlayer).setTrack(value.trackId);
                        new Handler().postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                mediaPlayer.seekTo(progress);
                                mediaPlayer.start();
                                mController.startProgress();
                            }
                        }, 800);
                    }
                    if (mediaPlayer instanceof EXOmPlayer) {
                        mController.mSubtitleView.destroy();
                        mController.mSubtitleView.clearSubtitleCache();
                        mController.mSubtitleView.isInternal = true;
                        ((EXOmPlayer) mediaPlayer).selectExoTrack(value);
                        new Handler().postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                mediaPlayer.seekTo(progress);
                                mediaPlayer.start();
                                mController.startProgress();
                            }
                        }, 800);
                    }
                    dialog.dismiss();
                } catch (Exception e) {
                    LOG.e("切换内置字幕出错");
                }
            }

            @Override
            public String getDisplay(TrackInfoBean val) {
                return val.name + (StringUtils.isEmpty(val.language) ? "" : " " + val.language);
            }
        }, new DiffUtil.ItemCallback<TrackInfoBean>() {
            @Override
            public boolean areItemsTheSame(@NonNull @NotNull TrackInfoBean oldItem, @NonNull @NotNull TrackInfoBean newItem) {
                return oldItem.trackId == newItem.trackId;
            }

            @Override
            public boolean areContentsTheSame(@NonNull @NotNull TrackInfoBean oldItem, @NonNull @NotNull TrackInfoBean newItem) {
                return oldItem.trackId == newItem.trackId;
            }
        }, bean, trackInfo.getSubtitleSelected(false));
        dialog.show();
    }

    void selectMyAudioTrack() {
        AbstractPlayer mediaPlayer = mVideoView.getMediaPlayer();

        TrackInfo trackInfo = null;
        if (mediaPlayer instanceof IjkmPlayer) {
            trackInfo = ((IjkmPlayer) mediaPlayer).getTrackInfo();
        }
        if (mediaPlayer instanceof EXOmPlayer) {
            trackInfo = ((EXOmPlayer) mediaPlayer).getTrackInfo();
        }
        if (mediaPlayer instanceof AndroidMediaPlayer) {
            trackInfo = ((AndroidMediaPlayer) mediaPlayer).getTrackInfo();
        }

        if (trackInfo == null) {
            Toast.makeText(mContext, getString(R.string.vod_no_audio), Toast.LENGTH_SHORT).show();
            return;
        }

        List<TrackInfoBean> bean = trackInfo.getAudio();
        if (bean.size() < 1) {
            Toast.makeText(mContext, getString(R.string.vod_no_audio), Toast.LENGTH_SHORT).show();
            return;
        }
        SelectDialog<TrackInfoBean> dialog = new SelectDialog<>(getActivity());
        dialog.setTip(getString(R.string.vod_audio));
        dialog.setAdapter(null, new SelectDialogAdapter.SelectDialogInterface<TrackInfoBean>() {
            @Override
            public void click(TrackInfoBean value, int pos) {
                try {
                    for (TrackInfoBean audio : bean) {
                        audio.selected = audio.trackId == value.trackId;
                    }
                    mediaPlayer.pause();
                    long progress = mediaPlayer.getCurrentPosition();//保存当前进度，ijk 切换轨道 会有快进几秒
                    if (mediaPlayer instanceof IjkmPlayer) {
                        ((IjkmPlayer) mediaPlayer).setTrack(value.trackId);
                    }
                    if (mediaPlayer instanceof EXOmPlayer) {
                        ((EXOmPlayer) mediaPlayer).selectExoTrack(value);
                    }
                    if (mediaPlayer instanceof AndroidMediaPlayer) {
                        ((AndroidMediaPlayer) mediaPlayer).setTrack(value.trackId);
                    }
                    new Handler().postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            mediaPlayer.seekTo(progress);
                            mediaPlayer.start();
                            mController.startProgress();
                        }
                    }, 800);
                    dialog.dismiss();
                } catch (Exception e) {
                    LOG.e("切换音轨出错");
                }
            }

            @Override
            public String getDisplay(TrackInfoBean val) {
                String name = val.name.replace("AUDIO,", "");
                name = name.replace("N/A,", "");
                name = name.replace(" ", "");
                return name + (StringUtils.isEmpty(val.language) ? "" : " " + val.language);
            }
        }, new DiffUtil.ItemCallback<TrackInfoBean>() {
            @Override
            public boolean areItemsTheSame(@NonNull @NotNull TrackInfoBean oldItem, @NonNull @NotNull TrackInfoBean newItem) {
                return oldItem.trackId == newItem.trackId;
            }

            @Override
            public boolean areContentsTheSame(@NonNull @NotNull TrackInfoBean oldItem, @NonNull @NotNull TrackInfoBean newItem) {
                return oldItem.trackId == newItem.trackId;
            }
        }, bean, trackInfo.getAudioSelected(false));
        dialog.show();
    }

    void openMyVideo() {
        Intent i = new Intent();
        i.addCategory(Intent.CATEGORY_DEFAULT);
        i.setAction(Intent.ACTION_VIEW);
        if (videoURL == null) return;
        i.setDataAndType(Uri.parse(videoURL), "video/*");
        startActivity(Intent.createChooser(i, "Open Video with ..."));
    }

    void setTip(String msg, boolean loading, boolean err) {
        if (!isAdded()) return;
        requireActivity().runOnUiThread(new Runnable() { //影魔
            @Override
            public void run() {
                mPlayLoadTip.setText(msg);
                mPlayLoadTip.setVisibility(View.VISIBLE);
                mPlayLoading.setVisibility(loading ? View.VISIBLE : View.GONE);
                mPlayLoadErr.setVisibility(err ? View.VISIBLE : View.GONE);
            }
        });
    }

    void hideTip() {
        mPlayLoadTip.setVisibility(View.GONE);
        mPlayLoading.setVisibility(View.GONE);
        mPlayLoadErr.setVisibility(View.GONE);
    }

    void errorWithRetry(String err, boolean finish) {
        if (!autoRetry()) {
            if (!isAdded()) return;
            requireActivity().runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (finish) {
                        Toast.makeText(mContext, err, Toast.LENGTH_SHORT).show();
                        finishStandaloneHost();
                    } else {
                        setTip(err, false, true);
                    }
                }
            });
        }
    }

    private boolean yxdm(String url, Map<String, String> headers) {
        if (url.startsWith("https://www.ziyuantt.com/") && url.endsWith(".mp4")) {
            int st = url.indexOf("&url=");
            if (st > 1) {
                String [] urls = url.substring(st + 5).split("\\|");
                if (urls.length < 2) return false;
                stopLoadWebView(false);
                videoSegmentationURL.clear();
                videoSegmentationURL.addAll(Arrays.asList(urls));
                HashMap<String, String> hm = new HashMap<>();
                if (headers != null && headers.keySet().size() > 0) {
                    for (String k : headers.keySet()) {
                        hm.put(k, " " + headers.get(k));
                    }
                }
                loadFoundVideoUrls.add(urls[0]);
                loadFoundVideoUrlsHeader.put(videoSegmentationURL.get(0), hm);
                startPlayUrl(videoSegmentationURL.get(0), hm);
                return true;
            }
        }
        return false;
    }

    void playUrl(String url, HashMap<String, String> headers) {
        if (url == null) {
            startPlayUrl(null, headers);
            return;
        }
        int playerType = PlaybackCompatProfile.PLAYER_EXO_HW;
        if (mVodPlayerCfg != null) {
            playerType = PlayerHelper.availablePlayerType(
                    mVodPlayerCfg.optInt("pl", PlaybackCompatProfile.PLAYER_EXO_HW));
        }

        // 1. Exo 硬解 / Exo 软解：注册 sourceKey 上下文后直通 WarmMediaDataSource，
        //    零拷贝复用探源缓存的清单 / Key / 首片共享流，并由 WarmMediaDataSource 透明完成 PlaylistFilter 去广告。
        if (playerType == PlaybackCompatProfile.PLAYER_EXO_HW
                || playerType == PlaybackCompatProfile.PLAYER_EXO_SW) {
            com.github.tvbox.osc.util.stream.WarmMediaCache.get().registerContext(url, sourceKey, false);
            startPlayUrl(url, headers);
            return;
        }

        // 2. 外部播放器或未开启去广告或非 HLS：直传原始地址
        if (playerType >= 10
                || !Hawk.get(HawkConfig.VIDEO_PURIFY, true)
                || (!url.contains("://127.0.0.1/") && !url.contains(".m3u8"))) {
            startPlayUrl(url, headers);
            return;
        }

        // 3. 系统播放器（AndroidMediaPlayer）兜底去广告：优先复用 WarmMediaCache 写入 token 化 RemoteServer
        com.github.tvbox.osc.util.stream.WarmMediaCache.WarmEntry warmed =
                com.github.tvbox.osc.util.stream.WarmMediaCache.get().getWarmed(url, false);
        if (warmed != null && warmed.bytes != null && warmed.bytes.length > 0) {
            String content = new String(warmed.bytes, java.nio.charset.StandardCharsets.UTF_8);
            if (content.trim().startsWith("#EXTM3U") && !content.contains("#EXT-X-STREAM-INF:")) {
                String purified = M3U8.purify(warmed.finalUrl, content, sourceKey, false);
                if (purified != null) {
                    String token = RemoteServer.putM3u8Content(purified);
                    startPlayUrl("http://127.0.0.1:" + RemoteServer.serverPort + "/m3u8?id=" + token, headers);
                    return;
                }
                startPlayUrl(url, headers);
                return;
            }
        }

        OkGo.getInstance().cancelTag("m3u8-1");
        OkGo.getInstance().cancelTag("m3u8-2");
        HttpHeaders hheaders = new HttpHeaders();
        if (headers != null) {
            for (Map.Entry<String, String> s : headers.entrySet()) {
                hheaders.put(s.getKey(), s.getValue());
            }
        }

        OkGo.<String>get(url)
                .tag("m3u8-1")
                .headers(hheaders)
                .execute(new AbsCallback<String>() {
                    @Override
                    public void onSuccess(Response<String> response) {
                        String content = response.body();
                        if (content == null || !content.trim().startsWith("#EXTM3U")) {
                            startPlayUrl(url, headers);
                            return;
                        }
                        if (content.contains("#EXT-X-STREAM-INF:")) {
                            boolean syncTracks = com.github.tvbox.osc.util.hls.PlaylistFilter.hasSynchronizedTracks(content);
                            String forwardUrl = com.github.tvbox.osc.util.StreamProbe.selectBestVariantUri(content, url);
                            if (forwardUrl == null || forwardUrl.isEmpty() || syncTracks) {
                                startPlayUrl(url, headers);
                                return;
                            }
                            final String finalForward = forwardUrl;
                            OkGo.<String>get(finalForward)
                                    .tag("m3u8-2")
                                    .headers(hheaders)
                                    .execute(new AbsCallback<String>() {
                                        @Override
                                        public void onSuccess(Response<String> resp2) {
                                            String subContent = resp2.body();
                                            String purified = M3U8.purify(finalForward, subContent, sourceKey, false);
                                            if (purified == null) {
                                                startPlayUrl(finalForward, headers);
                                            } else {
                                                String token = RemoteServer.putM3u8Content(purified);
                                                startPlayUrl("http://127.0.0.1:" + RemoteServer.serverPort + "/m3u8?id=" + token, headers);
                                            }
                                        }

                                        @Override
                                        public String convertResponse(okhttp3.Response response) throws Throwable {
                                            return response.body().string();
                                        }

                                        @Override
                                        public void onError(Response<String> response) {
                                            super.onError(response);
                                            startPlayUrl(url, headers);
                                        }
                                    });
                            return;
                        }

                        String purified = M3U8.purify(url, content, sourceKey, false);
                        if (purified == null) {
                            startPlayUrl(url, headers);
                        } else {
                            String token = RemoteServer.putM3u8Content(purified);
                            startPlayUrl("http://127.0.0.1:" + RemoteServer.serverPort + "/m3u8?id=" + token, headers);
                        }
                    }

                    @Override
                    public String convertResponse(okhttp3.Response response) throws Throwable {
                        return response.body().string();
                    }

                    @Override
                    public void onError(Response<String> response) {
                        super.onError(response);
                        startPlayUrl(url, headers);
                    }
                });
    }

    void startPlayUrl(String url, HashMap<String, String> headers) {
        if (!isAdded()) return;
        final String finalUrl = url;
        requireActivity().runOnUiThread(new Runnable() {
            @Override
            public void run() {
                stopParse();
                if (mVideoView != null) {
                    mVideoView.release();
                    if (finalUrl != null) {
                        String url = finalUrl;
                        videoURL = url;
                        if (!url.equals(currentPlayUrl)) {
                            currentPlayUrl = url;
                            currentPlayHeaders = headers;
                            triedCompatModes.clear();
                            compatDowngraded = false;
                        }
                        // 诊断浮层：当前源站/线路/URL
                        com.github.tvbox.osc.player.PlaybackDiagnostics.setCurrentUrl(url);
                        com.github.tvbox.osc.player.PlaybackDiagnostics.setSourceLine(
                                sourceBean == null ? sourceKey : sourceBean.getName(),
                                mVodInfo == null ? "" : mVodInfo.playFlag);
                        recordCurrentCompatMode();
                        try {
                            int playerType = mVodPlayerCfg.getInt("pl");
                            // takagen99: Check for External Player
                            extPlay = false;
                            if (playerType >= 10) {
                                VodInfo.VodSeries vs = mVodInfo.seriesMap.get(mVodInfo.playFlag).get(mVodInfo.playIndex);
                                String playTitle = mVodInfo.name + " : " + vs.name;
                                setTip("调用外部播放器" + PlayerHelper.getPlayerName(playerType) + "进行播放", true, false);
                                boolean callResult = false;
                                switch (playerType) {
                                    case 10: {
                                        extPlay = true;
                                        callResult = MXPlayer.run(requireActivity(), url, playTitle, playSubtitle, headers);
                                        break;
                                    }
                                    case 11: {
                                        extPlay = true;
                                        callResult = ReexPlayer.run(requireActivity(), url, playTitle, playSubtitle, headers);
                                        break;
                                    }
                                    case 12: {
                                        extPlay = true;
                                        callResult = Kodi.run(requireActivity(), url, playTitle, playSubtitle, headers);
                                        break;
                                    }
                                }
                                setTip("调用外部播放器" + PlayerHelper.getPlayerName(playerType) + (callResult ? "成功" : "失败"), callResult, !callResult);
                                return;
                            }
                        } catch (JSONException e) {
                            e.printStackTrace();
                        }
                        hideTip();
                        int curPl = mVodPlayerCfg != null ? mVodPlayerCfg.optInt("pl", PlaybackCompatProfile.PLAYER_EXO_HW) : PlaybackCompatProfile.PLAYER_EXO_HW;
                        int dashExoPl = (curPl == PlaybackCompatProfile.PLAYER_EXO_SW) ? PlaybackCompatProfile.PLAYER_EXO_SW : PlaybackCompatProfile.PLAYER_EXO_HW;
                        if (url.startsWith("data:application/dash+xml;base64,")) {
                            PlayerHelper.updateCfg(mVideoView, mVodPlayerCfg, dashExoPl, true);
                            App.getInstance().setDashData(url.split("base64,")[1]);
                            url = ControlManager.get().getAddress(true) + "dash/proxy.mpd";
                        } else if (url.contains(".mpd") || url.contains("type=mpd")) {
                            PlayerHelper.updateCfg(mVideoView, mVodPlayerCfg, dashExoPl, true);
                        } else {
                            PlayerHelper.updateCfg(mVideoView, mVodPlayerCfg, -1, true);
                        }
                                        mVideoView.setProgressKey(progressKey);
                                        // 6 并发分片预取：m3u8 点播起播时独立拉清单 + 预取后续 6 片（突破单连接限速）
                        if (url.contains("m3u8") && !url.contains("127.0.0.1") && !url.contains("/dash/")) {
                            com.github.tvbox.osc.util.stream.HlsSegmentPrefetcher.get().triggerVod(url, url, null, headers);
                        }
                        if (headers != null) {
                            mVideoView.setUrl(url, headers);
                        } else {
                            mVideoView.setUrl(url);
                        }
                        mVideoView.start();
                        mController.resetSpeed();
                        // 起播看门狗：一直缓冲却不报错时（Exo 常见）按失败处理，进入换线 / 换源
                        mHandler.removeMessages(MSG_START_WATCHDOG);
                        mHandler.sendEmptyMessageDelayed(MSG_START_WATCHDOG, START_WATCHDOG_MS);
                    }
                }
            }
        });
    }

    private void initSubtitleView() {
    	AbstractPlayer mediaPlayer = mVideoView.getMediaPlayer();
        TrackInfo trackInfo = null;
        if (mVideoView.getMediaPlayer() instanceof IjkmPlayer) {
            trackInfo = ((IjkmPlayer) (mVideoView.getMediaPlayer())).getTrackInfo();
            if (trackInfo != null && trackInfo.getSubtitle().size() > 0) {
                mController.mSubtitleView.hasInternal = true;
            }
            ((IjkmPlayer) (mVideoView.getMediaPlayer())).setOnTimedTextListener(new IMediaPlayer.OnTimedTextListener() {
                @Override
                public void onTimedText(IMediaPlayer mp, IjkTimedText text) {
                    if (mController.mSubtitleView.isInternal) {
                        Subtitle subtitle = new Subtitle();
                        subtitle.content = text.getText();
                        mController.mSubtitleView.onSubtitleChanged(subtitle);
                    }
                }
            });
        }

        if (mVideoView.getMediaPlayer() instanceof EXOmPlayer) {
            trackInfo = ((EXOmPlayer) (mVideoView.getMediaPlayer())).getTrackInfo();
            if (trackInfo != null && trackInfo.getSubtitle().size() > 0) {
                mController.mSubtitleView.hasInternal = true;
            }
            ((EXOmPlayer) (mVideoView.getMediaPlayer())).setOnTimedTextListener(new Player.Listener() {
                @Override
                public void onCues(@NonNull List<Cue> cues) {
                    if (cues.size() > 0) {
                        CharSequence ss = cues.get(0).text;
                        if (ss != null && mController.mSubtitleView.isInternal) {
                            Subtitle subtitle = new Subtitle();
                            subtitle.content = ss.toString();
                            mController.mSubtitleView.onSubtitleChanged(subtitle);
                        }
                    }else{
                        Subtitle subtitle = new Subtitle();
                        subtitle.content = "";
                        mController.mSubtitleView.onSubtitleChanged(subtitle);
                    }
                }
            });
        }

        mController.mSubtitleView.bindToMediaPlayer(mVideoView.getMediaPlayer());
        mController.mSubtitleView.setPlaySubtitleCacheKey(subtitleCacheKey);
        String subtitlePathCache = (String) CacheManager.getCache(MD5.string2MD5(subtitleCacheKey));
        if (subtitlePathCache != null && !subtitlePathCache.isEmpty()) {
            mController.mSubtitleView.setSubtitlePath(subtitlePathCache);
        } else {
            if (playSubtitle != null && playSubtitle.length() > 0) {
                mController.mSubtitleView.setSubtitlePath(playSubtitle);
            } else {
                if (mController.mSubtitleView.hasInternal) {
                    mController.mSubtitleView.isInternal = true;
                    if (mediaPlayer instanceof IjkmPlayer) {
                        if (trackInfo != null && trackInfo.getSubtitle()
                            .size() > 0) {
                            List < TrackInfoBean > subtitleTrackList = trackInfo.getSubtitle();
                            int selectedIndex = trackInfo.getSubtitleSelected(true);
                            boolean hasCh = false;
                            for (TrackInfoBean subtitleTrackInfoBean: subtitleTrackList) {
                                String lowerLang = subtitleTrackInfoBean.language.toLowerCase();
                                if (lowerLang.startsWith("zh") || lowerLang.startsWith("ch")) {
                                    hasCh = true;
                                    if (selectedIndex != subtitleTrackInfoBean.trackId) {
                                        ((IjkmPlayer)(mVideoView.getMediaPlayer()))
                                            .setTrack(subtitleTrackInfoBean.trackId);
                                        break;
                                    }
                                }
                            }
                            if (!hasCh)((IjkmPlayer)(mVideoView.getMediaPlayer()))
                                .setTrack(subtitleTrackList.get(0)
                                .trackId);
                        }
                    }
                }
            }
        }
    }

    private void initViewModel() {
        sourceViewModel = new ViewModelProvider(this).get(SourceViewModel.class);
        sourceViewModel.playResult.observeForever(mObserverPlayResult);
        sourceViewModel.detailResult.observeForever(mObserverFailoverDetail);
    }

    private final Observer<AbsXml> mObserverFailoverDetail = new Observer<AbsXml>() {
        @Override
        public void onChanged(AbsXml absXml) {
            onFailoverSiteResult(absXml, false);
        }
    };

    private final Observer<JSONObject> mObserverPlayResult= new Observer<JSONObject>() {
        @Override
        public void onChanged(JSONObject info) {
            if (info != null) {
                try {
                    progressKey = info.optString("proKey", null);
                    boolean parse = info.optString("parse", "1").equals("1");
                    boolean jx = info.optString("jx", "0").equals("1");
                    playSubtitle = info.optString("subt", /*"https://dash.akamaized.net/akamai/test/caption_test/ElephantsDream/ElephantsDream_en.vtt"*/"");
                    if (playSubtitle.isEmpty() && info.has("subs")) {
                        try {
                            JSONObject obj = info.getJSONArray("subs").optJSONObject(0);
                            String url = obj.optString("url", "");
                            if (!TextUtils.isEmpty(url) && !FileUtils.hasExtension(url)) {
                                String format = obj.optString("format", "");
                                String name = obj.optString("name", "字幕");
                                String ext = ".srt";
                                switch (format) {
                                    case "text/x-ssa":
                                        ext = ".ass";
                                        break;
                                    case "text/vtt":
                                        ext = ".vtt";
                                        break;
                                    case "application/x-subrip":
                                        ext = ".srt";
                                        break;
                                    case "text/lrc":
                                        ext = ".lrc";
                                        break;
                                }
                                String filename = name + (name.toLowerCase().endsWith(ext) ? "" : ext);
                                url += "#" + URLEncoder.encode(filename);
                            }
                            playSubtitle = url;
                        } catch (Throwable th) {}
                    }
                    subtitleCacheKey = info.optString("subtKey", null);
                    String playUrl = info.optString("playUrl", "");
                    String msg = info.optString("msg", "");
                    if (!msg.isEmpty()) {
                        Toast.makeText(mContext, msg, Toast.LENGTH_SHORT).show();
                    }
                    String flag = info.optString("flag");
                    String url = info.getString("url");
                    String danmaku = info.optString("danmaku");
                    HashMap<String, String> headers = null;
                    webUserAgent = null;
                    webHeaderMap = null;
                    if (info.has("header")) {
                        try {
                            JSONObject hds = new JSONObject(info.getString("header"));
                            Iterator<String> keys = hds.keys();
                            while (keys.hasNext()) {
                                String key = keys.next();
                                if (headers == null) {
                                    headers = new HashMap<>();
                                }
                                headers.put(key, hds.getString(key));
                                if (key.equalsIgnoreCase("user-agent")) {
                                    webUserAgent = hds.getString(key).trim();
                                } else if (key.equalsIgnoreCase("cookie")) {
                                    for (String split : hds.getString(key).split(";"))
                                        CookieManager.getInstance().setCookie(url, split.trim());
                                }
                            }
                            webHeaderMap = headers;
                        } catch (Throwable th) {

                        }
                    }
                    if (parse || jx) {
                        boolean userJxList = (playUrl.isEmpty() && ApiConfig.get().getVipParseFlags().contains(flag)) || jx;
                        initParse(flag, userJxList, playUrl, url);
                    } else {
                        mController.showParse(false);
                        playUrl(playUrl + url, headers);
                    }
                    checkDanmu(danmaku);
                } catch (Throwable th) {
                    errorWithRetry("获取播放信息错误", true);
                }
            } else {
                errorWithRetry("获取播放信息错误", true);
            }
        }        
    };

    private void checkDanmu(String danmu) {
        danmuText = danmu;
        mDanmuView.release();
        mDanmuView.setVisibility(TextUtils.isEmpty(danmuText) || !HawkUtils.getDanmuOpen() ? View.GONE : View.VISIBLE);
        if (TextUtils.isEmpty(danmuText)
                || !HawkUtils.getDanmuOpen()
                || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && mActivity.isInPictureInPictureMode())) return;
        if (!danmuText.isEmpty()) {
            mController.setHasDanmu(true);
            setDanmuViewSettings(true);
        }
    }

    public void setData(Bundle bundle) {
        mVodInfo = (VodInfo) bundle.getSerializable("VodInfo");
        sourceKey = bundle.getString("sourceKey");
        sourceBean = ApiConfig.get().getSource(sourceKey);
        siteCandidates.clear();
        siteCandidates.addAll(PlaybackCandidates.get(bundle.getString(PlaybackCandidates.EXTRA_TOKEN, null)));
        if (mController != null) {
            mController.setSwitchSourceVisible(!siteCandidates.isEmpty());
        }
        triedFlags.clear();
        playSwitched = false;
        failoverCandidate = null;
        resumeAt = -1;
        previousRecord = null;
        resumeEpisode = null;
        initPlayerCfg();
        play(false);
    }

    private void initData() {
        Bundle args = getArguments();
        if (isStandalone() && args != null && args.containsKey("VodInfo")) {
            setData(args);
        }
    }

    void initPlayerCfg() {
        try {
            mVodPlayerCfg = new JSONObject(mVodInfo.playerCfg);
        } catch (Throwable th) {
            mVodPlayerCfg = new JSONObject();
        }
        try {
            if (!mVodPlayerCfg.has("pl")) {
                int playType = Hawk.get(HawkConfig.PLAY_TYPE, PlaybackCompatProfile.PLAYER_EXO_HW);
                boolean configurationFile = HawkUtils.getVodPlayerPreferredConfigurationFile();
                int playerType = sourceBean != null ? sourceBean.getPlayerType() : -1;
                if (configurationFile && playerType != -1) {
                    playType = playerType;
                }
                mVodPlayerCfg.put("pl", PlayerHelper.availablePlayerType(playType));
            } else {
                mVodPlayerCfg.put("pl", PlayerHelper.availablePlayerType(mVodPlayerCfg.optInt("pl", PlaybackCompatProfile.PLAYER_EXO_HW)));
            }
            if (!mVodPlayerCfg.has("pr")) {
                mVodPlayerCfg.put("pr", PlaybackCompatProfile.normalizeRenderType(Hawk.get(HawkConfig.PLAY_RENDER, PlaybackCompatProfile.RENDER_SURFACE)));
            }
            if (!mVodPlayerCfg.has("ijk")) {
                mVodPlayerCfg.put("ijk", Hawk.get(HawkConfig.IJK_CODEC, ""));
            }
            if (!mVodPlayerCfg.has("sc")) {
                mVodPlayerCfg.put("sc", Hawk.get(HawkConfig.PLAY_SCALE, 0));
            }
            if (!mVodPlayerCfg.has("sp")) {
                float savedSpeed = Hawk.get(HawkConfig.PLAY_SPEED, 1.0f);
                if (savedSpeed < 0.25f || savedSpeed > 5.0f) {
                    savedSpeed = 1.0f;
                }
                mVodPlayerCfg.put("sp", savedSpeed);
            }
            if (!mVodPlayerCfg.has("st")) {
                mVodPlayerCfg.put("st", 0);
            }
            if (!mVodPlayerCfg.has("et")) {
                mVodPlayerCfg.put("et", 0);
            }
        } catch (Throwable th) {

        }
        mController.setPlayerConfig(mVodPlayerCfg);
    }

    void initPlayerDrive() {
        try {
            if (!mVodPlayerCfg.has("pl")) {
                mVodPlayerCfg.put("pl", PlayerHelper.availablePlayerType(Hawk.get(HawkConfig.PLAY_TYPE, PlaybackCompatProfile.PLAYER_EXO_HW)));
            }
            if (!mVodPlayerCfg.has("pr")) {
                mVodPlayerCfg.put("pr", PlaybackCompatProfile.normalizeRenderType(Hawk.get(HawkConfig.PLAY_RENDER, PlaybackCompatProfile.RENDER_SURFACE)));
            }
            if (!mVodPlayerCfg.has("ijk")) {
                mVodPlayerCfg.put("ijk", Hawk.get(HawkConfig.IJK_CODEC, ""));
            }
            if (!mVodPlayerCfg.has("sc")) {
                mVodPlayerCfg.put("sc", Hawk.get(HawkConfig.PLAY_SCALE, 0));
            }
            if (!mVodPlayerCfg.has("sp")) {
                float savedSpeed = Hawk.get(HawkConfig.PLAY_SPEED, 1.0f);
                if (savedSpeed < 0.25f || savedSpeed > 5.0f) {
                    savedSpeed = 1.0f;
                }
                mVodPlayerCfg.put("sp", savedSpeed);
            }
            if (!mVodPlayerCfg.has("st")) {
                mVodPlayerCfg.put("st", 0);
            }
            if (!mVodPlayerCfg.has("et")) {
                mVodPlayerCfg.put("et", 0);
            }
        } catch (Throwable th) {

        }
        mController.setPlayerConfig(mVodPlayerCfg);
    }

    // ==================== 投屏发送（本机 -> 其他电视/盒子） ====================

    /** 记住当前投着的设备，再点投屏按钮时直接进遥控面板 */
    private CastDevice castDevice;

    private String currentEpisodeName() {
        try {
            VodInfo.VodSeries vs = mVodInfo.seriesMap.get(mVodInfo.playFlag).get(mVodInfo.getplayIndex());
            return vs == null || vs.name == null ? "" : vs.name;
        } catch (Throwable th) {
            return "";
        }
    }

    private String headersJsonOf(HashMap<String, String> headers) {
        if (headers == null || headers.isEmpty()) return "";
        JSONObject o = new JSONObject();
        try {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                o.put(e.getKey(), e.getValue());
            }
        } catch (Throwable ignored) {
        }
        return o.toString();
    }

    /** 播控栏投屏按钮：把当前这一集（含进度）推到另一台设备 */
    private void showCastDialog() {
        if (mActivity == null) mActivity = getActivity();
        if (mActivity == null || mActivity.isFinishing()) return;
        if (isCastMode()) {
            showStopReceivingDialog();
            return;
        }
        String url = videoURL != null ? videoURL : currentPlayUrl;
        if (url == null || url.length() == 0) {
            Toast.makeText(mActivity, "还没开始播放，稍等一下再投", Toast.LENGTH_SHORT).show();
            return;
        }
        CastDialog.Source src = new CastDialog.Source();
        src.url = url;
        src.title = mVodInfo == null || mVodInfo.name == null ? "" : mVodInfo.name;
        src.episode = currentEpisodeName();
        src.sourceKey = mVodInfo == null || mVodInfo.sourceKey == null ? "" : mVodInfo.sourceKey;
        src.vodId = mVodInfo == null || mVodInfo.id == null ? "" : mVodInfo.id;
        src.headersJson = headersJsonOf(currentPlayHeaders);
        src.positionMs = mVideoView == null ? 0 : mVideoView.getCurrentPosition();

        CastDialog dialog = new CastDialog(mActivity, src, castDevice, new CastDialog.Listener() {
            @Override
            public void onCastStarted(CastDevice device) {
                castDevice = device;
                // 手机上不再出声，避免两边同时播
                if (mVideoView != null && mVideoView.isPlaying()) mVideoView.pause();
                if (mActivity != null) {
                    Toast.makeText(mActivity, "已投到 " + device.displayName(), Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onCastStopped() {
                castDevice = null;
                if (mVideoView != null) mVideoView.start();
            }
        });
        dialog.show();
    }

    // ==================== 投屏接收（手机 -> 电视） ====================
    /**
     * 本机正作为接收端时点了投屏按钮。
     *
     * <p>只弹一句 Toast 会让人卡在这里没法出去，这里给一条明确的退出通道。
     */
    private void showStopReceivingDialog() {
        try {
            new android.app.AlertDialog.Builder(mActivity)
                    .setTitle("本机正在接收投屏")
                    .setMessage("这台设备正在播放其他设备投过来的内容。要停止接收、回到本机播放吗？")
                    .setPositiveButton("停止接收", (d, w) -> {
                        CastStateHolder.setCasting(false);
                        if (mActivity != null && !mActivity.isFinishing()) mActivity.finish();
                    })
                    .setNegativeButton("继续看", null)
                    .show();
        } catch (Throwable th) {
            Toast.makeText(mActivity, "本机正在接收投屏", Toast.LENGTH_SHORT).show();
        }
    }

    /** 投屏模式：手机推来的是已解析直链，PlayFragment 不回源站解析 */
    private boolean isCastMode() {
        return mVodInfo != null && CastProtocol.FLAG_CAST.equals(mVodInfo.playFlag);
    }

    /** 手机端带过来的请求头（部分源需要 Referer/UA 才能播） */
    private HashMap<String, String> castHeadersFromArgs() {
        Bundle args = getArguments();
        if (args == null) return null;
        String json = args.getString("castHeaders");
        if (json == null || json.trim().isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(json);
            HashMap<String, String> headers = new HashMap<>();
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                headers.put(k, o.optString(k, ""));
            }
            return headers;
        } catch (Throwable th) {
            return null;
        }
    }

    /** 手机端播放到哪，电视就接着播 */
    private long castStartPosition() {
        Bundle args = getArguments();
        return args == null ? 0 : args.getLong("castPosition", 0);
    }

    /** 播放器就绪：接续手机进度，并开始向手机回报状态 */
    private void onCastPrepared() {
        if (!isCastMode() || mVideoView == null) return;
        long target = castStartPosition();
        if (target > 1000) {
            mVideoView.seekTo(target);
        }
        CastStateHolder.setCasting(true);
        startCastStateLoop();
    }

    private void startCastStateLoop() {
        mHandler.removeCallbacks(castStateLoop);
        mHandler.postDelayed(castStateLoop, 500);
    }

    /** 每秒把进度/时长/播放状态写进 CastStateHolder，手机端轮询 /cast/state 读取 */
    private final Runnable castStateLoop = new Runnable() {
        @Override
        public void run() {
            if (!isCastMode() || mVideoView == null || !isAdded()) return;
            try {
                CastStateHolder.update(mVideoView.isPlaying(),
                        mVideoView.getCurrentPosition(), mVideoView.getDuration());
            } catch (Throwable ignored) {
            }
            mHandler.postDelayed(this, 1000);
        }
    };

    private void stopCastStateLoop() {
        if (mHandler != null) mHandler.removeCallbacks(castStateLoop);
    }

    /** 手机端遥控指令由 EventBus 送来，这里直接操作本机播放器 */
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onCastControl(CastControlEvent event) {
        if (event == null) return;
        if (CastProtocol.CMD_STOP.equals(event.cmd)) {
            stopCastStateLoop();
            CastStateHolder.setCasting(false);
            if (mVideoView != null) mVideoView.release();
            finishStandaloneHost();
            return;
        }
        if (mVideoView == null || mController == null) return;
        switch (event.cmd) {
            case CastProtocol.CMD_PAUSE:
                if (mVideoView.isPlaying()) mController.togglePlay();
                break;
            case CastProtocol.CMD_RESUME:
                if (!mVideoView.isPlaying()) mController.togglePlay();
                break;
            case CastProtocol.CMD_SEEK:
                mVideoView.seekTo(event.longValue());
                break;
            case CastProtocol.CMD_NEXT:
                playNext(false);
                break;
            case CastProtocol.CMD_PREV:
                playPrevious();
                break;
            default:
                break;
        }
    }

    public boolean onBackPressed() {
        return mController.onBackPressed();
    }

    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event != null) {
            return mController.onKeyEvent(event);
        }
        return false;
    }

    // takagen99 : Picture-in-Picture support
    public boolean extPlay;
    
    @Override
    public void onPause() {
        super.onPause();
        stopObservation();
        if (stallWatchdog != null) stallWatchdog.suspend();
        if (mVideoView != null) {
            getVodController().mProgressTop.setAlpha(0);
            mVideoView.pause();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (stallWatchdog != null) stallWatchdog.resume();
        if (mVideoView != null) {
            getVodController().mProgressTop.setAlpha(1);
            mVideoView.resume();
            observePlayback(mVideoView.getCurrentPlayState());
        }
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        if (hidden) {
            if (stallWatchdog != null) stallWatchdog.suspend();
            if (mVideoView != null) {
                mVideoView.pause();
            }
        } else {
            if (stallWatchdog != null) stallWatchdog.resume();
            if (mVideoView != null) {
                mVideoView.resume();
            }
        }
        super.onHiddenChanged(hidden);
    }

    @Override
    public void onDestroyView() {
        stopObservation();
        if (stallWatchdog != null) { stallWatchdog.disarm(); stallWatchdog = null; }
        stallProbeExecutor.shutdownNow();
        if (statsOverlay != null) statsOverlay.shutdown();
        super.onDestroyView();
        stopCastStateLoop();
        if (isCastMode()) CastStateHolder.setCasting(false);
        if(executorService!=null){
            executorService.shutdownNow();
            executorService = null;
        }
        //手动注销
        sourceViewModel.playResult.removeObserver(mObserverPlayResult);
        sourceViewModel.detailResult.removeObserver(mObserverFailoverDetail);
        if (mHandler != null) {
            mHandler.removeMessages(MSG_START_WATCHDOG);
            mHandler.removeMessages(MSG_BLACK_SCREEN_CHECK);
            mHandler.removeMessages(MSG_SITE_TIMEOUT);
            mHandler.removeMessages(MSG_STABLE_PLAY);
        }
        EventBus.getDefault().unregister(this);
        if (mVideoView != null) {
            mVideoView.release();
            mVideoView = null;
        }
        stopLoadWebView(true);
        stopParse();
        Thunder.stop(!isStandalone()); // 停止磁力下载；独立播放页保留缓存，与合并前一致
        Jianpian.finish();//停止p2p下载
        App.getInstance().setDashData(null);
    }
    
    public MyVideoView getPlayer() {
        return mVideoView;
    }

    private VodInfo mVodInfo;
    private JSONObject mVodPlayerCfg;
    private String sourceKey;
    private SourceBean sourceBean;

    public void playNext(boolean inProgress) {
        boolean hasNext = true;
        if (mVodInfo == null || mVodInfo.seriesMap.get(mVodInfo.playFlag) == null) {
            hasNext = false;
        } else {
            hasNext = mVodInfo.getplayIndex() + 1 < mVodInfo.seriesMap.get(mVodInfo.playFlag).size();
        }
        if (!hasNext) {
            if(mVodInfo.reverseSort){
                Toast.makeText(requireContext(), "已经是第一集了", Toast.LENGTH_SHORT).show();
            }else {
                Toast.makeText(requireContext(), "已经是最后一集了", Toast.LENGTH_SHORT).show();
            }
            if (inProgress) {
                if (isStandalone()) {
                    finishStandaloneHost();
                } else if (mActivity instanceof DetailActivity && ((DetailActivity) mActivity).fullWindows) {
                    // takagen99: To auto go back to Detail Page after last episode
                    ((DetailActivity) mActivity).toggleFullPreview();
                }
            }
            return;
        }
        mVodInfo.playIndex++;
        mVodInfo.playGroup += mVodInfo.playIndex / mVodInfo.playGroupCount;
        mVodInfo.playIndex = mVodInfo.playIndex %  mVodInfo.playGroupCount;
        play(false);
    }

    public void playPrevious() {
        boolean hasPre = true;
        if (mVodInfo == null || mVodInfo.seriesMap.get(mVodInfo.playFlag) == null) {
            hasPre = false;
        } else {
            hasPre = mVodInfo.getplayIndex() - 1 >= 0;
        }
        if (!hasPre) {
            if(mVodInfo.reverseSort){
                Toast.makeText(requireContext(), "已经是最后一集了", Toast.LENGTH_SHORT).show();
            }else {
                Toast.makeText(requireContext(), "已经是第一集了", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if(mVodInfo.playIndex == 0){
            mVodInfo.playGroup--;
            mVodInfo.playIndex = mVodInfo.playGroupCount - 1;
        }else{
            mVodInfo.playIndex--;
        }
        play(false);
    }

    private int autoRetryCount = 0;

    /**
     * 失败处理链：嗅探到的备选地址 → 同一地址重试 1 次 → 同一集换下一条线路 → 换下一个同名站点。
     * 原来这里会在 IJK / 系统播放器之间切换并写进历史，但 IJK 没有打包，只会把配置写乱，已去掉。
     * 换线、换站只在独立播放页做；详情页小窗保持原行为。
     */
    boolean autoRetry() {
        if (firstFrameRecorded && mVideoView != null && mVodInfo != null && mVodInfo.seriesMap != null
                && mVideoView.getCurrentPosition() > 0) {
            markStallResumePosition();
        }
        if (loadFoundVideoUrls != null && loadFoundVideoUrls.size() > 0) {
            autoRetryFromLoadFoundVideoUrls();
            return true;
        }
        if (autoRetryCount < 1) {
            autoRetryCount++;
            play(false);
            return true;
        }
        autoRetryCount = 0;
        mHandler.removeMessages(MSG_START_WATCHDOG);
        if (mVodInfo == null) return false;
        recordFailure();
        if (!isStandalone()) return false;
        if (failoverEpisode != mVodInfo.getplayIndex()) {
            // 用户换了集，重新开始计数
            triedFlags.clear();
        }
        if (tryNextLine()) return true;
        return tryNextSite();
    }

    // ---------------------------------------------------------------- 失败换线 / 换源

    private static final long SNIFF_TIMEOUT_MS = 15 * 1000;
    private static final long START_WATCHDOG_MS = 15 * 1000;
    /** 要大于 Spider 详情请求自身的 15 秒超时，避免迟到的失败结果被算到下一个候选头上 */
    private static final long SITE_DETAIL_TIMEOUT_MS = 20 * 1000;
    /** 稳定播放这么久才算真正成功，之后才清空换线计数，避免“能起播随即报错”的源无限重试 */
    private static final long STABLE_PLAY_MS = 10 * 1000;
    private static final int MSG_STABLE_PLAY = 700;
    private static final int MSG_START_WATCHDOG = 500;
    private static final int MSG_BLACK_SCREEN_CHECK = 501;
    private static final long BLACK_SCREEN_CHECK_MS = 6000L;
    private static final int MSG_SITE_TIMEOUT = 600;
    private final Set<String> triedCompatModes = new HashSet<>();
    private boolean compatDowngraded = false;
    private String currentPlayUrl = null;
    private HashMap<String, String> currentPlayHeaders = null;
    private final List<PlaybackCandidates.Candidate> siteCandidates = new ArrayList<>();
    private final Set<String> triedFlags = new HashSet<>();
    private int failoverEpisode = -1;
    /** 已自动换过线路或站点：之后不再给详情页发集数下标，改发 TYPE_PLAY_SWITCHED，历史由本页写 */
    private boolean playSwitched = false;
    private volatile PlaybackCandidates.Candidate failoverCandidate = null;
    private long playRequestAt = 0;
    private boolean firstFrameRecorded = false;

    /** 播放中卡顿自愈看门狗：出首帧后监控缓冲停滞，超时自动换线/换源 */
    private com.github.tvbox.osc.player.StallWatchdog stallWatchdog = null;
    /** 卡顿换线前的候选线路实测（独立单线程，不阻塞起播线程池） */
    private final ExecutorService stallProbeExecutor = Executors.newSingleThreadExecutor();

    private void initStallWatchdog() {
        if (stallWatchdog != null) return;
        stallWatchdog = new com.github.tvbox.osc.player.StallWatchdog(
                new com.github.tvbox.osc.player.StallWatchdog.Probe() {
                    @Override public long positionMs() {
                        return mVideoView == null ? -1 : mVideoView.getCurrentPosition();
                    }
                    @Override public int playState() {
                        return mVideoView == null ? -1 : mVideoView.getCurrentPlayState();
                    }
                    @Override public int bufferedPercent() {
                        return mVideoView == null ? -1 : mVideoView.getBufferedPercentage();
                    }
                },
                stalledMs -> {
                    // 卡顿确认：先冷却看门狗，再后台核验同集候选线路，只切到实测可播且更快的线路
                    com.github.tvbox.osc.util.LOG.i("StallWatchdog: 卡顿 " + stalledMs + "ms，核验同集候选线路");
                    markStallResumePosition(); // 换源后从这里续播，不从头
                    if (stallWatchdog != null) stallWatchdog.restAfterFailover();
                    recordFailure();
                    final VodInfo current = mVodInfo;
                    final Set<String> excluded = new HashSet<>(triedFlags);
                    final AtomicBoolean cancel = new AtomicBoolean();
                    stallProbeExecutor.execute(() -> {
                        com.github.tvbox.osc.util.StallLineProber.Hit hit =
                                com.github.tvbox.osc.util.StallLineProber.findBetter(current, excluded, cancel,
                                        (url, site, c) -> com.github.tvbox.osc.util.StreamProbe.probeFresh(url, site, c));
                        if (!isAdded() || getActivity() == null || getActivity().isFinishing()) return;
                        requireActivity().runOnUiThread(() -> {
                            if (!isAdded()) return;
                            showSwitchToast(hit == null
                                    ? "检测到持续卡顿，正在自动切换线路"
                                    : "检测到持续卡顿，已核验并切换到更流畅的线路");
                            // 卡顿是源站拉流慢，重试同一地址无意义：直接跳过同址重试进入换线/换源
                            autoRetryCount = 1;
                            if (hit != null && switchToVerifiedLine(hit)) return;
                            if (!autoRetry()) {
                                setTip("网络持续卡顿，请检查线路或网络", false, true);
                            }
                        });
                    });
                });
        com.github.tvbox.osc.player.PlaybackDiagnostics.setWatchdog(stallWatchdog);
    }

    private boolean isAdvancing() {
        if (!isResumed() || mVideoView == null || !mVideoView.isPlaying()) return false;
        int state = mVideoView.getCurrentPlayState();
        return (state == VideoView.STATE_PLAYING || state == VideoView.STATE_BUFFERED)
                && mVideoView.hasRenderedOutput();
    }

    private final Runnable waitForFrame = new Runnable() {
        @Override public void run() {
            if (mVideoView == null || !isResumed()) return;
            if (!isAdvancing()) {
                if (SystemClock.elapsedRealtime() - playRequestAt < START_WATCHDOG_MS)
                    mHandler.postDelayed(this, 120);
                return;
            }
            onFirstFrame();
            if (!mHandler.hasMessages(MSG_STABLE_PLAY)) {
                mHandler.sendEmptyMessageDelayed(MSG_STABLE_PLAY, STABLE_PLAY_MS);
            }
        }
    };

    private void stopObservation() {
        if (mHandler != null) {
            mHandler.removeCallbacks(waitForFrame);
            mHandler.removeMessages(MSG_STABLE_PLAY);
            mHandler.removeMessages(MSG_BLACK_SCREEN_CHECK);
        }
    }

    private void observePlayback(int state) {
        if (mHandler == null || mVideoView == null) return;
        mHandler.removeCallbacks(waitForFrame);
        if (state == VideoView.STATE_PLAYING || state == VideoView.STATE_BUFFERED) {
            if (!firstFrameRecorded && !mHandler.hasMessages(MSG_BLACK_SCREEN_CHECK)) {
                mHandler.sendEmptyMessageDelayed(MSG_BLACK_SCREEN_CHECK, BLACK_SCREEN_CHECK_MS);
            }
            mHandler.post(waitForFrame);
            return;
        }
        mHandler.removeMessages(MSG_STABLE_PLAY);
        mHandler.removeMessages(MSG_BLACK_SCREEN_CHECK);
    }

    private void onFirstFrame() {
        if (firstFrameRecorded || mVodInfo == null) return;
        firstFrameRecorded = true;
        mHandler.removeMessages(MSG_START_WATCHDOG);
        long cost = SystemClock.elapsedRealtime() - playRequestAt;
        SiteQualityStore.recordSuccess(sourceKey, cost);
        SiteQualityStore.recordSuccess(SiteQualityStore.lineKey(sourceKey, mVodInfo.playFlag), cost);
        mHandler.removeMessages(MSG_BLACK_SCREEN_CHECK);
        mHandler.sendEmptyMessageDelayed(MSG_BLACK_SCREEN_CHECK, BLACK_SCREEN_CHECK_MS);
        mHandler.removeMessages(MSG_STABLE_PLAY);
        mHandler.sendEmptyMessageDelayed(MSG_STABLE_PLAY, STABLE_PLAY_MS);
        resumeAt = -1;
        if (playSwitched) {
            savePlaySwitched();
            if (previousRecord != null && !previousRecord.sourceKey.equals(sourceKey)) {
                RoomDataManger.deleteVodRecord(previousRecord.sourceKey, previousRecord);
            }
            previousRecord = null;
        }
        // 出首帧后启动卡顿自愈监控（仅独立播放页有换线/换源链）
        if (isStandalone() && !extPlay) {
            initStallWatchdog();
            if (stallWatchdog != null) stallWatchdog.arm();
        }
    }

    private void recordCurrentCompatMode() {
        if (mVodPlayerCfg == null) return;
        int pl = mVodPlayerCfg.optInt("pl", PlaybackCompatProfile.PLAYER_EXO_HW);
        int pr = mVodPlayerCfg.optInt("pr", PlaybackCompatProfile.RENDER_SURFACE);
        triedCompatModes.add(PlaybackCompatProfile.modeKey(pl, pr));
    }

    private boolean isDashStream(String url) {
        if (url == null) return false;
        return url.startsWith("data:application/dash+xml;base64,") || url.contains(".mpd") || url.contains("type=mpd");
    }

    /** 解码/渲染/系统播放器异常时先尝试本地内核降级，不误判为片源损坏 */
    private boolean handlePlaybackCompatError() {
        if (mVideoView == null || mVodPlayerCfg == null || extPlay || currentPlayUrl == null) return false;
        AbstractPlayer mp = mVideoView.getMediaPlayer();
        if (mp instanceof EXOmPlayer) {
            EXOmPlayer exo = (EXOmPlayer) mp;
            if (PlaybackCompatProfile.isCompatibilityError(exo.getLastErrorCode(), exo.getLastErrorMessage())) {
                return tryCompatDowngrade("解码不兼容");
            }
            return false;
        }
        if (mp instanceof AndroidMediaPlayer) {
            return tryCompatDowngrade("系统播放器播放失败");
        }
        return false;
    }

    /** 检测到 Exo 已进入播放态且存在视频轨、但 6 秒仍无视频首帧渲染（典型老电视有声黑屏）时自动降级 */
    private void onBlackScreenCheck() {
        if (mVideoView == null || !isResumed() || extPlay || currentPlayUrl == null) return;
        if (!mVideoView.isPlaying()) return;
        AbstractPlayer mp = mVideoView.getMediaPlayer();
        if (mp instanceof EXOmPlayer) {
            EXOmPlayer exo = (EXOmPlayer) mp;
            if (exo.hasVideoTrack() && !exo.isVideoFrameRendered()) {
                LOG.e("Black screen detected on Exo (hasVideoTrack=true, rendered=false), downgrading player mode");
                mHandler.removeMessages(MSG_STABLE_PLAY);
                firstFrameRecorded = false;
                tryCompatDowngrade("画面黑屏");
            }
        }
    }

    private boolean tryCompatDowngrade(String reason) {
        if (mVodPlayerCfg == null || currentPlayUrl == null || extPlay || !isAdded()) return false;
        int curPl = mVodPlayerCfg.optInt("pl", PlaybackCompatProfile.PLAYER_EXO_HW);
        int curPr = mVodPlayerCfg.optInt("pr", PlaybackCompatProfile.RENDER_SURFACE);
        triedCompatModes.add(PlaybackCompatProfile.modeKey(curPl, curPr));
        boolean allowSystem = !isDashStream(currentPlayUrl);
        PlaybackCompatProfile.Mode next = PlaybackCompatProfile.nextFallback(curPl, curPr, triedCompatModes, allowSystem);
        if (next == null) return false;
        try {
            mVodPlayerCfg.put("pl", next.playerType);
            mVodPlayerCfg.put("pr", next.renderType);
            triedCompatModes.add(next.key());
            compatDowngraded = true;
            mHandler.removeMessages(MSG_START_WATCHDOG);
            mHandler.removeMessages(MSG_BLACK_SCREEN_CHECK);
            mHandler.removeMessages(MSG_STABLE_PLAY);
            firstFrameRecorded = false;
            if (mController != null) {
                mController.updatePlayerCfgView();
            }
            showSwitchToast(reason + "，自动切换为「" + next.displayLabel() + "」");
            if (next.playerType == PlaybackCompatProfile.PLAYER_SYSTEM
                    && !currentPlayUrl.contains("://127.0.0.1/")) {
                playUrl(currentPlayUrl, currentPlayHeaders);
            } else {
                startPlayUrl(currentPlayUrl, currentPlayHeaders);
            }
            return true;
        } catch (Throwable th) {
            LOG.e("tryCompatDowngrade failed: " + th.getMessage());
            return false;
        }
    }

    /** 降级后连续稳定播放且确认出画，则将该模式持久化为本机默认偏好 */
    private void onStablePlayReached() {
        if (!compatDowngraded || mVodPlayerCfg == null) return;
        if (mVideoView != null && mVideoView.getMediaPlayer() instanceof EXOmPlayer) {
            EXOmPlayer exo = (EXOmPlayer) mVideoView.getMediaPlayer();
            if (exo.hasVideoTrack() && !exo.isVideoFrameRendered()) {
                return;
            }
        }
        int pl = PlayerHelper.availablePlayerType(mVodPlayerCfg.optInt("pl", PlaybackCompatProfile.PLAYER_EXO_HW));
        int pr = PlaybackCompatProfile.normalizeRenderType(mVodPlayerCfg.optInt("pr", PlaybackCompatProfile.RENDER_SURFACE));
        if (PlaybackCompatProfile.isBuiltInPlayer(pl)) {
            Hawk.put(HawkConfig.PLAY_TYPE, pl);
            Hawk.put(HawkConfig.PLAY_RENDER, pr);
            compatDowngraded = false;
            if (mVodInfo != null) {
                mVodInfo.playerCfg = mVodPlayerCfg.toString();
            }
            showSwitchToast("已将「" + PlaybackCompatProfile.label(pl, pr) + "」设为本机默认播放模式");
        }
    }

    private void recordFailure() {
        com.github.tvbox.osc.player.PlaybackDiagnostics.recordFail(
                "换源(" + (sourceBean == null ? sourceKey : sourceBean.getName()) + "/"
                        + (mVodInfo == null ? "?" : mVodInfo.playFlag) + ")");
        SiteQualityStore.recordFailure(sourceKey);
        if (mVodInfo != null) {
            if (mVodInfo.name != null) {
                SiteQualityStore.setBack(mVodInfo.name, sourceKey);
            }
            if (mVodInfo.playFlag != null) {
                SiteQualityStore.recordFailure(SiteQualityStore.lineKey(sourceKey, mVodInfo.playFlag));
            }
        }
    }

    private void onStartWatchdog() {
        // 详情页小窗没有换线链，慢源就让它继续缓冲
        if (firstFrameRecorded || mVideoView == null || extPlay || !isStandalone() || !isResumed()) return;
        int state = mVideoView.getCurrentPlayState();
        if (state == xyz.doikki.videoplayer.player.VideoView.STATE_PREPARING || state == xyz.doikki.videoplayer.player.VideoView.STATE_PREPARED
                || state == xyz.doikki.videoplayer.player.VideoView.STATE_BUFFERING) {
            if (tryCompatDowngrade("起播超时")) {
                return;
            }
            // 所有本地兼容档位均已试过：跳过同地址重试，直接进入换线/换源
            autoRetryCount = 1;
            errorWithRetry("起播超时", false);
        }
    }

    private static List<String> episodeNames(List<VodInfo.VodSeries> list) {
        List<String> names = new ArrayList<>();
        if (list != null) {
            for (VodInfo.VodSeries s : list) names.add(s.name);
        }
        return names;
    }

    /** 与详情页 refreshList 的分组规则一致 */
    private static int groupCountFor(int size) {
        return size > 2500 ? 300 : size > 1500 ? 200 : size > 1000 ? 150 : size > 500 ? 100 : size > 300 ? 50 : size > 100 ? 30 : 20;
    }

    private static void setEpisode(VodInfo info, int index, int size) {
        info.playGroupCount = groupCountFor(size);
        info.playGroup = index / info.playGroupCount;
        info.playIndex = index % info.playGroupCount;
    }

    /** 切到已实测同集可播且更快的线路，保留当前续播点。 */
    private boolean switchToVerifiedLine(com.github.tvbox.osc.util.StallLineProber.Hit hit) {
        if (!isResumed() || mVodInfo == null || mVodInfo.seriesMap == null) return false;
        List<VodInfo.VodSeries> list = mVodInfo.seriesMap.get(hit.flag);
        if (list == null || hit.index < 0 || hit.index >= list.size()) return false;
        triedFlags.add(mVodInfo.playFlag);
        if (resumeAt >= 0) resumeEpisode = list.get(hit.index).name;
        mVodInfo.playFlag = hit.flag;
        setEpisode(mVodInfo, hit.index, list.size());
        playSwitched = true;
        failoverEpisode = mVodInfo.getplayIndex();
        showSwitchToast("已切换到线路「" + hit.flag + "」(" + hit.latencyMs + "ms)");
        play(false);
        return true;
    }

    private boolean tryNextLine() {
        if (mVodInfo.seriesFlags == null || mVodInfo.seriesMap == null) return false;
        List<VodInfo.VodSeries> cur = mVodInfo.seriesMap.get(mVodInfo.playFlag);
        int curIdx = mVodInfo.getplayIndex();
        if (cur == null || curIdx < 0 || curIdx >= cur.size()) return false;
        String curName = cur.get(curIdx).name;
        triedFlags.add(mVodInfo.playFlag);
        for (VodInfo.VodSeriesFlag flag : mVodInfo.seriesFlags) {
            if (triedFlags.contains(flag.name)) continue;
            triedFlags.add(flag.name);
            List<VodInfo.VodSeries> list = mVodInfo.seriesMap.get(flag.name);
            int idx = EpisodeMatcher.verifiedEpisode(mVodInfo.name, episodeNames(cur),
                    mVodInfo.name, episodeNames(list), curIdx);
            if (idx < 0) continue;
            if (resumeAt >= 0) resumeEpisode = list.get(idx).name;
            mVodInfo.playFlag = flag.name;
            setEpisode(mVodInfo, idx, list.size());
            failoverEpisode = mVodInfo.getplayIndex();
            playSwitched = true;
            showSwitchToast("已切换到线路「" + flag.name + "」");
            play(false);
            return true;
        }
        return false;
    }

    /** 用户在播控栏点击「播错了」：将当前作品的错配记录写入本机排除库（不惩罚该站全局熔断）并立即切下一候选站 */
    private void onReportWrongSourceAndSwitch() {
        if (mVodInfo == null || !isAdded()) return;
        if (sourceKey != null && mVodInfo.id != null) {
            com.github.tvbox.osc.util.WorkExclusionStore.excludeForWork(mVodInfo.name, sourceKey, mVodInfo.id);
        }
        if (mController != null) {
            mController.setSwitchSourceVisible(!siteCandidates.isEmpty());
        }
        if (tryNextSite()) {
            showSwitchToast("已标记本片错配，正在切换其他源");
        } else {
            showSwitchToast("已标记本片错配，暂无更多候选源，请返回重新搜索");
        }
    }

    private boolean tryNextSite() {
        while (!siteCandidates.isEmpty()) {
            PlaybackCandidates.Candidate c = siteCandidates.remove(0);
            if (mController != null) {
                mController.setSwitchSourceVisible(!siteCandidates.isEmpty());
            }
            SourceBean bean = ApiConfig.get().getSource(c.sourceKey);
            if (bean == null || c.sourceKey.equals(sourceKey)) continue;
            if (mVodInfo != null && com.github.tvbox.osc.util.WorkExclusionStore.isExcluded(mVodInfo.name, c.sourceKey, c.id)) {
                continue;
            }
            failoverCandidate = c;
            setTip("正在尝试「" + bean.getName() + "」", true, false);
            mHandler.removeMessages(MSG_SITE_TIMEOUT);
            mHandler.sendEmptyMessageDelayed(MSG_SITE_TIMEOUT, SITE_DETAIL_TIMEOUT_MS);
            sourceViewModel.getDetail(c.sourceKey, c.id);
            return true;
        }
        if (mController != null) {
            mController.setSwitchSourceVisible(false);
        }
        return false;
    }

    /** 候选站点的详情返回（或超时）。不能播就继续下一个，全部用完时提示返回换源 */
    private void onFailoverSiteResult(AbsXml absXml, boolean timeout) {
        PlaybackCandidates.Candidate c = failoverCandidate;
        if (c == null || !isAdded()) return;
        Movie.Video video = absXml == null || absXml.movie == null || absXml.movie.videoList == null
                || absXml.movie.videoList.isEmpty() ? null : absXml.movie.videoList.get(0);
        if (video != null && video.sourceKey != null && !video.sourceKey.equals(c.sourceKey)) {
            return; // 上一个已超时站点迟到的结果
        }
        mHandler.removeMessages(MSG_SITE_TIMEOUT);
        failoverCandidate = null;
        if (!timeout && video != null && switchToSite(c, video)) return;
        SiteQualityStore.recordFailure(c.sourceKey);
        if (!tryNextSite()) showFailoverExhausted();
    }

    private boolean switchToSite(PlaybackCandidates.Candidate c, Movie.Video video) {
        List<VodInfo.VodSeries> cur = mVodInfo.seriesMap == null ? null : mVodInfo.seriesMap.get(mVodInfo.playFlag);
        int curIdx = mVodInfo.getplayIndex();
        if (cur == null || curIdx < 0 || curIdx >= cur.size()) return false;
        String curName = cur.get(curIdx).name;
        video.id = c.id;
        VodInfo info = new VodInfo();
        info.setVideo(video);
        info.sourceKey = c.sourceKey;
        if (info.seriesMap == null || info.seriesMap.isEmpty()) return false;
        LineOrder.apply(info, c.sourceKey);
        List<String> curNames = episodeNames(cur);
        for (VodInfo.VodSeriesFlag flag : info.seriesFlags) {
            List<VodInfo.VodSeries> list = info.seriesMap.get(flag.name);
            int idx = EpisodeMatcher.verifiedEpisode(mVodInfo.name, curNames,
                    info.name, episodeNames(list), curIdx);
            if (idx < 0) continue;
            // 等新画面真正开始播放后再迁移历史，避免起播失败丢掉旧记录
            if (previousRecord == null) previousRecord = mVodInfo;
            if (resumeAt >= 0) resumeEpisode = list.get(idx).name;
            info.playFlag = flag.name;
            setEpisode(info, idx, list.size());
            info.playerCfg = "";
            mVodInfo = info;
            sourceKey = c.sourceKey;
            sourceBean = ApiConfig.get().getSource(sourceKey);
            initPlayerCfg();
            triedFlags.clear();
            failoverEpisode = mVodInfo.getplayIndex();
            playSwitched = true;
            showSwitchToast("已切换到「" + (sourceBean == null ? c.name : sourceBean.getName()) + "」");
            play(false);
            return true;
        }
        return false;
    }

    private void showFailoverExhausted() {
        setTip("线路和候选站点都无法播放，请返回详情页点「换源」", false, true);
    }

    private void showSwitchToast(String text) {
        if (!isAdded()) return;
        requireActivity().runOnUiThread(() -> Toast.makeText(mContext, text, Toast.LENGTH_SHORT).show());
    }

    /** 换过线路或站点后，历史由播放页直接写，详情页回到前台时按新站点重新加载 */
    private void savePlaySwitched() {
        try {
            mVodInfo.playNote = mVodInfo.seriesMap.get(mVodInfo.playFlag).get(mVodInfo.getplayIndex()).name;
        } catch (Throwable th) {
            mVodInfo.playNote = "";
        }
        RoomDataManger.insertVodRecord(sourceKey, mVodInfo);
        EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_HISTORY_REFRESH));
        EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_PLAY_SWITCHED,
                new RefreshEvent.PlaySwitch(sourceKey, mVodInfo.id)));
    }

    void autoRetryFromLoadFoundVideoUrls() {
        String videoUrl = loadFoundVideoUrls.poll();
        HashMap<String, String> header = loadFoundVideoUrlsHeader.get(videoUrl);
        playUrl(videoUrl, header);
    }

    void initParseLoadFound() {
        loadFoundCount.set(0);
        loadFoundVideoUrls = new LinkedList<String>();
        loadFoundVideoUrlsHeader = new HashMap<String, HashMap<String, String>>();
    }
    public void setPlayTitle(boolean show)
    {
        if(show){
            String playTitleInfo= "";
            if(mVodInfo!=null){
                playTitleInfo = mVodInfo.name + " " + mVodInfo.seriesMap.get(mVodInfo.playFlag).get(mVodInfo.playIndex).name;
            }
            mController.setTitle(playTitleInfo);
        }else {
            mController.setTitle("");
        }
    }
    public void play(boolean reset) {
    	if (mVodInfo == null) return;
        VodInfo.VodSeries vs = mVodInfo.seriesMap.get(mVodInfo.playFlag).get(mVodInfo.getplayIndex());
        playRequestAt = SystemClock.elapsedRealtime();
        firstFrameRecorded = false;
        mHandler.removeMessages(MSG_START_WATCHDOG);
        mHandler.removeMessages(MSG_BLACK_SCREEN_CHECK);
        mHandler.removeMessages(MSG_STABLE_PLAY);
        mHandler.removeCallbacks(waitForFrame);
        if (reset || !TextUtils.equals(resumeEpisode, vs.name)) resumeAt = -1;
        if (!playSwitched) {
            EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_REFRESH, mVodInfo.getplayIndex()));
        }
        EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_REFRESH_NOTIFY, mVodInfo.name + "&&" + vs.name));
        String playTitleInfo = mVodInfo.name + " : " + vs.name;
        setTip("正在获取播放信息", true, false);
        mController.setTitle(playTitleInfo);
        RemoteServer.vodName = mVodInfo.name;
        RemoteServer.artist = vs.name;

        stopParse();
        initParseLoadFound();
        if (mVideoView != null) mVideoView.release();
        subtitleCacheKey = mVodInfo.sourceKey + "-" + mVodInfo.id + "-" + mVodInfo.playFlag + "-" + mVodInfo.getplayIndex() + "-" + vs.name + "-subt";
        progressKey = mVodInfo.sourceKey + mVodInfo.id + mVodInfo.playFlag + mVodInfo.getplayIndex();
        //重新播放清除现有进度
        if (reset) {
            CacheManager.delete(MD5.string2MD5(progressKey), 0);
            CacheManager.delete(MD5.string2MD5(subtitleCacheKey), "");
        }
        // 投屏：手机推送的是已解析好的直链，直接起播，不回源站重新解析
        if (CastProtocol.FLAG_CAST.equals(mVodInfo.playFlag)) {
            mController.showParse(false);
            CastStateHolder.setCasting(true);
            CastStateHolder.setTitle(mVodInfo.name, vs.name);
            playUrl(vs.url, castHeadersFromArgs());
            return;
        }
        if (vs.url.startsWith("tvbox-drive://")) {
            progressKey = vs.url.replace("tvbox-drive://", "");
            // takagen99: Quick Fix for Media Options in Drive playback
            initPlayerDrive();
            mController.showParse(false);
            HashMap<String, String> headers = null;
            if (mVodInfo.playerCfg != null && mVodInfo.playerCfg.length() > 0) {
                JsonObject playerConfig = JsonParser.parseString(mVodInfo.playerCfg).getAsJsonObject();
                if (playerConfig.has("headers")) {
                    headers = new HashMap<>();
                    for (JsonElement headerEl : playerConfig.getAsJsonArray("headers")) {
                        JsonObject headerJson = headerEl.getAsJsonObject();
                        headers.put(headerJson.get("name").getAsString(), headerJson.get("value").getAsString());
                    }
                }
            }
            playUrl(vs.url.replace("tvbox-drive://", ""), headers);
            return;
        }
        if(Jianpian.isJpUrl(vs.url)){//荐片地址特殊判断
            String jp_url= vs.url;
            mController.showParse(false);
            if(vs.url.startsWith("tvbox-xg:")){
                playUrl(Jianpian.JPUrlDec(jp_url.substring(9)), null);
            }else {
                playUrl(Jianpian.JPUrlDec(jp_url), null);
            }
            return;
        }
        if (Thunder.play(vs.url, new Thunder.ThunderCallback() {
            @Override
            public void status(int code, String info) {
                if (code < 0) {
                    setTip(info, false, true);
                } else {
                    setTip(info, true, false);
                }
            }

            @Override
            public void list(Map<Integer, String> urlMap) {
            }

            @Override
            public void play(String url) {
                playUrl(url, null);
            }
        })) {
            mController.showParse(false);
            return;
        }
        sourceViewModel.getPlay(sourceKey, mVodInfo.playFlag, progressKey, vs.url, subtitleCacheKey);
    }

    private String playSubtitle;
    private String subtitleCacheKey;
    private String progressKey;

    /**
     * 换线 / 换站 / 卡顿自愈的在同集续播位置。
     * 由 progressManager.getSavedProgress 在当前 progressKey 上直接返回，不落缓存，
     * 因此不会被服务端 proKey 覆盖或旧站点残留进度拉回；真出帧后清零。
     */
    private long resumeAt = -1;
    private VodInfo previousRecord = null;
    private String resumeEpisode = null;

    /** 记录当前位置，供换线/换站后从同一集同一进度继续。 */
    private void markStallResumePosition() {
        try {
            long pos = mVideoView == null ? -1 : mVideoView.getCurrentPosition();
            resumeAt = (pos > 500 && pos < 24 * 60 * 60 * 1000L) ? pos : -1;
            if (resumeAt >= 0 && mVodInfo != null && mVodInfo.seriesMap != null
                    && mVodInfo.seriesMap.get(mVodInfo.playFlag) != null) {
                List<VodInfo.VodSeries> list = mVodInfo.seriesMap.get(mVodInfo.playFlag);
                int idx = mVodInfo.getplayIndex();
                if (idx >= 0 && idx < list.size()) resumeEpisode = list.get(idx).name;
            }
        } catch (Throwable ignored) {
            resumeAt = -1;
        }
    }
    private String parseFlag;
    private String webUrl;
    private String webUserAgent;
    private Map<String, String> webHeaderMap;

    private void initParse(String flag, boolean useParse, String playUrl, final String url) {
        parseFlag = flag;
        webUrl = url;
        ParseBean parseBean = null;
        mController.showParse(useParse);
        if (useParse) {
            parseBean = ApiConfig.get().getDefaultParse();
        } else {
            if (playUrl.startsWith("json:")) {
                parseBean = new ParseBean();
                parseBean.setType(1);
                parseBean.setUrl(playUrl.substring(5));
            } else if (playUrl.startsWith("parse:")) {
                String parseRedirect = playUrl.substring(6);
                for (ParseBean pb : ApiConfig.get().getParseBeanList()) {
                    if (pb.getName().equals(parseRedirect)) {
                        parseBean = pb;
                        break;
                    }
                }
            }
            if (parseBean == null) {
                parseBean = new ParseBean();
                parseBean.setType(0);
                parseBean.setUrl(playUrl);
            }
        }
        doParse(parseBean);
    }

    JSONObject jsonParse(String input, String json) throws JSONException {
        JSONObject jsonPlayData = new JSONObject(json);
        //小窗版解析方法改到这了  之前那个位置data解析无效
        String url;
        if (jsonPlayData.has("data")) {
            url = jsonPlayData.getJSONObject("data").getString("url");
        } else {
            url = jsonPlayData.getString("url");
        }
        if (url.startsWith("//")) {
            url = "http:" + url;
        }
        if (!url.startsWith("http")) {
            return null;
        }
        JSONObject headers = new JSONObject();
        String ua = jsonPlayData.optString("user-agent", "");
        if (ua.trim().length() > 0) {
            headers.put("User-Agent", " " + ua);
        }
        String referer = jsonPlayData.optString("referer", "");
        if (referer.trim().length() > 0) {
            headers.put("Referer", " " + referer);
        }
        JSONObject taskResult = new JSONObject();
        taskResult.put("header", headers);
        taskResult.put("url", url);
        return taskResult;
    }

    void stopParse() {
        mHandler.removeMessages(100);
        stopLoadWebView(false);
        OkGo.getInstance().cancelTag("json_jx");
        if (parseThreadPool != null) {
            try {
                parseThreadPool.shutdown();
                parseThreadPool = null;
            } catch (Throwable th) {
                th.printStackTrace();
            }
        }
    }

    ExecutorService parseThreadPool;

    private void doParse(ParseBean pb) {
        stopParse();
        initParseLoadFound();
        if (pb.getType() == 4) {
            parseMix(pb,true);
        }else if (pb.getType() == 0) {
            setTip("正在嗅探播放地址", true, false);
            mHandler.removeMessages(100);
            mHandler.sendEmptyMessageDelayed(100, SNIFF_TIMEOUT_MS);
            if(pb.getExt()!=null){
                // 解析ext
                try {
                    HashMap<String, String> reqHeaders = new HashMap<>();
                    JSONObject jsonObject = new JSONObject(pb.getExt());
                    if (jsonObject.has("header")) {
                        JSONObject headerJson = jsonObject.optJSONObject("header");
                        Iterator<String> keys = headerJson.keys();
                        while (keys.hasNext()) {
                            String key = keys.next();
                            if (key.equalsIgnoreCase("user-agent")) {
                                webUserAgent = headerJson.getString(key).trim();
                            } else {
                                reqHeaders.put(key, headerJson.optString(key, ""));
                            }
                        }
                        if (reqHeaders.size() > 0) webHeaderMap = reqHeaders;
                    }
                } catch (Throwable e) {
                    e.printStackTrace();
                }
            }
            loadWebView(pb.getUrl() + webUrl);

        } else if (pb.getType() == 1) { // json 解析
            setTip("正在解析播放地址", true, false);
            // 解析ext
            HttpHeaders reqHeaders = new HttpHeaders();
            try {
                JSONObject jsonObject = new JSONObject(pb.getExt());
                if (jsonObject.has("header")) {
                    JSONObject headerJson = jsonObject.optJSONObject("header");
                    Iterator<String> keys = headerJson.keys();
                    while (keys.hasNext()) {
                        String key = keys.next();
                        reqHeaders.put(key, headerJson.optString(key, ""));
                    }
                }
            } catch (Throwable e) {
                e.printStackTrace();
            }
            OkGo.<String>get(pb.getUrl() + encodeUrl(webUrl))
                    .tag("json_jx")
                    .headers(reqHeaders)
                    .execute(new AbsCallback<String>() {
                        @Override
                        public String convertResponse(okhttp3.Response response) throws Throwable {
                            if (response.body() != null) {
                                return response.body().string();
                            } else {
                                throw new IllegalStateException("网络请求错误");
                            }
                        }

                        @Override
                        public void onSuccess(Response<String> response) {
                            String json = response.body();
                            try {
                                JSONObject rs = jsonParse(webUrl, json);
                                HashMap<String, String> headers = null;
                                if (rs.has("header")) {
                                    try {
                                        JSONObject hds = rs.getJSONObject("header");
                                        Iterator<String> keys = hds.keys();
                                        while (keys.hasNext()) {
                                            String key = keys.next();
                                            if (headers == null) {
                                                headers = new HashMap<>();
                                            }
                                            headers.put(key, hds.getString(key));
                                        }
                                    } catch (Throwable th) {

                                    }
                                }
                                playUrl(rs.getString("url"), headers);
                            } catch (Throwable e) {
                                e.printStackTrace();
                                errorWithRetry("解析错误", false);
//                                setTip("解析错误", false, true);
                            }
                        }

                        @Override
                        public void onError(Response<String> response) {
                            super.onError(response);
                            errorWithRetry("解析错误", false);
//                            setTip("解析错误", false, true);
                        }
                    });
        } else if (pb.getType() == 2) { // json 扩展
            setTip("正在解析播放地址", true, false);
            parseThreadPool = Executors.newSingleThreadExecutor();
            LinkedHashMap<String, String> jxs = new LinkedHashMap<>();
            for (ParseBean p : ApiConfig.get().getParseBeanList()) {
                if (p.getType() == 1) {
                    jxs.put(p.getName(), p.mixUrl());
                }
            }
            parseThreadPool.execute(new Runnable() {
                @Override
                public void run() {
                    JSONObject rs = ApiConfig.get().jsonExt(pb.getUrl(), jxs, webUrl);
                    if (rs == null || !rs.has("url") || rs.optString("url").isEmpty()) {
//                        errorWithRetry("解析错误", false);
                        setTip("解析错误", false, true);
                    } else {
                        HashMap<String, String> headers = null;
                        if (rs.has("header")) {
                            try {
                                JSONObject hds = rs.getJSONObject("header");
                                Iterator<String> keys = hds.keys();
                                while (keys.hasNext()) {
                                    String key = keys.next();
                                    if (headers == null) {
                                        headers = new HashMap<>();
                                    }
                                    headers.put(key, hds.getString(key));
                                }
                            } catch (Throwable th) {

                            }
                        }
                        if (rs.has("jxFrom")) {
                            if (!isAdded()) return;
                            requireActivity().runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    Toast.makeText(mContext, "解析来自:" + rs.optString("jxFrom"), Toast.LENGTH_SHORT).show();
                                }
                            });
                        }
                        boolean parseWV = rs.optInt("parse", 0) == 1;
                        if (parseWV) {
                            String wvUrl = DefaultConfig.checkReplaceProxy(rs.optString("url", ""));
                            loadUrl(wvUrl);
                        } else {
                            playUrl(rs.optString("url", ""), headers);
                        }
                    }
                }
            });
        } else if (pb.getType() == 3) { // json 聚合
             parseMix(pb,false);
        }
    }
    private void parseMix(ParseBean pb,boolean isSuper){
        setTip("正在解析播放地址", true, false);
        parseThreadPool = Executors.newSingleThreadExecutor();
        LinkedHashMap<String, HashMap<String, String>> jxs = new LinkedHashMap<>();
        String extendName = "";
        for (ParseBean p : ApiConfig.get().getParseBeanList()) {
            HashMap<String, String> data = new HashMap<String, String>();
            data.put("url", p.getUrl());
            if (p.getUrl().equals(pb.getUrl())) {
                extendName = p.getName();
            }
            data.put("type", p.getType() + "");
            data.put("ext", p.getExt());
            jxs.put(p.getName(), data);
        }
        String finalExtendName = extendName;
        parseThreadPool.execute(new Runnable() {
            @Override
            public void run() {
                if(isSuper){
                    //并发执行 嗅探和json
                    JSONObject rs = SuperParse.parse(jxs, parseFlag+"123", webUrl);
                    if (!rs.has("url") || rs.optString("url").isEmpty()) {
                        setTip("解析错误", false, true);
                    } else {
                        if (rs.has("parse") && rs.optInt("parse", 0) == 1) {
                            if (rs.has("ua")) {
                                webUserAgent = rs.optString("ua").trim();
                            }
                            setTip("超级解析中", true, false);

                            if(!isAdded())return;
                            requireActivity().runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    String mixParseUrl = DefaultConfig.checkReplaceProxy(rs.optString("url", ""));
                                    stopParse();
                                    mHandler.removeMessages(100);
                                    mHandler.sendEmptyMessageDelayed(100, SNIFF_TIMEOUT_MS);
                                    loadWebView(mixParseUrl);
                                }
                            });
                            parseThreadPool.execute(new Runnable() {
                                @Override
                                public void run() {
                                    JSONObject res = SuperParse.doJsonJx(webUrl);
                                    rsJsonJX(res, true);
                                }
                            });
                        } else {
                            rsJsonJX(rs,false);
                        }
                    }
                }else {
                    JSONObject rs = ApiConfig.get().jsonExtMix(parseFlag + "111", pb.getUrl(), finalExtendName, jxs, webUrl);
                    if (rs == null || !rs.has("url") || rs.optString("url").isEmpty()) {
//                        errorWithRetry("解析错误", false);
                        setTip("解析错误", false, true);
                    } else {
                        if (rs.has("parse") && rs.optInt("parse", 0) == 1) {
                            if (rs.has("ua")) {
                                webUserAgent = rs.optString("ua").trim();
                            }
                            if(!isAdded())return;
                            requireActivity().runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    String mixParseUrl = DefaultConfig.checkReplaceProxy(rs.optString("url", ""));
                                    stopParse();
                                    setTip("正在嗅探播放地址", true, false);
                                    mHandler.removeMessages(100);
                                    mHandler.sendEmptyMessageDelayed(100, SNIFF_TIMEOUT_MS);
                                    loadWebView(mixParseUrl);
                                }
                            });
                        } else {
                            rsJsonJX(rs,false);
                        }
                    }
                }
            }
        });
    }

    private void rsJsonJX(JSONObject rs,boolean isSuper){
        if(isSuper){
            if(rs==null || !rs.has("url"))return;
            stopLoadWebView(false);
        }
        HashMap<String, String> headers = null;
        if (rs.has("header")) {
            try {
                JSONObject hds = rs.getJSONObject("header");
                Iterator<String> keys = hds.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    if (headers == null) {
                        headers = new HashMap<>();
                    }
                    headers.put(key, hds.getString(key));
                }
            } catch (Throwable th) {
                th.printStackTrace();
            }
        }
        if (rs.has("jxFrom")) {
            if(!isAdded())return;
            requireActivity().runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(mContext, "解析来自:" + rs.optString("jxFrom"), Toast.LENGTH_SHORT).show();
                }
            });
        }
        playUrl(rs.optString("url", ""), headers);
    }


    private String encodeUrl(String url) {
        try {
            return URLEncoder.encode(url, "UTF-8");
        } catch (Exception e) {
            return url;
        }
    }

    // webview
    private XWalkView mXwalkWebView;
    private XWalkWebClient mX5WebClient;
    private WebView mSysWebView;
    private SysWebClient mSysWebClient;
    private final Map<String, Boolean> loadedUrls = new HashMap<>();
    private LinkedList<String> loadFoundVideoUrls = new LinkedList<>();
    private HashMap<String, HashMap<String, String>> loadFoundVideoUrlsHeader = new HashMap<>();
    private final AtomicInteger loadFoundCount = new AtomicInteger(0);

    void loadWebView(String url) {
        if (mSysWebView == null && mXwalkWebView == null) {
            boolean useSystemWebView = Hawk.get(HawkConfig.PARSE_WEBVIEW, true);
            if (!useSystemWebView) {
                XWalkUtils.tryUseXWalk(mContext, new XWalkUtils.XWalkState() {
                    @Override
                    public void success() {
                        initWebView(sourceBean != null && !TextUtils.isEmpty(sourceBean.getClickSelector()));
                        loadUrl(url);
                    }

                    @Override
                    public void fail() {
                        Toast.makeText(mContext, "XWalkView不兼容，已替换为系统自带WebView", Toast.LENGTH_SHORT).show();
                        initWebView(true);
                        loadUrl(url);
                    }

                    @Override
                    public void ignore() {
                        Toast.makeText(mContext, "XWalkView运行组件未下载，已替换为系统自带WebView", Toast.LENGTH_SHORT).show();
                        initWebView(true);
                        loadUrl(url);
                    }
                });
            } else {
                initWebView(true);
                loadUrl(url);
            }
        } else {
            loadUrl(url);
        }
    }

    void initWebView(boolean useSystemWebView) {
        if (useSystemWebView) {
            mSysWebView = new MyWebView(mContext);
            configWebViewSys(mSysWebView);
        } else {
            mXwalkWebView = new MyXWalkView(mContext);
            configWebViewX5(mXwalkWebView);
        }
    }

    void loadUrl(String url) {
        if (!isAdded()) return;
        requireActivity().runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (mXwalkWebView != null) {
                    mXwalkWebView.stopLoading();
                    if (webUserAgent != null) {
                        mXwalkWebView.getSettings().setUserAgentString(webUserAgent);
                    }
                    //mXwalkWebView.clearCache(true);
                    if (webHeaderMap != null) {
                        mXwalkWebView.loadUrl(url, webHeaderMap);
                    } else {
                        mXwalkWebView.loadUrl(url);
                    }
                }
                if (mSysWebView != null) {
                    mSysWebView.stopLoading();
                    if (webUserAgent != null) {
                        mSysWebView.getSettings().setUserAgentString(webUserAgent);
                    }
                    //mSysWebView.clearCache(true);
                    if (webHeaderMap != null) {
                        mSysWebView.loadUrl(url, webHeaderMap);
                    } else {
                        mSysWebView.loadUrl(url);
                    }
                }
            }
        });
    }

    void stopLoadWebView(boolean destroy) {
        if (mActivity == null) return;
        if (!isAdded()) return;
        requireActivity().runOnUiThread(new Runnable() {
            @Override
            public void run() {

                if (mXwalkWebView != null) {
                    mXwalkWebView.stopLoading();
                    mXwalkWebView.loadUrl("about:blank");
                    if (destroy) {
//                        mXwalkWebView.clearCache(true);
                        mXwalkWebView.removeAllViews();
                        mXwalkWebView.onDestroy();
                        mXwalkWebView = null;
                    }
                }
                if (mSysWebView != null) {
                    mSysWebView.stopLoading();
                    mSysWebView.loadUrl("about:blank");
                    if (destroy) {
//                        mSysWebView.clearCache(true);
                        mSysWebView.removeAllViews();
                        mSysWebView.destroy();
                        mSysWebView = null;
                    }
                }
            }
        });
    }

    boolean checkVideoFormat(String url) {
        try {
            if (url.contains("url=http") || url.contains(".html")) {
                return false;
            }
            if (sourceBean.getType() == 3) {
                Spider sp = ApiConfig.get().getCSP(sourceBean);
                if (sp != null && sp.manualVideoCheck()) {
                    return sp.isVideoFormat(url);
                }
            }
            return VideoParseRuler.checkIsVideoForParse(webUrl, url);
        } catch (Exception e) {
            return false;
        }
    }

    class MyWebView extends WebView {
        public MyWebView(@NonNull Context context) {
            super(context);
        }

        @Override
        public void setOverScrollMode(int mode) {
            super.setOverScrollMode(mode);
            if (mContext instanceof Activity)
                AutoSize.autoConvertDensityOfCustomAdapt((Activity) mContext, PlayFragment.this);
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent event) {
            return false;
        }
    }

    class MyXWalkView extends XWalkView {
        public MyXWalkView(Context context) {
            super(context);
        }

        @Override
        public void setOverScrollMode(int mode) {
            super.setOverScrollMode(mode);
            if (mContext instanceof Activity)
                AutoSize.autoConvertDensityOfCustomAdapt((Activity) mContext, PlayFragment.this);
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent event) {
            return false;
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configWebViewSys(WebView webView) {
        if (webView == null) {
            return;
        }
        ViewGroup.LayoutParams layoutParams = Hawk.get(HawkConfig.DEBUG_OPEN, false)
                ? new ViewGroup.LayoutParams(800, 400) :
                new ViewGroup.LayoutParams(1, 1);
        webView.setFocusable(false);
        webView.setFocusableInTouchMode(false);
        webView.clearFocus();
        webView.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        if (!isAdded()) return;
        requireActivity().addContentView(webView, layoutParams);
        /* 添加webView配置 */
        final WebSettings settings = webView.getSettings();
        settings.setNeedInitialFocus(false);
        settings.setAllowContentAccess(true);
        settings.setAllowFileAccess(true);
        settings.setAllowUniversalAccessFromFileURLs(true);
        settings.setAllowFileAccessFromFileURLs(true);
        settings.setDatabaseEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setJavaScriptEnabled(true);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            settings.setMediaPlaybackRequiresUserGesture(false);
        }
        settings.setBlockNetworkImage(!Hawk.get(HawkConfig.DEBUG_OPEN, false));
        settings.setUseWideViewPort(true);
        settings.setDomStorageEnabled(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setSupportMultipleWindows(false);
        settings.setLoadWithOverviewMode(true);
        settings.setBuiltInZoomControls(true);
        settings.setSupportZoom(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }
//        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        /* 添加webView配置 */
        //设置编码
        settings.setDefaultTextEncodingName("utf-8");
        settings.setUserAgentString(webView.getSettings().getUserAgentString());
//         settings.setUserAgentString(ANDROID_UA);

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
                return false;
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String defaultValue, JsPromptResult result) {
                return true;
            }
        });
        mSysWebClient = new SysWebClient();
        webView.setWebViewClient(mSysWebClient);
        webView.setBackgroundColor(Color.BLACK);
    }

    private class SysWebClient extends WebViewClient {

        @Override
        public void onReceivedSslError(WebView webView, SslErrorHandler sslErrorHandler, SslError sslError) {
            sslErrorHandler.proceed();
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return false;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            return false;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            super.onPageStarted(view, url, favicon);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            LOG.i("echo-onPageFinished url:" + url);
            if(!url.equals("about:blank")){
                mController.evaluateScript(sourceBean,url,view,null);
            }
            mHandler.sendEmptyMessage(200);
        }

        WebResourceResponse checkIsVideo(String url, HashMap<String, String> headers) {
            if (url.endsWith("/favicon.ico")) {
                if (url.startsWith("http://127.0.0.1")) {
                    return new WebResourceResponse("image/x-icon", "UTF-8", null);
                }
                return null;
            }

            boolean isFilter = VideoParseRuler.isFilter(webUrl, url);
            if (isFilter) {
                LOG.i("shouldInterceptLoadRequest filter:" + url);
                return null;
            }

            boolean ad;
            if (!loadedUrls.containsKey(url)) {
                ad = AdBlocker.isAd(url);
                loadedUrls.put(url, ad);
            } else {
                ad = loadedUrls.get(url);
            }

            if (!ad) {
                if (yxdm(url, headers)) return null;
                if (checkVideoFormat(url)) {
                    loadFoundVideoUrls.add(url);
                    loadFoundVideoUrlsHeader.put(url, headers);
                    LOG.i("loadFoundVideoUrl:" + url);
                    if (loadFoundCount.incrementAndGet() == 1) {
                        url = loadFoundVideoUrls.poll();
                        mHandler.removeMessages(100);
                        String cookie = CookieManager.getInstance().getCookie(url);
                        if (!TextUtils.isEmpty(cookie))
                            headers.put("Cookie", " " + cookie);//携带cookie
                        playUrl(url, headers);
                        stopLoadWebView(false);
                        SuperParse.stopJsonJx();
                    }
                }
            }
            return ad || loadFoundCount.get() > 0 ?
                    AdBlocker.createEmptyResource() :
                    null;
        }

        @Nullable
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
//            WebResourceResponse response = checkIsVideo(url, new HashMap<>());
            return null;
        }

        @Nullable
        @Override
        @TargetApi(Build.VERSION_CODES.LOLLIPOP)
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            String url = request.getUrl().toString();
            LOG.i("shouldInterceptRequest url:" + url);
            HashMap<String, String> webHeaders = new HashMap<>();
            Map<String, String> hds = request.getRequestHeaders();
            if (hds != null && hds.keySet().size() > 0) {
                for (String k : hds.keySet()) {
                    if (k.equalsIgnoreCase("user-agent")
                            || k.equalsIgnoreCase("referer")
                            || k.equalsIgnoreCase("origin")) {
                        webHeaders.put(k," " + hds.get(k));
                    }
                }
            }
            return checkIsVideo(url, webHeaders);
        }

        @Override
        public void onLoadResource(WebView webView, String url) {
            super.onLoadResource(webView, url);
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configWebViewX5(XWalkView webView) {
        if (webView == null) {
            return;
        }
        ViewGroup.LayoutParams layoutParams = Hawk.get(HawkConfig.DEBUG_OPEN, false)
                ? new ViewGroup.LayoutParams(800, 400) :
                new ViewGroup.LayoutParams(1, 1);
        webView.setFocusable(false);
        webView.setFocusableInTouchMode(false);
        webView.clearFocus();
        webView.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        if (!isAdded()) return;
        requireActivity().addContentView(webView, layoutParams);
        /* 添加webView配置 */
        final XWalkSettings settings = webView.getSettings();
        settings.setAllowContentAccess(true);
        settings.setAllowFileAccess(true);
        settings.setAllowUniversalAccessFromFileURLs(true);
        settings.setAllowFileAccessFromFileURLs(true);
        settings.setDatabaseEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setJavaScriptEnabled(true);

        settings.setBlockNetworkImage(!Hawk.get(HawkConfig.DEBUG_OPEN, false));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            settings.setMediaPlaybackRequiresUserGesture(false);
        }
        settings.setUseWideViewPort(true);
        settings.setDomStorageEnabled(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setSupportMultipleWindows(false);
        settings.setLoadWithOverviewMode(true);
        settings.setBuiltInZoomControls(true);
        settings.setSupportZoom(false);
//        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        // settings.setUserAgentString(ANDROID_UA);

        webView.setBackgroundColor(Color.BLACK);
        webView.setUIClient(new XWalkUIClient(webView) {
            @Override
            public boolean onConsoleMessage(XWalkView view, String message, int lineNumber, String sourceId, ConsoleMessageType messageType) {
                return false;
            }

            @Override
            public boolean onJsAlert(XWalkView view, String url, String message, XWalkJavascriptResult result) {
                return true;
            }

            @Override
            public boolean onJsConfirm(XWalkView view, String url, String message, XWalkJavascriptResult result) {
                return true;
            }

            @Override
            public boolean onJsPrompt(XWalkView view, String url, String message, String defaultValue, XWalkJavascriptResult result) {
                return true;
            }
        });
        mX5WebClient = new XWalkWebClient(webView);
        webView.setResourceClient(mX5WebClient);
    }

    private class XWalkWebClient extends XWalkResourceClient {
        public XWalkWebClient(XWalkView view) {
            super(view);
        }

        @Override
        public void onDocumentLoadedInFrame(XWalkView view, long frameId) {
            super.onDocumentLoadedInFrame(view, frameId);
        }

        @Override
        public void onLoadStarted(XWalkView view, String url) {
            super.onLoadStarted(view, url);
        }

        @Override
        public void onLoadFinished(XWalkView view, String url) {
            super.onLoadFinished(view, url);
            LOG.i("echo-onLoadFinished url:" + url);
            if(!url.equals("about:blank")){
                mController.evaluateScript(sourceBean,url,null,view);
            }
        }

        @Override
        public void onProgressChanged(XWalkView view, int progressInPercent) {
            super.onProgressChanged(view, progressInPercent);
        }

        @Override
        public XWalkWebResourceResponse shouldInterceptLoadRequest(XWalkView view, XWalkWebResourceRequest request) {
            String url = request.getUrl().toString();
            LOG.i("shouldInterceptLoadRequest url:" + url);
            // suppress favicon requests as we don't display them anywhere
            if (url.endsWith("/favicon.ico")) {
                if (url.startsWith("http://127.0.0.1")) {
                    return createXWalkWebResourceResponse("image/x-icon", "UTF-8", null);
                }
                return null;
            }

            boolean isFilter = VideoParseRuler.isFilter(webUrl, url);
            if (isFilter) {
                LOG.i("shouldInterceptLoadRequest filter:" + url);
                return null;
            }

            boolean ad;
            if (!loadedUrls.containsKey(url)) {
                ad = AdBlocker.isAd(url);
                loadedUrls.put(url, ad);
            } else {
                ad = loadedUrls.get(url);
            }
            if (!ad) {

                if (checkVideoFormat(url)) {
                    HashMap<String, String> webHeaders = new HashMap<>();
                    Map<String, String> hds = request.getRequestHeaders();
                    if (hds != null && hds.keySet().size() > 0) {
                        for (String k : hds.keySet()) {
                            if (k.equalsIgnoreCase("user-agent")
                                    || k.equalsIgnoreCase("referer")
                                    || k.equalsIgnoreCase("origin")) {
                                webHeaders.put(k, " " + hds.get(k));
                            }
                        }
                    }
                    loadFoundVideoUrls.add(url);
                    loadFoundVideoUrlsHeader.put(url, webHeaders);
                    LOG.i("loadFoundVideoUrl:" + url);
                    if (loadFoundCount.incrementAndGet() == 1) {
                        mHandler.removeMessages(100);
                        url = loadFoundVideoUrls.poll();
                        String cookie = CookieManager.getInstance().getCookie(url);
                        if (!TextUtils.isEmpty(cookie))
                            webHeaders.put("Cookie", " " + cookie);//携带cookie
                        playUrl(url, webHeaders);
                        stopLoadWebView(false);
                        SuperParse.stopJsonJx();
                    }
                }
            }
            return ad || loadFoundCount.get() > 0 ?
                    createXWalkWebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream("".getBytes())) :
                    null;
        }

        @Override
        public boolean shouldOverrideUrlLoading(XWalkView view, String s) {
            return false;
        }

        @Override
        public void onReceivedSslError(XWalkView view, ValueCallback<Boolean> callback, SslError error) {
            callback.onReceiveValue(true);
        }
    }
}
