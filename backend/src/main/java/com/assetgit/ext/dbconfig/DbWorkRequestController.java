package com.assetgit.ext.dbconfig;

import com.assetgit.common.ApiException;
import com.assetgit.core.admin.AdminActor;
import com.assetgit.core.api.RepoNames;
import com.assetgit.core.audit.AuditService;
import com.assetgit.core.auth.CurrentUserService;
import com.assetgit.core.gitea.GiteaClient;
import com.assetgit.core.notice.NoticeService;
import com.assetgit.core.system.SystemMapper;
import com.assetgit.core.system.SystemRow;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 공용 작업 스키마 운영 요청과 열 변경 요청. DB 에 바로 하지 않고 파일 + PR 로만(PR → 승인 → 파이프라인).
 * <ul>
 *   <li>동기화·데이터 재적재(관리자): db/admin/A…__work_sync|work_reload.sql (지시 주석만) → dba 승인 → db-admin 이 db 도구로 실행</li>
 *   <li>열 추가·삭제(개발자): db/changes/V…·U… 짝 → db-pr 검증 → 병합 → db-deploy-dev 가 기준·공용 스키마에 반영</li>
 * </ul>
 */
@RestController
public class DbWorkRequestController {
    static final Pattern NAME = Pattern.compile("^[A-Z][A-Z0-9_$#]{0,29}$");
    static final Pattern TYPE = Pattern.compile("^(VARCHAR2|NVARCHAR2|CHAR|NCHAR)\\(\\d{1,4}( (BYTE|CHAR))?\\)$|^NUMBER(\\(\\d{1,2}(,-?\\d{1,2})?\\))?$|^(DATE|TIMESTAMP|TIMESTAMP\\(\\d\\)|CLOB|BLOB|NCLOB)$");
    static final Pattern DEFAULT = Pattern.compile("^(-?\\d{1,20}(\\.\\d{1,10})?|'[^'\\r\\n]{0,200}'|SYSDATE|SYSTIMESTAMP)$");
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final CurrentUserService current;
    private final SystemMapper systems;
    private final AuditService audit;
    private final AdminActor admin;
    private final NoticeService notices;
    private final com.assetgit.core.dbconn.DbConnectionService dbConnections;

    public DbWorkRequestController(CurrentUserService current, SystemMapper systems, AuditService audit, AdminActor admin, NoticeService notices,
                                   com.assetgit.core.dbconn.DbConnectionService dbConnections) {
        this.notices = notices;
        this.dbConnections = dbConnections;
        this.current = current;
        this.systems = systems;
        this.audit = audit;
        this.admin = admin;
    }

    // =============================================================== 공용 작업 스키마 동기화·재적재

    /**
     * op: SYNC(원본에만 있는 표·열 추가, 코드 원문 맞춤) | RELOAD(데이터 재적재, tables 가 비면 제외 목록을 뺀 전체)
     * | SNAPSHOT(운용 DB → 개발 DB → 공용 전체 재적재, 결정 R1~R5)
     * | REBUILD(공용 다시 채우기: 동기화 + 전체 재적재) | REBUILD_CI(CI 스키마 다시 채우기: 구조·코드만)
     * | CLONE(공용 처음 복제: 빈 스키마에 기준 스키마 통째로, 데이터는 db/config/data-rules.txt) | CLONE_CI(CI 처음 복제: 구조·코드만).
     */
    public record WorkInput(String systemId, String repo, String baseBranch, String op, List<String> tables, String reason) {}

    @PostMapping("/api/admin/db-work/request")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> work(@RequestBody WorkInput in) {
        String actor = admin.require();
        SystemRow sys = system(in.systemId());
        String op = in.op() == null ? "" : in.op().toUpperCase(Locale.ROOT);
        if (!OPS.contains(op)) throw bad("E_OP", "Choose one of SYNC (sync), RELOAD (reload data), SNAPSHOT (reload production data), REBUILD (rebuild shared), REBUILD_CI (rebuild CI), CLONE (initial clone of shared), CLONE_CI (initial clone of CI).");
        List<String> tables = tables(in.tables());
        if (!op.equals("RELOAD") && !tables.isEmpty()) throw bad("E_TABLES", "Tables can only be chosen for a data reload (other operations cover all tables except the exclude list).");
        String reason = oneLine(in.reason());
        if (reason.isBlank()) throw bad("E_REASON", "Enter a reason (it is sent to everyone who uses the shared work schema).");
        String repo = in.repo();
        RepoNames.check(sys.giteaOrg(), repo == null ? "" : repo);
        String base = RepoNames.ref(blank(in.baseBranch()) ? "dev" : in.baseBranch());
        String stamp = stamp();
        String kind = switch (op) {
            case "SYNC" -> "work_sync"; case "RELOAD" -> "work_reload";
            case "REBUILD" -> "work_rebuild"; case "REBUILD_CI" -> "ci_rebuild";
            case "CLONE" -> "work_clone"; case "CLONE_CI" -> "ci_clone";
            default -> "prod_snapshot";
        };
        String path = "db/admin/A" + stamp + "__" + kind + ".sql";
        String branch = "feature/db-admin-" + kind.replace('_', '-') + "-" + stamp;
        String body = workScript(op, tables, reason, actor);
        String title = NoticeService.DB_OPS_PREFIX + " " + switch (op) {
            case "SYNC" -> "Sync shared work schema from source";
            case "RELOAD" -> "Reload shared work schema data" + (tables.isEmpty() ? " (all)" : " (" + tables.size() + " tables)");
            case "REBUILD" -> "Rebuild shared work schema: sync + full reload";
            case "REBUILD_CI" -> "Rebuild CI schema: structure and code";
            case "CLONE" -> "Initial clone of shared work schema: structure, code + data rules";
            case "CLONE_CI" -> "Initial clone of CI schema: structure and code";
            default -> "Reload production data: production → base → shared";
        } + " (" + (op.startsWith("REBUILD") ? "REBUILD" : op.startsWith("CLONE") ? "CLONE" : op) + ")";
        Map<String, Object> out = commitAndPr(sys, repo, base, branch, title, workPrBody(op, tables, reason, path),
                List.of(file(path, body)), "DB admin: shared work schema " + op);
        audit.record(actor, "DB_WORK_REQUEST", sys.systemId(), sys.giteaOrg() + "/" + repo + "#" + out.get("pullNumber"),
                Map.of("op", op, "tables", tables, "file", path));
        // 결정 R3: 요청 단계부터 공지(화면 + assetTalk). 병합·실행 결과는 웹훅에서 이어서 알린다.
        notices.publish(sys.systemId(), "DB_WORK", "WARN", "Requested: " + title.replace(NoticeService.DB_OPS_PREFIX + " ", ""),
                "Reason: " + reason + "\n" + impact(op) + "\nRuns after dba approval and merge; you'll be notified again then.",
                "/repos/" + out.get("repo") + "/pulls/" + out.get("pullNumber"), actor);
        return out;
    }

