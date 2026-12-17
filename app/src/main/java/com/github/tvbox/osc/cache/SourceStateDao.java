package com.github.tvbox.osc.cache;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

@Dao
public interface SourceStateDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    long insertIfAbsent(SourceState state);

    @Query("select * from sourceState order by rowid")
    List<SourceState> getAll();

    @Query("select * from sourceState where enabled=1 order by rowid")
    List<SourceState> getEnabled();

    @Query("select * from sourceState where siteKey=:key limit 1")
    SourceState get(String key);

    @Query("update sourceState set lastCheck=:ts, lastOk=:ok, latencyMs=:lat, vodCount=:cnt, " +
            "failStreak=case when :ok=1 then 0 else failStreak+1 end, ts=:ts where siteKey=:key")
    void recordCheck(String key, long ts, int ok, int lat, int cnt);

    /** 备用源顶替：写 verified 来源，下次生效。 */
    @Query("update sourceState set name=:name, api=:api, domain=:domain, origin='verified', " +
            "enabled=1, lastOk=1, failStreak=0, ts=:ts where siteKey=:key")
    void replaceWith(String key, String name, String api, String domain, long ts);

    /** 回滚到内置基线 */
    @Query("update sourceState set name=:name, api=:api, domain=:domain, origin='builtin', " +
            "enabled=1, lastOk=1, failStreak=0, ts=:ts where siteKey=:key")
    void restoreBuiltin(String key, String name, String api, String domain, long ts);

    @Query("delete from sourceState")
    void clear();
}
