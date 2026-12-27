package com.assetgit.core.notice;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

@Mapper
public interface NoticeMapper {
    record Row(long noticeId, String systemId, String kind, String level, String title, String body, String link,
               String createdBy, OffsetDateTime createdAt, String talkResult) {}

    final class New {
        public Long noticeId;
        public String systemId, kind, level, title, body, link, createdBy;
    }

    @Insert("""
            INSERT INTO scm_notice (system_id, kind, level, title, body, link, created_by)
            VALUES (#{systemId}, #{kind}, #{level}, #{title}, #{body}, #{link}, #{createdBy})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "noticeId", keyColumn = "notice_id")
    void insert(New n);

    @Update("UPDATE scm_notice SET talk_result = #{result} WHERE notice_id = #{id}")
    void markTalk(@Param("id") long id, @Param("result") String result);

    @Select("""
            <script>
            SELECT * FROM scm_notice
            <where><if test="systemId != null">system_id = #{systemId} OR system_id IS NULL</if></where>
            ORDER BY created_at DESC LIMIT #{limit}
            </script>
            """)
    List<Row> list(@Param("systemId") String systemId, @Param("limit") int limit);
}