    // =============================================================== 실행 결과 불명 확인 처리

    /**
     * db 도구는 다시 실행하면 안 되는 스크립트(V·U·관리)를 실행 전에 "실행 중"으로 기록한다. 접속 끊김 등으로 끝 기록이 없으면
     * 결과 불명이라 다음 실행이 멈춘다. DBA 가 대상 DB 를 직접 확인한 결과(OK = 적용됨, FAIL = 적용 안 됨 → 다시 실행)를
     * 관리 요청 파일의 지시(-- @history-resolve)로 남긴다. 운영(PROD)은 main 으로 PR → 태그 때 db-deploy-prod 가, 나머지는 dev 병합 때 db-admin 이 처리.
     */
    public record ResolveInput(String systemId, String repo, String target, String version, String result, String reason) {}

    static final java.util.Set<String> RESOLVE_TARGETS = java.util.Set.of("DEV", "WORK", "CI", "ADMIN", "PROD");
    private static final Pattern VERSION = Pattern.compile("^\\d{14}$");

    @PostMapping("/api/admin/db-history/resolve")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> resolve(@RequestBody ResolveInput in) {
        String actor = admin.require();
        SystemRow sys = system(in.systemId());
        String target = up(in.target());
        if (!RESOLVE_TARGETS.contains(target)) throw bad("E_TARGET", "Target must be one of DEV (base), WORK (shared), CI, ADMIN (admin), PROD (production).");
        String version = in.version() == null ? "" : in.version().strip();
        if (!VERSION.matcher(version).matches()) throw bad("E_VERSION", "Version must be 14 digits (the timestamp in the V/U/A file name, e.g. 20261228090000).");
        String result = up(in.result());
        if (!result.equals("OK") && !result.equals("FAIL")) throw bad("E_RESULT", "Result must be OK (applied) or FAIL (not applied - run again).");
        String reason = oneLine(in.reason());
        if (reason.isBlank()) throw bad("E_REASON", "Describe what you checked (e.g. confirmed that column FEE_RATE exists).");
        String repo = in.repo();
        RepoNames.check(sys.giteaOrg(), repo == null ? "" : repo);
        boolean prod = target.equals("PROD");
        String stamp = stamp();
        String path = "db/admin/A" + stamp + "__history_resolve.sql";
        String branch = (prod ? "hotfix/" : "feature/") + "db-history-resolve-" + stamp;
        String title = NoticeService.DB_OPS_PREFIX + " Resolve run result: " + target + " " + version + " → " + (result.equals("OK") ? "applied" : "not applied (run again)");
        Map<String, Object> out = commitAndPr(sys, repo, prod ? "main" : "dev", branch, title, resolvePrBody(target, version, result, reason, path),
                List.of(file(path, resolveScript(target, version, result, reason, actor))), "DB admin: resolve run result " + target + " " + version);
        audit.record(actor, "DB_HISTORY_RESOLVE_REQUEST", sys.systemId(), sys.giteaOrg() + "/" + repo + "#" + out.get("pullNumber"),
                Map.of("target", target, "version", version, "result", result, "file", path));
        return out;
    }

    static String resolveScript(String target, String version, String result, String reason, String actor) {
        return "-- 실행 결과 확인 처리 (assetGit, 요청자 " + actor + ")\n"
                + "-- 확인한 것: " + reason + "\n"
                + "-- 이 파일에는 실행할 SQL 이 없다. db 도구가 아래 지시로 실행 이력(DB_CHANGE_HISTORY)에 확인 결과를 더한다.\n"
                + "--   OK = 적용된 것으로 본다(다시 실행하지 않음), FAIL = 적용 안 된 것으로 본다(다음 실행에서 다시 적용).\n"
                + "-- @history-resolve DB_" + target + " " + version + " " + result + "\n";
    }

