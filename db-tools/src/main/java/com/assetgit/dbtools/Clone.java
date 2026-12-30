package com.assetgit.dbtools;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 처음 복제(Oracle 계열): 빈 공용·CI 스키마에 기준 스키마를, 빈 개인 스키마에 공용 작업 스키마를 통째로 만든다.
 * 원본은 기준 스키마를 읽는 연결, 대상은 공용·CI 스키마에 넣는 연결이다. 같은 서버면 한 연결(관리 계정), 다른 서버면 두 연결({@link Transfer}).
 * <ol>
 *   <li>확인: 대상 계정이 있고 표가 없어야 한다(있으면 "다시 채우기"를 쓴다)</li>
 *   <li>시퀀스 → 표(제약 포함, 외래키 제외) : DBMS_METADATA.GET_DDL, 스키마 이름만 바꿈. 테이블스페이스 절은 빼서 대상 계정 기본 테이블스페이스로</li>
 *   <li>데이터: 데이터 규칙(db/config/data-rules.txt) ALL·WHERE 만. 같은 서버는 INSERT … SELECT(표마다 커밋), 다른 서버는 읽어 넣기(일정 행마다 커밋)</li>
 *   <li>인덱스(제약이 만든 것 제외) → 외래키 → 뷰 → 코드(ALL_SOURCE 원문) → 동의어</li>
 *   <li>다시 컴파일 뒤 남은 INVALID 는 오류. DB 링크·라이브러리 등은 손으로(목록만 알림)</li>
 * </ol>
 * 실패한 오브젝트는 모아서 알리고 계속한다(큰 스키마에서 한 개 때문에 처음부터 다시 하지 않게). [확인 필요: 실제 Tibero 의 GET_DDL 변형 설정]
 */
public final class Clone {
    /** 코드 오브젝트 만들 순서(의존이 적은 것부터). */
    static final List<String> CODE_ORDER = List.of("TYPE", "PACKAGE", "FUNCTION", "PROCEDURE", "PACKAGE BODY", "TYPE BODY", "TRIGGER");
    /** 이 도구가 만들지 않는 종류(손으로). */
    static final Set<String> MANUAL = Set.of("DATABASE LINK", "LIBRARY", "JAVA SOURCE", "JAVA CLASS", "JAVA RESOURCE", "MATERIALIZED VIEW", "JOB", "DIRECTORY");
    static final Set<String> HANDLED = Set.of("TABLE", "INDEX", "SEQUENCE", "VIEW", "SYNONYM", "LOB", "PROCEDURE", "FUNCTION", "PACKAGE", "PACKAGE BODY",
            "TYPE", "TYPE BODY", "TRIGGER", "TABLE PARTITION", "INDEX PARTITION", "LOB PARTITION");

    public record Plan(List<String> tables, Map<String, DataRules.Rule> rules, List<String> skipped) {}

    /** 다른 서버로 복사할 때 커밋 간격(행). */
    static final long COMMIT_EVERY = 100_000;

    private final Transfer x;
    private final Connection s, d;
    private final Report report;
    private final List<String> failed = new ArrayList<>();

    public Clone(Transfer x, Report report) {
        Dialect.of(x.src).require(Dialect.Feature.WORK_OPS);
        Dialect.of(x.dst).require(Dialect.Feature.WORK_OPS);
        this.x = x;
        this.s = x.src;
        this.d = x.dst;
        this.report = report;
    }

    /** 표마다 규칙을 정한다. 재적재 제외 표(reload-exclude)는 SKIP 이 아니면 구조만. */
    static Plan plan(List<String> srcTables, DataRules rules, Set<String> exclude) {
        List<String> tables = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        Map<String, DataRules.Rule> out = new TreeMap<>();
        for (String t : srcTables) {
            if (WorkOps.SKIP_TABLES.contains(t)) continue;
            DataRules.Rule r = rules.of(t);
            if (r.mode() == DataRules.Mode.SKIP) { skipped.add(t); continue; }
            if (exclude.contains(t) && r.mode() != DataRules.Mode.NONE) r = new DataRules.Rule(t, DataRules.Mode.NONE, null);
            tables.add(t);
            out.put(t, r);
        }
        return new Plan(tables, out, skipped);
    }

