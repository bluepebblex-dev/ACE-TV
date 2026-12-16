package com.github.tvbox.osc.ui.dialog;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.cast.CastDevice;
import com.github.tvbox.osc.cast.CastProtocol;
import com.github.tvbox.osc.cast.CastSender;
import com.github.tvbox.osc.cast.DlnaControl;
import com.orhanobut.hawk.Hawk;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 投屏弹窗：发现设备 → 推送 → 手机变遥控器。
 *
 * <p>两段式界面：第一段列设备（自动发现 + 手动 IP 兜底），第二段是投屏后的遥控面板。
 * 关掉弹窗不会中断投屏，只有点「停止」才结束——避免误触把电视上的片子掐掉。
 */
public class CastDialog extends BaseDialog {

    public interface Listener {
        /** 已经推到电视并开始播放，手机端可以暂停本地播放 */
        void onCastStarted(CastDevice device);

        /** 投屏结束，手机端恢复本地播放 */
        void onCastStopped();
    }

    /** 要投出去的内容，由播放页在打开弹窗时填好 */
    public static class Source {
        public String url = "";
        public String title = "";
        public String episode = "";
        public String sourceKey = "";
        public String vodId = "";
        public String headersJson = "";
        public long positionMs = 0;
    }

    private static final String PREF_LAST_DEVICE = "cast_last_device";
    private static final String PREF_LAST_PORT = "cast_last_port";

    private final Source source;
    private final Listener listener;
    /** 已经投着的设备，非空时直接进遥控面板 */
    private CastDevice existing;

    private CastDevice current;
    private CastSender sender;
    private final Handler poller = new Handler(Looper.getMainLooper());
    private boolean dragging;
    private boolean pollRunning;

    private LinearLayout llPicker, llRemote, llDevices;
    private TextView tvHint, tvRemoteDevice, tvRemoteTitle, tvRemoteTime;
    private TextView btnRemotePause, btnRemoteNext, btnRemoteStop, btnManual;
    private EditText etIp;
    private SeekBar sbRemote;

    private final List<CastDevice> devices = new ArrayList<>();

