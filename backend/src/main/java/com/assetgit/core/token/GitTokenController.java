package com.assetgit.core.token;

import com.assetgit.common.ApiException;
import com.assetgit.core.audit.AuditService;
import com.assetgit.core.auth.CurrentUser;
import com.assetgit.core.auth.CurrentUserService;
import com.assetgit.core.auth.UserMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 내 설정 → Access tokens: 본인 git 토큰 목록·발급·삭제. 다른 사람 것은 다루지 않는다(대상은 세션의 Gitea 아이디뿐).
 * 토큰 값은 발급 응답에 한 번만 싣고 저장·기록하지 않는다.
 */
@RestController
@RequestMapping("/api/me/git-tokens")
public class GitTokenController {
    private final GitTokenService tokens;
    private final GitTokenMapper mapper;
    private final UserMapper users;
    private final CurrentUserService current;
    private final AuditService audit;

    public GitTokenController(GitTokenService tokens, GitTokenMapper mapper, UserMapper users, CurrentUserService current, AuditService audit) {
        this.tokens = tokens;
        this.mapper = mapper;
        this.users = users;
        this.current = current;
        this.audit = audit;
    }

    @GetMapping
    public Map<String, Object> list() {
        CurrentUser u = current.get();
        Map<String, java.time.OffsetDateTime> issued = new HashMap<>();
        for (GitTokenMapper.Issued i : mapper.active(userId(u))) issued.putIfAbsent(i.name().toLowerCase(), i.issuedAt());
        List<Map<String, Object>> out = new ArrayList<>();
        for (GitTokenService.Token t : tokens.list(u.giteaUsername())) {
            Map<String, Object> m = view(t);
            m.put("issuedAt", issued.get(t.name().toLowerCase()));
            out.add(m);
        }
        List<Map<String, String>> scopes = new ArrayList<>();
        GitTokenService.SCOPES.forEach((k, v) -> scopes.add(Map.of("value", k, "label", v)));
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("tokens", out);
        res.put("max", GitTokenService.MAX_TOKENS);
        res.put("scopes", scopes);
        res.put("username", u.giteaUsername());
        return res;
    }

    public record CreateRequest(String name, String scope) {}

    @PostMapping
    public Map<String, Object> create(@RequestBody CreateRequest in, HttpServletResponse res) {
        CurrentUser u = current.get();
        long userId = userId(u);
        GitTokenService.Created c = tokens.create(u.giteaUsername(), in.name(), in.scope());
        mapper.insert(userId, c.token().name(), String.join(",", c.token().scopes()));
        audit.record(u.loginName(), "GIT_TOKEN_CREATE", null, u.giteaUsername(), Map.of("name", c.token().name(), "scopes", c.token().scopes()));
        res.setHeader("Cache-Control", "no-store");
        Map<String, Object> m = view(c.token());
        m.put("token", c.value());
        return m;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        CurrentUser u = current.get();
        long userId = userId(u);
        String name = tokens.delete(u.giteaUsername(), id);
        mapper.revoke(userId, name);
        audit.record(u.loginName(), "GIT_TOKEN_DELETE", null, u.giteaUsername(), Map.of("name", name));
    }

    private long userId(CurrentUser u) {
        UserMapper.UserRow row = users.findByLogin(u.loginName());
        if (row == null || !"ACTIVE".equals(row.status())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "E_INACTIVE", "This account can't be used.");
        }
        return row.userId();
    }

    private static Map<String, Object> view(GitTokenService.Token t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.id());
        m.put("name", t.name());
        m.put("scopes", t.scopes());
        m.put("lastEight", t.lastEight());
        return m;
    }
}
