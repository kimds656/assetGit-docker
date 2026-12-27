package com.assetgit.core.notify;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;

@Mapper
public interface ProjectNotifyMapper {
    record Row(String repoFullName, String emails, String events, boolean enabled, OffsetDateTime lastSentAt,
               String lastResult, String updatedBy, OffsetDateTime updatedAt) {}

    @Select("SELECT * FROM scm_project_notify WHERE repo_full_name = #{repo}")
    Row find(@Param("repo") String repoFullName);

    @Insert("""
            INSERT INTO scm_project_notify (repo_full_name, emails, events, enabled, updated_by, updated_at)
            VALUES (#{repo}, #{emails}, #{events}, #{enabled}, #{actor}, now())
            ON CONFLICT (repo_full_name) DO UPDATE
               SET emails = EXCLUDED.emails, events = EXCLUDED.events, enabled = EXCLUDED.enabled,
                   updated_by = EXCLUDED.updated_by, updated_at = now()
            """)
    void upsert(@Param("repo") String repo, @Param("emails") String emails, @Param("events") String events,
                @Param("enabled") boolean enabled, @Param("actor") String actor);

    @Update("UPDATE scm_project_notify SET last_sent_at = now(), last_result = #{result} WHERE repo_full_name = #{repo}")
    void markSent(@Param("repo") String repo, @Param("result") String result);
}
