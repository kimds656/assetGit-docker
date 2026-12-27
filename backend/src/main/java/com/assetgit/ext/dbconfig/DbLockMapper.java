package com.assetgit.ext.dbconfig;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface DbLockMapper {
    @Select("""
            SELECT system_id, object_key, holder, branch, locked_at FROM scm_db_lock
            WHERE system_id = #{systemId} ORDER BY locked_at DESC
            """)
    List<DbLockRow> list(@Param("systemId") String systemId);

    @Select("SELECT system_id, object_key, holder, branch, locked_at FROM scm_db_lock WHERE system_id = #{systemId} AND object_key = #{key}")
    DbLockRow find(@Param("systemId") String systemId, @Param("key") String objectKey);

    /** 비어 있을 때만 잡는다. 이미 있으면 0(동시에 두 사람이 눌러도 한 사람만 성공). */
    @Insert("""
            INSERT INTO scm_db_lock (system_id, object_key, holder, branch) VALUES (#{systemId}, #{key}, #{holder}, #{branch})
            ON CONFLICT (system_id, object_key) DO NOTHING
            """)
    int tryInsert(@Param("systemId") String systemId, @Param("key") String objectKey,
                  @Param("holder") String holder, @Param("branch") String branch);

    /** 내 선점의 브랜치만 바꾼다. */
    @Update("UPDATE scm_db_lock SET branch = #{branch} WHERE system_id = #{systemId} AND object_key = #{key} AND holder = #{holder}")
    int changeBranch(@Param("systemId") String systemId, @Param("key") String objectKey,
                     @Param("holder") String holder, @Param("branch") String branch);

    @Delete("DELETE FROM scm_db_lock WHERE system_id = #{systemId} AND object_key = #{key}")
    int delete(@Param("systemId") String systemId, @Param("key") String objectKey);

    /** PR 병합 시 그 브랜치의 선점을 모두 푼다. 풀린 키 목록을 돌려준다. */
    @Select("DELETE FROM scm_db_lock WHERE system_id = #{systemId} AND branch = #{branch} RETURNING object_key")
    @Options(flushCache = Options.FlushCachePolicy.TRUE)
    List<String> deleteByBranch(@Param("systemId") String systemId, @Param("branch") String branch);
}
