package com.assetgit.dbtools;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 저장소 밖 변경 대조(DB 3단계 4A.5 "매일 대조"): 저장소 db/objects 원문 ↔ 스키마 원문.
 * <ul>
 *   <li>SAME: 같다</li>
 *   <li>DIFF: 원문이 다르다(누가 저장소 밖에서 고쳤다)</li>
 *   <li>MISSING: 저장소에는 있는데 스키마에 없다(밖에서 지웠거나 아직 반영 안 됨)</li>
 *   <li>EXTRA: 스키마에만 있다(출처 없는 오브젝트)</li>
 * </ul>
 * 원문을 읽을 수 있는 종류(Catalog.SOURCE_TYPES)만 본다. 뷰·동의어는 대조하지 않는다.
 */
public final class Drift {
    public enum State { SAME, DIFF, MISSING, EXTRA }

    /** dbText: DB 원문(파일 기준 이름, 정규화). MISSING 이면 null. */
    public record Entry(String path, State state, String dbText) {}

    private Drift() {}

    /** repo·db: 경로 → 정규화 원문. 경로 순으로. */
    static List<Entry> compare(Map<String, String> repo, Map<String, String> db) {
        TreeSet<String> all = new TreeSet<>(repo.keySet());
        all.addAll(db.keySet());
        List<Entry> out = new ArrayList<>();
        for (String p : all) {
            String r = repo.get(p), d = db.get(p);
            State s = r == null ? State.EXTRA : d == null ? State.MISSING : r.equals(d) ? State.SAME : State.DIFF;
            out.add(new Entry(p, s, d));
        }
        return out;
    }

    /** 흡수 PR 에 넣을 파일 내용: 저장소 규칙(CREATE OR REPLACE … / 끝 "/") 모양. */
    static String fileText(String normalized) {
        return "CREATE OR REPLACE " + normalized + "\n/\n";
    }

    /** 스키마의 원문 오브젝트를 파일 경로 → 정규화 원문으로(스키마 대응의 원문 이름으로 되돌려서). */
    static Map<String, String> dbSources(Connection c, SchemaMap map) throws SQLException {
        Dialect.of(c).require(Dialect.Feature.DRIFT);
        Map<String, String> out = new TreeMap<>();
        Catalog cat = new Catalog(c);
        for (String src : map.sources()) {
            String owner = map.target(src);
            try (PreparedStatement ps = c.prepareStatement("SELECT OBJECT_NAME, OBJECT_TYPE FROM ALL_OBJECTS WHERE OWNER = ?")) {
                ps.setString(1, owner);
                List<String[]> objs = new ArrayList<>();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String n = rs.getString(1), t = rs.getString(2);
                        if (Catalog.SOURCE_TYPES.contains(t) && Personal.validName(n) && !n.startsWith("BIN$")) objs.add(new String[]{n, t});
                    }
                }
                for (String[] o : objs) {
                    DbFile f = WorkOps.fileOf(src, o[1], o[0]);
                    if (f == null || f.kind() != DbFile.Kind.OBJECT) continue;
                    String s = cat.source(owner, o[1], o[0]);
                    if (s != null) out.put(f.path(), Source.normalize(map.reverse(s)));
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------ 병합되지 않은 공용 변경

    /** 공용 작업 스키마에 개인 push 로 들어갔는데 dev 에는 없는 V(버린 브랜치·오래 열린 PR). */
    public record Orphan(String version, String file, String by, String branch, long days) {}

    /**
     * 실행 이력(오래된 것부터)에서 버전마다 마지막 상태가 V(적용됨)이고, 저장소(dev) db/changes 에 없고, days 일 이상 지난 것.
     * U 로 되돌린 것은 빠진다. 공용에 열·표가 남아 있어 다른 개발자에게 보이고, 병합되지 않으면 기준·운영과 계속 어긋난다.
     */
    static List<Orphan> orphans(List<History.Applied> rows, java.util.Set<String> repoVersions, java.time.Instant now, int days) {
        Map<String, History.Applied> last = new TreeMap<>();
        for (History.Applied a : rows) if (a.version() != null) last.put(a.version(), a);
        List<Orphan> out = new ArrayList<>();
        for (History.Applied a : last.values()) {
            if (!"V".equals(a.kind()) || repoVersions.contains(a.version()) || a.at() == null) continue;
            long age = java.time.Duration.between(a.at(), now).toDays();
            if (age >= days) out.add(new Orphan(a.version(), a.file(), a.by(), a.branch(), age));
        }
        return out;
    }
}
