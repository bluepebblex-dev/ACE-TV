package com.github.tvbox.osc.util;

import com.github.tvbox.osc.cache.SourceState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 内置源顶替决策引擎（2026-12-17）。
 *
 * 纯逻辑：输入「本轮验源结果」+「当前库状态」，输出顶替/回滚动作列表。
 * 不写库、不发网络、不碰启动路径——由 UI 层拿到动作后显式执行，用户可确认、可回滚。
 *
 * 触发规则：
 * - builtin 源：failStreak >= 阈值 且本轮验源失败 → 顶替（从跨域名备用池择优）
 * - verified 源（已顶替过）：本轮验源失败 → 回滚到 builtin 基线
 * - 顶替/回滚都要排除同域名、避免两个 key 顶替成同一个源
 *
 * 阈值默认 2：连续两次验源失败才顶替，防一次网络抖动误伤（配合 recordCheck 成功清零）。
 */
public final class SourceFailover {
    private SourceFailover() {}

    public static final int DEFAULT_FAIL_THRESHOLD = 2;

    /** 动作类型 */
    public enum Type { REPLACE, RESTORE }

    /** 一个待执行动作 */
    public static final class Action {
        public final Type type;
        public final String key;
        public final String fromName;
        public final String toName;
        public final String toApi;
        public final String reason;
        Action(Type type, String key, String fromName, String toName, String toApi, String reason) {
            this.type = type; this.key = key; this.fromName = fromName;
            this.toName = toName; this.toApi = toApi; this.reason = reason;
        }
        @Override public String toString() {
            return type + " " + key + ": " + fromName + " → " + toName + " (" + reason + ")";
        }
    }

    /**
     * 评估哪些源需要顶替/回滚。
     *
     * @param checkResults 本轮验源 key→Result（只有 ok=false 的源会被考虑）
     * @param states       当前库里的源状态列表（SourceStateStore.all()）
     * @param threshold    failStreak 阈值
     * @return 待执行动作（可能为空）
     */
    public static List<Action> evaluate(
            Map<String, SourceCheckService.Result> checkResults,
            List<SourceState> states,
            int threshold) {
        List<Action> actions = new ArrayList<>();
        if (checkResults == null || states == null) return actions;
        int th = Math.max(1, threshold);

        // 已被其他顶替占用的备用源 api，避免两个 key 顶替成同一个
        List<String> usedApis = new ArrayList<>();

        for (SourceState st : states) {
            if (st == null || st.siteKey == null) continue;
            if (!BuiltinSourceBaseline.isBuiltin(st.siteKey)) continue; // 只处理内置源
            SourceCheckService.Result r = checkResults.get(st.siteKey);
            if (r == null || r.ok) continue;                            // 本轮成功的不动

            String origin = st.origin == null ? "builtin" : st.origin;
            if ("verified".equals(origin)) {
                // 已顶替过的源又失败 → 回滚基线
                String baseName = BuiltinSourceBaseline.name(st.siteKey);
                String baseApi = BuiltinSourceBaseline.api(st.siteKey);
                if (baseApi != null && !baseApi.equals(st.api)) {
                    actions.add(new Action(Type.RESTORE, st.siteKey, st.name, baseName,
                            baseApi, "顶替源也失效，回滚内置基线"));
                } else {
                    actions.add(new Action(Type.RESTORE, st.siteKey, st.name, baseName,
                            baseApi, "顶替源也失效，恢复内置标记"));
                }
            } else if ("builtin".equals(origin) && st.failStreak >= th) {
                // 内置源连续失败达阈值 → 顶替
                BackupSourcePool.Backup backup = BackupSourcePool.pick(st.api, usedApis);
                if (backup != null) {
                    usedApis.add(backup.api);
                    actions.add(new Action(Type.REPLACE, st.siteKey, st.name,
                            backup.name, backup.api, "连续失败 " + st.failStreak + " 次"));
                }
            }
        }
        return actions;
    }

    /** 执行结果：顶替前会现场探测备用源，探测失败的会被跳过。 */
    public static final class ApplyOutcome {
        public int replaced, restored, skipped;
        public final List<String> notes = new ArrayList<>();
    }

    /**
     * 执行动作（写库）。REPLACE 会现场探测备用源，可用才顶替；RESTORE 直接回滚。
     * 必须在后台线程调用（含网络探测）。
     */
    public static ApplyOutcome applyWithProbe(List<Action> actions) {
        ApplyOutcome out = new ApplyOutcome();
        if (actions == null) return out;
        for (Action a : actions) {
            if (a.type == Type.REPLACE) {
                // 现场探测备用源：验出能用的才顶替（用户诉求「验源并固化」）
                SourceCheckService.Result probe = SourceCheckService.probeApi(a.key, a.toName, a.toApi);
                if (!probe.ok) {
                    out.skipped++;
                    out.notes.add(a.toName + " 探测失败（" + probe.reason + "），跳过");
                    continue;
                }
                SourceStateStore.replaceWith(a.key, a.toName, a.toApi);
                out.replaced++;
                out.notes.add(a.fromName + " → " + a.toName + "（" + probe.latencyMs + "ms）");
            } else {
                String baseName = BuiltinSourceBaseline.name(a.key);
                String baseApi = BuiltinSourceBaseline.api(a.key);
                SourceStateStore.restoreBuiltin(a.key, baseName, baseApi);
                out.restored++;
                out.notes.add(a.key + " → 恢复内置 " + baseName);
            }
        }
        return out;
    }

    /** 全量回滚：把所有 origin=verified 的内置源恢复基线。后台线程调用。 */
    public static ApplyOutcome restoreAll(List<SourceState> states) {
        ApplyOutcome out = new ApplyOutcome();
        if (states == null) return out;
        for (SourceState st : states) {
            if (st == null || st.siteKey == null || !BuiltinSourceBaseline.isBuiltin(st.siteKey)) continue;
            if (!"verified".equals(st.origin)) continue;
            String baseName = BuiltinSourceBaseline.name(st.siteKey);
            String baseApi = BuiltinSourceBaseline.api(st.siteKey);
            SourceStateStore.restoreBuiltin(st.siteKey, baseName, baseApi);
            out.restored++;
            out.notes.add(st.name + " → 恢复内置 " + baseName);
        }
        return out;
    }
}
