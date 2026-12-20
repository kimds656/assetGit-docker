package com.assetcms.core.system;

/** SCM_SYSTEM 한 줄. 시스템 1개 = Gitea 조직 1개(D8). */
public record SystemRow(String systemId, String name, String giteaOrg, String status) {}
