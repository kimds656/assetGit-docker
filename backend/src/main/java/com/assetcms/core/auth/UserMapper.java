package com.assetcms.core.auth;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface UserMapper {

    record UserRow(long userId, String loginName, String source, String giteaUsername, String displayName, String status) {}

    @Select("""
            SELECT user_id, login_name, source, gitea_username, display_name, status
              FROM scm_user WHERE login_name = #{loginName}
            """)
    UserRow findByLogin(@Param("loginName") String loginName);

    @Select("SELECT role FROM scm_user_role WHERE user_id = #{userId} ORDER BY role")
    List<String> roles(@Param("userId") long userId);

    /** 처음 로그인한 사람은 "가입 대기"(D4). 이미 있으면 그대로. */
    @Insert("""
            INSERT INTO scm_user (login_name, source, status) VALUES (#{loginName}, #{source}, 'PENDING')
            ON CONFLICT (login_name) DO NOTHING
            """)
    void insertPending(@Param("loginName") String loginName, @Param("source") String source);
}
