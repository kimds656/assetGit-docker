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

            개발자(개발 PC → 공용 작업 스키마)
              apply   [--base origin/dev] [--target DB_WORK] [--dry-run] [--force]
                      내 브랜치(작업 폴더 포함)의 db/ 변경을 작업 스키마에 넣는다. 선점·적용 전 비교·INVALID 확인·이력.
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

            공통: --repo <폴더>(기본 .), --config <설정 파일>, --report <결과 마크다운 파일>
            설정: <접두어>_JDBC_URL·_USER·_PASSWORD·_SCHEMA_MAP(예: ICAM=ICAM_WORK), DB_DRIVER_DIR,
                  ASSET_CMS_URL·ASSET_CMS_TOKEN·ASSET_CMS_SYSTEM(선점 확인)
            """;

    private static final Set<String> FLAGS = Set.of("--force", "--dry-run", "--all");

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
                    pos.isEmpty() ? null : pos.get(0));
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
                    default -> throw new ToolException("알 수 없는 명령: " + cmd + "\n" + USAGE);
                }
            } finally {
                report.write(o.reportFile());
            }
            return report.errors() == 0 ? 0 : 1;
        } catch (ToolException e) {
            System.err.println("[오류] " + e.getMessage());
            return 2;
        } catch (SQLException e) {
            System.err.println("[DB 오류] " + e.getMessage());
            return 1;
        }
    }
}
