package com.assetgit.core.admin;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

/** 관리 → 사용자(SCM-900). 비밀번호 해시는 목록으로 내보내지 않는다. */
@Mapper
public interface UserAdminMapper {

    record Row(long userId, String loginName, String source, String email, String giteaUsername, String displayName,
               String status, String approvedBy, OffsetDateTime approvedAt, OffsetDateTime createdAt, boolean hasPassword,
               String roles) {}

    String COLS = """
            u.user_id, u.login_name, u.source, u.email, u.gitea_username, u.display_name, u.status, u.approved_by,
            u.approved_at, u.created_at, (u.password_hash IS NOT NULL) AS has_password,
            COALESCE((SELECT string_agg(r.role, ',' ORDER BY r.role) FROM scm_user_role r WHERE r.user_id = u.user_id), '') AS roles
            """;

    @Select("SELECT " + COLS + " FROM scm_user u ORDER BY CASE u.status WHEN 'PENDING' THEN 0 WHEN 'ACTIVE' THEN 1 ELSE 2 END, u.login_name")
    List<Row> list();

    @Select("SELECT " + COLS + " FROM scm_user u WHERE u.user_id = #{id}")
    Row find(@Param("id") long id);

    @Select("SELECT count(*) FROM scm_user WHERE lower(gitea_username) = lower(#{g}) AND user_id <> #{id}")
    int giteaTaken(@Param("g") String giteaUsername, @Param("id") long exceptId);

    @Select("SELECT count(*) FROM scm_user WHERE login_name = #{login}")
    int loginTaken(@Param("login") String login);

    @Insert("""
            INSERT INTO scm_user (login_name, source, email, gitea_username, display_name, status, approved_by, approved_at, password_hash)
            VALUES (#{login}, #{source}, #{email}, #{gitea}, #{display}, 'ACTIVE', #{actor}, now(), #{hash})
            """)
    void insert(@Param("login") String login, @Param("source") String source, @Param("email") String email,
                @Param("gitea") String gitea, @Param("display") String display, @Param("actor") String actor,
                @Param("hash") String hash);

    @Select("SELECT user_id FROM scm_user WHERE login_name = #{login}")
    long idOf(@Param("login") String login);

    @Update("""
            UPDATE scm_user SET email = #{email}, display_name = #{display}, updated_at = now()
             WHERE user_id = #{id}
            """)
    void updateProfile(@Param("id") long id, @Param("email") String email, @Param("display") String display);

    /** 승인: 처음 한 번만 gitea_username 을 정한다(바꾸지 않음). */
    @Update("""
            UPDATE scm_user SET gitea_username = COALESCE(gitea_username, #{gitea}), status = 'ACTIVE',
                   approved_by = #{actor}, approved_at = now(), updated_at = now()
             WHERE user_id = #{id}
            """)
    void approve(@Param("id") long id, @Param("gitea") String gitea, @Param("actor") String actor);

    @Update("UPDATE scm_user SET status = #{status}, updated_at = now() WHERE user_id = #{id}")
    void setStatus(@Param("id") long id, @Param("status") String status);

    @Update("UPDATE scm_user SET password_hash = #{hash}, updated_at = now() WHERE user_id = #{id}")
    void setPassword(@Param("id") long id, @Param("hash") String hash);

    @Delete("DELETE FROM scm_user_role WHERE user_id = #{id}")
    void clearRoles(@Param("id") long id);

    /** 사용자 삭제 전 확인: 이 사람이 잡고 있는 객체 잠금 수(holder = Gitea 아이디). */
    @Select("SELECT count(*) FROM scm_db_lock WHERE holder = #{gitea}")
    int locksHeldBy(@Param("gitea") String giteaUsername);

    @Delete("DELETE FROM scm_git_token WHERE user_id = #{id}")
    void deleteTokens(@Param("id") long id);

    /** 역할(scm_user_role)은 ON DELETE CASCADE. 감사 기록은 아이디 글자만 들고 있어 남는다. */
    @Delete("DELETE FROM scm_user WHERE user_id = #{id}")
    int delete(@Param("id") long id);

    @Insert("INSERT INTO scm_user_role (user_id, role) VALUES (#{id}, #{role})")
    void addRole(@Param("id") long id, @Param("role") String role);

    /** 자체 계정 로그인(source=LOCAL). */
    @Select("SELECT password_hash FROM scm_user WHERE login_name = #{login} AND source = 'LOCAL' AND status = 'ACTIVE'")
    String localPasswordHash(@Param("login") String login);
}