    static String resolvePrBody(String target, String version, String result, String reason, String path) {
        boolean prod = target.equals("PROD");
        return "assetGit **run result resolution** request.\n\n"
                + "| Item | Value |\n|---|---|\n"
                + "| Target | `DB_" + target + "` |\n| Version | `" + version + "` |\n"
                + "| Result | " + (result.equals("OK") ? "**Applied** — won't run again" : "**Not applied** — will be applied again on the next run") + " |\n"
                + "| What was checked | " + reason + " |\n| File | `" + path + "` |\n\n"
                + "### Before merging (dba)\n"
                + "- [ ] Checked on the target DB how many of the script's statements were actually applied (if only some were, first file a separate admin request to fix it up)\n"
                + "- [ ] " + (result.equals("OK") ? "All statements are applied" : "No statements were applied (running again won't duplicate anything)") + "\n\n"
                + (prod ? "For production, merge this PR into `main` and create a **release tag**; `db-deploy-prod` handles it before deploying.\n"
                        : "Once merged, `db-admin` handles it. Then re-run the pipeline that stopped.\n");
    }

    static final java.util.Set<String> OPS = java.util.Set.of("SYNC", "RELOAD", "SNAPSHOT", "REBUILD", "REBUILD_CI", "CLONE", "CLONE_CI");

    static String impact(String op) {
        return switch (op) {
            case "REBUILD" -> "Impact: Aligns the shared work schema's tables, columns and code with the source, then deletes all test data and refills it from the base schema.";
            case "REBUILD_CI" -> "Impact: Aligns the structure and code of the CI schema used for PR checks (db-pr) with the source. PR checks may fail while it runs.";
            case "CLONE" -> "Impact: Creates the base schema's tables, indexes, sequences, views, code and synonyms in the empty shared work schema and loads data according to the data rules (db/config/data-rules.txt). This can take a long time.";
            case "CLONE_CI" -> "Impact: Creates the base schema's structure and code in the empty CI schema (no data). PR checks (db-pr) fail until it finishes.";
            case "SYNC" -> "Impact: Adds the source's tables and columns to the shared work schema, and replaces shared code whose source text differs with the source version.";
            case "RELOAD" -> "Impact: Test data in the shared work schema is deleted and replaced with base schema data.";
            default -> "Impact: Data in the base schema (dev server web) and the shared work schema is replaced with production data (masked). Run it outside business hours.";
        };
    }

    static String workScript(String op, List<String> tables, String reason, String actor) {
        if (op.startsWith("CLONE")) {
            boolean ci = op.equals("CLONE_CI");
            return "-- " + (ci ? "CI 스키마" : "공용 작업 스키마") + " 처음 복제 요청 (assetGit, 요청자 " + actor + ")\n"
                    + "-- 사유: " + reason + "\n"
                    + "-- 이 파일에는 실행할 SQL 이 없다. 아래 지시를 db-admin 워크플로의 db 도구가 읽어 관리 계정으로 실행한다.\n"
                    + "--   대상 스키마에 표가 있으면 하지 않는다(맞추기는 다시 채우기).\n"
                    + "--   시퀀스 → 표(제약) → " + (ci ? "" : "데이터(db/config/data-rules.txt: ALL·WHERE 만) → ") + "인덱스 → 외래키 → 뷰 → 코드 → 동의어 → 다시 컴파일.\n"
                    + "--   DB 링크·라이브러리·권한은 복제하지 않는다(실행 결과에 목록).\n"
                    + "-- @work-op clone " + (ci ? "CI" : "WORK") + "\n";
        }
        if (op.equals("SNAPSHOT")) {
            return "-- 운용 데이터 재적재 요청 (assetGit, 요청자 " + actor + ")\n"
                    + "-- 사유: " + reason + "\n"
                    + "-- 이 파일에는 실행할 SQL 이 없다. 이 파일이 dev 에 병합되면 db-prod-snapshot 워크플로가 돈다:\n"
                    + "--   운영 전용 실행기: 운용 DB 데이터 반출(db/config/masking.txt 가림, reload-exclude.txt 제외)\n"
                    + "--   개발 실행기: 적재용 스키마 → 기준 스키마(같은 이름 열만, 시퀀스는 운용 값 이상) → 공용 동기화 → 공용 재적재\n";
        }
        if (op.startsWith("REBUILD")) {
            boolean ci = op.equals("REBUILD_CI");
            return "-- " + (ci ? "CI 스키마" : "공용 작업 스키마") + " 다시 채우기 요청 (assetGit, 요청자 " + actor + ")\n"
                    + "-- 사유: " + reason + "\n"
                    + "-- 이 파일에는 실행할 SQL 이 없다. 아래 지시를 db-admin 워크플로의 db 도구가 읽어 관리 계정으로 실행한다.\n"
                    + "--   원본(기준 스키마)에만 있는 표·열을 더하고, 원문이 다른 코드 오브젝트를 원본 것으로 맞춘다(지우지 않음).\n"
                    + (ci ? "--   CI 스키마에는 데이터를 넣지 않는다(DB_CI_SCHEMA_MAP).\n"
                          : "--   이어서 제외 목록(db/config/reload-exclude.txt)을 뺀 전체 표 데이터를 원본에서 다시 넣는다.\n")
                    + "-- @work-op rebuild " + (ci ? "CI" : "WORK") + "\n";
        }
        String target = tables.isEmpty() ? "ALL" : String.join(",", tables);
        return "-- 공용 작업 스키마 " + (op.equals("SYNC") ? "원본 동기화" : "데이터 재적재") + " 요청 (assetGit, 요청자 " + actor + ")\n"
                + "-- 사유: " + reason + "\n"
                + "-- 이 파일에는 실행할 SQL 이 없다. 아래 지시를 db-admin 워크플로의 db 도구가 읽어 관리 계정으로 실행한다.\n"
                + (op.equals("SYNC")
                ? "--   원본(기준 스키마)에만 있는 표·열을 공용에 더하고, 원문이 다른 코드 오브젝트를 원본 것으로 맞춘다.\n"
                + "--   공용에만 있는 표·열·오브젝트(병합 전 변경)는 지우지 않는다. 열 정의가 다른 것은 보고만 한다.\n"
                + "-- @work-op sync\n"
                : "--   대상 표 데이터를 지우고 원본에서 같은 이름 열만 다시 넣는다(표마다 한 트랜잭션, 외래키·트리거는 잠시 끔).\n"
                + "-- @work-op reload " + target + "\n");
    }

