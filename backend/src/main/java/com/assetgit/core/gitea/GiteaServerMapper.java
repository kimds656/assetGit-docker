package com.assetgit.core.gitea;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface GiteaServerMapper {

    @Select("""
            SELECT base_url, git_url, ssh_url, service_user, token_enc, webhook_secret_enc,
                   last_test_result, last_test_at, updated_by, updated_at
              FROM scm_gitea_server WHERE server_id = 1
            """)
    GiteaServerRow find();

    /** 비밀값 열은 null 이면 기존 값을 유지한다(화면에서 비워 두면 "바꾸지 않음"). */
    @Insert("""
            INSERT INTO scm_gitea_server (server_id, base_url, git_url, ssh_url, service_user,
                                          token_enc, webhook_secret_enc, updated_by, updated_at)
            VALUES (1, #{r.baseUrl}, #{r.gitUrl}, #{r.sshUrl}, #{r.serviceUser},
                    #{r.tokenEnc}, #{r.webhookSecretEnc}, #{r.updatedBy}, now())
            ON CONFLICT (server_id) DO UPDATE SET
                base_url = EXCLUDED.base_url,
                git_url = EXCLUDED.git_url,
                ssh_url = EXCLUDED.ssh_url,
                service_user = EXCLUDED.service_user,
                token_enc = COALESCE(EXCLUDED.token_enc, scm_gitea_server.token_enc),
                webhook_secret_enc = COALESCE(EXCLUDED.webhook_secret_enc, scm_gitea_server.webhook_secret_enc),
                updated_by = EXCLUDED.updated_by,
                updated_at = now()
            """)
    void upsert(@Param("r") GiteaServerRow row);

    @Update("UPDATE scm_gitea_server SET last_test_result = #{result}, last_test_at = now() WHERE server_id = 1")
    void recordTest(@Param("result") String result);
}
