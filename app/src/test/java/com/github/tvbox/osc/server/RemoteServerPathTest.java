package com.github.tvbox.osc.server;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

import static org.junit.Assert.*;

/** 本地服务写接口：阻止 ../ 路径穿越、非法文件名与删除根目录。 */
public class RemoteServerPathTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void resolvesNormalPathWithinRoot() throws Exception {
        File root = tmp.newFolder("root");
        File sub = RemoteServer.resolveSubPath(root, "/a/b");
        assertEquals(new File(root, "a/b").getCanonicalPath(), sub.getCanonicalPath());
        assertEquals(root.getCanonicalPath(), RemoteServer.resolveSubPath(root, "").getCanonicalPath());
    }

    @Test
    public void rejectsTraversalAndIllegalNames() throws Exception {
        File root = tmp.newFolder("root");
        assertThrows(Exception.class, () -> RemoteServer.resolveSubPath(root, "../escape"));
        assertThrows(Exception.class, () -> RemoteServer.resolveWithin(root, "a/../../escape"));
        assertThrows(Exception.class, () -> RemoteServer.resolveWithin(root, "a\\b"));
        assertThrows(Exception.class, () -> RemoteServer.resolveWithin(root, "a\0b"));
        assertFalse(RemoteServer.isSafeFileName("../evil"));
        assertFalse(RemoteServer.isSafeFileName(".."));
        assertFalse(RemoteServer.isSafeFileName("a/b"));
        assertTrue(RemoteServer.isSafeFileName("film.zip"));
        assertThrows(Exception.class, () -> RemoteServer.resolveChildFile(root, "", "../evil.txt"));
        assertThrows(Exception.class, () -> RemoteServer.resolveChildFile(root, "sub", "a/b"));
    }

    @Test
    public void forbidsDeletingRoot() throws Exception {
        File root = tmp.newFolder("root");
        assertThrows(Exception.class, () -> RemoteServer.resolveDeletablePath(root, ""));
        assertThrows(Exception.class, () -> RemoteServer.resolveDeletablePath(root, "."));
        assertThrows(Exception.class, () -> RemoteServer.resolveDeletablePath(root, "../outside"));
        assertEquals(new File(root, "sub").getCanonicalPath(),
                RemoteServer.resolveDeletablePath(root, "sub").getCanonicalPath());
    }
}
