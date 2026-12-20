package com.assetcms.core.gitea;

import java.time.OffsetDateTime;

/** SCM_GITEA_SERVER 한 줄(서버는 1대). 비밀값은 암호문만. */
public record GiteaServerRow(
        String baseUrl,
        String gitUrl,
        String sshUrl,
        String serviceUser,
        String tokenEnc,
        String webhookSecretEnc,
        String lastTestResult,
        OffsetDateTime lastTestAt,
        String updatedBy,
        OffsetDateTime updatedAt) {}
