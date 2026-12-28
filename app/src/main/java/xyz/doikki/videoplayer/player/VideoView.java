package xyz.doikki.videoplayer.player;

import android.content.Context;
import android.util.AttributeSet;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;


/**
 * 可播放在线和本地url
 * Created by Doikki on 2022/7/18.
 */
public class VideoView extends BaseVideoView<AbstractPlayer> {
    /** 真出帧判定：Exo 有视频轨但尚未渲染首帧时返回 false（防黑屏误判起播成功）。 */
    public boolean hasRenderedOutput() {
        if (mMediaPlayer == null) return false;
        if (!(mMediaPlayer instanceof xyz.doikki.videoplayer.exo.ExoMediaPlayer)) return true;
        xyz.doikki.videoplayer.exo.ExoMediaPlayer exo =
                (xyz.doikki.videoplayer.exo.ExoMediaPlayer) mMediaPlayer;
        return !exo.hasVideoTrack() || exo.isVideoFrameRendered();
    }

    public VideoView(@NonNull Context context) {
        super(context);
    }

    public VideoView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public VideoView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    /** 统计浮层取数：暴露底层播放器（与 MyVideoView.getMediaPlayer 一致）。 */
    public AbstractPlayer getMediaPlayer() {
        return mMediaPlayer;
    }
}