    static String workPrBody(String op, List<String> tables, String reason, String path) {
        if (op.equals("SNAPSHOT")) return snapshotPrBody(reason, path);
        if (op.startsWith("CLONE")) {
            boolean ci = op.equals("CLONE_CI");
            return "assetGit **initial clone request for the " + (ci ? "CI schema" : "shared work schema") + "**.\n\n"
                    + "| Item | Value |\n|---|---|\n| Reason | " + reason + " |\n| Request file | `" + path + "` |\n"
                    + (ci ? "| Data | Not loaded (structure and code only) |\n\n" : "| Data rules | `db/config/data-rules.txt` (won't run without it) |\n\n")
                    + "### After merge\nThe `db-admin` workflow runs it with the admin account: sequences → tables (constraints) → "
                    + (ci ? "" : "data → ") + "indexes → foreign keys → views → code (source text) → synonyms → recompile. Failed objects are listed in the run log.\n\n"
                    + "### Impact\n" + impact(op).replace("Impact: ", "- ") + "\n"
                    + "- Won't run if the target schema has any tables (use 'rebuild' to align an existing schema).\n"
                    + "- Tablespace clauses are dropped and objects go to the target account's default tablespace (if the DB doesn't support transform settings, the source clauses are kept).\n"
                    + "- DB links, libraries and privileges (GRANT) are not cloned. Use the list in the run result to create them with a db/admin request.\n\n"
                    + "### Review (DBA)\n- [ ] Run time (avoid business hours)\n"
                    + (ci ? "" : "- [ ] `db/config/data-rules.txt`: NONE or WHERE for large and LOB tables, SKIP for backup tables\n- [ ] Free space in the target tablespace (the run log starts with an estimated data size)\n- [ ] Whether personal data in the source is masked\n")
                    + "- [ ] Admin account privileges: read on the source; CREATE ANY TABLE/INDEX/SEQUENCE/VIEW/PROCEDURE/SYNONYM on the target; SELECT_CATALOG_ROLE (DBMS_METADATA)\n"
                    + "- [ ] Server layout (Admin → DB connections): if the dev DB" + (ci ? " or CI schema" : "") + " is on a different server from the admin account, the db tool copies the data itself, which takes longer."
                    + " In that case it reads the source with the DB_DEV account (base schema read, SELECT_CATALOG_ROLE)" + (ci ? " and writes CI with the DB_CI account (creates in its own schema)" : "") + ".\n";
        }
        if (op.startsWith("REBUILD")) {
            boolean ci = op.equals("REBUILD_CI");
            return "assetGit **rebuild request for the " + (ci ? "CI schema" : "shared work schema") + "**.\n\n"
                    + "| Item | Value |\n|---|---|\n| Reason | " + reason + " |\n| Request file | `" + path + "` |\n\n"
                    + "### After merge\nThe `db-admin` workflow runs it with the admin account: sync from source (add tables and columns, align code source text)"
                    + (ci ? ". No data is loaded into the CI schema.\n\n" : " → full data reload (except the exclude list) → raise sequences.\n\n")
                    + "### Impact\n" + impact(op).replace("Impact: ", "- ") + "\n"
                    + "- Tables, columns and objects that exist only in shared/CI (unmerged changes) are not deleted. To start completely fresh, drop and recreate the schema with a schema request (db/admin), then make this request.\n\n"
                    + "### Review (DBA)\n- [ ] Run time (avoid business hours)\n- [ ] The admin account can read and write both the source and target schemas\n";
        }
        boolean sync = op.equals("SYNC");
        StringBuilder b = new StringBuilder("assetGit **shared work schema " + (sync ? "sync from source" : "data reload") + " request**.\n\n");
        b.append("| Item | Value |\n|---|---|\n");
        b.append("| Reason | ").append(reason).append(" |\n");
        if (!sync) b.append("| Tables | ").append(tables.isEmpty() ? "All (tables that exist in both source and shared)" : "`" + String.join("`, `", tables) + "`").append(" |\n");
        b.append("| Request file | `").append(path).append("` |\n\n");
        b.append("### After merge\nThe `db-admin` workflow runs it with the admin account. Results are in its run log.\n\n");
        b.append("### Impact (tell the developers who share the schema before merging)\n");
        if (sync) {
            b.append("- Tables that exist only in the source are created as structure only (no constraints or indexes). Add those with a V script if needed.\n");
            b.append("- Shared code objects whose source text differs are replaced with the source version. Personal schema overlays are kept.\n");
        } else {
            b.append("- Test data in the selected tables of the shared work schema is **deleted** and replaced with source data.\n");
            b.append("- Afterwards, shared sequences are raised to at least the value of the source sequence with the same name (never lowered).\n");
            b.append("- Columns not in the source (added but not merged) get NULL or their default. If such a column is NOT NULL without a default, that table fails and is left unchanged.\n");
        }
        b.append("\n### Review (DBA)\n- [ ] Run time (avoid business hours)\n- [ ] The admin account can read and write both schemas\n");
        if (!sync) b.append("- [ ] If the source data contains personal data, it is masked\n");
        return b.toString();
    }

