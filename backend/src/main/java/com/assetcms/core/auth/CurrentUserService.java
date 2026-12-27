package com.assetcms.core.auth;

import com.assetcms.common.ApiException;
import com.assetcms.core.gitea.GiteaClient;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

/** 세션의 사용자를 꺼낸다. Gitea 를 사용자로서 부를 때는 반드시 {@link #gitea()} 를 쓴다. */
@Service
public class CurrentUserService {
    private final GiteaClient gitea;

    public CurrentUserService(GiteaClient gitea) {
        this.gitea = gitea;
    }

    public CurrentUser get() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a != null && a.getPrincipal() instanceof CurrentUser u) return u;
        throw new ApiException(HttpStatus.UNAUTHORIZED, "E_LOGIN", "You must sign in.");
    }

    public GiteaClient.Calls gitea() {
        return gitea.asUser(get().giteaUsername());
    }
}
