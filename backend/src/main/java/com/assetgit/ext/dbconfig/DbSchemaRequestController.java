package com.assetgit.ext.dbconfig;

import com.assetgit.common.ApiException;
import com.assetgit.core.admin.AdminActor;
import com.assetgit.core.admin.UserAdminMapper;
import com.assetgit.core.api.RepoNames;
import com.assetgit.core.audit.AuditService;
import com.assetgit.core.auth.CurrentUserService;
import com.assetgit.core.dbconn.DbConnectionMapper;
import com.assetgit.core.dbconn.DbConnectionRow;
import com.assetgit.core.dbconn.DbConnectionService;
import com.assetgit.core.gitea.GiteaClient;
import com.assetgit.core.notice.NoticeService;
import com.assetgit.core.system.SystemMapper;
import com.assetgit.core.system.SystemRow;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 공용 작업 스키마·CI 스키마·개인 스키마 만들기 요청(SCM-500 의 assetGit 판, DB 3단계 4A).
 * 개인 스키마(ME): &lt;기준&gt;_&lt;아이디&gt;(예: ICAM_DEV01). 구축설계서(2026-12-30)대로 공용 작업 스키마의 전체 구조·코드를 복제한다
 * (같은 요청 파일의 "-- @work-op clone-me", db-admin 이 계정을 만든 뒤 이어서). 공용 작업 스키마는 표·뷰 SELECT 만 준다.
 * DB 에 바로 만들지 않는다. "모든 작업은 PR → 승인 → 파이프라인" 규칙대로:
 * <ol>
 *   <li>스키마 비밀번호를 저장소 Actions 비밀값(&lt;용도&gt;_SCHEMA_PW)으로 넣는다. 파일·PR 에는 자리표시자만.</li>
 *   <li>db/admin/A&lt;14자리&gt;__create_&lt;스키마&gt;.sql 을 새 브랜치에 커밋하고 dev 로 PR 을 연다.</li>
 *   <li>db-approvers 승인 → 병합되면 db-admin 워크플로가 관리 계정으로 실행한다.</li>
 *   <li>(선택) 접속 정보를 assetGit 에 미리 등록한다. 스키마가 생긴 뒤 연결 시험·비밀값 반영을 한다.</li>
 * </ol>
 */
@RestController
@RequestMapping("/api/admin/db-schemas")
public class DbSchemaRequestController {
    /** db-admin.yml 이 env 로 넘겨 주는 자리표시자만 쓴다. 새 용도를 더하면 워크플로에도 한 줄 더한다. */
    static final Map<String, String> PLACEHOLDER = Map.of("WORK", "WORK_SCHEMA_PW", "CI", "CI_SCHEMA_PW", "ME", "ME_SCHEMA_PW", "SNAP", "SNAP_SCHEMA_PW", "RO", "RO_SCHEMA_PW");
    static final Pattern SCHEMA = Pattern.compile("^[A-Z][A-Z0-9_]{1,29}$");
    static final Pattern TABLESPACE = Pattern.compile("^[A-Z][A-Z0-9_$#]{0,29}$");
    /** 따옴표 없이 쓸 수 있는 비밀번호(Tibero·Oracle 공통): 영문으로 시작, 영문·숫자·_ 10~30자. */
    static final Pattern PASSWORD = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{9,29}$");
    static final Set<String> RESERVED = Set.of("SYS", "SYSTEM", "SYSCAT", "SYSGIS", "OUTLN", "PUBLIC", "TIBERO", "TIBERO1");
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final GiteaClient gitea;
    private final CurrentUserService current;
    private final SystemMapper systems;
    private final DbConnectionMapper connections;
    private final DbConnectionService connectionService;
    private final AuditService audit;
    private final AdminActor admin;
    private final UserAdminMapper users;

    public DbSchemaRequestController(GiteaClient gitea, CurrentUserService current, SystemMapper systems,
                                     DbConnectionMapper connections, DbConnectionService connectionService,
                                     AuditService audit, AdminActor admin, UserAdminMapper users) {
        this.gitea = gitea;
        this.current = current;
        this.systems = systems;
        this.connections = connections;
        this.connectionService = connectionService;
        this.audit = audit;
        this.admin = admin;
        this.users = users;
    }