    /** DB 원문의 스키마 이름을 원본 → 대상으로(원문 이름으로 되돌린 뒤 대상 대응으로). */
    static String remap(String ddl, SchemaMap srcMap, SchemaMap dstMap) {
        return dstMap.forward(srcMap.reverse(ddl));
    }

    public boolean run(String src, String dst, SchemaMap srcMap, SchemaMap dstMap, DataRules rules, Set<String> exclude) throws SQLException {
        if (!Personal.userExists(d, dst)) { report.error(null, "대상 스키마 " + dst + " 가 없습니다. 먼저 스키마 만들기 요청을 병합하세요."); return false; }
        List<String> dstTables = names(d, "SELECT TABLE_NAME FROM ALL_TABLES WHERE OWNER = ?", dst);
        dstTables.removeAll(WorkOps.SKIP_TABLES);
        if (!dstTables.isEmpty()) {
            report.error(null, dst + " 에 표가 " + dstTables.size() + "개 있습니다. 처음 복제는 빈 스키마에만 합니다(맞추기는 '다시 채우기').");
            return false;
        }
        Plan p = plan(names(s, "SELECT TABLE_NAME FROM ALL_TABLES WHERE OWNER = ? AND TEMPORARY = 'N'", src), rules, exclude);
        long all = p.rules().values().stream().filter(r -> r.mode() == DataRules.Mode.ALL).count();
        long where = p.rules().values().stream().filter(r -> r.mode() == DataRules.Mode.WHERE).count();
        report.info(null, "처음 복제 " + src + " → " + dst + ": 표 " + p.tables().size() + "개(데이터 전체 " + all + ", 조건 " + where
                + ", 구조만 " + (p.tables().size() - all - where) + "), 만들지 않음 " + p.skipped().size() + "개");
        x.describe();
        estimate(src, p);
        x.transforms();

        // 1. 시퀀스
        int n = 0;
        for (String q : names(s, "SELECT SEQUENCE_NAME FROM ALL_SEQUENCES WHERE SEQUENCE_OWNER = ?", src)) if (ddl("SEQUENCE", q, src, srcMap, dstMap)) n++;
        report.ok(null, "시퀀스 " + n + "개");

        // 2. 표(임시 표 포함)
        List<String> temps = names(s, "SELECT TABLE_NAME FROM ALL_TABLES WHERE OWNER = ? AND TEMPORARY = 'Y'", src);
        Set<String> made = new TreeSet<>();
        for (String t : p.tables()) if (ddl("TABLE", t, src, srcMap, dstMap)) made.add(t);
        for (String t : temps) if (!WorkOps.SKIP_TABLES.contains(t) && rules.of(t).mode() != DataRules.Mode.SKIP) ddl("TABLE", t, src, srcMap, dstMap);
        report.ok(null, "표 " + made.size() + "개(임시 표 " + temps.size() + "개 별도)");

        // 3. 데이터
        long rows = 0;
        for (String t : p.tables()) {
            DataRules.Rule r = p.rules().get(t);
            if (!made.contains(t) || r.mode() == DataRules.Mode.NONE) continue;
            rows += copy(src, dst, t, r);
        }
        report.ok(null, "데이터 " + rows + "행");

        // 4. 인덱스(대상에 같은 이름이 이미 있으면 = 제약이 만든 것 → 건너뜀)
        Set<String> have = new TreeSet<>(names(d, "SELECT INDEX_NAME FROM ALL_INDEXES WHERE OWNER = ?", dst));
        n = 0;
        try (PreparedStatement ps = s.prepareStatement("SELECT INDEX_NAME, TABLE_NAME, INDEX_TYPE FROM ALL_INDEXES WHERE OWNER = ?")) {
            ps.setString(1, src);
            List<String[]> idx = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) idx.add(new String[]{rs.getString(1), rs.getString(2), rs.getString(3)}); }
            for (String[] i : idx) {
                if (have.contains(i[0]) || !made.contains(i[1]) || "LOB".equals(i[2]) || !Personal.validName(i[0])) continue;
                if (ddl("INDEX", i[0], src, srcMap, dstMap)) n++;
            }
        }
        report.ok(null, "인덱스 " + n + "개(제약·LOB 인덱스는 표와 함께 생김)");

        // 5. 외래키
        n = 0;
        try (PreparedStatement ps = s.prepareStatement("SELECT CONSTRAINT_NAME, TABLE_NAME FROM ALL_CONSTRAINTS WHERE OWNER = ? AND CONSTRAINT_TYPE = 'R'")) {
            ps.setString(1, src);
            List<String[]> fks = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) fks.add(new String[]{rs.getString(1), rs.getString(2)}); }
            for (String[] fk : fks) if (made.contains(fk[1]) && ddl("REF_CONSTRAINT", fk[0], src, srcMap, dstMap)) n++;
        }
        if (n > 0) report.ok(null, "외래키 " + n + "개");

        // 6. 뷰
        n = 0;
        for (String v : names(s, "SELECT VIEW_NAME FROM ALL_VIEWS WHERE OWNER = ?", src)) if (ddl("VIEW", v, src, srcMap, dstMap)) n++;
        report.ok(null, "뷰 " + n + "개");

        // 7. 코드: 원문(ALL_SOURCE)을 순서대로 넣고, 의존 때문에 INVALID 인 것은 끝에 다시 컴파일
        Applier ap = new Applier(d, dstMap);
        Catalog cat = ap.catalog(), srcCat = new Catalog(s);
        Map<String, List<String>> code = new LinkedHashMap<>();
        for (String type : CODE_ORDER) code.put(type, new ArrayList<>());
        try (PreparedStatement ps = s.prepareStatement("SELECT OBJECT_NAME, OBJECT_TYPE FROM ALL_OBJECTS WHERE OWNER = ?")) {
            ps.setString(1, src);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) if (code.containsKey(rs.getString(2)) && Personal.validName(rs.getString(1))) code.get(rs.getString(2)).add(rs.getString(1));
            }
        }
        n = 0;
        for (Map.Entry<String, List<String>> e : code.entrySet()) {
            for (String name : e.getValue()) {
                String text = srcCat.source(src, e.getKey(), name);
                DbFile f = WorkOps.fileOf(dstMap.primarySource(), e.getKey(), name);
                if (text == null || f == null) { fail(e.getKey() + " " + name, "원문을 읽지 못했습니다"); continue; }
                Applier.Outcome r = ap.applyObject(f, "CREATE OR REPLACE " + Source.normalize(srcMap.reverse(text)));
                // 컴파일 오류·INVALID 는 의존 순서 때문일 수 있어 다시 컴파일 뒤에 판정한다
                if (!r.ok() && !r.message().startsWith("컴파일 오류") && !r.message().startsWith("상태 ")) fail(e.getKey() + " " + name, r.message());
                else n++;
            }
        }
        Set<Catalog.ObjRef> left = ap.recompile(List.of(dst), 5);
        for (Catalog.ObjRef o : left) {
            List<String> errs = cat.errors(o.owner(), o.type(), o.name());
            fail(o.type() + " " + o.name(), "INVALID" + (errs.isEmpty() ? "" : ": " + errs.get(0)));
        }
        report.ok(null, "코드 " + n + "개(다시 컴파일 뒤 INVALID " + left.size() + "개)");

        // 8. 동의어(원본 스키마가 가진 것)
        n = 0;
        for (String q : names(s, "SELECT OBJECT_NAME FROM ALL_OBJECTS WHERE OWNER = ? AND OBJECT_TYPE = 'SYNONYM'", src)) if (ddl("SYNONYM", q, src, srcMap, dstMap)) n++;
        report.ok(null, "동의어 " + n + "개");

        // 9. 손으로 할 것
        try (PreparedStatement ps = s.prepareStatement("SELECT OBJECT_TYPE, COUNT(*) FROM ALL_OBJECTS WHERE OWNER = ? GROUP BY OBJECT_TYPE")) {
            ps.setString(1, src);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String type = rs.getString(1);
                    if (!HANDLED.contains(type)) report.warn(null, type + " " + rs.getInt(2) + "개는 복제하지 않았습니다" + (MANUAL.contains(type) ? "(DBA 가 db/admin 요청으로)" : "") + ".");
                }
            }
        }
        report.info(null, "권한(GRANT)·통계는 복제하지 않습니다. 필요한 권한은 db/admin 요청으로 줍니다.");
        for (String f : failed) report.error(null, f);
        if (!p.skipped().isEmpty()) report.info(null, "만들지 않은 표(SKIP): " + String.join(", ", p.skipped().subList(0, Math.min(20, p.skipped().size()))) + (p.skipped().size() > 20 ? " …" : ""));
        return failed.isEmpty();
    }

    // ------------------------------------------------------------

    /** 원본 GET_DDL 을 대상 이름으로 바꿔 대상에서 실행. 실패는 모아 둔다. */
    private boolean ddl(String type, String name, String src, SchemaMap srcMap, SchemaMap dstMap) {
        try {
            x.ddl(type, name, src, srcMap, dstMap);
            return true;
        } catch (SQLException e) {
            fail(type + " " + name, e.getMessage());
            return false;
        }
    }

    private long copy(String src, String dst, String t, DataRules.Rule r) throws SQLException {
        List<String> cols = names(s, "SELECT COLUMN_NAME FROM ALL_TAB_COLUMNS WHERE OWNER = ? AND TABLE_NAME = ? ORDER BY COLUMN_ID", src, t);
        boolean auto = d.getAutoCommit();
        long t0 = System.currentTimeMillis();
        try {
            d.setAutoCommit(false);
            long ins = x.copy(src, dst, t, cols, r.mode() == DataRules.Mode.WHERE ? r.where() : null, true, COMMIT_EVERY);
            d.commit();
            report.ok(null, t + ": " + ins + "행" + (r.mode() == DataRules.Mode.WHERE ? "(조건)" : "") + " " + (System.currentTimeMillis() - t0) / 1000 + "초");
            return ins;
        } catch (SQLException e) {
            try { d.rollback(); } catch (SQLException ignored) { }
            fail("데이터 " + t, e.getMessage() + (x.sameServer() ? "" : " (다른 서버 복사: 앞서 커밋한 행은 남아 있음)"));
            return 0;
        } finally {
            d.setAutoCommit(auto);
        }
    }

    /** 데이터를 넣을 표의 크기 추정(DBA_SEGMENTS 를 못 읽으면 건너뜀). */
    private void estimate(String src, Plan p) {
        Set<String> data = new TreeSet<>();
        p.rules().forEach((t, r) -> { if (r.mode() == DataRules.Mode.ALL) data.add(t); });
        if (data.isEmpty()) return;
        try (PreparedStatement ps = s.prepareStatement(
                "SELECT s.SEGMENT_NAME, l.TABLE_NAME, SUM(s.BYTES) FROM DBA_SEGMENTS s LEFT JOIN DBA_LOBS l ON l.OWNER = s.OWNER AND l.SEGMENT_NAME = s.SEGMENT_NAME"
                        + " WHERE s.OWNER = ? GROUP BY s.SEGMENT_NAME, l.TABLE_NAME")) {
            ps.setString(1, src);
            long bytes = 0;
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String table = rs.getString(2) != null ? rs.getString(2) : rs.getString(1);
                    if (data.contains(table)) bytes += rs.getLong(3);
                }
            }
            report.info(null, "데이터 전체 복사 표의 크기(표·LOB, 인덱스 제외) 약 " + String.format("%.1f", bytes / 1024.0 / 1024 / 1024) + " GB. 대상 테이블스페이스 여유를 확인하세요.");
        } catch (SQLException e) {
            report.info(null, "크기 추정을 건너뜁니다(DBA_SEGMENTS 를 읽을 수 없음).");
        }
    }

    private static List<String> names(Connection c, String sql, String... args) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setString(i + 1, args[i]);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) if (Personal.validName(rs.getString(1))) out.add(rs.getString(1)); }
        }
        return out;
    }

    private void fail(String what, String why) {
        String m = why == null ? "" : why.strip();
        failed.add(what + ": " + (m.length() > 300 ? m.substring(0, 300) : m));
    }
}
