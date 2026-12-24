package com.assetcms.core.system;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface SystemMapper {
    @Select("SELECT system_id, name, gitea_org, status FROM scm_system WHERE status = 'ACTIVE' ORDER BY system_id")
    List<SystemRow> findActive();

    @Select("SELECT system_id, name, gitea_org, status FROM scm_system WHERE system_id = #{id}")
    SystemRow find(@Param("id") String systemId);

    @Select("SELECT system_id, name, gitea_org, status FROM scm_system WHERE gitea_org = #{org}")
    SystemRow findByOrg(@Param("org") String giteaOrg);

    /** 새 저장소를 만들 때 쓰는 템플릿 저장소 이름(같은 조직). 없으면 null. */
    @Select("SELECT template_repo FROM scm_system WHERE system_id = #{id}")
    String templateRepo(@Param("id") String systemId);

    @Select("SELECT ext_id FROM scm_system_ext WHERE system_id = #{id} AND enabled ORDER BY ext_id")
    List<String> enabledExtensions(@Param("id") String systemId);

    /** 관리 → 대상 시스템 목록(비활성 포함, DB 종류는 dbconfig 확장 설정의 adapter). */
    @Select("SELECT s.system_id, s.name, s.gitea_org, s.status, s.template_repo, e.config->>'adapter' AS db_kind "
            + "FROM scm_system s LEFT JOIN scm_system_ext e ON e.system_id = s.system_id AND e.ext_id = 'dbconfig' AND e.enabled "
            + "ORDER BY s.system_id")
    List<SystemAdminRow> findAllForAdmin();

    @Insert("INSERT INTO scm_system (system_id, name, gitea_org, owner_login, template_repo) "
            + "VALUES (#{systemId}, #{name}, #{giteaOrg}, #{owner}, #{templateRepo})")
    void insert(@Param("systemId") String systemId, @Param("name") String name, @Param("giteaOrg") String giteaOrg,
                @Param("owner") String owner, @Param("templateRepo") String templateRepo);

    @Update("UPDATE scm_system SET name = #{name}, template_repo = #{templateRepo}, status = #{status} WHERE system_id = #{systemId}")
    int update(@Param("systemId") String systemId, @Param("name") String name, @Param("templateRepo") String templateRepo,
               @Param("status") String status);

    /** DB 형상 확장 켜기/끄기 + DB 종류. dbKind 가 null 이면 끔. */
    @Insert("INSERT INTO scm_system_ext (system_id, ext_id, enabled, config, updated_by) "
            + "VALUES (#{systemId}, 'dbconfig', CAST(#{dbKind} AS TEXT) IS NOT NULL, jsonb_build_object('adapter', CAST(#{dbKind} AS TEXT)), #{actor}) "
            + "ON CONFLICT (system_id, ext_id) DO UPDATE SET enabled = EXCLUDED.enabled, "
            + "config = scm_system_ext.config || EXCLUDED.config, updated_by = EXCLUDED.updated_by, updated_at = now()")
    void upsertDbConfig(@Param("systemId") String systemId, @Param("dbKind") String dbKind, @Param("actor") String actor);
}
