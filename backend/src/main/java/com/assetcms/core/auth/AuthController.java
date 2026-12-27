package com.assetcms.core.auth;

import com.assetcms.common.ApiException;
import com.assetcms.core.audit.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 로그인(SCM-001). 인증은 AD 또는 개발 계정, 사용 허가는 플랫폼 DB(SCM_USER)가 정한다.
 * 비밀번호는 로그·감사 기록에 남기지 않는다.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthenticationManager authManager;
    private final SecurityContextRepository contextRepo;
    private final UserMapper users;
    private final AuditService audit;
    private final CurrentUserService current;

    public AuthController(AuthenticationManager authManager, SecurityContextRepository contextRepo,
                          UserMapper users, AuditService audit, CurrentUserService current) {
        this.authManager = authManager;
        this.contextRepo = contextRepo;
        this.users = users;
        this.audit = audit;
        this.current = current;
    }

    public record LoginRequest(@NotBlank String username, @NotBlank String password) {}

    @PostMapping("/login")
    public CurrentUser login(@Valid @RequestBody LoginRequest body, HttpServletRequest req, HttpServletResponse res) {
        String login = body.username().strip().toLowerCase();
        try {
            authManager.authenticate(new UsernamePasswordAuthenticationToken(login, body.password()));
        } catch (AuthenticationException e) {
            audit.record(login, "LOGIN_FAIL", null, null, Map.of());
            throw new ApiException(HttpStatus.UNAUTHORIZED, "E_BAD_CREDENTIALS", "Incorrect username or password.");
        }

        UserMapper.UserRow row = users.findByLogin(login);
        if (row == null) {
            users.insertPending(login, "AD");
            audit.record(login, "SIGNUP_PENDING", null, null, Map.of());
            throw new ApiException(HttpStatus.FORBIDDEN, "E_PENDING", "Your account is pending approval. You can sign in after an admin approves it.");
        }
        if (!"ACTIVE".equals(row.status()) || row.giteaUsername() == null) {
            throw new ApiException(HttpStatus.FORBIDDEN, "E_INACTIVE", "This account can't be used (" + row.status() + ").");
        }

        var roles = users.roles(row.userId());
        var principal = new CurrentUser(login, row.giteaUsername(), row.displayName(), roles);
        var auth = new UsernamePasswordAuthenticationToken(principal, null,
                roles.stream().map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList());
        var ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(auth);
        SecurityContextHolder.setContext(ctx);
        if (req.getSession(false) != null) req.changeSessionId(); // 세션 고정 공격 방지
        contextRepo.saveContext(ctx, req, res);
        audit.record(login, "LOGIN", null, null, Map.of());
        return principal;
    }

    @GetMapping("/me")
    public CurrentUser me() {
        return current.get();
    }
}
