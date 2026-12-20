package com.assetcms.core.hook;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface WebhookEventMapper {
    /** 이미 받은 전달 ID 면 0. */
    @Insert("""
            INSERT INTO scm_webhook_event (delivery_id, event, repo_full_name, result)
            VALUES (#{deliveryId}, #{event}, #{repo}, 'RECEIVED')
            ON CONFLICT (delivery_id) DO NOTHING
            """)
    int insert(@Param("deliveryId") String deliveryId, @Param("event") String event, @Param("repo") String repo);
}
