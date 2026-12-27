package com.assetcms.ext.dbconfig;

import com.assetcms.common.ApiException;
import com.assetcms.core.gitea.GiteaClient;
import com.assetcms.core.gitea.GiteaException;
import com.assetcms.core.system.SystemMapper;
import com.assetcms.core.system.SystemRow;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * db 도구용 선점 조회(db apply·restore 가 선점을 확인할 때). 세션이 없으므로 개인 Gitea 토큰으로 누구인지 확인한다:
 * 그 토큰으로 Gitea /user 를 불러 아이디를 얻고, 그 시스템의 조직에 속했는지 본다. 조회만 한다.
 */
@RestController
@RequestMapping("/api/tool/dbconfig/{systemId}")
public class DbToolController {
    private final GiteaClient gitea;
    private final SystemMapper systems;
    private final DbLockMapper locks;

    public DbToolController(GiteaClient gitea, SystemMapper systems, DbLockMapper locks) {
        this.gitea = gitea;
        this.systems = systems;
        this.locks = locks;
    }

    public record ToolLocks(String me, List<DbLockRow> locks) {}

    @GetMapping("/locks")
    public ToolLocks locks(@PathVariable String systemId,
                           @RequestHeader(value = "Authorization", required = false) String auth) {
        String token = auth != null && auth.regionMatches(true, 0, "token ", 0, 6) ? auth.substring(6).strip() : null;
        if (token == null || token.isEmpty() || token.length() > 200) throw unauthorized();
        GiteaClient.Calls me = gitea.withUserToken(token);
        String login;
        try {
            login = me.get("/user").path("login").asText(null);
        } catch (GiteaException e) {
            if (e.status() == 401 || e.status() == 403) throw unauthorized();
            throw e;
        }
        if (login == null) throw unauthorized();
        SystemRow s = systems.find(systemId);
        if (s == null || !"ACTIVE".equals(s.status()) || !systems.enabledExtensions(systemId).contains("dbconfig")) {
            throw new ApiException(HttpStatus.NOT_FOUND, "E_NOT_FOUND", "Target system not found, or DB configuration management is disabled.");
        }
        boolean member = false;
        for (JsonNode o : me.page("/user/orgs", Map.of("limit", 50)).items()) {
            if (s.giteaOrg().equals(o.path("username").asText())) member = true;
        }
        if (!member) throw new ApiException(HttpStatus.FORBIDDEN, "E_FORBIDDEN", "You are not a member of this target system.");
        return new ToolLocks(login, locks.list(systemId));
    }

    private static ApiException unauthorized() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "E_TOKEN", "Invalid token.");
    }
}
