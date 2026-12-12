package com.github.tvbox.osc.cast;

/**
 * 手机端下发的遥控指令，由 EventBus 送到电视端当前播放页。
 *
 * <p>只在接收端内部流转，不跨进程。
 */
public class CastControlEvent {

    public final String cmd;
    /** seek 时为毫秒位置，其余为空串 */
    public final String value;

    public CastControlEvent(String cmd, String value) {
        this.cmd = cmd == null ? "" : cmd;
        this.value = value == null ? "" : value;
    }

    public long longValue() {
        try {
            return Long.parseLong(value.trim());
        } catch (Throwable th) {
            return 0;
        }
    }
}
