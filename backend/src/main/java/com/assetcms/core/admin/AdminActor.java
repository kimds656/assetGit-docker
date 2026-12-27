package com.assetcms.core.admin;

import com.assetcms.common.ApiException;
import com.assetcms.core.auth.CurrentUser;
import com.assetcms.core.auth.CurrentUserService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * 관리 화면 호출자 확인. URL 규칙(/api/admin/** = PORTAL_ADMIN)에 더해 서비스에서도 한 번 더 본다.
 * 시스템 관리자(자기 조직만, D10)는 다음 차수에서 시스템 단위 확인을 더한다.
 */
@Component
public class AdminActor {
    private final CurrentUserService current;

    public AdminActor(CurrentUserService current) {
        this.current = current;
    }

    public String require() {
        CurrentUser u = current.get();
        if (!u.roles().contains("PORTAL_ADMIN")) throw new ApiException(HttpStatus.FORBIDDEN, "E_FORBIDDEN", "You don't have permission to do this.");
        return u.loginName();
    }
}
