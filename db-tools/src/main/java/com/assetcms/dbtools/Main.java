package com.assetcms.dbtools;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * db — asset-cms DB 형상 도구.
 * 종료 코드: 0 통과, 1 검사·적용 실패, 2 사용법·설정 오류.
 */
public final class Main {
    private static final String USAGE = """
            사용법: db <명령> [옵션]

            개발자(개발 PC → 공용 작업 스키마 + 개인 덧씌움 스키마)
              apply   [--base origin/dev] [--target DB_ME|DB_WORK] [--dry-run] [--force]
                      내 브랜치(작업 폴더 포함)의 db/ 변경을 넣는다. 위험 구문·계약 변경 검사, 선점·적용 전 비교·INVALID 확인·이력.
                      DB_ME 설정이 있으면: 코드 오브젝트(프로시저·함수·패키지·뷰·타입) → 개인 스키마(DB_ME),
                      표 변경(V)·트리거·동의어 → 공용 작업 스키마(DB_WORK). 공용과 같아진 덧씌움은 이때 정리된다.
              overlay sync | status | clean [--all] | add <스키마/종류/이름>
                      개인 스키마 관리. sync 동의어 맞추기, status 덧씌운 것, clean 공용과 같아진 것 정리,
                      add 바꾸지 않은 오브젝트도 덧씌우기(공용에서 부르는 쪽까지 함께 시험할 때).
              test    [--base origin/dev] [--target DB_ME|DB_WORK]
                      내 변경의 스모크 시험(db/tests/<스키마>/<이름>.sql)을 실행하고 되돌린다(db apply 뒤에).
              diff    [--base origin/dev | --all] [--target DB_WORK]
                      파일과 스키마 원문을 비교한다.
              restore <스키마/종류/이름> [--base origin/dev] [--target DB_WORK]
                      기준 브랜치 원문으로 되돌린다(기준에 없으면 지운다).

            파이프라인(실행기)
              verify  --base <커밋> [--head <커밋>] [--target DB_CI] [--compare DB_WORK]
                      PR 검증: CI 스키마에 적용 → INVALID → 되돌리기 왕복 → 정리. 작업 스키마 원문 대조.
              deploy  --from <커밋> [--to <커밋>] --target DB_DEV|DB_PROD [--dry-run] [--force]
                      병합된 변경을 기준 스키마·운영에 넣는다. 적용 전 대조(저장소 밖 변경이면 멈춤).
              admin   --from <커밋> [--to <커밋>] --target DB_ADMIN [--dry-run]
                      db/admin/A… 실행. ${이름} 자리는 환경변수에서 채운다.
                      파일에 "-- @work-op sync" / "-- @work-op reload ALL|표,표" / "-- @work-op rebuild WORK|CI" / "-- @work-op clone WORK|CI" 가 있으면
                      공용 작업 스키마 동기화(원본에만 있는 표·열 추가, 코드 원문 맞춤) / 데이터 재적재(원본 → 공용) /
                      다시 채우기(동기화 + 전체 재적재, CI 는 동기화만 — DB_CI_SCHEMA_MAP) /
                      처음 복제(빈 스키마에 통째로, 데이터는 db/config/data-rules.txt — Oracle 계열)를 이어서 한다.
              schema-diff [--target DB_ADMIN]
                      원본(DB_DEV_SCHEMA_MAP, 없으면 ICAM=ICAM) ↔ 공용(DB_WORK_SCHEMA_MAP) 표·열·코드 비교(읽기만).
              snapshot-export --target DB_PROD --dir <폴더>
                      운용 DB 데이터 반출(db/config/masking.txt 가림 규칙 필수, reload-exclude.txt 제외). 구조는 옮기지 않는다.
              snapshot-import [--target DB_ADMIN] --dir <폴더>
                      반출 파일 → 적재용(DB_SNAP_SCHEMA, 기본 <기준>_SNAP) → 기준 → 공용 동기화 → 공용 재적재.
              drift   --target DB_DEV|DB_PROD|DB_WORK [--to <커밋>] [--absorb]
                      저장소 원문 ↔ 스키마 원문(저장소 밖 변경). 기준·운영은 차이가 있으면 실패, 공용은 경고만.
                      --absorb: 다르거나 스키마에만 있는 것의 DB 원문을 파일로 쓴다(흡수 PR 용).
              overlay-report [--target DB_ADMIN] [--days 14]
                      개인 스키마 덧씌움 현황. 공용과 같아진 것(정리 대상), days 일 넘게 다른 것(실패로 알림).

            공통: --repo <폴더>(기본 .), --config <설정 파일>, --report <결과 마크다운 파일>
            설정: <접두어>_JDBC_URL·_USER·_PASSWORD·_SCHEMA_MAP(예: ICAM=ICAM_WORK), DB_DRIVER_DIR,
                  개인 덧씌움: DB_ME_*(예: DB_ME_SCHEMA_MAP=ICAM=ICAM_{ID}, DB_ME_ID=push 한 사람) + DB_WORK_SCHEMA_MAP,
                  ASSET_CMS_URL·ASSET_CMS_TOKEN·ASSET_CMS_SYSTEM(선점 확인)
            """;

