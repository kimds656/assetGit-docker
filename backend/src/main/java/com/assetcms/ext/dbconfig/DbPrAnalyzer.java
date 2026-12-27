package com.assetcms.ext.dbconfig;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PR 의 DB 변경 미리 보기(SCM-530 일부). 파일 이름·선점 상태만으로 보는 검사이며,
 * 작업 스키마 대조·INVALID·CI 스키마 적용 같은 DB 쪽 검사는 db-pr 워크플로가 한다(구성방안 5.1).
 */
public final class DbPrAnalyzer {
    public enum Level { ERROR, WARN, INFO }

    public record PrFile(String path, String status) {}
    public record Lock(String holder, String branch) {}
    public record Finding(Level level, String message) {}
    public record Item(String path, String status, DbPaths.Kind kind, String objectKey, String lockHolder, String lockBranch,
                       List<Finding> findings) {}
    public record Result(List<Item> items, boolean dbaApproval, boolean dbApproval, int errors, int warnings) {}

    private DbPrAnalyzer() {}

    /**
     * @param files       PR 변경 파일(Gitea status: added/modified/deleted/renamed/changed)
     * @param author      PR 작성자 Gitea 아이디
     * @param headBranch  PR 브랜치
     * @param locks       선점 키 → 선점
     * @param baseVersions 기준 브랜치에 이미 있는 db/changes 버전(번호 중복 확인용)
     */
    public static Result analyze(List<PrFile> files, String author, String headBranch, Map<String, Lock> locks, Set<String> baseVersions) {
        List<Item> items = new ArrayList<>();
        Set<String> addedV = new HashSet<>();
        Set<String> addedU = new HashSet<>();
        for (PrFile f : files) {
            DbPaths.DbFile d = DbPaths.classify(f.path());
            if (d != null && d.kind() == DbPaths.Kind.CHANGE && d.wellFormed() && "added".equals(f.status())) {
                (d.undo() ? addedU : addedV).add(d.version());
            }
        }

        boolean dba = false;
        boolean db = false;
        int errors = 0;
        int warnings = 0;
        for (PrFile f : files) {
            DbPaths.DbFile d = DbPaths.classify(f.path());
            if (d == null) continue;
            db = true;
            List<Finding> out = new ArrayList<>();
            Lock lock = d.key() == null ? null : locks.get(d.key());
            boolean existing = !"added".equals(f.status());
            switch (d.kind()) {
                case OBJECT -> {
                    if (!d.wellFormed()) {
                        out.add(new Finding(Level.ERROR, "Invalid path. Expected db/objects/<schema>/<type>/<name>.sql"));
                    } else if (lock == null) {
                        out.add(new Finding(Level.WARN, "Changed without an object lock. Lock it on the Object locks page."));
                    } else if (!lock.holder().equals(author)) {
                        out.add(new Finding(Level.ERROR, "Locked by " + lock.holder() + " (" + lock.branch() + ")."));
                    } else if (!lock.branch().equals(headBranch)) {
                        out.add(new Finding(Level.WARN, "The object lock is on a different branch (" + lock.branch() + ") than this pull request."));
                    } else {
                        out.add(new Finding(Level.INFO, "Object lock OK"));
                    }
                    if ("deleted".equals(f.status())) out.add(new Finding(Level.WARN, "Object file deleted. Include a change script that drops it from the base schema."));
                }
                case CHANGE -> {
                    if (!d.wellFormed()) {
                        out.add(new Finding(Level.ERROR, "Invalid file name. Expected V<14-digit timestamp>__description.sql or U..."));
                    } else if (existing) {
                        out.add(new Finding(Level.ERROR, "Change scripts that are already merged can't be modified. Add a new V script."));
                    } else {
                        if (baseVersions.contains(d.version())) out.add(new Finding(Level.ERROR, "Version " + d.version() + " already exists on the base branch."));
                        if (!d.undo() && !addedU.contains(d.version())) out.add(new Finding(Level.ERROR, "Missing undo script U" + d.version() + "__....sql."));
                        if (d.undo() && !addedV.contains(d.version())) out.add(new Finding(Level.WARN, "The matching V" + d.version() + " script is not in this pull request."));
                        if (!d.undo() && DbPaths.risky(f.path())) {
                            dba = true;
                            out.add(new Finding(Level.WARN, "Destructive change (risk: DROP, TRUNCATE, etc. - data is lost): requires dba team approval. Check backups and whether undo (U) is possible."));
                        }
                    }
                }
                case ADMIN -> {
                    dba = true;
                    if (!d.wellFormed()) out.add(new Finding(Level.ERROR, "Invalid file name. Expected A<14-digit timestamp>__description.sql"));
                    else if (existing) out.add(new Finding(Level.ERROR, "Admin scripts that are already merged can't be modified. Add a new A script, including for rollbacks."));
                    out.add(new Finding(Level.INFO, "Admin task (accounts, schemas, privileges): requires dba team approval."));
                }
                case SEED -> out.add(!d.wellFormed()
                        ? new Finding(Level.ERROR, "Invalid file name. Expected db/seed/R__description.sql")
                        : "deleted".equals(f.status())
                        ? new Finding(Level.WARN, "Deleting a seed file doesn't delete its rows in the DB. Delete rows with V/U scripts.")
                        : new Finding(Level.INFO, "Seed data: re-runs whenever it changes (db-pr runs it twice to check that it is idempotent)."));
                case TEST -> out.add(d.wellFormed()
                        ? new Finding(Level.INFO, "Smoke test: db-pr runs it in the CI schema and rolls it back.")
                        : new Finding(Level.ERROR, "Invalid file name. Expected db/tests/<schema>/<object name>.sql"));
                case CONFIG -> {
                    dba = true;
                    if (!d.wellFormed()) out.add(new Finding(Level.ERROR, "db/config may only contain masking.txt (masking rules), reload-exclude.txt (tables excluded from reload) and data-rules.txt (initial clone data rules)."));
                    else out.add(new Finding(Level.INFO, "Reload settings change (masking rules, excluded tables): requires dba team approval."));
                }
                case META -> out.add(new Finding(Level.WARN, "db/meta is generated automatically. Don't edit it by hand."));
                case OTHER -> out.add(new Finding(Level.WARN, "Outside the allowed folders (objects, changes, admin, seed, tests, config)."));
            }
            for (Finding x : out) {
                if (x.level() == Level.ERROR) errors++;
                else if (x.level() == Level.WARN) warnings++;
            }
            items.add(new Item(f.path(), f.status(), d.kind(), d.key(), lock == null ? null : lock.holder(),
                    lock == null ? null : lock.branch(), out));
        }
        return new Result(items, dba, db, errors, warnings);
    }
}
