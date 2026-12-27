package com.assetcms.core.deploy;

import java.time.OffsetDateTime;

/** SCM_RELEASE_REQUEST 한 줄. requestedBy·decidedBy 는 Gitea 아이디. */
public record ReleaseRequestRow(long requestId, String systemId, String repo, String tag, String targetSha, String notes,
                                String status, String requestedBy, OffsetDateTime requestedAt,
                                String decidedBy, OffsetDateTime decidedAt, String decisionNote, String error) {}
