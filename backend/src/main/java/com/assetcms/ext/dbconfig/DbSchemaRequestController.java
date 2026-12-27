package com.assetcms.ext.dbconfig;

import com.assetcms.common.ApiException;
import com.assetcms.core.admin.AdminActor;
import com.assetcms.core.api.RepoNames;
import com.assetcms.core.audit.AuditService;
import com.assetcms.core.auth.CurrentUserService;
import com.assetcms.core.dbconn.DbConnectionMapper;
import com.assetcms.core.dbconn.DbConnectionRow;
import com.assetcms.core.dbconn.DbConnectionService;
import com.assetcms.core.gitea.GiteaClient;
import com.assetcms.core.notice.NoticeService;
import com.assetcms.core.system.SystemMapper;
import com.assetcms.core.system.SystemRow;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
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
 * 공용 작업 스키마·CI 스키마·개인 덧씌움 스키마 만들기 요청(SCM-500 의 asset-cms 판, DB 3단계 4A, 연계 문서 2.5).
 * 개인 덧씌움(ME): &lt;기준&gt;_&lt;아이디&gt;(예: ICAM_DEV01). 공용 작업 스키마 오브젝트 권한을 역할이 아니라 계정에 직접 준다(PL/SQL 컴파일에 필요).
 * DB 에 바로 만들지 않는다. "모든 작업은 PR → 승인 → 파이프라인" 규칙대로:
 * <ol>
 *   <li>스키마 비밀번호를 저장소 Actions 비밀값(&lt;용도&gt;_SCHEMA_PW)으로 넣는다. 파일·PR 에는 자리표시자만.</li>
 *   <li>db/admin/A&lt;14자리&gt;__create_&lt;스키마&gt;.sql 을 새 브랜치에 커밋하고 dev 로 PR 을 연다.</li>
 *   <li>db-approvers 승인 → 병합되면 db-admin 워크플로가 관리 계정으로 실행한다.</li>
 *   <li>(선택) 접속 정보를 asset-cms 에 미리 등록한다. 스키마가 생긴 뒤 연결 시험·비밀값 반영을 한다.</li>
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

    public DbSchemaRequestController(GiteaClient gitea, CurrentUserService current, SystemMapper systems,
                                     DbConnectionMapper connections, DbConnectionService connectionService,
                                     AuditService audit, AdminActor admin) {
        this.gitea = gitea;
        this.current = current;
        this.systems = systems;
        this.connections = connections;
        this.connectionService = connectionService;
        this.audit = audit;
        this.admin = admin;
    }

    /**
     * @param repo      db/ 폴더가 있는 저장소(같은 조직)
     * @param jdbcUrl   값이 있으면 접속 정보도 등록(계정 = 스키마 이름)
     */
    public record Input(String systemId, String envCode, String schemaName, String repo, String baseBranch,
                        String tablespace, String password, String jdbcUrl, String dbType, String sharedSchema) {}

    @PostMapping("/request")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> request(@RequestBody Input in) {
        String actor = admin.require();
        SystemRow sys = in.systemId() == null ? null : systems.find(in.systemId());
        if (sys == null) throw bad("E_SYSTEM", "Choose a registered target system.");
        String placeholder = PLACEHOLDER.get(in.envCode());
        if (placeholder == null) throw bad("E_ENV", "You can create WORK (shared work schema), CI (CI schema), ME (personal overlay schema), SNAP (production data load schema) or RO (developer read-only account).");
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
        String sql = personal ? personalScript(schema, shared, ts, placeholder, actor)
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
        pr.put("body", personal ? personalPrBody(schema, shared, path, placeholder)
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
        return "-- " + purpose + " " + schema + " 만들기 (asset-cms 스키마 만들기 요청, 요청자 " + actor + ")\n"
                + "-- ${" + placeholder + "} 는 db-admin 워크플로가 저장소 비밀값으로 채운다. 값은 파일에 넣지 않는다.\n"
                + "-- 기준 스키마 오브젝트 복사는 이 스크립트가 하지 않는다(만든 뒤 별도 작업).\n"
                + "CREATE USER " + schema + " IDENTIFIED BY ${" + placeholder + "}"
                + (tablespace == null ? "" : " DEFAULT TABLESPACE " + tablespace) + ";\n"
                + "GRANT CONNECT, RESOURCE TO " + schema + ";\n"
                + "GRANT CREATE VIEW, CREATE SYNONYM TO " + schema + ";\n";
    }

    /**
     * 개인 덧씌움 스키마: 코드 오브젝트를 만들 권한 + 공용 작업 스키마 오브젝트 권한(계정에 직접).
     * 동의어는 개발자의 첫 push 때 db-me 워크플로가 만든다(공용에 새 오브젝트가 생길 때마다 db apply 가 맞춘다).
     * 공용에 나중에 생기는 표 권한은 db 도구가 DB_WORK 계정으로 준다(Overlay.grantMissing).
     */
    static String personalScript(String schema, String shared, String tablespace, String placeholder, String actor) {
        return "-- 개인 덧씌움 스키마 " + schema + " 만들기 (공용 " + shared + " + 개인 덧씌움, asset-cms 요청자 " + actor + ")\n"
                + "-- ${" + placeholder + "} 는 db-admin 워크플로가 저장소 비밀값으로 채운다. 첫 비밀번호이므로 받은 사람이 바로 바꾼다.\n"
                + "CREATE USER " + schema + " IDENTIFIED BY ${" + placeholder + "}"
                + (tablespace == null ? "" : " DEFAULT TABLESPACE " + tablespace) + ";\n"
                + "GRANT CONNECT, RESOURCE TO " + schema + ";\n"
                + "GRANT CREATE VIEW, CREATE SYNONYM, CREATE PROCEDURE, CREATE TYPE TO " + schema + ";\n"
                + "-- 공용 작업 스키마 오브젝트 권한: 역할로 주면 개인 스키마의 프로시저가 컴파일되지 않으므로 계정에 직접 준다\n"
                + "BEGIN\n"
                + "  FOR r IN (SELECT OBJECT_NAME, OBJECT_TYPE FROM ALL_OBJECTS\n"
                + "            WHERE OWNER = '" + shared + "'\n"
                + "              AND OBJECT_TYPE IN ('TABLE', 'VIEW', 'SEQUENCE', 'PROCEDURE', 'FUNCTION', 'PACKAGE', 'TYPE')\n"
                + "              AND OBJECT_NAME NOT LIKE 'BIN$%') LOOP\n"
                + "    EXECUTE IMMEDIATE 'GRANT '\n"
                + "      || CASE r.OBJECT_TYPE WHEN 'TABLE' THEN 'SELECT, INSERT, UPDATE, DELETE' WHEN 'VIEW' THEN 'SELECT' WHEN 'SEQUENCE' THEN 'SELECT' ELSE 'EXECUTE' END\n"
                + "      || ' ON " + shared + ".\"' || r.OBJECT_NAME || '\" TO " + schema + "';\n"
                + "  END LOOP;\n"
                + "END;\n"
                + "/\n";
    }

    /**
     * 개발자 조회 전용 계정(가이드의 DEV_RO): 접속 + 기준·공용 스키마 표·뷰 SELECT 만. 실행계획·데이터 확인용.
     * 바꾸는 권한이 없으므로 SQL 도구에서 실수로 기준·공용 스키마를 고칠 수 없다. 나중에 생긴 표는 같은 요청을 다시 하거나 dba 가 A 스크립트로 준다.
     */
    static String readOnlyScript(String schema, List<String> owners, String placeholder, String actor) {
        String in = String.join(", ", owners.stream().map(o -> "'" + o + "'").toList());
        return "-- 개발자 조회 전용 계정 " + schema + " 만들기 (asset-cms 요청자 " + actor + ")\n"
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
        return "asset-cms **developer read-only account request**.\n\n"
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

    static String personalPrBody(String schema, String shared, String path, String placeholder) {
        return "Pull request created by an asset-cms **personal overlay schema request** (③ shared + personal overlay).\n\n"
                + "| Item | Value |\n|---|---|\n"
                + "| Personal schema | `" + schema + "` |\n"
                + "| Shared work schema | `" + shared + "` |\n"
                + "| Admin script | `" + path + "` |\n"
                + "| Initial password | Repository Actions secret `" + placeholder + "` (the file only has a placeholder) |\n\n"
                + "### Merge\n"
                + "`db/admin/**` is protected: after `dba` (code owners) approves, only `admins` (repository admins) can merge.\n\n"
                + "### After merge (developer)\n"
                + "1. Get the initial password (for SQL tools and the local web app), sign in, and change it right away: `ALTER USER " + schema + " IDENTIFIED BY <new password>`\n"
                + "2. When you push a working branch, `db-me` creates personal synonyms and applies your changed code (no db tool or connection file on your PC). "
                + "To align it once at the start, run Pipelines → `db-me` (action=sync).\n"
                + "3. The local web app connects with `CURRENT_SCHEMA=" + schema + "`.\n\n"
                + "### Review (DBA)\n"
                + "- [ ] The admin account can grant privileges on other schemas' objects (GRANT ANY OBJECT PRIVILEGE or DBA)\n"
                + "- [ ] DML privileges on shared tables (SELECT, INSERT, UPDATE, DELETE) are acceptable on the dev server\n"
                + "- [ ] Tablespace (personal schemas only hold code, so it can be small)\n";
    }

    static String prBody(String env, String schema, String path, String placeholder, boolean connRegistered) {
        return "Pull request created by an asset-cms **schema request**.\n\n"
                + "| Item | Value |\n|---|---|\n"
                + "| Environment | " + env + " |\n"
                + "| Schema | `" + schema + "` |\n"
                + "| Admin script | `" + path + "` |\n"
                + "| Password | Repository Actions secret `" + placeholder + "` (the file only has a placeholder) |\n"
                + "| Connection | " + (connRegistered ? "Registered in asset-cms (test it after the schema is created)" : "Not registered") + " |\n\n"
                + "### Merge\n"
                + "`db/admin/**` is protected: after `dba` (code owners) approves, only `admins` (repository admins) can merge.\n\n"
                + "### After merge\n"
                + "1. The `db-admin` workflow runs the script with the admin account (`DB_ADMIN_*`).\n"
                + "2. In asset-cms → Admin → DB environments, test the " + env + " connection, then sync it to Actions secrets (`DB_" + env + "_*`).\n\n"
                + "### Review (DBA)\n"
                + "- [ ] Tablespace and size\n"
                + "- [ ] Granted privileges (CONNECT, RESOURCE, CREATE VIEW, CREATE SYNONYM) are sufficient but not excessive\n";
    }

    private static ApiException bad(String code, String msg) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, msg);
    }
}
