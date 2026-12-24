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
        if (sys == null) throw bad("E_SYSTEM", "등록된 시스템을 고르세요.");
        String placeholder = PLACEHOLDER.get(in.envCode());
        if (placeholder == null) throw bad("E_ENV", "만들 수 있는 것은 WORK(공용 작업 스키마)·CI(CI 스키마)·ME(개인 덧씌움 스키마)·SNAP(운용 데이터 적재용)·RO(개발자 조회 전용 계정)입니다.");
        boolean personal = "ME".equals(in.envCode());
        String schema = in.schemaName() == null ? "" : in.schemaName().strip().toUpperCase(Locale.ROOT);
        if (!SCHEMA.matcher(schema).matches() || RESERVED.contains(schema)) {
            throw bad("E_SCHEMA_NAME", "스키마 이름은 영문 대문자로 시작하고 대문자·숫자·_ 2~30자입니다(예: ICAM_WORK).");
        }
        List<DbConnectionRow> conns = connections.list(sys.systemId());
        for (DbConnectionRow c : conns) {
            if (Set.of("DEV", "PROD", "ADMIN").contains(c.envCode()) && schema.equalsIgnoreCase(c.username())) {
                throw bad("E_SCHEMA_BASE", schema + " 은(는) " + c.envCode() + " 계정입니다. 기준·운영 스키마는 여기서 만들지 않습니다.");
            }
        }
        String shared = null;
        if (personal) {
            DbConnectionRow work = conns.stream().filter(c -> "WORK".equals(c.envCode())).findFirst().orElse(null);
            shared = in.sharedSchema() != null && !in.sharedSchema().isBlank() ? in.sharedSchema().strip().toUpperCase(Locale.ROOT)
                    : work == null ? null : work.username().toUpperCase(Locale.ROOT);
            if (shared == null || !SCHEMA.matcher(shared).matches()) throw bad("E_SHARED", "공용 작업 스키마 이름을 정하세요(예: ICAM_WORK). WORK 접속 정보가 있으면 그 계정을 씁니다.");
            if (shared.equals(schema)) throw bad("E_SCHEMA_NAME", "개인 스키마는 공용 작업 스키마와 달라야 합니다.");
            for (DbConnectionRow c : conns) {
                if (schema.equalsIgnoreCase(c.username())) throw bad("E_SCHEMA_NAME", schema + " 은(는) " + c.envCode() + " 계정입니다.");
            }
        }
        List<String> readOwners = null;
        if ("RO".equals(in.envCode())) {
            // 조회 전용: 기준 스키마(DEV 계정)·공용 작업 스키마(WORK 계정)의 표·뷰 SELECT 만
            readOwners = conns.stream().filter(c -> Set.of("DEV", "WORK").contains(c.envCode()))
                    .map(c -> c.username().toUpperCase(Locale.ROOT)).filter(u -> SCHEMA.matcher(u).matches()).distinct().sorted().toList();
            if (readOwners.isEmpty()) throw bad("E_RO_OWNERS", "조회할 스키마를 알 수 없습니다. 먼저 DEV(기준)·WORK(공용) 접속 정보를 등록하세요.");
            for (DbConnectionRow c : conns) {
                if (schema.equalsIgnoreCase(c.username())) throw bad("E_SCHEMA_NAME", schema + " 은(는) " + c.envCode() + " 계정입니다.");
            }
        }
        String ts = in.tablespace() == null || in.tablespace().isBlank() ? null : in.tablespace().strip().toUpperCase(Locale.ROOT);
        if (ts != null && !TABLESPACE.matcher(ts).matches()) throw bad("E_TABLESPACE", "테이블스페이스 이름이 올바르지 않습니다.");
        if (in.password() == null || !PASSWORD.matcher(in.password()).matches()) {
            throw bad("E_PASSWORD", "비밀번호는 영문으로 시작하고 영문·숫자·_ 10~30자입니다(따옴표 없이 쓰기 위해).");
        }
        String repo = in.repo();
        RepoNames.check(sys.giteaOrg(), repo == null ? "" : repo);
        String baseBranch = RepoNames.ref(in.baseBranch() == null || in.baseBranch().isBlank() ? "dev" : in.baseBranch());
        String repoBase = "/repos/" + sys.giteaOrg() + "/" + repo;
        String branch = "feature/db-admin-create-" + schema.toLowerCase(Locale.ROOT).replace('_', '-');

        GiteaClient.Calls me = current.gitea();
        if (me.exists(repoBase + "/branches/" + branch)) {
            throw new ApiException(HttpStatus.CONFLICT, "E_REQUEST_EXISTS", "이미 요청 브랜치(" + branch + ")가 있습니다. 그 PR 을 마무리하거나 브랜치를 지우세요.");
        }
        // 비밀값 자리(<용도>_SCHEMA_PW)는 용도마다 하나다. 같은 용도 요청이 열려 있으면 비밀번호가 덮이므로 막는다.
        for (JsonNode pr : me.page(repoBase + "/pulls", Map.of("state", "open", "limit", 50)).items()) {
            String title = pr.path("title").asText("");
            if (title.startsWith("[DB 관리]") && title.endsWith("(" + in.envCode() + ")")) {
                throw new ApiException(HttpStatus.CONFLICT, "E_REQUEST_OPEN", "같은 용도의 스키마 만들기 PR #" + pr.path("number").asInt() + " 이 열려 있습니다. 그것을 병합·닫은 뒤 요청하세요.");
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
        commit.put("message", "DB 관리: " + schema + " 스키마 만들기(" + in.envCode() + ")");
        commit.put("files", List.of(Map.of("operation", "create", "path", path,
                "content", Base64.getEncoder().encodeToString(sql.getBytes(StandardCharsets.UTF_8)))));
        me.post(repoBase + "/contents", commit);

        Map<String, Object> pr = new LinkedHashMap<>();
        pr.put("base", baseBranch);
        pr.put("head", branch);
        pr.put("title", "[DB 관리] " + schema + " 스키마 만들기 (" + in.envCode() + ")");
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
                    "스키마 만들기 요청 PR #" + created.path("number").asInt(), "DB_" + in.envCode(),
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
        return "asset-cms 의 **개발자 조회 전용 계정 만들기 요청**입니다.\n\n"
                + "| 항목 | 값 |\n|---|---|\n"
                + "| 계정 | `" + schema + "` |\n"
                + "| 볼 수 있는 것 | `" + String.join("`, `", owners) + "` 의 표·뷰 (SELECT 만) |\n"
                + "| 관리 스크립트 | `" + path + "` |\n"
                + "| 비밀번호 | 저장소 Actions 비밀값 `" + placeholder + "` (파일에는 자리표시자만) |\n\n"
                + "### 쓰는 곳\n"
                + "개발자가 SQL 도구에서 데이터·실행계획을 볼 때. 기준·공용 스키마를 바꿀 수 없으므로 직접 수정 사고를 막습니다. "
                + "코드 수정은 지금처럼 브랜치 push(개인 스키마, `db-me`)로 합니다.\n\n"
                + "### 병합\n"
                + "`db/admin/**` 은 보호 파일이라 `dba` 승인 뒤 `admins` 만 병합할 수 있습니다.\n\n"
                + "### 검토할 것 (DBA)\n"
                + "- [ ] 운영 데이터를 가림 처리한 뒤의 개발 DB 인지(조회 계정은 여러 사람이 함께 씁니다)\n"
                + "- [ ] 실행계획을 보려면 PLAN_TABLE·딕셔너리 조회 권한이 따로 필요한지(Tibero 확인)\n"
                + "- [ ] 나중에 생기는 표는 권한이 없습니다. 필요하면 같은 요청을 다시 하거나 A 스크립트로 줍니다.\n";
    }

    static String personalPrBody(String schema, String shared, String path, String placeholder) {
        return "asset-cms 의 **개인 덧씌움 스키마 만들기 요청**으로 만든 PR 입니다(③ 공용 + 개인 덧씌움).\n\n"
                + "| 항목 | 값 |\n|---|---|\n"
                + "| 개인 스키마 | `" + schema + "` |\n"
                + "| 공용 작업 스키마 | `" + shared + "` |\n"
                + "| 관리 스크립트 | `" + path + "` |\n"
                + "| 첫 비밀번호 | 저장소 Actions 비밀값 `" + placeholder + "` (파일에는 자리표시자만) |\n\n"
                + "### 병합\n"
                + "`db/admin/**` 은 보호 파일이라 `dba` 승인(코드 소유자) 뒤 `admins`(저장소 관리자)만 병합할 수 있습니다.\n\n"
                + "### 병합 뒤 (개발자)\n"
                + "1. 첫 비밀번호(SQL 도구·로컬 웹 접속용)를 받아 접속한 뒤 바로 바꿉니다: `ALTER USER " + schema + " IDENTIFIED BY <새 비밀번호>`\n"
                + "2. 작업 브랜치를 push 하면 `db-me` 가 개인 동의어를 만들고 고친 코드를 넣습니다(사용자 PC 에 db 도구·접속 파일 없음). "
                + "처음 한 번 맞추려면 파이프라인 → `db-me` → 실행(action=sync).\n"
                + "3. 로컬 웹은 `CURRENT_SCHEMA=" + schema + "` 로 붙습니다.\n\n"
                + "### 검토할 것 (DBA)\n"
                + "- [ ] 관리 계정에 다른 스키마 오브젝트 권한을 줄 권한(GRANT ANY OBJECT PRIVILEGE 또는 DBA)이 있는지\n"
                + "- [ ] 공용 표 DML 권한(SELECT·INSERT·UPDATE·DELETE)이 개발 서버에서 허용되는 범위인지\n"
                + "- [ ] 테이블스페이스(개인 스키마에는 코드만 두므로 작아도 됨)\n";
    }

    static String prBody(String env, String schema, String path, String placeholder, boolean connRegistered) {
        return "asset-cms 의 **스키마 만들기 요청**으로 만든 PR 입니다.\n\n"
                + "| 항목 | 값 |\n|---|---|\n"
                + "| 용도 | " + env + " |\n"
                + "| 스키마 | `" + schema + "` |\n"
                + "| 관리 스크립트 | `" + path + "` |\n"
                + "| 비밀번호 | 저장소 Actions 비밀값 `" + placeholder + "` (파일에는 자리표시자만) |\n"
                + "| 접속 정보 | " + (connRegistered ? "asset-cms 에 등록함(연결 시험은 스키마가 생긴 뒤)" : "등록 안 함") + " |\n\n"
                + "### 병합\n"
                + "`db/admin/**` 은 보호 파일이라 `dba` 승인(코드 소유자) 뒤 `admins`(저장소 관리자)만 병합할 수 있습니다.\n\n"
                + "### 병합 뒤\n"
                + "1. `db-admin` 워크플로가 관리 계정(`DB_ADMIN_*`)으로 스크립트를 실행합니다.\n"
                + "2. asset-cms → 관리 → DB 환경에서 " + env + " 연결 시험 → Actions 비밀값으로 반영(`DB_" + env + "_*`).\n\n"
                + "### 검토할 것 (DBA)\n"
                + "- [ ] 테이블스페이스·용량\n"
                + "- [ ] 부여 권한(CONNECT, RESOURCE, CREATE VIEW, CREATE SYNONYM)이 충분하고 과하지 않은지\n";
    }

    private static ApiException bad(String code, String msg) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, msg);
    }
}
