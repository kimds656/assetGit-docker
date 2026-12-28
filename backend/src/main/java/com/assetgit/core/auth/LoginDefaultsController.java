package com.assetgit.core.auth;

import com.assetgit.config.AssetGitProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 로그인 화면 기본값. 개발 PC(assetgit.auth.mode=local)에서만 가짜 관리자 계정의 아이디·비밀번호를 돌려준다.
 * 운영(ad)에서는 빈 값이다. 가짜 계정 비밀번호는 원래 application-local.yml 에 평문으로 있는 개발 전용 값이다.
 */
@RestController
public class LoginDefaultsController {
    private final AssetGitProperties props;

    public LoginDefaultsController(AssetGitProperties props) {
        this.props = props;
    }

    @GetMapping("/api/auth/defaults")
    public Map<String, String> defaults() {
        Map<String, String> out = new LinkedHashMap<>();
        var auth = props.auth();
        out.put("mode", auth == null || auth.mode() == null ? "ad" : auth.mode());   // 화면 안내 문구·사용자 추가 기본값용
        if (auth == null || !"local".equals(auth.mode()) || auth.devUsers() == null) return out;
        auth.devUsers().stream()
                .filter(u -> u.roles() != null && u.roles().contains("PORTAL_ADMIN"))
                .findFirst()
                .or(() -> auth.devUsers().stream().findFirst())
                .filter(u -> u.password() != null && u.password().startsWith("{noop}"))
                .ifPresent(u -> {
                    out.put("username", u.username());
                    out.put("password", u.password().substring("{noop}".length()));
                });
        return out;
    }
}