    public CastDialog(@NonNull Context context, Source source, CastDevice existing, Listener listener) {
        super(context);
        this.source = source == null ? new Source() : source;
        this.existing = existing;
        this.listener = listener;
        setContentView(R.layout.dialog_cast);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        llPicker = findViewById(R.id.llCastPicker);
        llRemote = findViewById(R.id.llCastRemote);
        llDevices = findViewById(R.id.llCastDevices);
        tvHint = findViewById(R.id.tvCastHint);
        etIp = findViewById(R.id.etCastIp);
        btnManual = findViewById(R.id.btnCastManual);
        tvRemoteDevice = findViewById(R.id.tvRemoteDevice);
        tvRemoteTitle = findViewById(R.id.tvRemoteTitle);
        tvRemoteTime = findViewById(R.id.tvRemoteTime);
        sbRemote = findViewById(R.id.sbRemote);
        btnRemotePause = findViewById(R.id.btnRemotePause);
        btnRemoteNext = findViewById(R.id.btnRemoteNext);
        btnRemoteStop = findViewById(R.id.btnRemoteStop);

        sender = new CastSender(getContext());

        btnManual.setOnClickListener(v -> manualConnect());
        btnRemotePause.setOnClickListener(v -> togglePause());
        btnRemoteNext.setOnClickListener(v -> sendCtl(CastProtocol.CMD_NEXT, null));
        btnRemoteStop.setOnClickListener(v -> stopCasting(true));

        sbRemote.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                dragging = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                dragging = false;
                long dur = castDuration;
                if (dur <= 0) return;
                long target = dur * seekBar.getProgress() / 1000L;
                sendCtl(CastProtocol.CMD_SEEK, String.valueOf(target));
            }
        });

        if (existing != null) {
            current = existing;
            showRemote();
        } else {
            startDiscover();
        }
    }

    // ------------------------------------------------------------ 发现

    private void startDiscover() {
        devices.clear();
        llDevices.removeAllViews();
        // 把本机地址显示出来：发现不到设备时，用户一眼能看出是不是没连 Wi-Fi / 网段不对
        final String localIp = com.github.tvbox.osc.server.RemoteServer.getLocalIPAddress(getContext());
        final boolean ipOk = localIp != null && !localIp.startsWith("0.") && !localIp.startsWith("127.");
        tvHint.setText(ipOk
                ? "正在查找同一 Wi-Fi 下的电视…（本机 " + localIp + "）"
                : "没拿到本机 Wi-Fi 地址（" + localIp + "），请先确认手机已连上 Wi-Fi");
        sender.discover(new CastSender.DiscoverCallback() {
            @Override
            public void onFound(CastDevice device) {
                for (CastDevice d : devices) {
                    if (d.key().equals(device.key())) return;
                }
                devices.add(device);
                llDevices.addView(buildDeviceRow(device));
                tvHint.setText("找到 " + devices.size() + " 台设备，点一下即可投屏");
            }

            @Override
            public void onFinished(List<CastDevice> all) {
                if (devices.isEmpty()) {
                    // 上次投过的那台优先回填，省得每次手输；
                    // 但绝不能回填本机 IP——那是「投给自己」事故留下的脏记录
                    String lastIp = Hawk.get(PREF_LAST_DEVICE, "");
                    if (lastIp != null && lastIp.length() > 0 && !lastIp.equals(localIp)) etIp.setText(lastIp);
                    tvHint.setText("没找到设备（本机 " + localIp + "）。确认电视和手机连的是同一个 Wi-Fi，或在下方手动输入 IP");
                }
            }
        });
    }

    private View buildDeviceRow(CastDevice device) {
        float density = getContext().getResources().getDisplayMetrics().density;
        TextView tv = new TextView(getContext());
        tv.setText(device.displayName() + "\n" + device.badge() + " · " + device.ip);
        tv.setTextColor(getContext().getResources().getColor(R.color.st_text_primary));
        tv.setTextSize(16);
        tv.setGravity(Gravity.CENTER_VERTICAL);
        tv.setBackgroundResource(R.drawable.button_dialog_vod);
        int padH = (int) (18 * density);
        int padV = (int) (12 * density);
        tv.setPadding(padH, padV, padH, padV);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (int) (64 * density));
        lp.bottomMargin = (int) (8 * density);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> doCast(device));
        return tv;
    }

    private void manualConnect() {
        String ip = etIp.getText() == null ? "" : etIp.getText().toString().trim();
        if (ip.length() == 0) {
            Toast.makeText(getContext(), "请输入电视的 IP", Toast.LENGTH_SHORT).show();
            return;
        }
        CastDevice device = new CastDevice(ip, ip, 9978, "manual");
        doCast(device);
    }

    // ------------------------------------------------------------ 投屏

    private void doCast(CastDevice device) {
        tvHint.setText("正在连接 " + device.displayName() + "…");
        sender.cast(device, source.url, source.title, source.episode, source.positionMs,
                source.sourceKey, source.vodId, source.headersJson,
                (ok, message) -> {
                    if (!ok) {
                        // 手输 IP 的情况最可能是「电视没装 ACE TV，但支持投屏」，试一次 DLNA
                        if ("manual".equals(device.via)) {
                            tryDlna(device.ip);
                            return;
                        }
                        tvHint.setText("投屏失败：" + (message == null || message.length() == 0 ? "连不上电视" : message));
                        return;
                    }
                    current = device;
                    castStartedAt = System.currentTimeMillis();
                    Hawk.put(PREF_LAST_DEVICE, device.ip);
                    Hawk.put(PREF_LAST_PORT, device.port);
                    if (listener != null) listener.onCastStarted(device);
                    showRemote();
                });
    }

    /** 手输 IP 的兜底：按电视自带接收端再试一次 */
    private void tryDlna(String ip) {
        tvHint.setText("不是 ACE TV，正在试电视自带投屏…");
        new Thread(() -> {
            CastDevice dlna = DlnaControl.probe(ip);
            poller.post(() -> {
                if (dlna == null) {
                    tvHint.setText("投屏失败：这台设备既不是 ACE TV，也没开投屏接收");
                } else {
                    doCast(dlna);
                }
            });
        }, "DlnaProbe").start();
    }

    private void showRemote() {
        if (current == null) return;
        llPicker.setVisibility(View.GONE);
        llRemote.setVisibility(View.VISIBLE);
        tvRemoteDevice.setText("正在投屏到 " + current.displayName());
        tvRemoteTitle.setText(source.title + (source.episode == null || source.episode.isEmpty() ? "" : " · " + source.episode));
        // DLNA 没有「切集」这个概念，整段换片得重新推一次，所以这个按钮对电视自带接收端无意义
        btnRemoteNext.setEnabled(!current.isDlna());
        btnRemoteNext.setAlpha(current.isDlna() ? 0.4f : 1f);
        startPoll();
    }

    // ------------------------------------------------------------ 遥控

    private long castDuration = 0;
    /** 投屏成功时刻：DLNA 电视起播慢，前几秒的 STOPPED 状态不能当成「电视已结束」 */
    private long castStartedAt = 0;

    private void startPoll() {
        pollRunning = true;
        poller.removeCallbacks(pollTask);
        poller.post(pollTask);
    }

    private void stopPoll() {
        pollRunning = false;
        poller.removeCallbacks(pollTask);
    }

    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            if (!pollRunning || current == null) return;
            sender.state(current, CastDialog.this::applyState);
            poller.postDelayed(this, 1000);
        }
    };

    private void applyState(JSONObject state) {
        if (state == null) {
            tvRemoteTime.setText("连接中断");
            return;
        }
        if (!state.optBoolean("casting", true)) {
            if (current != null && current.isDlna()
                    && System.currentTimeMillis() - castStartedAt < 8000) {
                // 电视还在「投屏启动中」，状态是 STOPPED，别急着退回设备列表
                return;
            }
            // 电视端已经退出播放
            stopPoll();
            llRemote.setVisibility(View.GONE);
            llPicker.setVisibility(View.VISIBLE);
            tvHint.setText("电视端已结束播放，可重新选择设备");
            return;
        }
        castDuration = state.optLong("dur", 0);
        long pos = state.optLong("pos", 0);
        boolean playing = state.optBoolean("playing", false);
        btnRemotePause.setText(playing ? "暂停" : "继续");
        tvRemoteTime.setText(fmt(pos) + " / " + fmt(castDuration));
        if (!dragging && castDuration > 0) {
            sbRemote.setProgress((int) (pos * 1000 / castDuration));
        }
    }

    private void togglePause() {
        boolean playing = "暂停".contentEquals(btnRemotePause.getText());
        sendCtl(playing ? CastProtocol.CMD_PAUSE : CastProtocol.CMD_RESUME, null);
    }

    private void sendCtl(String cmd, String value) {
        if (current == null) return;
        sender.control(current, cmd, value, (ok, message) -> {
            if (!ok) Toast.makeText(getContext(), "指令没送到电视", Toast.LENGTH_SHORT).show();
        });
    }

    private void stopCasting(boolean notify) {
        stopPoll();
        if (current != null) {
            sender.stopCast(current, (ok, message) -> {
            });
            current = null;
        }
        if (notify && listener != null) listener.onCastStopped();
        dismiss();
    }

    private static String fmt(long ms) {
        long total = Math.max(0, ms) / 1000;
        return String.format(Locale.getDefault(), "%02d:%02d", total / 60, total % 60);
    }

    @Override
    public void dismiss() {
        stopPoll();
        super.dismiss();
    }
}
