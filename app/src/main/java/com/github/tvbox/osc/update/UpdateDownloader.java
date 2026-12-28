package com.github.tvbox.osc.update;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import com.github.tvbox.osc.util.LOG;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 应用内 APK 下载器：
 * <ul>
 *   <li>优先复用已通过 SHA-256 校验的本地缓存，避免重复下载；</li>
 *   <li>多镜像（GitHub 直连 + 加速镜像）自动容错切换；</li>
 *   <li>流式写盘并同步计算 SHA-256，校验通过后原子重命名；</li>
 *   <li>支持随时取消并清理临时文件。</li>
 * </ul>
 */
public final class UpdateDownloader {

    public interface Callback {
        void onProgress(int percent, long downloadedBytes, long totalBytes);

        void onSuccess(File apkFile);

        void onFailed(String reason);

        void onCancelled();
    }

    public static final class DownloadHandle {
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private volatile Call activeCall;

        public void cancel() {
            cancelled.set(true);
            Call c = activeCall;
            if (c != null) {
                try {
                    c.cancel();
                } catch (Throwable ignored) {
                }
            }
        }

        public boolean isCancelled() {
            return cancelled.get();
        }
    }

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static volatile Handler mainHandler;
    private static volatile OkHttpClient client;

    private UpdateDownloader() {
    }

    private static void postMain(Runnable r) {
        if (mainHandler == null) {
            synchronized (UpdateDownloader.class) {
                if (mainHandler == null) {
                    mainHandler = new Handler(Looper.getMainLooper());
                }
            }
        }
        mainHandler.post(r);
    }

    static OkHttpClient client() {
        if (client == null) {
            synchronized (UpdateDownloader.class) {
                if (client == null) {
                    client = new OkHttpClient.Builder()
                            .connectTimeout(10, TimeUnit.SECONDS)
                            .readTimeout(30, TimeUnit.SECONDS)
                            .followRedirects(true)
                            .followSslRedirects(false)
                            .build();
                }
            }
        }
        return client;
    }

    /**
     * 选择安装包存放目录：
     * <ul>
     *   <li>API &lt; 24（Android 5.x/6.x）：安装器通过 {@code file://} URI 跨 UID 读取，
     *       优先使用外部缓存目录 {@code externalCacheDir/updates/}；外部缓存不可用时回退到私有缓存目录。</li>
     *   <li>API &gt;= 24（Android 7.0+）：通过 FileProvider 临时授权读取，保持在私有缓存目录内。</li>
     * </ul>
     */
    static File resolveUpdateDir(File internalCacheDir, File externalCacheDir, int sdkInt) {
        if (sdkInt < Build.VERSION_CODES.N && externalCacheDir != null) {
            File extDir = new File(externalCacheDir, "updates");
            if ((extDir.isDirectory() || extDir.mkdirs()) && extDir.canWrite()) {
                return extDir;
            }
        }
        File internalDir = new File(internalCacheDir, "updates");
        if (!internalDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            internalDir.mkdirs();
        }
        return internalDir;
    }

    /**
     * API &lt; 24 回退到应用私有缓存目录时，放开父目录的跨 UID 遍历权限与 APK 文件的全局可读权限，
     * 避免系统 PackageInstaller 跨 UID 打开 {@code file://} 失败。
     */
    static void ensureReadableForLegacyInstaller(File internalCacheDir, File apkFile, int sdkInt) {
        if (sdkInt >= Build.VERSION_CODES.N || apkFile == null || !apkFile.isFile()) {
            return;
        }
        try {
            File parent = apkFile.getParentFile();
            boolean inInternalCache = false;
            if (internalCacheDir != null) {
                String internalPath = internalCacheDir.getCanonicalPath();
                String apkPath = apkFile.getCanonicalPath();
                inInternalCache = apkPath.startsWith(internalPath + File.separator);
            }
            if (inInternalCache) {
                //noinspection ResultOfMethodCallIgnored
                internalCacheDir.setExecutable(true, false);
                if (parent != null) {
                    //noinspection ResultOfMethodCallIgnored
                    parent.setExecutable(true, false);
                }
                //noinspection ResultOfMethodCallIgnored
                apkFile.setReadable(true, false);
            }
        } catch (Throwable ignored) {
        }
    }

    public static File getTargetApkFile(Context context, int versionCode) {
        File dir = resolveUpdateDir(context.getCacheDir(), context.getExternalCacheDir(), Build.VERSION.SDK_INT);
        return new File(dir, "SummerTV-update-" + versionCode + ".apk");
    }

