package com.assetgit.core.token;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

/** 개인 git 토큰 발급 기록(scm_git_token). 토큰 값은 저장하지 않는다. */
@Mapper
public interface GitTokenMapper {

    record Issued(String name, OffsetDateTime issuedAt) {}

    @Insert("INSERT INTO scm_git_token (user_id, name, scopes) VALUES (#{userId}, #{name}, #{scopes})")
    void insert(@Param("userId") long userId, @Param("name") String name, @Param("scopes") String scopes);

    @Update("UPDATE scm_git_token SET revoked_at = now() WHERE user_id = #{userId} AND name = #{name} AND revoked_at IS NULL")
    void revoke(@Param("userId") long userId, @Param("name") String name);

    @Select("SELECT name, issued_at FROM scm_git_token WHERE user_id = #{userId} AND revoked_at IS NULL")
    List<Issued> active(@Param("userId") long userId);
}
