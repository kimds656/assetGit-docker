package com.assetgit.core.system;

/** 관리 화면용 대상 시스템 한 줄. dbKind = 대상 DB 종류(tibero·oracle·postgresql), null 이면 DB 형상 꺼짐. */
public record SystemAdminRow(String systemId, String name, String giteaOrg, String status, String templateRepo, String dbKind) {}
