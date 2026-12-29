package com.assetgit.core.api;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Gitea 통로(/api/gitea/**)가 넘겨도 되는 호출. 위에서부터 처음 맞는 규칙을 쓴다. 맞는 규칙이 없으면 막는다.
 * - USER : 로그인한 사람으로서(Sudo) 넘긴다. 권한 판단은 Gitea 가 한다.
 * - ADMIN: 포털 관리자만. 사이트 관리·저장소 지우기·이전처럼 되돌리기 어려운 것.
 * - DENY : assetGit 의 전용 API 를 거쳐야 하는 것(규칙 검사·감사·후처리가 붙은 것)과 위험한 것.
 */
public final class GatewayPolicy {
    public enum Mode { USER, ADMIN, DENY }

    record Rule(Pattern methods, Pattern path, Mode mode, String reason) {}

    private static final String R = "^/repos/[^/]+/[^/]+";
    private static final String ANY = ".*";
    private static final String WRITE = "POST|PUT|PATCH|DELETE";

    private static final List<Rule> RULES = List.of(
            // 전용 API 로만(규칙 검사·DB 선점·감사)
            rule(WRITE, R + "/branches(/.*)?$", Mode.DENY, "Create and delete branches from the Branches page (/api/repos/.../branches)."),
            rule(WRITE, R + "/branch_protections(/.*)?$", Mode.DENY, "Manage protection rules in Settings → Branches."),
            rule(WRITE, R + "/pulls/\\d+/merge$", Mode.DENY, "Merge from the pull request page (it checks approvals and DB checks)."),
            rule(ANY, R + "/hooks/git(/.*)?$", Mode.DENY, "Server-side git hooks are not available."),
            rule(ANY, "^/user/applications(/.*)?$", Mode.DENY, "OAuth apps are not available."),
            rule(ANY, "^/users/[^/]+/tokens(/.*)?$", Mode.DENY, "Use Settings → Access tokens to create or delete git tokens."),
            // 포털 관리자만
            rule(ANY, "^/admin(/.*)?$", Mode.ADMIN, null),
            rule("DELETE", R + "$", Mode.ADMIN, null),
            rule("POST", R + "/transfer(/.*)?$", Mode.ADMIN, null),
            rule(ANY, "^/repos/migrate$", Mode.ADMIN, null),
            rule("POST", "^/orgs$", Mode.ADMIN, null),
            rule("DELETE", "^/orgs/[^/]+$", Mode.DENY, "Delete organizations in Administration → Manage organizations (it checks linked systems and repositories)."),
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
        return new Decision(Mode.DENY, "This Gitea feature is not available.");
    }
}
