package com.assetgit.core.admin;

import com.assetgit.common.ApiException;
import com.assetgit.core.audit.AuditService;
import com.assetgit.core.gitea.GiteaClient;
import com.assetgit.core.gitea.GiteaException;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 관리 → 사용자(SCM-900). assetGit 사용자(SCM_USER)와 Gitea 계정을 함께 관리한다.
 * <ul>
 *   <li>Gitea 계정 비밀번호는 무작위로 만들고 아무에게도 알려 주지 않는다. 화면 로그인은 assetGit 가 하고 Gitea 는 Sudo 로 부른다.
 *       git 명령은 본인이 만든 개인 토큰으로 한다.</li>
 *   <li>이메일은 양쪽에 같이 넣는다. Gitea 의 PR·리뷰 알림 메일이 이 주소로 간다(Gitea 메일 설정이 켜져 있을 때).</li>
 *   <li>사용 중지는 assetGit 로그인을 막고 Gitea 로그인 금지(prohibit_login)를 켠다. 지우지는 않는다(감사·커밋 기록 보존).</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/admin/users")
public class UserAdminController {
    static final Pattern LOGIN = Pattern.compile("^[a-z0-9][a-z0-9._@-]{1,99}$");
    static final Pattern GITEA = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,38}[A-Za-z0-9]$");
    static final Pattern EMAIL = Pattern.compile("^[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s]{2,}$");
    static final Set<String> ROLES = Set.of("PORTAL_ADMIN", "AUDITOR");
    static final Set<String> RESERVED = Set.of("admin", "root", "git", "gitea", "assetgit", "asset-cms", "api", "assets", "user", "org", "explore");

    private final UserAdminMapper users;
    private final GiteaClient gitea;
    private final AdminActor admin;
    private final AuditService audit;
    private final PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    private final SecureRandom random = new SecureRandom();

    public UserAdminController(UserAdminMapper users, GiteaClient gitea, AdminActor admin, AuditService audit) {
        this.users = users;
        this.gitea = gitea;
        this.admin = admin;
        this.audit = audit;
    }

    public record UserView(UserAdminMapper.Row user, List<String> roles, Map<String, Object> gitea) {}

    /** 목록: assetGit 사용자 + Gitea 계정 상태. Gitea 에만 있는 계정도 따로 보여 준다(연결 안 됨). */
    @GetMapping
    public Map<String, Object> list() {
        admin.require();
        Map<String, JsonNode> giteaUsers = new HashMap<>();
        String giteaError = null;
        try {
            GiteaClient.Calls g = gitea.admin();
            for (int page = 1; page <= 40; page++) {
                GiteaClient.Page p = g.page("/admin/users", Map.of("page", page, "limit", 50));
                p.items().forEach(u -> giteaUsers.put(u.path("login").asText().toLowerCase(), u));
                if (p.items().size() < 50) break;
            }
        } catch (GiteaException e) {
            giteaError = e.getMessage() == null ? "Could not read from Gitea (" + e.status() + ")" : e.getMessage();
        }
        List<UserView> out = new ArrayList<>();
        for (UserAdminMapper.Row r : users.list()) {
            JsonNode g = r.giteaUsername() == null ? null : giteaUsers.remove(r.giteaUsername().toLowerCase());
            out.add(new UserView(r, roles(r.roles()), giteaInfo(g)));
        }
        List<Map<String, Object>> giteaOnly = new ArrayList<>();
        giteaUsers.values().forEach(u -> giteaOnly.add(giteaInfo(u)));
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("users", out);
        res.put("giteaOnly", giteaOnly);
        res.put("giteaError", giteaError);
        return res;
    }

    public record CreateRequest(String loginName, String source, String displayName, String email, String giteaUsername,
                                List<String> roles, String password) {}

    /** 사용자 추가(미리 등록). AD 사용자는 첫 로그인 때 바로 쓸 수 있고, LOCAL(협력사 등)은 비밀번호로 로그인한다. */
    @PostMapping
    @Transactional
    public UserView create(@RequestBody CreateRequest in) {
        String actor = admin.require();
        String login = in.loginName() == null ? "" : in.loginName().strip().toLowerCase();
        if (!LOGIN.matcher(login).matches()) throw bad("E_LOGIN_NAME", "Login ID must be 2-100 characters: lowercase letters, digits, '.', '_', '-', '@'.");
        if (users.loginTaken(login) > 0) throw bad("E_LOGIN_TAKEN", "This login ID is already taken.");
        String source = "LOCAL".equals(in.source()) ? "LOCAL" : "AD";
        String giteaName = checkGitea(in.giteaUsername(), -1);
        String email = checkEmail(in.email());
        String hash = null;
        if ("LOCAL".equals(source)) hash = encoder.encode(checkPassword(in.password()));
        users.insert(login, source, email, giteaName, blankToNull(in.displayName()), actor, hash);
        long id = users.idOf(login);
        setRoles(id, in.roles());
        ensureGiteaUser(giteaName, email, in.displayName(), false, nn(in.roles()).contains("PORTAL_ADMIN"));
        audit.record(actor, "USER_CREATE", null, login, Map.of("source", source, "gitea", giteaName, "roles", roles(String.join(",", nn(in.roles())))));
        return view(id);
    }

    public record ApproveRequest(String giteaUsername, String email, String displayName, List<String> roles) {}

    /** 가입 대기(PENDING) 승인: Gitea 아이디를 정하고 Gitea 계정을 만든다. */
    @PostMapping("/{id}/approve")
    @Transactional
    public UserView approve(@PathVariable long id, @RequestBody ApproveRequest in) {
        String actor = admin.require();
        UserAdminMapper.Row r = must(id);
        String giteaName = r.giteaUsername() != null ? r.giteaUsername() : checkGitea(in.giteaUsername(), id);
        String email = checkEmail(in.email() != null ? in.email() : r.email());
        users.updateProfile(id, email, blankToNull(in.displayName() != null ? in.displayName() : r.displayName()));
        users.approve(id, giteaName, actor);
        if (in.roles() != null) setRoles(id, in.roles());
        boolean portalAdmin = in.roles() != null ? in.roles().contains("PORTAL_ADMIN") : roles(r.roles()).contains("PORTAL_ADMIN");
        ensureGiteaUser(giteaName, email, in.displayName(), false, portalAdmin);
        audit.record(actor, "USER_APPROVE", null, r.loginName(), Map.of("gitea", giteaName));
        return view(id);
    }

    public record UpdateRequest(String displayName, String email, List<String> roles, String status, String password) {}

    /** 고치기: 이름·이메일·역할·상태(ACTIVE/INACTIVE)·비밀번호(LOCAL 만). */
    @PatchMapping("/{id}")
    @Transactional
    public UserView update(@PathVariable long id, @RequestBody UpdateRequest in) {
        String actor = admin.require();
        UserAdminMapper.Row r = must(id);
        boolean self = r.loginName().equals(actor);
        List<String> changed = new ArrayList<>();
        String email = in.email() != null ? checkEmail(in.email()) : r.email();
        String display = in.displayName() != null ? blankToNull(in.displayName()) : r.displayName();
        if (!java.util.Objects.equals(email, r.email()) || !java.util.Objects.equals(display, r.displayName())) {
            users.updateProfile(id, email, display);
            changed.add("profile");
        }
        if (in.roles() != null) {
            if (self && roles(r.roles()).contains("PORTAL_ADMIN") && !in.roles().contains("PORTAL_ADMIN")) {
                throw bad("E_SELF", "You can't remove your own portal admin role.");
            }
            setRoles(id, in.roles());
            changed.add("roles");
        }
        Boolean prohibit = null;
        if (in.status() != null && !in.status().equals(r.status())) {
            if (!Set.of("ACTIVE", "INACTIVE").contains(in.status())) throw bad("E_STATUS", "Status must be ACTIVE or INACTIVE.");
            if (self) throw bad("E_SELF", "You can't deactivate yourself.");
            if (r.giteaUsername() == null) throw bad("E_NO_GITEA", "Approve this pending user first.");
            users.setStatus(id, in.status());
            prohibit = "INACTIVE".equals(in.status());
            changed.add("status");
        }
        if (in.password() != null && !in.password().isEmpty()) {
            if (!"LOCAL".equals(r.source())) throw bad("E_NOT_LOCAL", "AD users change their password in AD.");
            users.setPassword(id, encoder.encode(checkPassword(in.password())));
            changed.add("password");
        }
        // Gitea 계정도 맞춘다: 이메일·이름·로그인 금지, 포털 관리자면 Gitea 사이트 관리자(저장소를 팀과 상관없이 봄).
        // 저장만 눌러도 맞추므로, 예전에 만든 관리자도 Edit → Save 하면 사이트 관리자가 된다.
        if (r.giteaUsername() != null) {
            boolean inactive = prohibit != null ? prohibit : "INACTIVE".equals(r.status());
            boolean portalAdmin = in.roles() != null ? in.roles().contains("PORTAL_ADMIN") : roles(r.roles()).contains("PORTAL_ADMIN");
            ensureGiteaUser(r.giteaUsername(), email, display, inactive, portalAdmin);
        }
        audit.record(actor, "USER_UPDATE", null, r.loginName(), Map.of("changed", changed));
        return view(id);
    }

    /**
     * 사용자 삭제. 본인은 못 지움. 객체 잠금을 잡고 있으면 거절(먼저 풀기). deleteGitea 면 같은 이름의 Gitea 계정도 지우는데,
     * Gitea 가 거절하면(저장소·조직을 소유) assetGit 삭제도 되돌린다. 감사 기록은 남는다.
     * 개인 스키마 같은 DB 계정은 건드리지 않는다(DBA 가 db/admin 스크립트로).
     */
    @DeleteMapping("/{id}")
    @Transactional
    public void delete(@PathVariable long id, @RequestParam(defaultValue = "true") boolean deleteGitea) {
        String actor = admin.require();
        UserAdminMapper.Row r = must(id);
        if (r.loginName().equals(actor)) throw bad("E_SELF", "You can't delete yourself.");
        String gu = r.giteaUsername();
        if (gu != null) {
            int locks = users.locksHeldBy(gu);
            if (locks > 0) throw new ApiException(HttpStatus.CONFLICT, "E_USER_LOCKS",
                    r.loginName() + " still holds " + locks + " object lock(s). Release them in Object locks first.");
        }
        users.deleteTokens(id);
        users.delete(id);
        boolean giteaDeleted = false;
        if (deleteGitea && gu != null) {
            GiteaClient.Calls g = gitea.admin();
            if (g.exists("/users/{u}", gu)) {
                try {
                    g.delete("/admin/users/{u}", gu);
                    giteaDeleted = true;
                } catch (GiteaException e) {
                    throw new ApiException(HttpStatus.CONFLICT, "E_GITEA_USER",
                            "Gitea refused to delete account " + gu + " (" + e.getMessage() + "). It may still own repositories or organizations: "
                                    + "transfer or delete them, or untick 'Also delete the Gitea account'.");
                }
            }
        }
        audit.record(actor, "USER_DELETE", null, r.loginName(), Map.of("gitea", gu == null ? "-" : gu, "giteaDeleted", giteaDeleted));
    }

    // ------------------------------------------------------------------

    /** Gitea 계정이 없으면 만들고, 있으면 이메일·이름·로그인 금지·사이트 관리자(= 포털 관리자) 여부를 맞춘다. */
    private void ensureGiteaUser(String username, String email, String fullName, boolean prohibitLogin, boolean siteAdmin) {
        GiteaClient.Calls g = gitea.admin();
        if (!g.exists("/users/{u}", username)) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("username", username);
            body.put("email", email);
            body.put("full_name", fullName == null ? "" : fullName);
            body.put("password", randomPassword());
            body.put("must_change_password", false);
            body.put("send_notify", false);
            body.put("visibility", "private");
            g.post("/admin/users", body);
        }
        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("login_name", username);
        patch.put("source_id", 0);
        patch.put("email", email);
        if (fullName != null) patch.put("full_name", fullName);
        patch.put("prohibit_login", prohibitLogin);
        patch.put("admin", siteAdmin);
        g.patch("/admin/users/{u}", patch, username);
    }

    private String randomPassword() {
        byte[] b = new byte[24];
        random.nextBytes(b);
        return "Ac1!" + java.util.HexFormat.of().formatHex(b);
    }

    private void setRoles(long id, List<String> roles) {
        users.clearRoles(id);
        for (String r : nn(roles)) {
            if (!ROLES.contains(r)) throw bad("E_ROLE", "Unknown role: " + r);
            users.addRole(id, r);
        }
    }

    private String checkGitea(String name, long exceptId) {
        String n = name == null ? "" : name.strip();
        if (!GITEA.matcher(n).matches() || n.contains("..") || RESERVED.contains(n.toLowerCase())) {
            throw bad("E_GITEA_NAME", "Gitea username must be 2-40 characters of letters, digits, '.', '_', '-' and can't be a reserved name (such as admin).");
        }
        if (users.giteaTaken(n, exceptId) > 0) throw bad("E_GITEA_TAKEN", "This Gitea username is already used by another user.");
        return n;
    }

    private static String checkEmail(String email) {
        String e = email == null ? "" : email.strip();
        if (!EMAIL.matcher(e).matches() || e.length() > 200) throw bad("E_EMAIL", "Invalid email address.");
        return e;
    }

    /** 자체 계정 비밀번호 규칙(관리자 지정·본인 변경 공통). */
    public static String checkPassword(String pw) {
        if (pw == null || pw.length() < 10 || pw.length() > 72 || !pw.matches(".*[A-Za-z].*") || !pw.matches(".*[0-9].*")) {
            throw bad("E_PASSWORD", "Password must be 10-72 characters and include both letters and digits.");
        }
        return pw;
    }

    private UserView view(long id) {
        UserAdminMapper.Row r = must(id);
        JsonNode g = null;
        try {
            if (r.giteaUsername() != null) g = gitea.admin().get("/users/{u}", r.giteaUsername());
        } catch (GiteaException ignored) { /* 화면에는 Gitea 정보 없이 */ }
        return new UserView(r, roles(r.roles()), giteaInfo(g));
    }

    private UserAdminMapper.Row must(long id) {
        UserAdminMapper.Row r = users.find(id);
        if (r == null) throw new ApiException(HttpStatus.NOT_FOUND, "E_NOT_FOUND", "User not found.");
        return r;
    }

    private static Map<String, Object> giteaInfo(JsonNode u) {
        if (u == null) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("login", u.path("login").asText());
        m.put("email", u.path("email").asText(""));
        m.put("fullName", u.path("full_name").asText(""));
        m.put("siteAdmin", u.path("is_admin").asBoolean());
        m.put("prohibitLogin", u.path("prohibit_login").asBoolean());
        m.put("active", u.path("active").asBoolean(true));
        m.put("lastLogin", u.path("last_login").asText(null));
        m.put("created", u.path("created").asText(null));
        return m;
    }

    private static List<String> roles(String csv) {
        return csv == null || csv.isBlank() ? List.of() : List.of(csv.split(","));
    }

    private static List<String> nn(List<String> l) {
        return l == null ? List.of() : l;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static ApiException bad(String code, String msg) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, msg);
    }
}
