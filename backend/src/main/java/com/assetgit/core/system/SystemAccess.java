package com.assetgit.core.system;

import com.assetgit.common.ApiException;
import com.assetgit.core.auth.CurrentUserService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** 시스템 단위 기능의 입구 확인: 등록·사용 중인 시스템이고, 로그인 사용자가 그 Gitea 조직에 속해 있어야 한다. */
@Component
public class SystemAccess {
    private final SystemMapper systems;
    private final CurrentUserService current;

    public SystemAccess(SystemMapper systems, CurrentUserService current) {
        this.systems = systems;
        this.current = current;
    }

    public SystemRow require(String systemId) {
        SystemRow s = systemId == null ? null : systems.find(systemId);
        if (s == null || !"ACTIVE".equals(s.status())) throw new ApiException(HttpStatus.NOT_FOUND, "E_NOT_FOUND", "Target system not found.");
        boolean member = current.gitea().page("/user/orgs", java.util.Map.of("limit", 50)).items().stream()
                .anyMatch(o -> s.giteaOrg().equals(o.path("username").asText()));
        if (!member) throw new ApiException(HttpStatus.FORBIDDEN, "E_FORBIDDEN", "You are not a member of this target system.");
        return s;
    }

    public SystemRow requireExt(String systemId, String extId) {
        SystemRow s = require(systemId);
        if (!systems.enabledExtensions(s.systemId()).contains(extId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "E_EXT_OFF", "This feature is not enabled for this target system.");
        }
        return s;
    }
}
