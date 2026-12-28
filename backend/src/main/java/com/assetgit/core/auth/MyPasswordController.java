package com.assetgit.core.auth;

import com.assetgit.common.ApiException;
import com.assetgit.core.admin.UserAdminController;
import com.assetgit.core.admin.UserAdminMapper;
import com.assetgit.core.audit.AuditService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 내 설정 → Password: 자체 계정(LOCAL) 본인 비밀번호 바꾸기. AD 계정은 AD 에서 바꾼다.
 * 현재 비밀번호를 맞혀야 하고, 틀리면 로그인 실패와 같이 잠금 횟수에 들어간다.
 */
@RestController
@RequestMapping("/api/me/password")
public class MyPasswordController {
    private final UserAdminMapper users;
    private final CurrentUserService current;
    private final LoginThrottle throttle;
    private final AuditService audit;
    private final PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    public MyPasswordController(UserAdminMapper users, CurrentUserService current, LoginThrottle throttle, AuditService audit) {
        this.users = users;
        this.current = current;
        this.throttle = throttle;
        this.audit = audit;
    }

    /** 이 화면에서 비밀번호를 바꿀 수 있는지(자체 계정이면 true). */
    @GetMapping
    public Map<String, Object> info() {
        return Map.of("changeable", users.localPasswordHash(current.get().loginName()) != null);
    }

    public record ChangeRequest(String current, String next) {}

    @PostMapping
    public ResponseEntity<Void> change(@RequestBody ChangeRequest in) {
        String login = current.get().loginName();
        String hash = users.localPasswordHash(login);
        if (hash == null) throw new ApiException(HttpStatus.BAD_REQUEST, "E_NOT_LOCAL", "This account's password is managed outside assetGit.");
        if (throttle.lockedFor(login) != null) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "E_LOCKED", "Too many failed attempts. Try again later.");
        }
        if (in.current() == null || !encoder.matches(in.current(), hash)) {
            throttle.failed(login);
            audit.record(login, "PASSWORD_CHANGE_FAIL", null, login, Map.of());
            throw new ApiException(HttpStatus.BAD_REQUEST, "E_BAD_CURRENT", "Current password is incorrect.");
        }
        String next = UserAdminController.checkPassword(in.next());
        if (next.equals(in.current())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "E_PASSWORD_SAME", "Choose a password different from the current one.");
        }
        throttle.succeeded(login);
        users.setPassword(users.idOf(login), encoder.encode(next));
        audit.record(login, "PASSWORD_CHANGE", null, login, Map.of());
        return ResponseEntity.noContent().build();
    }
}
