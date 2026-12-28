package com.github.tvbox.osc.update;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class UpdateDownloaderTest {

    @Test
    public void verifySha256MatchesValidFileAndRejectsMismatch() throws Exception {
        File tmp = File.createTempFile("summertv-update-test", ".apk");
        try {
            byte[] payload = "SummerTV-InAppUpdate-TestPayload-v1.0.26".getBytes("UTF-8");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(payload);
            }
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String expected = UpdateDownloader.bytesToHex(md.digest(payload));

            assertEquals(64, expected.length());
            assertTrue(UpdateDownloader.verifySha256(tmp, expected));
            assertTrue(UpdateDownloader.verifySha256(tmp, expected.toUpperCase()));
            assertFalse(UpdateDownloader.verifySha256(tmp, "0000000000000000000000000000000000000000000000000000000000000000"));
            assertFalse(UpdateDownloader.verifySha256(tmp, "short"));
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    @Test
    public void selectVariantPicksMatchingFlavor() {
        UpdateInfo info = new UpdateInfo();
        info.versionCode = 27;
        info.apks = new HashMap<>();
        UpdateInfo.Asset a = new UpdateInfo.Asset();
        a.url = "https://github.com/10000ge10000/Summer-Tv/releases/download/v1.0.27/SummerTV-v1.0.27-universal.apk";
        a.sha256 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        info.apks.put("universalGenericNormal", a);

        info.selectVariant("universalGenericNormal");
        assertEquals(a.url, info.apkUrl);
        assertEquals(a.sha256, info.sha256);
        assertTrue(info.isValid());
    }

    @Test
    public void downloaderDisablesSslDowngradeRedirects() {
        assertTrue(UpdateDownloader.client().followRedirects());
        assertFalse(UpdateDownloader.client().followSslRedirects());
    }

    @Test
    public void resolveUpdateDirUsesExternalCacheBelowApi24AndInternalOnApi24Plus() throws Exception {
        Path internal = Files.createTempDirectory("summertv-internal-cache");
        Path external = Files.createTempDirectory("summertv-external-cache");
        try {
            File dirApi21 = UpdateDownloader.resolveUpdateDir(internal.toFile(), external.toFile(), 21);
            assertEquals(new File(external.toFile(), "updates").getCanonicalPath(), dirApi21.getCanonicalPath());

            File dirApi23Fallback = UpdateDownloader.resolveUpdateDir(internal.toFile(), null, 23);
            assertEquals(new File(internal.toFile(), "updates").getCanonicalPath(), dirApi23Fallback.getCanonicalPath());

            File dirApi24 = UpdateDownloader.resolveUpdateDir(internal.toFile(), external.toFile(), 24);
            assertEquals(new File(internal.toFile(), "updates").getCanonicalPath(), dirApi24.getCanonicalPath());
        } finally {
            deleteRecursively(internal);
            deleteRecursively(external);
        }
    }

    @Test
    public void legacyPrivateFallbackGrantsWorldExecuteAndReadPermissions() throws Exception {
        Path internal = Files.createTempDirectory("summertv-priv-cache");
        try {
            File updatesDir = new File(internal.toFile(), "updates");
            assertTrue(updatesDir.mkdirs());
            File apk = new File(updatesDir, "SummerTV-update-27.apk");
            try (FileOutputStream fos = new FileOutputStream(apk)) {
                fos.write("apk".getBytes("UTF-8"));
            }

            // 模拟 Android 私有目录 0700 / 文件 0600
            Files.setPosixFilePermissions(internal, EnumSet.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
            Files.setPosixFilePermissions(updatesDir.toPath(), EnumSet.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
            Files.setPosixFilePermissions(apk.toPath(), EnumSet.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));

            // API 24+ 不应放开全局权限
            UpdateDownloader.ensureReadableForLegacyInstaller(internal.toFile(), apk, 24);
            assertFalse(Files.getPosixFilePermissions(apk.toPath()).contains(PosixFilePermission.OTHERS_READ));

            // API < 24 回退私有目录时应放开目录遍历与文件可读权限
            UpdateDownloader.ensureReadableForLegacyInstaller(internal.toFile(), apk, 22);
            Set<PosixFilePermission> internalPerms = Files.getPosixFilePermissions(internal);
            Set<PosixFilePermission> updatesPerms = Files.getPosixFilePermissions(updatesDir.toPath());
            Set<PosixFilePermission> apkPerms = Files.getPosixFilePermissions(apk.toPath());
            assertTrue(internalPerms.contains(PosixFilePermission.OTHERS_EXECUTE));
            assertTrue(updatesPerms.contains(PosixFilePermission.OTHERS_EXECUTE));
            assertTrue(apkPerms.contains(PosixFilePermission.OTHERS_READ));
        } finally {
            deleteRecursively(internal);
        }
    }

    @Test
    public void pendingInstallStateTracksAndClearsProperly() throws Exception {
        File tmp = File.createTempFile("summertv-pending", ".apk");
        try {
            UpdateManager.clearPendingInstall();
            assertFalse(UpdateManager.hasPendingInstall());
            UpdateManager.setPendingInstall(tmp, new UpdateInfo());
            assertTrue(UpdateManager.hasPendingInstall());
            UpdateManager.clearPendingInstall();
            assertFalse(UpdateManager.hasPendingInstall());
            assertFalse(UpdateManager.isPendingExpired(1000L, 1000L + 5000L));
            assertTrue(UpdateManager.isPendingExpired(1000L, 1000L + UpdateManager.PENDING_INSTALL_TTL_MS + 1L));
            assertTrue(UpdateManager.isPendingExpired(0L, 1000L));
            assertTrue(UpdateManager.isPendingExpired(2000L, 1000L));
        } finally {
            UpdateManager.clearPendingInstall();
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    @Test
    public void resolveUpdateDirFallsBackWhenExternalCacheNotWritable() throws Exception {
        Path internal = Files.createTempDirectory("summertv-internal-ro");
        Path external = Files.createTempDirectory("summertv-external-ro");
        File extUpdates = new File(external.toFile(), "updates");
        assertTrue(extUpdates.mkdirs());
        try {
            // 模拟外置缓存目录只读（部分 Android 5/6 盒子挂载异常场景）
            assertTrue(extUpdates.setWritable(false));
            if (!extUpdates.canWrite()) {
                File dir = UpdateDownloader.resolveUpdateDir(internal.toFile(), external.toFile(), 22);
                assertEquals(new File(internal.toFile(), "updates").getCanonicalPath(), dir.getCanonicalPath());
            }
        } finally {
            //noinspection ResultOfMethodCallIgnored
            extUpdates.setWritable(true);
            deleteRecursively(internal);
            deleteRecursively(external);
        }
    }

    private static void deleteRecursively(Path root) throws Exception {
        if (!Files.exists(root)) return;
        try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (Exception ignored) {
                }
            });
        }
    }
}
