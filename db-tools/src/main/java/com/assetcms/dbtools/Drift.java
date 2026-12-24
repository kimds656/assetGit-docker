package com.assetcms.dbtools;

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
                        if (Catalog.SOURCE_TYPES.contains(t) && Overlay.validName(n) && !n.startsWith("BIN$")) objs.add(new String[]{n, t});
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
}
