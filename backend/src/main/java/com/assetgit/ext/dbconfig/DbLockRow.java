package com.assetgit.ext.dbconfig;

import java.time.OffsetDateTime;

/** SCM_DB_LOCK 한 줄. holder 는 Gitea 아이디. */
public record DbLockRow(String systemId, String objectKey, String holder, String branch, OffsetDateTime lockedAt) {}
