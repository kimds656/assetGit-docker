package com.assetgit.core.admin;

import com.assetgit.common.ApiException;
import com.assetgit.core.audit.AuditService;
import com.assetgit.core.auth.CurrentUser;
import com.assetgit.core.gitea.GiteaClient;
import com.assetgit.core.system.SystemAdminRow;
import com.assetgit.core.system.SystemMapper;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 관리 → 대상 시스템: assetGit 가 관리할 시스템(프로젝트) 등록. 시스템 1개 = Gitea 조직 1개.
 * 등록하면 조직(없으면)과 기본 팀 5개(developers·db-approvers·admins·dba·release)를 만들고,
 * 등록·수정한 관리자를 그 조직 admins 팀에 넣는다(조직이 private 이라 구성원이 아니면 화면에서 조직이 보이지 않음),
 * DB 종류를 고르면 DB 형상 확장을 켠다. 저장소·DB 접속·스키마는 다음 단계 화면에서 한다.
 * ops/01-org-teams.sh 와 같은 팀 구성이다(둘을 고칠 때는 함께 고친다).
 */
@RestController
@RequestMapping("/api/admin/systems")
public class SystemAdminController {
    static final Pattern ID = Pattern.compile("^[a-z][a-z0-9_-]{1,29}$");
    static final Pattern ORG = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,38}$");
    static final Set<String> DB_KINDS = Set.of("tibero", "oracle", "postgresql");

    /** 팀 이름 → Gitea 권한. */
    static final Map<String, String> TEAMS = new LinkedHashMap<>();
    static {
        TEAMS.put("developers", "write");
        TEAMS.put("db-approvers", "write");
        TEAMS.put("admins", "admin");
        TEAMS.put("dba", "write");
        TEAMS.put("release", "write");
    }
    private static final Map<String, String> TEAM_DESC = Map.of(
            "developers", "Developers", "db-approvers", "Approve DB change PRs (2+ members)", "admins", "Merge protected file changes",
            "dba", "Approve db/admin, db/config and risk changes", "release", "Release tags (production release)");
    private static final List<String> UNITS = List.of("repo.code", "repo.issues", "repo.pulls", "repo.releases",
            "repo.wiki", "repo.projects", "repo.actions");

    private final SystemMapper systems;
    private final GiteaClient gitea;
    private final AuditService audit;
    private final AdminActor admin;

    public SystemAdminController(SystemMapper systems, GiteaClient gitea, AuditService audit, AdminActor admin) {
        this.systems = systems;
        this.gitea = gitea;
        this.audit = audit;
        this.admin = admin;
    }

    public record Input(String systemId, String name, String giteaOrg, String dbKind, String templateRepo, String status) {}

    public record Created(SystemAdminRow system, boolean orgCreated, List<String> teamsCreated) {}

    @GetMapping
    public List<SystemAdminRow> list() {
        admin.require();
        return systems.findAllForAdmin();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Created create(@RequestBody Input in) {
        CurrentUser me = admin.requireUser();
        String actor = me.loginName();
        String id = trim(in.systemId());
        String org = trim(in.giteaOrg());
        String name = trim(in.name());
        if (id == null || !ID.matcher(id).matches()) throw bad("E_SYSTEM_ID", "System ID must be 2-30 characters, start with a lowercase letter, and contain only lowercase letters, digits, '_', '-' (e.g. icam).");
        if (org == null) org = id;
        if (!ORG.matcher(org).matches()) throw bad("E_ORG", "Gitea organization name may only contain letters, digits, '.', '_', '-'.");
        if (name == null || name.length() > 100) throw bad("E_NAME", "Enter a system name (up to 100 characters).");
        String dbKind = dbKind(in.dbKind());
        if (systems.find(id) != null) throw new ApiException(HttpStatus.CONFLICT, "E_SYSTEM_EXISTS", "System " + id + " already exists.");
        if (systems.findByOrg(org) != null) throw new ApiException(HttpStatus.CONFLICT, "E_ORG_USED", "Organization " + org + " is already linked to another target system.");
        String tpl = trim(in.templateRepo()) != null ? trim(in.templateRepo()) : org + "-template";

        GiteaClient.Calls g = gitea.admin();
        boolean orgCreated = ensureOrg(g, org, name);
        List<String> teamsCreated = ensureTeams(g, org);
        boolean joined = joinAdmins(g, org, me.giteaUsername());

        systems.insert(id, name, org, actor, tpl);
        systems.upsertDbConfig(id, dbKind, actor);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("org", org);
        detail.put("orgCreated", orgCreated);
        detail.put("teamsCreated", teamsCreated);
        detail.put("joinedAdmins", joined);
        detail.put("dbKind", dbKind);
        audit.record(actor, "SYSTEM_CREATE", id, org, detail);
        return new Created(row(id), orgCreated, teamsCreated);
    }

    @PutMapping("/{id}")
    @Transactional
    public SystemAdminRow update(@PathVariable String id, @RequestBody Input in) {
        CurrentUser me = admin.requireUser();
        String actor = me.loginName();
        if (systems.find(id) == null) throw new ApiException(HttpStatus.NOT_FOUND, "E_SYSTEM", "Target system not found: " + id);
        String name = trim(in.name());
        if (name == null || name.length() > 100) throw bad("E_NAME", "Enter a system name (up to 100 characters).");
        String status = in.status() == null ? "ACTIVE" : in.status();
        if (!status.equals("ACTIVE") && !status.equals("INACTIVE")) throw bad("E_STATUS", "Status must be ACTIVE or INACTIVE.");
        String dbKind = dbKind(in.dbKind());
        systems.update(id, name, trim(in.templateRepo()), status);
        // 예전에 등록한 시스템도 저장하면 없는 조직·빠진 기본 팀을 만들고 저장한 관리자를 admins 팀에 넣는다
        String org = row(id).giteaOrg();
        GiteaClient.Calls g = gitea.admin();
        ensureOrg(g, org, name);
        ensureTeams(g, org);
        joinAdmins(g, org, me.giteaUsername());
        systems.upsertDbConfig(id, dbKind, actor);
        audit.record(actor, "SYSTEM_UPDATE", id, id, Map.of("status", status, "dbKind", dbKind == null ? "-" : dbKind));
        return row(id);
    }

    /**
     * 대상 시스템 삭제. DB 접속·객체 잠금이 남아 있으면 거절(먼저 정리). deleteOrg 면 Gitea 조직도 지우는데,
     * 저장소가 하나라도 있으면 아무것도 지우지 않고 거절한다(저장소는 자동으로 지우지 않음).
     * 감사·알림·운영 반영 요청 기록은 남는다. Gitea 삭제가 실패하면 DB 삭제도 되돌린다(Gitea 호출을 맨 마지막에).
     */
    @DeleteMapping("/{id}")
    @Transactional
    public void delete(@PathVariable String id, @RequestParam(defaultValue = "false") boolean deleteOrg) {
        CurrentUser me = admin.requireUser();
        var sys = systems.find(id);
        if (sys == null) throw new ApiException(HttpStatus.NOT_FOUND, "E_SYSTEM", "Target system not found: " + id);
        int conns = systems.countConnections(id);
        if (conns > 0) throw new ApiException(HttpStatus.CONFLICT, "E_SYSTEM_IN_USE",
                id + " still has " + conns + " DB connection(s). Delete them in Administration → DB connections first.");
        int locks = systems.countLocks(id);
        if (locks > 0) throw new ApiException(HttpStatus.CONFLICT, "E_SYSTEM_IN_USE",
                id + " still has " + locks + " object lock(s). Release them in Object locks first.");
        GiteaClient.Calls g = gitea.admin();
        String org = sys.giteaOrg();
        boolean orgExists = deleteOrg && g.exists("/orgs/{o}", org);
        if (orgExists) requireNoRepos(g, org);
        systems.deleteExtensions(id);
        systems.delete(id);
        if (orgExists) g.delete("/orgs/{o}", org);
        audit.record(me.loginName(), "SYSTEM_DELETE", id, org, Map.of("orgDeleted", orgExists));
    }

    /** 조직에 저장소가 있으면 거절. 저장소는 사람이 직접 지우거나 옮긴다. */
    static void requireNoRepos(GiteaClient.Calls g, String org) {
        GiteaClient.Page p = g.page("/orgs/" + org + "/repos", Map.of("limit", 50));
        long n = Math.max(p.total(), p.items().size());
        if (n > 0) {
            List<String> names = p.items().stream().limit(5).map(r -> r.path("name").asText()).toList();
            throw new ApiException(HttpStatus.CONFLICT, "E_ORG_HAS_REPOS", "Organization " + org + " still has " + n
                    + " repositor" + (n == 1 ? "y" : "ies") + " (" + String.join(", ", names) + (n > 5 ? ", …" : "")
                    + "). Delete or transfer them first (repository → Settings).");
        }
    }

    /** 없는 기본 팀만 만든다(있으면 그대로). 만든 팀 이름. */
    private List<String> ensureTeams(GiteaClient.Calls g, String org) {
        Set<String> have = new HashSet<>();
        for (JsonNode t : g.page("/orgs/" + org + "/teams", Map.of("limit", 50)).items()) have.add(t.path("name").asText());
        List<String> made = new ArrayList<>();
        for (Map.Entry<String, String> e : TEAMS.entrySet()) {
            if (have.contains(e.getKey())) continue;
            Map<String, Object> units = new LinkedHashMap<>();
            for (String u : UNITS) units.put(u, e.getValue());
            units.put("repo.ext_issues", "read");
            units.put("repo.ext_wiki", "read");
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("name", e.getKey());
            body.put("description", TEAM_DESC.get(e.getKey()));
            body.put("permission", e.getValue());
            body.put("includes_all_repositories", true);
            body.put("can_create_org_repo", false);
            body.put("units_map", units);
            g.post("/orgs/" + org + "/teams", body);
            made.add(e.getKey());
        }
        return made;
    }

    /** Gitea 조직이 없으면 만든다(private). 만들었으면 true. */
    private boolean ensureOrg(GiteaClient.Calls g, String org, String fullName) {
        if (g.exists("/orgs/" + org)) return false;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("username", org);
        body.put("full_name", fullName);
        body.put("visibility", "private");
        body.put("repo_admin_change_team_access", false);
        g.post("/orgs", body);
        return true;
    }

    /** 조직 admins 팀에 사람을 넣는다(이미 있으면 그대로). 넣었으면 true. Gitea 아이디가 없으면 건너뜀. */
    private boolean joinAdmins(GiteaClient.Calls g, String org, String giteaUser) {
        if (giteaUser == null || giteaUser.isBlank()) return false;
        for (JsonNode t : g.page("/orgs/" + org + "/teams", Map.of("limit", 50)).items()) {
            if (!"admins".equals(t.path("name").asText())) continue;
            long teamId = t.path("id").asLong();
            if (g.exists("/teams/{id}/members/{u}", teamId, giteaUser)) return false;
            g.put("/teams/{id}/members/{u}", Map.of(), teamId, giteaUser);
            return true;
        }
        return false;
    }

    private SystemAdminRow row(String id) {
        return systems.findAllForAdmin().stream().filter(r -> r.systemId().equals(id)).findFirst().orElseThrow();
    }

    /** 빈 값 = DB 형상을 쓰지 않음. */
    static String dbKind(String v) {
        String k = trim(v);
        if (k == null) return null;
        k = k.toLowerCase(java.util.Locale.ROOT);
        if (!DB_KINDS.contains(k)) throw bad("E_DB_KIND", "DB type must be one of tibero, oracle, postgresql.");
        return k;
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static ApiException bad(String code, String msg) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, msg);
    }
}
