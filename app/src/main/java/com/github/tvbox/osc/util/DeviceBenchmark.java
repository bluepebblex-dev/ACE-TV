package com.github.tvbox.osc.util;

import android.app.ActivityManager;
import android.content.Context;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Build;
import android.os.Process;

import com.google.gson.Gson;
import com.orhanobut.hawk.Hawk;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 设备性能评测（TV/盒子专用基准）。
 *
 * 基准不是「最强设备满分」，而是「流畅播放及格线满分」：
 * 典型 4×A55 盒子跑 5000 万次混合循环约 0.6s，达到及格线即给满分；
 * 只有真老弱机才扣分。Mac 那种桌面旗舰同样封顶，不会把盒子打成差生。
 *
 * 评分 = 单核 30 + 多核 20 + 硬解 25 + 内存 15 + 平台 10 = 100
 * 产出 = 评级 S/A/B/C/D + 拉切片并发建议（一键写回 HawkConfig.HLS_PREFETCH_PARALLEL）
 */
public final class DeviceBenchmark {
    private static final String KEY_SCORE = "device.score_json";
    private static final int WORK_N = 50_000_000;
    private static final double SINGLE_REF = 0.60; // 秒：TV 及格线
    private static final double MULTI_REF = 0.35;  // 秒：TV 及格线

    private DeviceBenchmark() {}

    public static class Score {
        public long date;
        public int total;
        public String grade = "—";
        public int cpuSingle, cpuMulti, codec, memory, platform;
        public int cores, totalMB, availMB, sdk;
        public double singleSec, multiSec;
        public List<String> codecs = new ArrayList<>();
        public String arch = "—";
        public boolean aes;
        public int recommendedParallel = 2;
        public String advice = "";
        public List<String> details = new ArrayList<>();
        public long checksum; // 防 JIT 消除跑分循环
    }