    public static DownloadHandle download(final Context context, final UpdateInfo info, final Callback callback) {
        final DownloadHandle handle = new DownloadHandle();
        final Context appCtx = context.getApplicationContext();
        IO.execute(() -> {
            File target = getTargetApkFile(appCtx, info.versionCode);
            String expectedSha = info.sha256 == null ? "" : info.sha256.trim().toLowerCase(Locale.ROOT);
            // 1. 复用已校验完整的本地缓存
            if (target.isFile() && target.length() > 0 && verifySha256(target, expectedSha)) {
                ensureReadableForLegacyInstaller(appCtx.getCacheDir(), target, Build.VERSION.SDK_INT);
                postMain(() -> {
                    if (!handle.isCancelled()) {
                        callback.onProgress(100, target.length(), target.length());
                        callback.onSuccess(target);
                    }
                });
                return;
            }
            cleanupOldApks(target.getParentFile(), target.getName());

            List<String> prefixes = UpdateMirrors.candidates(info.apkUrl);
            String lastError = "下载失败";
            for (String prefix : prefixes) {
                if (handle.isCancelled()) {
                    postMain(callback::onCancelled);
                    return;
                }
                String url = prefix + info.apkUrl;
                File partFile = new File(target.getParentFile(), target.getName() + ".part");
                try {
                    if (partFile.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        partFile.delete();
                    }
                    Request request = new Request.Builder().url(url).get().build();
                    Call call = client().newCall(request);
                    handle.activeCall = call;
                    try (Response response = call.execute()) {
                        ResponseBody body = response.body();
                        if (!response.isSuccessful() || body == null) {
                            lastError = "HTTP " + response.code();
                            LOG.e("Update download HTTP " + response.code() + " via " + (prefix.isEmpty() ? "github" : prefix));
                            continue;
                        }
                        long total = body.contentLength();
                        long downloaded = 0;
                        int lastPercent = -1;
                        long lastNotifyMs = 0;
                        MessageDigest md = MessageDigest.getInstance("SHA-256");
                        byte[] buf = new byte[16 * 1024];
                        try (InputStream in = body.byteStream();
                             FileOutputStream fos = new FileOutputStream(partFile)) {
                            int n;
                            while ((n = in.read(buf)) != -1) {
                                if (handle.isCancelled()) {
                                    break;
                                }
                                fos.write(buf, 0, n);
                                md.update(buf, 0, n);
                                downloaded += n;
                                int percent = total > 0 ? (int) Math.min(99, (downloaded * 100L) / total) : -1;
                                long now = System.currentTimeMillis();
                                if (percent != lastPercent || now - lastNotifyMs >= 250) {
                                    lastPercent = percent;
                                    lastNotifyMs = now;
                                    final int p = percent;
                                    final long d = downloaded;
                                    final long t = total;
                                    postMain(() -> {
                                        if (!handle.isCancelled()) {
                                            callback.onProgress(p, d, t);
                                        }
                                    });
                                }
                            }
                            fos.flush();
                        }
                        if (handle.isCancelled()) {
                            //noinspection ResultOfMethodCallIgnored
                            partFile.delete();
                            postMain(callback::onCancelled);
                            return;
                        }
                        String actualSha = bytesToHex(md.digest());
                        if (!expectedSha.isEmpty() && !expectedSha.equalsIgnoreCase(actualSha)) {
                            //noinspection ResultOfMethodCallIgnored
                            partFile.delete();
                            lastError = "安装包校验失败";
                            LOG.e("Update sha256 mismatch via " + (prefix.isEmpty() ? "github" : prefix)
                                    + ": expected=" + expectedSha + ", actual=" + actualSha);
                            continue;
                        }
                        if (target.exists()) {
                            //noinspection ResultOfMethodCallIgnored
                            target.delete();
                        }
                        if (!partFile.renameTo(target)) {
                            //noinspection ResultOfMethodCallIgnored
                            partFile.delete();
                            lastError = "保存安装包失败";
                            continue;
                        }
                        ensureReadableForLegacyInstaller(appCtx.getCacheDir(), target, Build.VERSION.SDK_INT);
                        UpdateMirrors.remember(prefix);
                        final long finalSize = target.length();
                        postMain(() -> {
                            if (!handle.isCancelled()) {
                                callback.onProgress(100, finalSize, finalSize);
                                callback.onSuccess(target);
                            }
                        });
                        return;
                    }
                } catch (Throwable th) {
                    //noinspection ResultOfMethodCallIgnored
                    partFile.delete();
                    if (handle.isCancelled()) {
                        postMain(callback::onCancelled);
                        return;
                    }
                    lastError = th.getMessage() == null ? th.getClass().getSimpleName() : th.getMessage();
                    LOG.e("Update download failed via " + (prefix.isEmpty() ? "github" : prefix) + ": " + lastError);
                } finally {
                    handle.activeCall = null;
                }
            }
            final String err = lastError;
            postMain(() -> {
                if (!handle.isCancelled()) {
                    callback.onFailed(err);
                }
            });
        });
        return handle;
    }

    static boolean verifySha256(File file, String expectedHex) {
        if (file == null || !file.isFile() || expectedHex == null || expectedHex.length() != 64) {
            return false;
        }
        try (InputStream in = new FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
            return expectedHex.equalsIgnoreCase(bytesToHex(md.digest()));
        } catch (Throwable th) {
            return false;
        }
    }

    private static void cleanupOldApks(File dir, String keepName) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (!f.getName().equals(keepName)) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