    /**
     * 개인 스키마 현황(읽기만): 관리 계정(ADMIN 접속)으로 &lt;조직&gt;_* 계정, 오브젝트 수·INVALID, 처음 복제 기준 커밋, 마지막 db-me 반영, 크기.
     * ADMIN 접속이 없으면 available=false.
     */
    @GetMapping("/personal")
    public Map<String, Object> personal(@RequestParam String systemId) {
        admin.require();
        SystemRow sys = systems.find(systemId);
        if (sys == null) throw bad("E_SYSTEM", "Choose a registered target system.");
        String prefix = sys.giteaOrg().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_]", "_");
        if (!PersonalSchemas.NAME.matcher(prefix).matches()) {
            return Map.of("available", false, "message", "The organization name can't be used as a schema prefix: " + sys.giteaOrg());
        }
        List<DbConnectionRow> conns = connections.list(sys.systemId());
        DbConnectionRow adm = conns.stream().filter(c -> "ADMIN".equals(c.envCode()) && c.enabled()).findFirst().orElse(null);
        if (adm == null) {
            return Map.of("available", false, "message", "Register the ADMIN connection (the account db-admin and db-me use) to see personal schemas.");
        }
        String account = adm.username().toUpperCase(Locale.ROOT);
        Map<String, Object> q = connectionService.queryWith(sys.systemId(), "ADMIN", PersonalSchemas.queries(prefix, account));
        if (q == null) return Map.of("available", false, "message", "The ADMIN connection is disabled.");
        Map<String, String> byId = new LinkedHashMap<>();
        for (UserAdminMapper.Row u : users.list()) {
            if (u.giteaUsername() != null && !u.giteaUsername().isBlank()) byId.putIfAbsent(PersonalSchemas.suffixOf(u.giteaUsername()), u.loginName());
        }
        @SuppressWarnings("unchecked")
        List<Object> results = (List<Object>) q.get("results");
        Map<String, Object> out = new LinkedHashMap<>(PersonalSchemas.assemble(prefix, results, byId,
                conns.stream().map(DbConnectionRow::username).toList()));
        out.put("available", true);
        out.put("prefix", prefix);
        out.put("account", account);
        return out;
    }

    /**
     * @param repo      db/ 폴더가 있는 저장소(같은 조직)
     * @param jdbcUrl   값이 있으면 접속 정보도 등록(계정 = 스키마 이름)
     */
    public record Input(String systemId, String envCode, String schemaName, String repo, String baseBranch,
                        String tablespace, String password, String jdbcUrl, String dbType, String sharedSchema, Integer quotaMb) {}

    @PostMapping("/request")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> request(@RequestBody Input in) {
        String actor = admin.require();
        SystemRow sys = in.systemId() == null ? null : systems.find(in.systemId());
        if (sys == null) throw bad("E_SYSTEM", "Choose a registered target system.");
        String placeholder = PLACEHOLDER.get(in.envCode());
        if (placeholder == null) throw bad("E_ENV", "You can create WORK (shared work schema), CI (CI schema), ME (personal schema), SNAP (production data load schema) or RO (developer read-only account).");
        boolean personal = "ME".equals(in.envCode());
        String schema = in.schemaName() == null ? "" : in.schemaName().strip().toUpperCase(Locale.ROOT);
        if (!SCHEMA.matcher(schema).matches() || RESERVED.contains(schema)) {
            throw bad("E_SCHEMA_NAME", "Schema name must be 2-30 characters, start with an uppercase letter, and contain only uppercase letters, digits and '_' (e.g. ICAM_WORK).");
        }
        List<DbConnectionRow> conns = connections.list(sys.systemId());
        for (DbConnectionRow c : conns) {
            if (Set.of("DEV", "PROD", "ADMIN").contains(c.envCode()) && schema.equalsIgnoreCase(c.username())) {
                throw bad("E_SCHEMA_BASE", schema + " is the " + c.envCode() + " account. Base and production schemas can't be created here.");
            }
        }
        String shared = null;
        if (personal) {
            DbConnectionRow work = conns.stream().filter(c -> "WORK".equals(c.envCode())).findFirst().orElse(null);
            shared = in.sharedSchema() != null && !in.sharedSchema().isBlank() ? in.sharedSchema().strip().toUpperCase(Locale.ROOT)
                    : work == null ? null : work.username().toUpperCase(Locale.ROOT);
            if (shared == null || !SCHEMA.matcher(shared).matches()) throw bad("E_SHARED", "Enter the shared work schema name (e.g. ICAM_WORK). If a WORK connection is registered, its account is used.");
            if (shared.equals(schema)) throw bad("E_SCHEMA_NAME", "The personal schema must differ from the shared work schema.");
            for (DbConnectionRow c : conns) {
                if (schema.equalsIgnoreCase(c.username())) throw bad("E_SCHEMA_NAME", schema + " is the " + c.envCode() + " account.");
            }
        }
        List<String> readOwners = null;
        if ("RO".equals(in.envCode())) {
            // 조회 전용: 기준 스키마(DEV 계정)·공용 작업 스키마(WORK 계정)의 표·뷰 SELECT 만
            readOwners = conns.stream().filter(c -> Set.of("DEV", "WORK").contains(c.envCode()))
                    .map(c -> c.username().toUpperCase(Locale.ROOT)).filter(u -> SCHEMA.matcher(u).matches()).distinct().sorted().toList();
            if (readOwners.isEmpty()) throw bad("E_RO_OWNERS", "Can't tell which schemas to grant read access to. Register the DEV (base) and WORK (shared) connections first.");
            for (DbConnectionRow c : conns) {
                if (schema.equalsIgnoreCase(c.username())) throw bad("E_SCHEMA_NAME", schema + " is the " + c.envCode() + " account.");
            }
        }
        String ts = in.tablespace() == null || in.tablespace().isBlank() ? null : in.tablespace().strip().toUpperCase(Locale.ROOT);
        if (ts != null && !TABLESPACE.matcher(ts).matches()) throw bad("E_TABLESPACE", "Invalid tablespace name.");
        Integer quota = personal ? in.quotaMb() : null;
        if (quota != null && (quota < 1 || quota > 10_000_000)) throw bad("E_QUOTA", "Quota must be between 1 and 10000000 MB.");
        if (quota != null && ts == null) throw bad("E_QUOTA", "Enter the default tablespace to set a quota on it.");
        if (in.password() == null || !PASSWORD.matcher(in.password()).matches()) {
            throw bad("E_PASSWORD", "Password must be 10-30 characters, start with a letter, and contain only letters, digits and '_' (so it works without quotes).");
        }
        String repo = in.repo();
        RepoNames.check(sys.giteaOrg(), repo == null ? "" : repo);
        String baseBranch = RepoNames.ref(in.baseBranch() == null || in.baseBranch().isBlank() ? "dev" : in.baseBranch());
        String repoBase = "/repos/" + sys.giteaOrg() + "/" + repo;
        String branch = "feature/db-admin-create-" + schema.toLowerCase(Locale.ROOT).replace('_', '-');

        GiteaClient.Calls me = current.gitea();
        if (me.exists(repoBase + "/branches/" + branch)) {
            throw new ApiException(HttpStatus.CONFLICT, "E_REQUEST_EXISTS", "Request branch " + branch + " already exists. Finish that pull request or delete the branch.");
        }
        // 비밀값 자리(<용도>_SCHEMA_PW)는 용도마다 하나다. 같은 용도 요청이 열려 있으면 비밀번호가 덮이므로 막는다.
        for (JsonNode pr : me.page(repoBase + "/pulls", Map.of("state", "open", "limit", 50)).items()) {
            String title = pr.path("title").asText("");
            if ((title.startsWith(NoticeService.DB_OPS_PREFIX) || title.startsWith(NoticeService.LEGACY_DB_OPS_PREFIX)) && title.endsWith("(" + in.envCode() + ")")) {
                throw new ApiException(HttpStatus.CONFLICT, "E_REQUEST_OPEN", "Schema request PR #" + pr.path("number").asInt() + " for the same environment is already open. Merge or close it first.");
            }
        }

        // 1) 비밀번호 → 저장소 Actions 비밀값. db-admin 워크플로만 읽는다.
        gitea.admin().put(repoBase + "/actions/secrets/" + placeholder, Map.of("data", in.password()));

        // 2) 관리 스크립트 커밋 + PR (요청한 사람 이름으로)
        String stamp = ZonedDateTime.now(ZoneId.of("Asia/Seoul")).format(TS);
        String path = "db/admin/A" + stamp + "__create_" + schema + ".sql";
        String sql = personal ? personalScript(schema, shared, ts, quota, placeholder, actor)
                : readOwners != null ? readOnlyScript(schema, readOwners, placeholder, actor)
                : script(in.envCode(), schema, ts, placeholder, actor);
        Map<String, Object> commit = new LinkedHashMap<>();
        commit.put("branch", baseBranch);
        commit.put("new_branch", branch);
        commit.put("message", "DB admin: create schema " + schema + " (" + in.envCode() + ")");
        commit.put("files", List.of(Map.of("operation", "create", "path", path,
                "content", Base64.getEncoder().encodeToString(sql.getBytes(StandardCharsets.UTF_8)))));
        me.post(repoBase + "/contents", commit);

        Map<String, Object> pr = new LinkedHashMap<>();
        pr.put("base", baseBranch);
        pr.put("head", branch);
        pr.put("title", NoticeService.DB_OPS_PREFIX + " Create schema " + schema + " (" + in.envCode() + ")");
        boolean register = !personal && !"SNAP".equals(in.envCode()) && !"RO".equals(in.envCode()) && in.jdbcUrl() != null && !in.jdbcUrl().isBlank();
        pr.put("body", personal ? personalPrBody(schema, shared, ts, quota, path, placeholder)
                : readOwners != null ? readOnlyPrBody(schema, readOwners, path, placeholder)
                : prBody(in.envCode(), schema, path, placeholder, register));
        JsonNode created = me.post(repoBase + "/pulls", pr);

        // 3) (선택) 접속 정보 등록. 비밀값 반영은 스키마가 생긴 뒤 시험하고 한다.
        Long connId = null;
        if (register) {
            DbConnectionRow existing = conns.stream().filter(c -> c.envCode().equals(in.envCode())).findFirst().orElse(null);
            DbConnectionService.Input ci = new DbConnectionService.Input(sys.systemId(), in.envCode(),
                    in.dbType() == null || in.dbType().isBlank() ? "TIBERO" : in.dbType(), in.jdbcUrl(), schema, in.password(),
                    "Schema request PR #" + created.path("number").asInt(), "DB_" + in.envCode(),
                    existing == null ? "NONE" : existing.syncTarget(), true);
            connId = existing == null ? connectionService.create(ci, actor).connId() : connectionService.update(existing.connId(), ci, actor).connId();
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("repo", sys.giteaOrg() + "/" + repo);
        out.put("pullNumber", created.path("number").asInt());
        out.put("branch", branch);
        out.put("file", path);
        out.put("secret", placeholder);
        out.put("connId", connId);
        Map<String, Object> detail = new LinkedHashMap<>(out);
        detail.put("envCode", in.envCode());
        detail.put("schema", schema);
        audit.record(actor, "DB_SCHEMA_REQUEST", sys.systemId(), sys.giteaOrg() + "/" + repo + "#" + created.path("number").asInt(), detail);
        return out;
    }

    /** Tibero·Oracle 공통 문법. 비밀번호는 자리표시자(db-admin 워크플로가 비밀값으로 채움). */
    static String script(String env, String schema, String tablespace, String placeholder, String actor) {
        String purpose = switch (env) { case "WORK" -> "공용 작업 스키마"; case "SNAP" -> "운용 데이터 적재용 스키마(반출 파일을 넣는 곳, 표는 db 도구가 만든다)"; default -> "CI 스키마"; };
        return "-- " + purpose + " " + schema + " 만들기 (assetGit 스키마 만들기 요청, 요청자 " + actor + ")\n"
                + "-- ${" + placeholder + "} 는 db-admin 워크플로가 저장소 비밀값으로 채운다. 값은 파일에 넣지 않는다.\n"
                + "-- 기준 스키마 오브젝트 복사는 이 스크립트가 하지 않는다(만든 뒤 별도 작업).\n"
                + "CREATE USER " + schema + " IDENTIFIED BY ${" + placeholder + "}"
                + (tablespace == null ? "" : " DEFAULT TABLESPACE " + tablespace) + ";\n"
                + "GRANT CONNECT, RESOURCE TO " + schema + ";\n"
                + "GRANT CREATE VIEW, CREATE SYNONYM TO " + schema + ";\n";
    }

    /**
     * 개인 스키마: 표·시퀀스·트리거·코드를 만들 권한 + 공용 작업 스키마 표·뷰 SELECT(시험 데이터를 가져올 때, 쓰기 권한은 주지 않음).
     * 끝의 "-- @work-op clone-me" 로 db-admin 이 이어서 공용 작업 스키마의 전체 구조·코드를 복제한다(데이터는 넣지 않음).
     * 공용에 나중에 생기는 표·뷰 SELECT 는 db-deploy-dev 가 공용 반영 뒤 준다(Personal.grantRead).
     */
    static String personalScript(String schema, String shared, String tablespace, Integer quotaMb, String placeholder, String actor) {
        return "-- 개인 스키마 " + schema + " 만들기 (공용 " + shared + " 전체 구조·코드 복제, assetGit 요청자 " + actor + ")\n"
                + "-- ${" + placeholder + "} 는 db-admin 워크플로가 저장소 비밀값으로 채운다. 첫 비밀번호이므로 받은 사람이 바로 바꾼다.\n"
                + "CREATE USER " + schema + " IDENTIFIED BY ${" + placeholder + "}"
                + (tablespace == null ? "" : " DEFAULT TABLESPACE " + tablespace) + ";\n"
                + (tablespace == null ? "" : "ALTER USER " + schema + " QUOTA " + (quotaMb == null ? "UNLIMITED" : quotaMb + "M") + " ON " + tablespace + ";\n")
                + "GRANT CONNECT, RESOURCE TO " + schema + ";\n"
                + "GRANT CREATE TABLE, CREATE VIEW, CREATE SEQUENCE, CREATE SYNONYM, CREATE PROCEDURE, CREATE TRIGGER, CREATE TYPE TO " + schema + ";\n"
                + "-- 공용 작업 스키마는 조회만: 표·뷰 SELECT(시험 데이터를 개인 스키마로 가져올 때). 공용을 바꾸는 권한은 주지 않는다\n"
                + "BEGIN\n"
                + "  FOR r IN (SELECT OBJECT_NAME FROM ALL_OBJECTS\n"
                + "            WHERE OWNER = '" + shared + "'\n"
                + "              AND OBJECT_TYPE IN ('TABLE', 'VIEW')\n"
                + "              AND OBJECT_NAME NOT LIKE 'BIN$%') LOOP\n"
                + "    EXECUTE IMMEDIATE 'GRANT SELECT ON " + shared + ".\"' || r.OBJECT_NAME || '\" TO " + schema + "';\n"
                + "  END LOOP;\n"
                + "END;\n"
                + "/\n"
                + "-- 이어서 db-admin 이 공용 " + shared + " → " + schema + " 처음 복제(표·제약·인덱스·시퀀스·뷰·코드·동의어, 데이터 없음)\n"
                + "-- @work-op clone-me " + schema + "\n";
    }

    /**
     * 개발자 조회 전용 계정(가이드의 DEV_RO): 접속 + 기준·공용 스키마 표·뷰 SELECT 만. 실행계획·데이터 확인용.
     * 바꾸는 권한이 없으므로 SQL 도구에서 실수로 기준·공용 스키마를 고칠 수 없다. 나중에 생긴 표는 같은 요청을 다시 하거나 dba 가 A 스크립트로 준다.
     */
    static String readOnlyScript(String schema, List<String> owners, String placeholder, String actor) {
        String in = String.join(", ", owners.stream().map(o -> "'" + o + "'").toList());
        return "-- 개발자 조회 전용 계정 " + schema + " 만들기 (assetGit 요청자 " + actor + ")\n"
                + "-- ${" + placeholder + "} 는 db-admin 워크플로가 저장소 비밀값으로 채운다. 값은 파일에 넣지 않는다.\n"
                + "-- 권한: 접속 + " + String.join("·", owners) + " 의 표·뷰 SELECT. 만들기·고치기·실행 권한은 주지 않는다.\n"
                + "CREATE USER " + schema + " IDENTIFIED BY ${" + placeholder + "};\n"
                + "GRANT CREATE SESSION TO " + schema + ";\n"
                + "BEGIN\n"
                + "  FOR r IN (SELECT OWNER, OBJECT_NAME FROM ALL_OBJECTS\n"
                + "            WHERE OWNER IN (" + in + ")\n"
                + "              AND OBJECT_TYPE IN ('TABLE', 'VIEW')\n"
                + "              AND OBJECT_NAME NOT LIKE 'BIN$%') LOOP\n"
                + "    EXECUTE IMMEDIATE 'GRANT SELECT ON \"' || r.OWNER || '\".\"' || r.OBJECT_NAME || '\" TO " + schema + "';\n"
                + "  END LOOP;\n"
                + "END;\n"
                + "/\n";
    }

    static String readOnlyPrBody(String schema, List<String> owners, String path, String placeholder) {
        return "assetGit **developer read-only account request**.\n\n"
                + "| Item | Value |\n|---|---|\n"
                + "| Account | `" + schema + "` |\n"
                + "| Can read | Tables and views in `" + String.join("`, `", owners) + "` (SELECT only) |\n"
                + "| Admin script | `" + path + "` |\n"
                + "| Password | Repository Actions secret `" + placeholder + "` (the file only has a placeholder) |\n\n"
                + "### Purpose\n"
                + "For developers to view data and execution plans in a SQL tool. It can't change the base or shared schemas, which prevents accidental direct edits. "
                + "Code changes still go through branch pushes (personal schema, `db-me`).\n\n"
                + "### Merge\n"
                + "`db/admin/**` is protected: after `dba` approves, only `admins` can merge.\n\n"
                + "### Review (DBA)\n"
                + "- [ ] Production data in the dev DB is masked (the read-only account is shared by several people)\n"
                + "- [ ] Whether execution plans need separate PLAN_TABLE or dictionary privileges (check on Tibero)\n"
                + "- [ ] Tables created later are not covered. Repeat this request or grant them with an A script if needed.\n";
    }

    static String personalPrBody(String schema, String shared, String tablespace, Integer quotaMb, String path, String placeholder) {
        return "Pull request created by an assetGit **personal schema request** (full structure copy + selective test data).\n\n"
                + "| Item | Value |\n|---|---|\n"
                + "| Personal schema | `" + schema + "` |\n"
                + "| Copied from | Shared work schema `" + shared + "` (approved baseline = this merge commit) |\n"
                + "| Shared work schema access | SELECT on tables and views only |\n"
                + "| Tablespace / quota | " + (tablespace == null ? "account default" : "`" + tablespace + "` / " + (quotaMb == null ? "unlimited" : quotaMb + " MB")) + " |\n"
                + "| Admin script | `" + path + "` |\n"
                + "| Initial password | Repository Actions secret `" + placeholder + "` (the file only has a placeholder) |\n\n"
                + "### Merge\n"
                + "`db/admin/**` is protected: after `dba` (code owners) approves, only `admins` (repository admins) can merge.\n\n"
                + "### What db-admin does after merge\n"
                + "1. Creates the account and grants (script above).\n"
                + "2. `-- @work-op clone-me`: copies every table (with keys and constraints), index, sequence, view, code object and synonym of `" + shared + "` into `" + schema + "`. **No data** is copied.\n"
                + "3. Records the baseline commit; assetGit → Admin → DB environments → Personal schemas shows it as READY.\n\n"
                + "### After that (developer)\n"
                + "1. Get the initial password, sign in and change it right away: `ALTER USER " + schema + " IDENTIFIED BY <new password>`\n"
                + "2. Load only the test data you need from `" + shared + "` (SELECT only), e.g. `INSERT INTO T (cols…) SELECT cols… FROM " + shared + ".T WHERE …`.\n"
                + "3. Pushing a working branch runs `db-me`: all your db/ changes (V scripts and objects) go into `" + schema + "` only. "
                + "The shared work schema changes only after your PR is merged into dev.\n"
                + "4. The local web app connects as `" + schema + "`.\n\n"
                + "### Review (DBA)\n"
                + "- [ ] The admin account can grant privileges on other schemas' objects (GRANT ANY OBJECT PRIVILEGE or DBA)\n"
                + "- [ ] Tablespace and quota (the schema holds a full copy of the structure plus the developer's test data)\n"
                + "- [ ] No write privileges on `" + shared + "` are granted\n";
    }

    static String prBody(String env, String schema, String path, String placeholder, boolean connRegistered) {
        return "Pull request created by an assetGit **schema request**.\n\n"
                + "| Item | Value |\n|---|---|\n"
                + "| Environment | " + env + " |\n"
                + "| Schema | `" + schema + "` |\n"
                + "| Admin script | `" + path + "` |\n"
                + "| Password | Repository Actions secret `" + placeholder + "` (the file only has a placeholder) |\n"
                + "| Connection | " + (connRegistered ? "Registered in assetGit (test it after the schema is created)" : "Not registered") + " |\n\n"
                + "### Merge\n"
                + "`db/admin/**` is protected: after `dba` (code owners) approves, only `admins` (repository admins) can merge.\n\n"
                + "### After merge\n"
                + "1. The `db-admin` workflow runs the script with the admin account (`DB_ADMIN_*`).\n"
                + "2. In assetGit → Admin → DB environments, test the " + env + " connection, then sync it to Actions secrets (`DB_" + env + "_*`).\n\n"
                + "### Review (DBA)\n"
                + "- [ ] Tablespace and size\n"
                + "- [ ] Granted privileges (CONNECT, RESOURCE, CREATE VIEW, CREATE SYNONYM) are sufficient but not excessive\n";
    }

    private static ApiException bad(String code, String msg) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, msg);
    }
}