    /** 跑分（同步，约 2-8 秒；调用方必须放后台线程） */
    public static Score run(Context ctx) {
        Score s = new Score();
        long seed = System.nanoTime() ^ Process.myPid();

        // 单核：3 次中位数，种子依赖 k 防止循环不变量外提
        long[] times = new long[3];
        long sum = 0;
        for (int k = 0; k < 3; k++) {
            long t = System.nanoTime();
            sum += work(WORK_N, seed + k);
            times[k] = System.nanoTime() - t;
        }
        Arrays.sort(times);
        s.singleSec = times[1] / 1e9;

        // 多核：每核各跑 1/4 工作量，各写独立槽位，取最快一轮
        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        s.cores = cores;
        int per = WORK_N / 4;
        long best = Long.MAX_VALUE;
        for (int r = 0; r < 3; r++) {
            final long[] parts = new long[cores];
            Thread[] ts = new Thread[cores];
            for (int i = 0; i < cores; i++) {
                final int idx = i;
                ts[i] = new Thread(() -> parts[idx] = work(per, seed + idx));
            }
            long t = System.nanoTime();
            for (Thread th : ts) th.start();
            for (Thread th : ts) {
                try { th.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            best = Math.min(best, System.nanoTime() - t);
            for (long p : parts) sum += p;
        }
        s.checksum = sum;
        s.multiSec = best / 1e9;

        // 硬解能力
        s.codecs = hardwareCodecs();
        int codecScore = 0;
        for (String c : s.codecs) {
            if (c.equals("H.264")) codecScore += 8;
            else if (c.equals("HEVC")) codecScore += 7;
            else if (c.equals("VP9")) codecScore += 5;
            else if (c.equals("AV1")) codecScore += 5;
        }

        // 内存（TV 分档：4GB 就算大）
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(mi);
        s.totalMB = (int) (mi.totalMem / 1048576L);
        s.availMB = (int) (mi.availMem / 1048576L);
        int memScore = (s.totalMB >= 8192 ? 9 : s.totalMB >= 4096 ? 8 : s.totalMB >= 2048 ? 6 : 4)
                      + (s.availMB >= 3072 ? 6 : s.availMB >= 1536 ? 5 : s.availMB >= 512 ? 3 : 2);

        // 平台特性
        String abi = Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : Build.CPU_ABI;
        s.arch = abi;
        s.sdk = Build.VERSION.SDK_INT;
        s.aes = hasAES();
        int platformScore = (abi.contains("64") ? 5 : 2) + (s.aes ? 3 : 0)
                          + (s.sdk >= 30 ? 2 : s.sdk >= 26 ? 1 : 0);

        s.cpuSingle = clamp((int) Math.round(30.0 * SINGLE_REF / Math.max(0.01, s.singleSec)), 3, 30);
        s.cpuMulti = clamp((int) Math.round(20.0 * MULTI_REF / Math.max(0.01, s.multiSec)), 3, 20);
        s.codec = codecScore;
        s.memory = memScore;
        s.platform = platformScore;
        s.total = s.cpuSingle + s.cpuMulti + s.codec + s.memory + s.platform;
        s.grade = s.total >= 85 ? "S" : s.total >= 70 ? "A" : s.total >= 55 ? "B" : s.total >= 40 ? "C" : "D";

        // 拉切片线程定义
        int p = 2;
        if (s.cpuSingle >= 26) p += 2;
        else if (s.cpuSingle >= 20) p += 1;
        if (s.cpuMulti >= 14) p += 1;
        if (s.memory >= 11) p += 1;
        // 硬解覆盖不足，软解抢 CPU：缺 H.264 硬解压到 3，部分覆盖压到 4
        if (s.codec < 8) p = Math.min(p, 3);
        else if (s.codec < 15) p = Math.min(p, 4);
        s.recommendedParallel = clamp(p, 1, 6);

        s.details.add(String.format("单核 %.3fs（TV 基准 %.2fs）", s.singleSec, SINGLE_REF));
        s.details.add(String.format("多核 %.3fs（%d 核）", s.multiSec, cores));
        s.details.add(s.codecs.isEmpty() ? "未检出硬解" : "硬解 " + join(s.codecs, "/"));
        s.details.add("内存 " + s.totalMB / 1024 + "GB · 可用 " + s.availMB / 1024 + "GB");
        s.details.add(abi + " · " + (s.aes ? "AES 硬件加速" : "无 AES 加速") + " · Android " + s.sdk);

        List<String> notes = new ArrayList<>();
        if (s.codecs.contains("H.264") && s.codecs.contains("HEVC")) {
            notes.add("H.264/HEVC 走硬解，CPU 压力小，可保持推荐并发。");
        } else if (s.codecs.contains("H.264")) {
            notes.add("仅 H.264 有硬解；HEVC/VP9 片源走软解会抢 CPU，4K/HDR 建议并发再降 1 档。");
        } else if (s.codecs.isEmpty()) {
            notes.add("未检出可用硬解，全部软解；建议并发不超过 3，优先保证解码。");
        } else {
            notes.add("硬解仅覆盖 " + join(s.codecs, "/") + "；常见片源可能软解，并发已压到 4 路以内。");
        }
        if (s.availMB < 1024) notes.add("可用内存偏紧，预取缓存会被 LRU 提前淘汰，建议并发取低档。");
        if (s.cpuSingle < 15) notes.add("单核偏弱：解复用是瓶颈，提高并发反而增加卡顿，别盲目拉满。");
        int cur = HawkUtils.getHlsPrefetchParallel();
        notes.add("推荐拉切片并发 " + s.recommendedParallel + " 路（当前 " + cur + " 路），可一键应用。");
        s.advice = join(notes, " ");
        s.date = System.currentTimeMillis();
        save(s);
        return s;
    }

    public static Score load() {
        try {
            String json = Hawk.get(KEY_SCORE, "");
            if (json == null || json.isEmpty()) return null;
            return new Gson().fromJson(json, Score.class);
        } catch (Exception e) {
            return null;
        }
    }

    private static void save(Score s) {
        try { Hawk.put(KEY_SCORE, new Gson().toJson(s)); } catch (Exception ignored) {}
    }

    /** 应用推荐并发到预取器读取的键 */
    public static void applyParallel(Score s) {
        if (s == null) return;
        Hawk.put(HawkConfig.HLS_PREFETCH_PARALLEL, s.recommendedParallel);
    }

    // ---- 跑分核心：运行时种子 + checksum，防止 JIT 常量折叠/死代码消除 ----
    private static long work(int n, long seed) {
        long x = seed;
        double f = 1.0;
        for (int i = 0; i < n; i++) {
            x = x * 6364136223846793005L + 1442695040888963407L;
            x ^= x >>> 27;
            f += (i % 97) * 0.5;
            if ((x & 7) == 0) f -= 0.25;
        }
        return x ^ Double.doubleToRawLongBits(f);
    }

    private static List<String> hardwareCodecs() {
        List<String> out = new ArrayList<>();
        String[][] table = {
            {"H.264", "video/avc"},
            {"HEVC", "video/hevc"},
            {"VP9", "video/x-vnd.on2.vp9"},
            {"AV1", "video/av01"}
        };
        try {
            MediaCodecList list = new MediaCodecList(MediaCodecList.ALL_CODECS);
            for (MediaCodecInfo info : list.getCodecInfos()) {
                if (info.isEncoder()) continue;
                String name = info.getName().toLowerCase();
                boolean hw = false;
                try { hw = info.isHardwareAccelerated(); } catch (Throwable ignored) {}
                // 厂商 OMX 硬解有时不报 hardware flag，按名字兜底（排除 google 软解与 sw）
                if (!hw && !name.contains("software") && !name.contains(".sw") && !name.contains("omx.google")) hw = true;
                if (!hw) continue;
                String[] types;
                try { types = info.getSupportedTypes(); } catch (Throwable e) { continue; }
                for (String t : types) {
                    for (String[] pair : table) {
                        if (t.equalsIgnoreCase(pair[1]) && !out.contains(pair[0])) out.add(pair[0]);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static boolean hasAES() {
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader("/proc/cpuinfo"));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.toLowerCase().contains("aes")) return true;
            }
        } catch (Throwable ignored) {
        } finally {
            if (r != null) try { r.close(); } catch (Throwable ignored) {}
        }
        return false;
    }

    private static int clamp(int v, int lo, int hi) { return Math.min(hi, Math.max(lo, v)); }
    private static String join(List<String> l, String sep) {
        StringBuilder b = new StringBuilder();
        for (String s : l) { if (b.length() > 0) b.append(sep); b.append(s); }
        return b.toString();
    }
}
