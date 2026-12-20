package com.assetcms.core.audit;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AuditMapper {
    @Insert("""
            INSERT INTO scm_audit_log (actor, action, system_id, target, detail, client_ip)
            VALUES (#{actor}, #{action}, #{systemId}, #{target}, CAST(#{detail} AS jsonb), #{clientIp})
            """)
    void insert(@Param("actor") String actor, @Param("action") String action, @Param("systemId") String systemId,
                @Param("target") String target, @Param("detail") String detailJson, @Param("clientIp") String clientIp);
}
