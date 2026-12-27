package com.assetgit.core.auth;

import java.util.List;

/** 세션에 있는 로그인 사용자. giteaUsername 이 Sudo 대상의 유일한 출처다. */
public record CurrentUser(String loginName, String giteaUsername, String displayName, List<String> roles)
        implements java.io.Serializable {}
