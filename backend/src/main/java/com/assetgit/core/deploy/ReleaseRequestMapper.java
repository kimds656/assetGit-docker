package com.assetgit.core.deploy;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ReleaseRequestMapper {
    String COLS = "request_id, system_id, repo, tag, target_sha, notes, status, requested_by, requested_at, decided_by, decided_at, decision_note, error";

    @Select("SELECT " + COLS + " FROM scm_release_request WHERE repo = #{repo} ORDER BY requested_at DESC LIMIT 50")
    List<ReleaseRequestRow> list(@Param("repo") String repo);

    @Select("SELECT " + COLS + " FROM scm_release_request WHERE status = 'REQUESTED' ORDER BY requested_at")
    List<ReleaseRequestRow> pending();

    @Select("SELECT " + COLS + " FROM scm_release_request WHERE request_id = #{id}")
    ReleaseRequestRow find(@Param("id") long id);

    /** 같은 태그로 열린 요청이 이미 있으면 0(고유 색인). */
    @Select("""
            INSERT INTO scm_release_request (system_id, repo, tag, target_sha, notes, status, requested_by)
            VALUES (#{systemId}, #{repo}, #{tag}, #{sha}, #{notes}, 'REQUESTED', #{by})
            ON CONFLICT DO NOTHING RETURNING request_id
            """)
    @Options(flushCache = Options.FlushCachePolicy.TRUE)
    Long insert(@Param("systemId") String systemId, @Param("repo") String repo, @Param("tag") String tag,
                @Param("sha") String targetSha, @Param("notes") String notes, @Param("by") String requestedBy);

    /** 상태를 from → to 로. 다른 사람이 먼저 바꿨으면 0(승인 두 번 눌림 방지). */
    @Update("""
            UPDATE scm_release_request SET status = #{to}, decided_by = #{by}, decided_at = now(), decision_note = #{note}
            WHERE request_id = #{id} AND status = #{from}
            """)
    int decide(@Param("id") long id, @Param("from") String from, @Param("to") String to,
               @Param("by") String by, @Param("note") String note);

    @Update("UPDATE scm_release_request SET status = #{to}, error = #{error} WHERE request_id = #{id} AND status = 'TAGGING'")
    int finish(@Param("id") long id, @Param("to") String to, @Param("error") String error);
}
