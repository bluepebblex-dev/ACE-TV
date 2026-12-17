package com.github.tvbox.osc.util;

import com.github.tvbox.osc.cache.SourceState;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * 顶替决策引擎单测（纯逻辑，不联网、不写库）。
 *
 * 覆盖：
 * - builtin 源连续失败达阈值 → 顶替，且备用源跨域名
 * - 未达阈值 / 本轮成功 → 不动
 * - verified 源失败 → 回滚基线
 * - 两个失效源不会顶替成同一个备用源
 * - 自定义源（非基线 key）不参与顶替
 */
public class SourceFailoverTest {

    private static SourceCheckService.Result fail(String key, String domain) {
        return new SourceCheckService.Result(key, key, domain, false, 500, 0, "片库为空");
    }
    private static SourceCheckService.Result ok(String key, String domain) {
        return new SourceCheckService.Result(key, key, domain, true, 300, 100000, "正常");
    }
    private static SourceState state(String key, String api, String origin, int failStreak) {
        SourceState s = SourceState.create(key, key, api, System.currentTimeMillis() / 1000);
        s.origin = origin;
        s.failStreak = failStreak;
        return s;
    }
    private static final String BUILTIN_API = "https://tv2.910501.xyz/clean/dyttzy/?ac=list";

    @Test
    public void builtinFailedReachesThreshold_shouldReplace() {
        Map<String, SourceCheckService.Result> results = new HashMap<>();
        results.put("dyttzy", fail("dyttzy", "tv2.910501.xyz"));
        List<SourceState> states = Arrays.asList(state("dyttzy", BUILTIN_API, "builtin", 2));

        List<SourceFailover.Action> actions = SourceFailover.evaluate(results, states, 2);
        assertEquals(1, actions.size());
        assertEquals(SourceFailover.Type.REPLACE, actions.get(0).type);
        assertEquals("dyttzy", actions.get(0).key);
        assertNotEquals("tv2.910501.xyz", SourceState.domainOf(actions.get(0).toApi));
    }

    @Test
    public void belowThreshold_shouldNotReplace() {
        Map<String, SourceCheckService.Result> results = new HashMap<>();
        results.put("dyttzy", fail("dyttzy", "tv2.910501.xyz"));
        List<SourceState> states = Arrays.asList(state("dyttzy", BUILTIN_API, "builtin", 1));

        assertTrue(SourceFailover.evaluate(results, states, 2).isEmpty());
    }

    @Test
    public void thisRoundOk_shouldNotReplace() {
        Map<String, SourceCheckService.Result> results = new HashMap<>();
        results.put("dyttzy", ok("dyttzy", "tv2.910501.xyz"));
        List<SourceState> states = Arrays.asList(state("dyttzy", BUILTIN_API, "builtin", 5));

        assertTrue(SourceFailover.evaluate(results, states, 2).isEmpty());
    }

    @Test
    public void verifiedFailed_shouldRestore() {
        Map<String, SourceCheckService.Result> results = new HashMap<>();
        results.put("dyttzy", fail("dyttzy", "www.hongniuzy2.com"));
        String replacedApi = "https://www.hongniuzy2.com/api.php/provide/vod/";
        List<SourceState> states = Arrays.asList(state("dyttzy", replacedApi, "verified", 1));

        List<SourceFailover.Action> actions = SourceFailover.evaluate(results, states, 2);
        assertEquals(1, actions.size());
        assertEquals(SourceFailover.Type.RESTORE, actions.get(0).type);
        assertEquals(BUILTIN_API, actions.get(0).toApi);
    }

    @Test
    public void twoFailedSources_shouldPickDistinctBackups() {
        Map<String, SourceCheckService.Result> results = new HashMap<>();
        results.put("dyttzy", fail("dyttzy", "tv2.910501.xyz"));
        results.put("bfzy", fail("bfzy", "tv2.910501.xyz"));
        List<SourceState> states = Arrays.asList(
                state("dyttzy", BUILTIN_API, "builtin", 3),
                state("bfzy", "https://tv2.910501.xyz/clean/bfzy/?ac=list", "builtin", 3));

        List<SourceFailover.Action> actions = SourceFailover.evaluate(results, states, 2);
        assertEquals(2, actions.size());
        assertNotEquals(actions.get(0).toApi, actions.get(1).toApi);
    }

    @Test
    public void customSourceKey_shouldBeIgnored() {
        Map<String, SourceCheckService.Result> results = new HashMap<>();
        results.put("my_custom", fail("my_custom", "example.com"));
        List<SourceState> states = Arrays.asList(state("my_custom", "https://example.com/api", "builtin", 9));

        assertTrue(SourceFailover.evaluate(results, states, 2).isEmpty());
    }

    @Test
    public void backupPool_allCrossDomain() {
        List<BackupSourcePool.Backup> pool = BackupSourcePool.all();
        assertEquals(7, pool.size());
        Map<String, Boolean> domains = new HashMap<>();
        for (BackupSourcePool.Backup b : pool) {
            assertFalse("备用源不能是内置主域名", "tv2.910501.xyz".equals(b.domain));
            assertNull("备用源域名必须两两不同", domains.put(b.domain, true));
        }
    }
}
