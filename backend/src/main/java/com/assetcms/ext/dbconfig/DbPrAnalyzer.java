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
                        out.add(new Finding(Level.ERROR, "경로 형식이 틀렸습니다: db/objects/<스키마>/<종류>/<이름>.sql"));
                    } else if (lock == null) {
                        out.add(new Finding(Level.WARN, "선점 없이 고쳤습니다. 작업 선점 화면에서 선점하세요."));
                    } else if (!lock.holder().equals(author)) {
                        out.add(new Finding(Level.ERROR, lock.holder() + " 님이 선점 중입니다(" + lock.branch() + ")."));
                    } else if (!lock.branch().equals(headBranch)) {
                        out.add(new Finding(Level.WARN, "선점한 브랜치(" + lock.branch() + ")와 PR 브랜치가 다릅니다."));
                    } else {
                        out.add(new Finding(Level.INFO, "선점 확인"));
                    }
                    if ("deleted".equals(f.status())) out.add(new Finding(Level.WARN, "오브젝트 파일을 지웠습니다. 기준 스키마에서 없애는 변경 스크립트가 함께 있어야 합니다."));
                }
                case CHANGE -> {
                    if (!d.wellFormed()) {
                        out.add(new Finding(Level.ERROR, "이름 형식이 틀렸습니다: V<시각14자리>__설명.sql 또는 U…"));
                    } else if (existing) {
                        out.add(new Finding(Level.ERROR, "이미 올라간 변경 스크립트는 고치지 않습니다. 새 V 스크립트로 올리세요."));
                    } else {
                        if (baseVersions.contains(d.version())) out.add(new Finding(Level.ERROR, "번호 " + d.version() + "가 기준 브랜치에 이미 있습니다."));
                        if (!d.undo() && !addedU.contains(d.version())) out.add(new Finding(Level.ERROR, "되돌리기 짝 U" + d.version() + "__….sql 이 없습니다."));
                        if (d.undo() && !addedV.contains(d.version())) out.add(new Finding(Level.WARN, "짝이 되는 V" + d.version() + " 스크립트가 이 PR에 없습니다."));
                        if (!d.undo() && DbPaths.risky(f.path())) {
                            dba = true;
                            out.add(new Finding(Level.WARN, "파괴적 변경(risk: DROP·TRUNCATE 등, 데이터가 사라짐): dba 팀 승인이 필요합니다. 백업·되돌리기(U) 가능 여부를 확인하세요."));
                        }
                    }
                }
                case ADMIN -> {
                    dba = true;
                    if (!d.wellFormed()) out.add(new Finding(Level.ERROR, "이름 형식이 틀렸습니다: A<시각14자리>__설명.sql"));
                    else if (existing) out.add(new Finding(Level.ERROR, "이미 올라간 관리 스크립트는 고치지 않습니다. 되돌리기도 새 A 스크립트로 올리세요."));
                    out.add(new Finding(Level.INFO, "관리 작업(계정·스키마·권한): dba 팀 승인이 필요합니다."));
                }
                case SEED -> out.add(!d.wellFormed()
                        ? new Finding(Level.ERROR, "이름 형식이 틀렸습니다: db/seed/R__설명.sql")
                        : "deleted".equals(f.status())
                        ? new Finding(Level.WARN, "기준 데이터 파일을 지워도 DB 의 행은 남습니다. 지울 행은 V/U 로 지우세요.")
                        : new Finding(Level.INFO, "기준 데이터: 바뀔 때마다 다시 실행합니다(db-pr 이 두 번 실행해 멱등한지 확인)."));
                case TEST -> out.add(d.wellFormed()
                        ? new Finding(Level.INFO, "스모크 시험: db-pr 이 CI 스키마에서 실행하고 되돌립니다.")
                        : new Finding(Level.ERROR, "이름 형식이 틀렸습니다: db/tests/<스키마>/<오브젝트 이름>.sql"));
                case CONFIG -> {
                    dba = true;
                    if (!d.wellFormed()) out.add(new Finding(Level.ERROR, "db/config 에는 masking.txt(가림 규칙)·reload-exclude.txt(재적재 제외 표)·data-rules.txt(처음 복제 데이터 규칙)만 둡니다."));
                    else out.add(new Finding(Level.INFO, "재적재 설정 변경(가림 규칙·제외 표): dba 팀 승인이 필요합니다."));
                }
                case META -> out.add(new Finding(Level.WARN, "db/meta 는 자동으로 만드는 폴더입니다. 손으로 고치지 않습니다."));
                case OTHER -> out.add(new Finding(Level.WARN, "정해진 폴더(objects·changes·admin·seed·tests·config) 밖입니다."));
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