    static String snapshotPrBody(String reason, String path) {
        return "assetGit **production data reload request** (production DB → base schema → shared work schema).\n\n"
                + "| Item | Value |\n|---|---|\n"
                + "| Reason | " + reason + " |\n"
                + "| Request file | `" + path + "` |\n"
                + "| Masking rules | `db/config/masking.txt` (applied on the production server) |\n"
                + "| Excluded tables | `db/config/reload-exclude.txt` |\n\n"
                + "### After merge (`db-prod-snapshot` workflow)\n"
                + "1. The production-only runner exports **data only** from the production DB (no structure). It stops if a table or column in the masking rules doesn't exist in the production DB.\n"
                + "2. The dev runner loads it into the load schema → copies matching columns into the base schema (sequences raised to at least the production values) → syncs and reloads the shared work schema.\n"
                + "3. The export file is kept as a run artifact for 1 day and deleted from the dev runner when done.\n\n"
                + "### Impact (announced via assetGit notices and assetTalk)\n"
                + "- **All data** in the base schema (dev server web) and the shared work schema is replaced. Test data is lost.\n"
                + "- Personal schemas have no data, so they are not affected.\n\n"
                + "### Review (DBA and privacy officer)\n"
                + "- [ ] `db/config/masking.txt` covers every personal data column in the current production DB\n"
                + "- [ ] Run time (outside business hours)\n"
                + "- [ ] Production DB export load and duration (put large tables in the exclude list)\n";
    }

    // =============================================================== 시험 데이터 적재 (개발 DB → 공용, 조건에 맞는 행만)

    /**
     * text: "@load 표 WHERE 조건" 줄들(개발자가 Claude Code 등으로 만든 추출 조건). schema 는 원문 스키마(비우면 조직 이름 대문자).
     * 개발자·관리자 누구나(저장소 쓰기 권한) 요청한다. PR 에 추출 SQL·건수가 실리고 dba 가 확인·승인 → 병합 → db-admin 이 적재.
     */
    public record LoadInput(String schema, String text, String baseBranch, String reason) {}

    /** 건수 미리보기(읽기 전용, 개발 DB 조회 계정 또는 개발 접속). 요청 전에 조건을 확인하는 용도. */
    @PostMapping("/api/repos/{owner}/{repo}/db/data-load/preview")
    public Map<String, Object> loadPreview(@PathVariable String owner, @PathVariable String repo, @RequestBody LoadInput in) {
        RepoNames.check(owner, repo);
        requirePush(owner + "/" + repo);
        String schema = loadSchema(in.schema(), owner);
        List<DataLoadLines.Item> items = DataLoadLines.parse(in.text(), schema);
        return loadPlan(owner, schema, items);
    }

    @PostMapping("/api/repos/{owner}/{repo}/db/data-load")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> loadRequest(@PathVariable String owner, @PathVariable String repo, @RequestBody LoadInput in) {
        RepoNames.check(owner, repo);
        requirePush(owner + "/" + repo);
        String who = current.get().giteaUsername();
        String schema = loadSchema(in.schema(), owner);
        List<DataLoadLines.Item> items = DataLoadLines.parse(in.text(), schema);
        String reason = oneLine(in.reason());
        if (reason.isBlank()) throw bad("E_REASON", "Enter a reason (what you will test, e.g. issue #123 settlement round-off).");
        Map<String, Object> plan = loadPlan(owner, schema, items);
        String base = RepoNames.ref(blank(in.baseBranch()) ? "dev" : in.baseBranch());
        String stamp = stamp();
        String path = "db/admin/A" + stamp + "__work_load.sql";
        String branch = "feature/db-admin-work-load-" + stamp;
        String title = NoticeService.DB_OPS_PREFIX + " Load test data into shared work schema (" + items.size() + (items.size() == 1 ? " table" : " tables") + ") (LOAD)";
        Map<String, Object> out = commitAndPr(null, owner + "/" + repo, base, branch, title, loadPrBody(schema, plan, reason, path, who),
                List.of(file(path, loadScript(schema, items, reason, who))), "DB admin: load test data into shared work schema");
        SystemRow sys = systems.findByOrg(owner);
        audit.record(who, "DB_LOAD_REQUEST", sys == null ? owner : sys.systemId(), owner + "/" + repo + "#" + out.get("pullNumber"),
                Map.of("tables", items.stream().map(DataLoadLines.Item::table).toList(), "file", path));
        if (sys != null) {
            notices.publish(sys.systemId(), "DB_WORK", "INFO", "Requested: load test data into shared work schema (" + items.size() + " tables)",
                    "Reason: " + reason + "\nRows matching the conditions are copied from the dev DB; shared rows with the same key are overwritten, other rows stay.\nRuns after dba approval and merge.",
                    "/repos/" + out.get("repo") + "/pulls/" + out.get("pullNumber"), who);
        }
        out.put("plan", plan);
        return out;
    }

