package com.assetcms.core.dbconn;

import java.time.OffsetDateTime;

/**
 * SCM_DB_CONNECTION 한 줄. 시스템마다 용도(env)별로 하나.
 * 비밀번호는 암호문(passwordEnc)만 있고 화면·API 응답에는 나가지 않는다.
 */
public record DbConnectionRow(
        Long connId,
        String systemId,
        String envCode,
        String dbType,
        String jdbcUrl,
        String username,
        String passwordEnc,
        String description,
        String secretPrefix,
        String syncTarget,
        boolean enabled,
        String lastTestResult,
        OffsetDateTime lastTestAt,
        OffsetDateTime lastSyncAt,
        String updatedBy,
        OffsetDateTime updatedAt) {}