    private static final Set<String> FLAGS = Set.of("--force", "--dry-run", "--all", "--absorb");

    private Main() {}

    public static void main(String[] args) {
        System.exit(run(args));
    }

    static int run(String[] args) {
        if (args.length == 0 || args[0].equals("-h") || args[0].equals("--help")) {
            System.out.println(USAGE);
            return args.length == 0 ? 2 : 0;
        }
        String cmd = args[0];
        Map<String, String> opt = new HashMap<>();
        List<String> pos = new ArrayList<>();
        try {
            for (int i = 1; i < args.length; i++) {
                String a = args[i];
                if (FLAGS.contains(a)) opt.put(a, "true");
                else if (a.startsWith("--")) {
                    if (i + 1 >= args.length) throw new ToolException(a + " 다음에 값이 필요합니다.");
                    opt.put(a, args[++i]);
                } else pos.add(a);
            }
            Commands.Options o = new Commands.Options(
                    Path.of(opt.getOrDefault("--repo", ".")).toAbsolutePath(),
                    opt.containsKey("--config") ? Path.of(opt.get("--config")) : null,
                    opt.containsKey("--report") ? Path.of(opt.get("--report")) : null,
                    opt.get("--target"), opt.get("--compare"), opt.get("--base"), opt.get("--head"),
                    opt.get("--from"), opt.get("--to"),
                    opt.containsKey("--force"), opt.containsKey("--dry-run"), opt.containsKey("--all"),
                    pos.isEmpty() ? null : cmd.equals("overlay") ? String.join(" ", pos) : pos.get(0),
                    opt.get("--dir"), opt.containsKey("--absorb"), opt.get("--days"));
            Report report = new Report("db " + cmd);
            Commands c = new Commands(o, report);
            try {
                switch (cmd) {
                    case "apply" -> c.apply();
                    case "verify" -> c.verify();
                    case "deploy" -> c.deploy();
                    case "admin" -> c.admin();
                    case "diff" -> c.diff();
                    case "restore" -> c.restore();
                    case "overlay" -> c.overlay();
                    case "schema-diff" -> c.schemaDiff();
                    case "snapshot-export" -> c.snapshotExport();
                    case "snapshot-import" -> c.snapshotImport();
                    case "drift" -> c.drift();
                    case "test" -> c.test();
                    case "overlay-report" -> c.overlayReport();
                    default -> throw new ToolException("알 수 없는 명령: " + cmd + "\n" + USAGE);
                }
            } finally {
                report.write(o.reportFile());
            }
            return report.errors() == 0 ? 0 : 1;
        } catch (ToolException e) {
            System.err.println("[오류] " + e.getMessage());
            return 2;
        } catch (java.io.IOException e) {
            System.err.println("[파일 오류] " + e.getMessage());
            return 1;
        } catch (SQLException e) {
            System.err.println("[DB 오류] " + e.getMessage());
            return 1;
        }
    }
}
