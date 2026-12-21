package com.assetcms.core.system;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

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
}
