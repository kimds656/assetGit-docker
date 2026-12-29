package com.assetgit.core.auth;

import com.assetgit.common.ApiException;
import com.assetgit.core.audit.AuditService;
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
    private final LoginThrottle throttle;

    public AuthController(AuthenticationManager authManager, SecurityContextRepository contextRepo,
                          UserMapper users, AuditService audit, CurrentUserService current, LoginThrottle throttle) {
        this.authManager = authManager;
        this.contextRepo = contextRepo;
        this.users = users;
        this.audit = audit;
        this.current = current;
        this.throttle = throttle;
    }

    public record LoginRequest(@NotBlank String username, @NotBlank String password) {}

    /**
     * 이메일로도 로그인: '@' 가 있고 그 값이 아이디로 등록돼 있지 않으면(AD 의 user@domain 아이디는 그대로 둠)
     * 그 이메일을 가진 계정의 아이디로 바꾼다. 같은 이메일 계정이 둘 이상이면 바꾸지 않는다(아이디로 로그인).
     */
    String resolveLogin(String input) {
        if (!input.contains("@") || users.findByLogin(input) != null) return input;
        var found = users.loginsByEmail(input);
        return found.size() == 1 ? found.get(0) : input;
    }

    @PostMapping("/login")
    public CurrentUser login(@Valid @RequestBody LoginRequest body, HttpServletRequest req, HttpServletResponse res) {
        String login = resolveLogin(body.username().strip().toLowerCase());
        if (throttle.lockedFor(login) != null) throw locked(throttle.lockedFor(login));
        try {
            authManager.authenticate(new UsernamePasswordAuthenticationToken(login, body.password()));
        } catch (AuthenticationException e) {
            boolean nowLocked = throttle.failed(login);
            audit.record(login, nowLocked ? "LOGIN_LOCKED" : "LOGIN_FAIL", null, null, Map.of());
            if (nowLocked) throw locked(throttle.lockedFor(login));
            throw new ApiException(HttpStatus.UNAUTHORIZED, "E_BAD_CREDENTIALS", "Incorrect username or password.");
        }
        throttle.succeeded(login);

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

    private static ApiException locked(java.time.Duration left) {
        long min = left == null ? 1 : Math.max(1, (left.toSeconds() + 59) / 60);
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "E_LOCKED",
                "Too many failed sign-ins. Try again in " + min + " minute" + (min == 1 ? "" : "s") + ", or ask an admin to reset your password.");
    }
}