    private void requirePush(String full) {
        JsonNode r = current.gitea().get("/repos/" + full);
        if (!r.path("permissions").path("push").asBoolean(false)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "E_FORBIDDEN", "You need write access to this repository.");
        }
    }

    private static String loadSchema(String schema, String owner) {
        String s = up(blank(schema) ? owner : schema);
        if (!NAME.matcher(s).matches()) throw bad("E_NAME", "Invalid schema name: " + s);
        return s;
    }

    /** 표마다 추출 SQL 과 개발 DB 건수(접속이 등록돼 있으면). */
    Map<String, Object> loadPlan(String owner, String schema, List<DataLoadLines.Item> items) {
        List<String> counts = items.stream().map(i -> "SELECT COUNT(*) FROM " + i.qualified(schema) + " WHERE " + i.where()).toList();
        SystemRow sys = systems.findByOrg(owner);
        Map<String, Object> res = sys == null || dbConnections == null ? null : dbConnections.countOnDev(sys.systemId(), counts);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            DataLoadLines.Item it = items.get(i);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("table", it.qualified(schema));
            m.put("where", it.where());
            m.put("sql", "SELECT * FROM " + it.qualified(schema) + " WHERE " + it.where());
            if (res != null) {
                Object v = ((List<?>) res.get("results")).get(i);
                if (v instanceof Long l) m.put("rows", l); else m.put("error", String.valueOf(v));
            }
            rows.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", rows);
        out.put("countedWith", res == null ? null : res.get("env"));
        return out;
    }

    static String loadScript(String schema, List<DataLoadLines.Item> items, String reason, String who) {
        StringBuilder b = new StringBuilder("-- 공용 작업 스키마 시험 데이터 적재 요청 (assetGit, 요청자 " + who + ")\n");
        b.append("-- 사유: ").append(reason).append('\n');
        b.append("-- 이 파일에는 실행할 SQL 이 없다. 병합되면 db-admin 워크플로의 db 도구가 관리 계정으로 아래 지시를 실행한다:\n");
        b.append("--   개발 DB 기준 스키마에서 조건에 맞는 행만 읽어 공용 작업 스키마 같은 표에 MERGE(기본 키가 같으면 고치고 없으면 넣음).\n");
        b.append("--   줄 순서대로(부모 표 먼저), 모두 한 트랜잭션. 한 표 최대 행 수는 DB_LOAD_MAX_ROWS(기본 10000).\n");
        b.append("-- @work-op load\n");
        for (DataLoadLines.Item it : items) b.append("-- @load ").append(it.qualified(schema)).append(" WHERE ").append(it.where()).append('\n');
        return b.toString();
    }

    @SuppressWarnings("unchecked")
    static String loadPrBody(String schema, Map<String, Object> plan, String reason, String path, String who) {
        List<Map<String, Object>> items = (List<Map<String, Object>>) plan.get("items");
        StringBuilder b = new StringBuilder("assetGit **test data load request** (dev DB `" + schema + "` → shared work schema), requested by @" + who + ".\n\n");
        b.append("| Item | Value |\n|---|---|\n| Reason | ").append(reason).append(" |\n| Request file | `").append(path).append("` |\n");
        b.append("| Row counts | ").append(plan.get("countedWith") == null ? "Not counted (no READONLY/DEV connection registered) — shown in the run log" : "Counted on the dev DB with the " + plan.get("countedWith") + " connection when requested").append(" |\n\n");
        b.append("### Extraction SQL (in load order)\n\n");
        int n = 0;
        for (Map<String, Object> it : items) {
            n++;
            b.append(n).append(". `").append(it.get("table")).append("` — ")
                    .append(it.containsKey("rows") ? it.get("rows") + " rows" : it.containsKey("error") ? "count failed: " + oneLine(String.valueOf(it.get("error"))) : "rows not counted")
                    .append("\n\n```sql\n").append(it.get("sql")).append("\n```\n\n");
        }
        b.append("### After merge\nThe `db-admin` workflow runs it with the admin account: checks every table first (exists in both, has a primary key, row limit), "
                + "then MERGEs the rows into the shared work schema in one transaction (all or nothing) and raises sequences. Results are in its run log and notices.\n\n");
        b.append("### Impact\n- Shared rows with the same primary key are **overwritten** with dev DB values; other shared rows are not touched.\n"
                + "- Triggers on these tables are off during the load (other developers' tests on these tables may see it).\n\n");
        b.append("### Review (DBA)\n- [ ] The conditions only select what the test needs (row counts above)\n"
                + "- [ ] Parent tables come before child tables (foreign keys)\n"
                + "- [ ] No personal data, or it is already masked in the dev DB\n"
                + "- [ ] Overwriting rows with the same key won't break someone else's test data\n");
        return b.toString();
    }

    // =============================================================== 열 추가·삭제

    /** action: ADD | DROP. DROP 이면 type 은 되돌리기(U)용으로 필요. */
    public record ColumnInput(String schema, String table, String action, String column, String type, Boolean notNull,
                              String defaultValue, String comment, String baseBranch, String reason) {}

    @PostMapping("/api/repos/{owner}/{repo}/db/column-change")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> column(@PathVariable String owner, @PathVariable String repo, @RequestBody ColumnInput in) {
        RepoNames.check(owner, repo);
        String who = current.get().giteaUsername();
        Col c = Col.of(in, owner);
        String base = RepoNames.ref(blank(in.baseBranch()) ? "dev" : in.baseBranch());
        String stamp = stamp();
        String desc = (c.add ? "add_" : "risk_drop_") + // 열 삭제는 파괴적 변경: risk 이름 → CODEOWNERS 로 dba 승인, db 도구가 허용
                 c.table.toLowerCase(Locale.ROOT) + "_" + c.column.toLowerCase(Locale.ROOT);
        desc = desc.replaceAll("[^a-z0-9_]", "_");
        String v = "db/changes/V" + stamp + "__" + desc + ".sql";
        String u = "db/changes/U" + stamp + "__" + desc + ".sql";
        String branch = "feature/db-col-" + desc.replace('_', '-');
        String title = (c.breaking() ? "[DB change, breaking] " : "[DB change] ") + (c.add ? "Add column " : "Drop column ") + c.table + "." + c.column;
        Map<String, Object> out = commitAndPr(null, owner + "/" + repo, base, branch, title, columnPrBody(c, oneLine(in.reason()), v, u, who),
                List.of(file(v, c.forward()), file(u, c.backward())), "DB change: " + (c.add ? "add " : "drop ") + c.table + "." + c.column);
        audit.record(who, "DB_COLUMN_REQUEST", owner, owner + "/" + repo + "#" + out.get("pullNumber"),
                Map.of("table", c.schema + "." + c.table, "column", c.column, "action", c.add ? "ADD" : "DROP", "breaking", c.breaking()));
        return out;
    }

    /** 검증된 열 변경. */
    record Col(String schema, String table, String column, boolean add, String type, boolean notNull, String def, String comment) {
        static Col of(ColumnInput in, String owner) {
            String schema = up(blank(in.schema()) ? owner : in.schema());
            String table = up(in.table());
            String column = up(in.column());
            if (!NAME.matcher(schema).matches() || !NAME.matcher(table).matches() || !NAME.matcher(column).matches()) {
                throw bad("E_NAME", "Schema, table and column names must start with an uppercase letter and contain only uppercase letters, digits and '_' (up to 30 characters).");
            }
            String action = in.action() == null ? "" : in.action().toUpperCase(Locale.ROOT);
            if (!action.equals("ADD") && !action.equals("DROP")) throw bad("E_ACTION", "Choose ADD or DROP.");
            String type = in.type() == null ? "" : in.type().strip().toUpperCase(Locale.ROOT).replaceAll("\\s*\\(\\s*", "(").replaceAll("\\s*\\)", ")").replaceAll("\\s*,\\s*", ",").replaceAll("\\s+", " ");
            if (!TYPE.matcher(type).matches()) throw bad("E_TYPE", "Type examples: VARCHAR2(100), VARCHAR2(100 CHAR), NUMBER(15,2), DATE, TIMESTAMP, CLOB" + (action.equals("DROP") ? " (also required for DROP, for the undo script)" : ""));
            String def = blank(in.defaultValue()) ? null : in.defaultValue().strip();
            if (def != null && !DEFAULT.matcher(def.toUpperCase(Locale.ROOT).startsWith("SYS") ? def.toUpperCase(Locale.ROOT) : def).matches()) {
                throw bad("E_DEFAULT", "Default must be a number, 'text', SYSDATE or SYSTIMESTAMP.");
            }
            if (def != null && def.toUpperCase(Locale.ROOT).startsWith("SYS")) def = def.toUpperCase(Locale.ROOT);
            String comment = oneLine(in.comment());
            if (comment.length() > 200) throw bad("E_COMMENT", "Comment can be up to 200 characters.");
            return new Col(schema, table, column, action.equals("ADD"), type, Boolean.TRUE.equals(in.notNull()), def, comment);
        }

        /** 호환 안 됨: 삭제, 또는 기본값 없는 NOT NULL 추가(기존 INSERT 가 깨짐). */
        boolean breaking() { return !add || (notNull && def == null); }

        String forward() {
            String t = schema + "." + table;
            if (!add) return "-- " + t + "." + column + " 열 삭제 (assetGit 열 변경 요청)\nALTER TABLE " + t + " DROP COLUMN " + column + ";\n";
            StringBuilder s = new StringBuilder("-- " + t + "." + column + " 열 추가 (assetGit 열 변경 요청)\n");
            s.append("ALTER TABLE ").append(t).append(" ADD (").append(column).append(' ').append(type);
            if (def != null) s.append(" DEFAULT ").append(def);
            if (notNull) s.append(" NOT NULL");
            s.append(");\n");
            if (!comment.isBlank()) s.append("COMMENT ON COLUMN ").append(t).append('.').append(column).append(" IS '").append(comment.replace("'", "''")).append("';\n");
            return s.toString();
        }

        String backward() {
            String t = schema + "." + table;
            if (add) return "-- 되돌리기: " + t + "." + column + " 열 삭제\nALTER TABLE " + t + " DROP COLUMN " + column + ";\n";
            return "-- 되돌리기: " + t + "." + column + " 열 다시 추가(구조만 — 지운 데이터는 돌아오지 않는다)\nALTER TABLE " + t + " ADD (" + column + " " + type + ");\n";
        }
    }

    static String columnPrBody(Col c, String reason, String v, String u, String who) {
        StringBuilder b = new StringBuilder("Pull request created by an assetGit **column change request** (requested by @" + who + ").\n\n");
        b.append("| Item | Value |\n|---|---|\n");
        b.append("| Table | `").append(c.schema()).append('.').append(c.table()).append("` |\n");
        b.append("| Change | ").append(c.add() ? "Add column" : "Drop column").append(" `").append(c.column()).append(' ').append(c.type()).append(c.notNull() ? " NOT NULL" : "").append(c.def() != null ? " DEFAULT " + c.def() : "").append("` |\n");
        b.append("| Compatibility | ").append(c.breaking() ? "**Breaking** — affects everyone who uses the shared work schema" : "Compatible (existing SQL keeps working)").append(" |\n");
        if (!reason.isBlank()) b.append("| Reason | ").append(reason).append(" |\n");
        b.append("| Files | `").append(v).append("`, `").append(u).append("` |\n\n");
        b.append("### Flow\n");
        b.append("1. `db-pr` tests apply → undo (U) → re-apply in the CI schema.\n");
        b.append(c.breaking()
                ? "2. Because this change is breaking, push/`db-me` won't apply it to the shared work schema (to protect other developers). Use the CI schema result from step 1 for testing.\n"
                : "2. To test in the shared work schema before merging, run Pipelines → `db-me` on this branch (action=apply; V scripts go to the shared work schema).\n");
        b.append("3. After merge, `db-deploy-dev` applies it to the base schema and the shared work schema (V scripts already applied are skipped).\n\n");
        if (c.breaking()) {
            b.append("### Breaking — before merging\n");
            b.append("- [ ] Notify developers who use the shared work schema in advance (when, and what is affected)\n");
            b.append("- [ ] Update procedures and mappers that use this column in this PR or in a PR merged first\n");
            if (!c.add()) b.append("- [ ] Confirm that data in the dropped column won't come back with U\n");
            if (c.add()) b.append("- [ ] No SQL omits the column list (such as `INSERT ... VALUES`)\n");
        }
        return b.toString();
    }

    // ------------------------------------------------------------

    private Map<String, Object> commitAndPr(SystemRow sys, String repoOrFull, String base, String branch, String title, String body,
                                            List<Map<String, Object>> files, String message) {
        String full = sys == null ? repoOrFull : sys.giteaOrg() + "/" + repoOrFull;
        String repoBase = "/repos/" + full;
        GiteaClient.Calls me = current.gitea();
        if (me.exists(repoBase + "/branches/" + branch)) {
            throw new ApiException(HttpStatus.CONFLICT, "E_REQUEST_EXISTS", "Request branch " + branch + " already exists. Finish that pull request or delete the branch.");
        }
        Map<String, Object> commit = new LinkedHashMap<>();
        commit.put("branch", base);
        commit.put("new_branch", branch);
        commit.put("message", message);
        commit.put("files", files);
        me.post(repoBase + "/contents", commit);
        Map<String, Object> pr = new LinkedHashMap<>();
        pr.put("base", base);
        pr.put("head", branch);
        pr.put("title", title);
        pr.put("body", body);
        JsonNode created = me.post(repoBase + "/pulls", pr);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("repo", full);
        out.put("pullNumber", created.path("number").asInt());
        out.put("branch", branch);
        out.put("files", files.stream().map(f -> f.get("path")).toList());
        return out;
    }

    private static Map<String, Object> file(String path, String content) {
        return Map.of("operation", "create", "path", path, "content", Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8)));
    }

    private SystemRow system(String id) {
        SystemRow sys = id == null ? null : systems.find(id);
        if (sys == null) throw bad("E_SYSTEM", "Choose a registered target system.");
        return sys;
    }

    static List<String> tables(List<String> in) {
        List<String> out = new ArrayList<>();
        if (in == null) return out;
        for (String t : in) {
            if (blank(t)) continue;
            String u = up(t);
            if (!NAME.matcher(u).matches()) throw bad("E_TABLES", "Invalid table name: " + t);
            if (!out.contains(u)) out.add(u);
        }
        if (out.size() > 200) throw bad("E_TABLES", "You can choose up to 200 tables. For more, request all tables.");
        return out;
    }

    private static String stamp() { return ZonedDateTime.now(ZoneId.of("Asia/Seoul")).format(TS); }

    private static String up(String s) { return s == null ? "" : s.strip().toUpperCase(Locale.ROOT); }

    private static boolean blank(String s) { return s == null || s.isBlank(); }

    /** 한 줄로(주석·표 칸에 넣는다). */
    static String oneLine(String s) {
        return s == null ? "" : s.replaceAll("[\\r\\n|]+", " ").replace("*/", "* /").strip();
    }

    private static ApiException bad(String code, String msg) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, msg);
    }
}
