package com.assetcms.ext.dbconfig;

import com.assetcms.common.ApiException;
import com.assetcms.core.admin.AdminActor;
import com.assetcms.core.api.RepoNames;
import com.assetcms.core.audit.AuditService;
import com.assetcms.core.auth.CurrentUserService;
import com.assetcms.core.gitea.GiteaClient;
import com.assetcms.core.notice.NoticeService;
import com.assetcms.core.system.SystemMapper;
import com.assetcms.core.system.SystemRow;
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

    public DbWorkRequestController(CurrentUserService current, SystemMapper systems, AuditService audit, AdminActor admin, NoticeService notices) {
        this.notices = notices;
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
        if (!OPS.contains(op)) throw bad("E_OP", "SYNC(동기화)·RELOAD(데이터 재적재)·SNAPSHOT(운용 데이터 재적재)·REBUILD(공용 다시 채우기)·REBUILD_CI(CI 다시 채우기)·CLONE(공용 처음 복제)·CLONE_CI(CI 처음 복제) 중 고르세요.");
        List<String> tables = tables(in.tables());
        if (!op.equals("RELOAD") && !tables.isEmpty()) throw bad("E_TABLES", "표를 고를 수 있는 것은 데이터 재적재뿐입니다(나머지는 제외 목록을 뺀 전체).");
        String reason = oneLine(in.reason());
        if (reason.isBlank()) throw bad("E_REASON", "사유를 적으세요(공용 작업 스키마를 함께 쓰는 사람에게 알립니다).");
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
        String title = "[DB 관리] " + switch (op) {
            case "SYNC" -> "공용 작업 스키마 원본 동기화";
            case "RELOAD" -> "공용 작업 스키마 데이터 재적재" + (tables.isEmpty() ? "(전체)" : "(" + tables.size() + "개 표)");
            case "REBUILD" -> "공용 작업 스키마 다시 채우기: 동기화 + 전체 재적재";
            case "REBUILD_CI" -> "CI 스키마 다시 채우기: 구조·코드";
            case "CLONE" -> "공용 작업 스키마 처음 복제: 구조·코드 + 데이터 규칙";
            case "CLONE_CI" -> "CI 스키마 처음 복제: 구조·코드";
            default -> "운용 데이터 재적재: 운용 → 기준 → 공용";
        } + " (" + (op.startsWith("REBUILD") ? "REBUILD" : op.startsWith("CLONE") ? "CLONE" : op) + ")";
        Map<String, Object> out = commitAndPr(sys, repo, base, branch, title, workPrBody(op, tables, reason, path),
                List.of(file(path, body)), "DB 관리: 공용 작업 스키마 " + op);
        audit.record(actor, "DB_WORK_REQUEST", sys.systemId(), sys.giteaOrg() + "/" + repo + "#" + out.get("pullNumber"),
                Map.of("op", op, "tables", tables, "file", path));
        // 결정 R3: 요청 단계부터 공지(화면 + assetTalk). 병합·실행 결과는 웹훅에서 이어서 알린다.
        notices.publish(sys.systemId(), "DB_WORK", "WARN", "요청: " + title.replace("[DB 관리] ", ""),
                "사유: " + reason + "\n" + impact(op) + "\ndba 승인·병합 뒤 실행되며, 그때 다시 알립니다.",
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
        if (!RESOLVE_TARGETS.contains(target)) throw bad("E_TARGET", "대상은 DEV(기준)·WORK(공용)·CI·ADMIN(관리)·PROD(운영) 중 하나입니다.");
        String version = in.version() == null ? "" : in.version().strip();
        if (!VERSION.matcher(version).matches()) throw bad("E_VERSION", "변경 번호는 14자리 숫자입니다(V·U·A 파일 이름의 시각, 예: 20261228090000).");
        String result = up(in.result());
        if (!result.equals("OK") && !result.equals("FAIL")) throw bad("E_RESULT", "확인 결과는 OK(적용됨) 또는 FAIL(적용 안 됨 — 다시 실행)입니다.");
        String reason = oneLine(in.reason());
        if (reason.isBlank()) throw bad("E_REASON", "무엇을 확인했는지 적으세요(예: 열 FEE_RATE 가 있음을 확인).");
        String repo = in.repo();
        RepoNames.check(sys.giteaOrg(), repo == null ? "" : repo);
        boolean prod = target.equals("PROD");
        String stamp = stamp();
        String path = "db/admin/A" + stamp + "__history_resolve.sql";
        String branch = (prod ? "hotfix/" : "feature/") + "db-history-resolve-" + stamp;
        String title = "[DB 관리] 실행 결과 확인 처리: " + target + " " + version + " → " + (result.equals("OK") ? "적용됨" : "적용 안 됨(다시 실행)");
        Map<String, Object> out = commitAndPr(sys, repo, prod ? "main" : "dev", branch, title, resolvePrBody(target, version, result, reason, path),
                List.of(file(path, resolveScript(target, version, result, reason, actor))), "DB 관리: 실행 결과 확인 처리 " + target + " " + version);
        audit.record(actor, "DB_HISTORY_RESOLVE_REQUEST", sys.systemId(), sys.giteaOrg() + "/" + repo + "#" + out.get("pullNumber"),
                Map.of("target", target, "version", version, "result", result, "file", path));
        return out;
    }

    static String resolveScript(String target, String version, String result, String reason, String actor) {
        return "-- 실행 결과 확인 처리 (asset-cms, 요청자 " + actor + ")\n"
                + "-- 확인한 것: " + reason + "\n"
                + "-- 이 파일에는 실행할 SQL 이 없다. db 도구가 아래 지시로 실행 이력(DB_CHANGE_HISTORY)에 확인 결과를 더한다.\n"
                + "--   OK = 적용된 것으로 본다(다시 실행하지 않음), FAIL = 적용 안 된 것으로 본다(다음 실행에서 다시 적용).\n"
                + "-- @history-resolve DB_" + target + " " + version + " " + result + "\n";
    }

    static String resolvePrBody(String target, String version, String result, String reason, String path) {
        boolean prod = target.equals("PROD");
        return "asset-cms 의 **실행 결과 확인 처리** 요청입니다.\n\n"
                + "| 항목 | 값 |\n|---|---|\n"
                + "| 대상 | `DB_" + target + "` |\n| 변경 번호 | `" + version + "` |\n"
                + "| 확인 결과 | " + (result.equals("OK") ? "**적용됨** — 다시 실행하지 않음" : "**적용 안 됨** — 다음 실행에서 다시 적용") + " |\n"
                + "| 확인한 것 | " + reason + " |\n| 파일 | `" + path + "` |\n\n"
                + "### 병합 전에(dba)\n"
                + "- [ ] 대상 DB 에서 그 스크립트의 문장이 실제로 어디까지 들어갔는지 확인했다(일부만 들어갔으면 먼저 손으로 맞추는 관리 요청을 따로)\n"
                + "- [ ] " + (result.equals("OK") ? "모든 문장이 들어가 있다" : "아무 문장도 들어가지 않았다(다시 실행해도 겹치지 않는다)") + "\n\n"
                + (prod ? "운영은 이 PR 을 `main` 에 병합한 뒤 **릴리스 태그**를 만들면 `db-deploy-prod` 가 반영 전에 처리합니다.\n"
                        : "병합되면 `db-admin` 이 처리합니다. 그 뒤 멈췄던 파이프라인을 다시 실행하세요.\n");
    }

    static final java.util.Set<String> OPS = java.util.Set.of("SYNC", "RELOAD", "SNAPSHOT", "REBUILD", "REBUILD_CI", "CLONE", "CLONE_CI");

    static String impact(String op) {
        return switch (op) {
            case "REBUILD" -> "영향: 공용 작업 스키마에 원본의 표·열·코드를 맞춘 뒤 시험 데이터를 모두 지우고 기준 스키마 데이터로 다시 채웁니다.";
            case "REBUILD_CI" -> "영향: PR 검증(db-pr)용 CI 스키마의 구조·코드를 원본에 맞춥니다. 실행 중에는 PR 검증이 실패할 수 있습니다.";
            case "CLONE" -> "영향: 빈 공용 작업 스키마에 기준 스키마의 표·인덱스·시퀀스·뷰·코드·동의어를 만들고 데이터 규칙(db/config/data-rules.txt)대로 데이터를 넣습니다. 오래 걸릴 수 있습니다.";
            case "CLONE_CI" -> "영향: 빈 CI 스키마에 기준 스키마의 구조·코드를 만듭니다(데이터 없음). 끝나기 전에는 PR 검증(db-pr)이 실패합니다.";
            case "SYNC" -> "영향: 공용 작업 스키마에 원본의 표·열이 더해지고, 원문이 다른 공용 코드가 원본 것으로 바뀝니다.";
            case "RELOAD" -> "영향: 공용 작업 스키마의 시험 데이터가 지워지고 기준 스키마 데이터로 바뀝니다.";
            default -> "영향: 기준 스키마(개발 서버 웹)와 공용 작업 스키마의 데이터가 운용 데이터(가림 처리)로 바뀝니다. 업무 외 시간에 실행하세요.";
        };
    }

    static String workScript(String op, List<String> tables, String reason, String actor) {
        if (op.startsWith("CLONE")) {
            boolean ci = op.equals("CLONE_CI");
            return "-- " + (ci ? "CI 스키마" : "공용 작업 스키마") + " 처음 복제 요청 (asset-cms, 요청자 " + actor + ")\n"
                    + "-- 사유: " + reason + "\n"
                    + "-- 이 파일에는 실행할 SQL 이 없다. 아래 지시를 db-admin 워크플로의 db 도구가 읽어 관리 계정으로 실행한다.\n"
                    + "--   대상 스키마에 표가 있으면 하지 않는다(맞추기는 다시 채우기).\n"
                    + "--   시퀀스 → 표(제약) → " + (ci ? "" : "데이터(db/config/data-rules.txt: ALL·WHERE 만) → ") + "인덱스 → 외래키 → 뷰 → 코드 → 동의어 → 다시 컴파일.\n"
                    + "--   DB 링크·라이브러리·권한은 복제하지 않는다(실행 결과에 목록).\n"
                    + "-- @work-op clone " + (ci ? "CI" : "WORK") + "\n";
        }
        if (op.equals("SNAPSHOT")) {
            return "-- 운용 데이터 재적재 요청 (asset-cms, 요청자 " + actor + ")\n"
                    + "-- 사유: " + reason + "\n"
                    + "-- 이 파일에는 실행할 SQL 이 없다. 이 파일이 dev 에 병합되면 db-prod-snapshot 워크플로가 돈다:\n"
                    + "--   운영 전용 실행기: 운용 DB 데이터 반출(db/config/masking.txt 가림, reload-exclude.txt 제외)\n"
                    + "--   개발 실행기: 적재용 스키마 → 기준 스키마(같은 이름 열만, 시퀀스는 운용 값 이상) → 공용 동기화 → 공용 재적재\n";
        }
        if (op.startsWith("REBUILD")) {
            boolean ci = op.equals("REBUILD_CI");
            return "-- " + (ci ? "CI 스키마" : "공용 작업 스키마") + " 다시 채우기 요청 (asset-cms, 요청자 " + actor + ")\n"
                    + "-- 사유: " + reason + "\n"
                    + "-- 이 파일에는 실행할 SQL 이 없다. 아래 지시를 db-admin 워크플로의 db 도구가 읽어 관리 계정으로 실행한다.\n"
                    + "--   원본(기준 스키마)에만 있는 표·열을 더하고, 원문이 다른 코드 오브젝트를 원본 것으로 맞춘다(지우지 않음).\n"
                    + (ci ? "--   CI 스키마에는 데이터를 넣지 않는다(DB_CI_SCHEMA_MAP).\n"
                          : "--   이어서 제외 목록(db/config/reload-exclude.txt)을 뺀 전체 표 데이터를 원본에서 다시 넣는다.\n")
                    + "-- @work-op rebuild " + (ci ? "CI" : "WORK") + "\n";
        }
        String target = tables.isEmpty() ? "ALL" : String.join(",", tables);
        return "-- 공용 작업 스키마 " + (op.equals("SYNC") ? "원본 동기화" : "데이터 재적재") + " 요청 (asset-cms, 요청자 " + actor + ")\n"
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
            return "asset-cms 의 **" + (ci ? "CI 스키마" : "공용 작업 스키마") + " 처음 복제 요청**입니다.\n\n"
                    + "| 항목 | 값 |\n|---|---|\n| 사유 | " + reason + " |\n| 요청 파일 | `" + path + "` |\n"
                    + (ci ? "| 데이터 | 넣지 않음(구조·코드만) |\n\n" : "| 데이터 규칙 | `db/config/data-rules.txt` (없으면 실행하지 않음) |\n\n")
                    + "### 병합 뒤\n`db-admin` 워크플로가 관리 계정으로 실행합니다: 시퀀스 → 표(제약) → "
                    + (ci ? "" : "데이터 → ") + "인덱스 → 외래키 → 뷰 → 코드(원문) → 동의어 → 다시 컴파일. 실패한 오브젝트는 모아서 실행 기록에 남깁니다.\n\n"
                    + "### 영향\n" + impact(op).replace("영향: ", "- ") + "\n"
                    + "- 대상 스키마에 표가 하나라도 있으면 실행하지 않습니다(맞추기는 '다시 채우기').\n"
                    + "- 테이블스페이스 절은 빼고 대상 계정의 기본 테이블스페이스에 만듭니다(DB 가 변형 설정을 지원하지 않으면 원본 절 그대로).\n"
                    + "- DB 링크·라이브러리·권한(GRANT)은 복제하지 않습니다. 실행 결과의 목록을 보고 db/admin 요청으로 만듭니다.\n\n"
                    + "### 검토할 것 (DBA)\n- [ ] 실행 시각(업무 시간 피하기)\n"
                    + (ci ? "" : "- [ ] `db/config/data-rules.txt`: 큰 표·LOB 표는 NONE 또는 WHERE, 백업 표는 SKIP\n- [ ] 대상 테이블스페이스 여유(실행 기록 첫머리에 데이터 크기 추정)\n- [ ] 원본 데이터에 개인정보가 있으면 가림 처리 여부\n")
                    + "- [ ] 관리 계정 권한: 원본 읽기, 대상에 CREATE ANY TABLE·INDEX·SEQUENCE·VIEW·PROCEDURE·SYNONYM, SELECT_CATALOG_ROLE(DBMS_METADATA)\n"
                    + "- [ ] 서버 배치(관리 → DB 접속 정보): 개발 DB" + (ci ? "·CI 스키마" : "") + "가 관리 계정과 다른 서버면 db 도구가 읽어 넣으므로 오래 걸립니다."
                    + " 그때 원본은 DB_DEV 계정(기준 스키마 읽기·SELECT_CATALOG_ROLE)" + (ci ? ", CI 는 DB_CI 계정(자기 스키마에 만들기)" : "") + "으로 접속합니다\n";
        }
        if (op.startsWith("REBUILD")) {
            boolean ci = op.equals("REBUILD_CI");
            return "asset-cms 의 **" + (ci ? "CI 스키마" : "공용 작업 스키마") + " 다시 채우기 요청**입니다.\n\n"
                    + "| 항목 | 값 |\n|---|---|\n| 사유 | " + reason + " |\n| 요청 파일 | `" + path + "` |\n\n"
                    + "### 병합 뒤\n`db-admin` 워크플로가 관리 계정으로 실행합니다: 원본 동기화(표·열 추가, 코드 원문 맞춤)"
                    + (ci ? ". CI 스키마에는 데이터를 넣지 않습니다.\n\n" : " → 전체 데이터 재적재(제외 목록 뺌) → 시퀀스 올림.\n\n")
                    + "### 영향\n" + impact(op).replace("영향: ", "- ") + "\n"
                    + "- 공용·CI 에만 있는 표·열·오브젝트(병합 전 변경)는 지우지 않습니다. 완전히 새로 만들려면 스키마 만들기 요청(db/admin)으로 지우고 다시 만든 뒤 이 요청을 합니다.\n\n"
                    + "### 검토할 것 (DBA)\n- [ ] 실행 시각(업무 시간 피하기)\n- [ ] 관리 계정이 원본·대상 스키마를 모두 읽고 쓸 수 있는지\n";
        }
        boolean sync = op.equals("SYNC");
        StringBuilder b = new StringBuilder("asset-cms 의 **공용 작업 스키마 " + (sync ? "원본 동기화" : "데이터 재적재") + " 요청**입니다.\n\n");
        b.append("| 항목 | 값 |\n|---|---|\n");
        b.append("| 사유 | ").append(reason).append(" |\n");
        if (!sync) b.append("| 대상 표 | ").append(tables.isEmpty() ? "전체(원본·공용 둘 다에 있는 표)" : "`" + String.join("`, `", tables) + "`").append(" |\n");
        b.append("| 요청 파일 | `").append(path).append("` |\n\n");
        b.append("### 병합 뒤\n`db-admin` 워크플로가 관리 계정으로 실행합니다. 결과는 그 실행 기록에 남습니다.\n\n");
        b.append("### 영향 (병합 전에 함께 쓰는 개발자에게 알리세요)\n");
        if (sync) {
            b.append("- 원본에만 있는 표는 구조만 만듭니다(제약·인덱스 없음). 필요하면 V 스크립트로 더합니다.\n");
            b.append("- 원문이 다른 공용 코드 오브젝트는 원본 것으로 바뀝니다. 개인 스키마 덧씌움은 그대로입니다.\n");
        } else {
            b.append("- 공용 작업 스키마의 대상 표 시험 데이터가 **모두 지워지고** 원본 데이터로 바뀝니다.\n");
            b.append("- 끝나면 공용 시퀀스를 같은 이름 원본 시퀀스 값 이상으로 올립니다(내리지 않음).\n");
            b.append("- 원본에 없는 열(병합 전 추가 열)은 NULL 또는 기본값이 됩니다. NOT NULL 이고 기본값이 없으면 그 표는 실패하고 그대로 둡니다.\n");
        }
        b.append("\n### 검토할 것 (DBA)\n- [ ] 실행 시각(업무 시간 피하기)\n- [ ] 관리 계정이 두 스키마를 모두 읽고 쓸 수 있는지\n");
        if (!sync) b.append("- [ ] 원본 데이터에 개인정보가 있으면 가림 처리가 된 상태인지\n");
        return b.toString();
    }

    static String snapshotPrBody(String reason, String path) {
        return "asset-cms 의 **운용 데이터 재적재 요청**입니다(운용 DB → 기준 스키마 → 공용 작업 스키마).\n\n"
                + "| 항목 | 값 |\n|---|---|\n"
                + "| 사유 | " + reason + " |\n"
                + "| 요청 파일 | `" + path + "` |\n"
                + "| 가림 규칙 | `db/config/masking.txt` (운영 서버 안에서 적용) |\n"
                + "| 제외 표 | `db/config/reload-exclude.txt` |\n\n"
                + "### 병합 뒤 (`db-prod-snapshot` 워크플로)\n"
                + "1. 운영 전용 실행기가 운용 DB 에서 **데이터만** 반출합니다(구조는 옮기지 않음). 가림 규칙의 표·열이 운용 DB 에 없으면 멈춥니다.\n"
                + "2. 개발 실행기가 적재용 스키마에 넣고 → 기준 스키마에 같은 이름 열만 넣고(시퀀스는 운용 값 이상으로) → 공용 작업 스키마를 동기화·재적재합니다.\n"
                + "3. 반출 파일은 실행 산출물로 1일만 남고, 개발 실행기에서는 끝나면 지웁니다.\n\n"
                + "### 영향 (asset-cms 공지·assetTalk 로 알림)\n"
                + "- 기준 스키마(개발 서버 웹)와 공용 작업 스키마의 데이터가 **모두 바뀝니다**. 시험 데이터는 사라집니다.\n"
                + "- 개인 스키마에는 데이터가 없어 영향이 없습니다.\n\n"
                + "### 검토할 것 (DBA·개인정보 담당)\n"
                + "- [ ] `db/config/masking.txt` 가 지금 운용 DB 의 개인정보 열을 모두 담고 있는지\n"
                + "- [ ] 실행 시각(업무 외 시간)\n"
                + "- [ ] 운용 DB 반출 부하·시간(큰 표는 제외 목록으로)\n";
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
        String title = (c.breaking() ? "[DB 변경·호환 안 됨] " : "[DB 변경] ") + c.table + "." + c.column + (c.add ? " 열 추가" : " 열 삭제");
        Map<String, Object> out = commitAndPr(null, owner + "/" + repo, base, branch, title, columnPrBody(c, oneLine(in.reason()), v, u, who),
                List.of(file(v, c.forward()), file(u, c.backward())), "DB 변경: " + c.table + "." + c.column + (c.add ? " 추가" : " 삭제"));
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
                throw bad("E_NAME", "스키마·표·열 이름은 영문 대문자로 시작하고 대문자·숫자·_ 30자 이하입니다.");
            }
            String action = in.action() == null ? "" : in.action().toUpperCase(Locale.ROOT);
            if (!action.equals("ADD") && !action.equals("DROP")) throw bad("E_ACTION", "ADD(추가) 또는 DROP(삭제)를 고르세요.");
            String type = in.type() == null ? "" : in.type().strip().toUpperCase(Locale.ROOT).replaceAll("\\s*\\(\\s*", "(").replaceAll("\\s*\\)", ")").replaceAll("\\s*,\\s*", ",").replaceAll("\\s+", " ");
            if (!TYPE.matcher(type).matches()) throw bad("E_TYPE", "형식 예: VARCHAR2(100), VARCHAR2(100 CHAR), NUMBER(15,2), DATE, TIMESTAMP, CLOB" + (action.equals("DROP") ? " (삭제도 되돌리기용으로 필요)" : ""));
            String def = blank(in.defaultValue()) ? null : in.defaultValue().strip();
            if (def != null && !DEFAULT.matcher(def.toUpperCase(Locale.ROOT).startsWith("SYS") ? def.toUpperCase(Locale.ROOT) : def).matches()) {
                throw bad("E_DEFAULT", "기본값은 숫자, '문자', SYSDATE, SYSTIMESTAMP 중 하나입니다.");
            }
            if (def != null && def.toUpperCase(Locale.ROOT).startsWith("SYS")) def = def.toUpperCase(Locale.ROOT);
            String comment = oneLine(in.comment());
            if (comment.length() > 200) throw bad("E_COMMENT", "설명은 200자까지입니다.");
            return new Col(schema, table, column, action.equals("ADD"), type, Boolean.TRUE.equals(in.notNull()), def, comment);
        }

        /** 호환 안 됨: 삭제, 또는 기본값 없는 NOT NULL 추가(기존 INSERT 가 깨짐). */
        boolean breaking() { return !add || (notNull && def == null); }

        String forward() {
            String t = schema + "." + table;
            if (!add) return "-- " + t + "." + column + " 열 삭제 (asset-cms 열 변경 요청)\nALTER TABLE " + t + " DROP COLUMN " + column + ";\n";
            StringBuilder s = new StringBuilder("-- " + t + "." + column + " 열 추가 (asset-cms 열 변경 요청)\n");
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
        StringBuilder b = new StringBuilder("asset-cms 의 **열 변경 요청**으로 만든 PR 입니다(요청자 @" + who + ").\n\n");
        b.append("| 항목 | 값 |\n|---|---|\n");
        b.append("| 표 | `").append(c.schema()).append('.').append(c.table()).append("` |\n");
        b.append("| 변경 | ").append(c.add() ? "열 추가" : "열 삭제").append(" `").append(c.column()).append(' ').append(c.type()).append(c.notNull() ? " NOT NULL" : "").append(c.def() != null ? " DEFAULT " + c.def() : "").append("` |\n");
        b.append("| 호환 | ").append(c.breaking() ? "**호환 안 됨** — 공용 작업 스키마를 쓰는 모두에게 영향" : "호환(기존 SQL 이 그대로 돎)").append(" |\n");
        if (!reason.isBlank()) b.append("| 사유 | ").append(reason).append(" |\n");
        b.append("| 파일 | `").append(v).append("`, `").append(u).append("` |\n\n");
        b.append("### 흐름\n");
        b.append("1. `db-pr` 가 CI 스키마에서 적용 → 되돌리기(U) → 재적용을 시험합니다.\n");
        b.append(c.breaking()
                ? "2. 호환 안 되는 변경이라 push·`db-me` 로는 공용 작업 스키마에 넣지 않습니다(다른 개발자 보호). 시험은 1번 CI 스키마 결과로 합니다.\n"
                : "2. 병합 전에 공용 작업 스키마에서 시험하려면 파이프라인 → `db-me` → 이 브랜치로 실행(action=apply, V 는 공용 작업 스키마로 갑니다).\n");
        b.append("3. 병합되면 `db-deploy-dev` 가 기준 스키마와 공용 작업 스키마에 넣습니다(이미 넣은 V 는 건너뜀).\n\n");
        if (c.breaking()) {
            b.append("### 호환 안 됨 — 병합 전에\n");
            b.append("- [ ] 공용 작업 스키마를 쓰는 개발자에게 미리 알림(일시·영향)\n");
            b.append("- [ ] 이 열을 쓰는 프로시저·매퍼를 같은 PR 또는 먼저 병합되는 PR 에서 고침\n");
            if (!c.add()) b.append("- [ ] 지운 열의 데이터는 U 로 돌아오지 않음을 확인\n");
            if (c.add()) b.append("- [ ] `INSERT ... VALUES` 처럼 열을 적지 않는 SQL 이 없는지\n");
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
            throw new ApiException(HttpStatus.CONFLICT, "E_REQUEST_EXISTS", "이미 요청 브랜치(" + branch + ")가 있습니다. 그 PR 을 마무리하거나 브랜치를 지우세요.");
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
        if (sys == null) throw bad("E_SYSTEM", "등록된 시스템을 고르세요.");
        return sys;
    }

    static List<String> tables(List<String> in) {
        List<String> out = new ArrayList<>();
        if (in == null) return out;
        for (String t : in) {
            if (blank(t)) continue;
            String u = up(t);
            if (!NAME.matcher(u).matches()) throw bad("E_TABLES", "표 이름이 올바르지 않습니다: " + t);
            if (!out.contains(u)) out.add(u);
        }
        if (out.size() > 200) throw bad("E_TABLES", "표는 200개까지 고를 수 있습니다. 더 많으면 전체로 요청하세요.");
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
