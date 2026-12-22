package com.assetcms.core.api;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Gitea 통로(/api/gitea/**)가 넘겨도 되는 호출. 위에서부터 처음 맞는 규칙을 쓴다. 맞는 규칙이 없으면 막는다.
 * - USER : 로그인한 사람으로서(Sudo) 넘긴다. 권한 판단은 Gitea 가 한다.
 * - ADMIN: 포털 관리자만. 사이트 관리·저장소 지우기·이전처럼 되돌리기 어려운 것.
 * - DENY : asset-cms 의 전용 API 를 거쳐야 하는 것(규칙 검사·감사·후처리가 붙은 것)과 위험한 것.
 */
public final class GatewayPolicy {
    public enum Mode { USER, ADMIN, DENY }

    record Rule(Pattern methods, Pattern path, Mode mode, String reason) {}

    private static final String R = "^/repos/[^/]+/[^/]+";
    private static final String ANY = ".*";
    private static final String WRITE = "POST|PUT|PATCH|DELETE";

    private static final List<Rule> RULES = List.of(
            // 전용 API 로만(규칙 검사·DB 선점·감사)
            rule(WRITE, R + "/branches(/.*)?$", Mode.DENY, "브랜치 만들기·지우기는 브랜치 화면(/api/repos/.../branches)을 씁니다."),
            rule(WRITE, R + "/branch_protections(/.*)?$", Mode.DENY, "보호 규칙은 설정 → 브랜치 화면을 씁니다."),
            rule(WRITE, R + "/pulls/\\d+/merge$", Mode.DENY, "병합은 PR 화면(승인·DB 검사 확인)을 씁니다."),
            rule(ANY, R + "/hooks/git(/.*)?$", Mode.DENY, "서버 git 훅은 열지 않습니다."),
            rule(ANY, "^/user/applications(/.*)?$", Mode.DENY, "OAuth 앱은 열지 않습니다."),
            rule(ANY, "^/users/[^/]+/tokens(/.*)?$", Mode.DENY, "개인 토큰은 본인이 Gitea 에서 만듭니다."),
            // 포털 관리자만
            rule(ANY, "^/admin(/.*)?$", Mode.ADMIN, null),
            rule("DELETE", R + "$", Mode.ADMIN, null),
            rule("POST", R + "/transfer(/.*)?$", Mode.ADMIN, null),
            rule(ANY, "^/repos/migrate$", Mode.ADMIN, null),
            rule("POST", "^/orgs$", Mode.ADMIN, null),
            rule("DELETE", "^/orgs/[^/]+$", Mode.ADMIN, null),
            rule("POST", "^/orgs/[^/]+/repos$", Mode.ADMIN, null),
            rule("POST", "^/user/repos$", Mode.ADMIN, null),
            // 사용자로서
            rule(ANY, R + "(/.*)?$", Mode.USER, null),
            rule("GET", "^/repos/(search|issues/search)$", Mode.USER, null),
            rule(ANY, "^/orgs(/.*)?$", Mode.USER, null),
            rule(ANY, "^/teams/.*$", Mode.USER, null),
            rule(ANY, "^/user(/.*)?$", Mode.USER, null),
            rule("GET", "^/users/.*$", Mode.USER, null),
            rule(ANY, "^/notifications(/.*)?$", Mode.USER, null),
            rule(ANY, "^/packages/.*$", Mode.USER, null),
            rule("GET", "^/topics/search$", Mode.USER, null),
            rule("GET", "^/(version|settings/.*|licenses.*|gitignore/templates.*|label/templates.*)$", Mode.USER, null),
            rule("POST", "^/markdown(/raw)?$", Mode.USER, null));

    private GatewayPolicy() {}

    private static Rule rule(String methods, String path, Mode mode, String reason) {
        return new Rule(Pattern.compile("^(" + methods + ")$"), Pattern.compile(path), mode, reason);
    }

    public record Decision(Mode mode, String reason) {}

    public static Decision decide(String method, String path) {
        for (Rule r : RULES) {
            if (r.methods().matcher(method).matches() && r.path().matcher(path).matches()) return new Decision(r.mode(), r.reason());
        }
        return new Decision(Mode.DENY, "열지 않은 Gitea 기능입니다.");
    }
}
