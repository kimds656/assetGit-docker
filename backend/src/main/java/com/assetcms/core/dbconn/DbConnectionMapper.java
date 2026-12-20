package com.assetcms.core.dbconn;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface DbConnectionMapper {
    String COLS = """
            conn_id, system_id, env_code, db_type, jdbc_url, username, password_enc, description,
            secret_prefix, sync_target, enabled, last_test_result, last_test_at, last_sync_at, updated_by, updated_at
            """;

    @Select("SELECT " + COLS + " FROM scm_db_connection WHERE (#{systemId}::text IS NULL OR system_id = #{systemId}) ORDER BY system_id, env_code")
    List<DbConnectionRow> list(@Param("systemId") String systemId);

    @Select("SELECT " + COLS + " FROM scm_db_connection WHERE conn_id = #{id}")
    DbConnectionRow find(@Param("id") long id);

    /** 새 conn_id 를 돌려준다(PostgreSQL RETURNING). */
    @Select("""
            INSERT INTO scm_db_connection (system_id, env_code, db_type, jdbc_url, username, password_enc,
                                           description, secret_prefix, sync_target, enabled, updated_by)
            VALUES (#{r.systemId}, #{r.envCode}, #{r.dbType}, #{r.jdbcUrl}, #{r.username}, #{r.passwordEnc},
                    #{r.description}, #{r.secretPrefix}, #{r.syncTarget}, #{r.enabled}, #{r.updatedBy})
            RETURNING conn_id
            """)
    @Options(flushCache = Options.FlushCachePolicy.TRUE)
    long insert(@Param("r") DbConnectionRow row);

    /** passwordEnc 가 null 이면 비밀번호는 그대로 둔다. */
    @Update("""
            UPDATE scm_db_connection SET
                env_code = #{r.envCode}, db_type = #{r.dbType}, jdbc_url = #{r.jdbcUrl}, username = #{r.username},
                password_enc = COALESCE(#{r.passwordEnc}, password_enc), description = #{r.description},
                secret_prefix = #{r.secretPrefix}, sync_target = #{r.syncTarget}, enabled = #{r.enabled},
                updated_by = #{r.updatedBy}, updated_at = now()
             WHERE conn_id = #{r.connId}
            """)
    int update(@Param("r") DbConnectionRow row);

    @Delete("DELETE FROM scm_db_connection WHERE conn_id = #{id}")
    int delete(@Param("id") long id);

    @Update("UPDATE scm_db_connection SET last_test_result = #{result}, last_test_at = now() WHERE conn_id = #{id}")
    void recordTest(@Param("id") long id, @Param("result") String result);

    @Update("UPDATE scm_db_connection SET last_sync_at = now() WHERE conn_id = #{id}")
    void recordSync(@Param("id") long id);

}
