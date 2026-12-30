package com.assetgit.dbtools;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 공용 작업 스키마 운영(원본 = 기준 스키마). 같은 서버면 한 연결, 다른 서버면 원본·대상 두 연결({@link Transfer}).
 * <ul>
 *   <li>diff: 표·열·코드 오브젝트 차이(읽기만)</li>
 *   <li>sync: 원본에만 있는 표·열을 공용에 더하고, 원문이 다른 코드 오브젝트를 원본 것으로 맞춘다(공용에만 있는 것은 지우지 않음)</li>
 *   <li>reload: 공용 표 데이터를 지우고 원본에서 다시 넣는다(같은 이름 열만)</li>
 * </ul>
 * 같은 서버일 때 연결은 두 스키마를 다 볼 수 있는 관리 계정(DB_ADMIN)이다. sync·reload 는 db/admin 요청 파일이 병합됐을 때만 돈다.
 */
public final class WorkOps {
    /**
     * 요청 파일 첫머리: "-- @work-op reload ALL" 또는 "-- @work-op reload TB_A,TB_B" 또는 "-- @work-op sync"
     * 또는 "-- @work-op rebuild WORK|CI"(다시 채우기: sync 뒤 WORK 는 전체 재적재, CI 는 구조·코드만)
     * 또는 "-- @work-op clone WORK|CI"(처음 복제: 빈 스키마에 기준 스키마를 통째로. WORK 는 데이터 규칙대로, CI 는 구조·코드만)
     * 또는 "-- @work-op load"(시험 데이터 적재: 뒤따르는 "-- @load 표 WHERE 조건" 줄의 행만, {@link LoadRequest}).
     */
    private static final Pattern DIRECTIVE = Pattern.compile("(?m)^--\\s*@work-op\\s+(reload|sync|rebuild|clone-me|clone|load)(?:\\s+([A-Z0-9_$#,]+))?\\s*$");
    static final Set<String> CODE_TYPES = Set.of("PROCEDURE", "FUNCTION", "PACKAGE", "PACKAGE BODY", "TYPE", "TYPE BODY", "TRIGGER");
    static final Set<String> SKIP_TABLES = Set.of("DB_CHANGE_HISTORY");

    public record Directive(String op, List<String> tables) {}

    public static Directive directive(String text) {
        Matcher m = DIRECTIVE.matcher(text);
        if (!m.find()) return null;
        List<String> tables = new ArrayList<>();
        // clone-me <개인 스키마>: 공용 작업 스키마 → 빈 개인 스키마 처음 복제
        if (m.group(1).equals("clone-me")) return m.group(2) == null || m.group(2).contains(",") ? null : new Directive("clone-me", List.of(m.group(2)));
        if (m.group(1).equals("rebuild") || m.group(1).equals("clone")) {
            String where = m.group(2) == null ? "WORK" : m.group(2);
            if (!where.equals("WORK") && !where.equals("CI")) return null;
            return new Directive(m.group(1), List.of(where));
        }
        if (m.group(2) != null && !m.group(2).equals("ALL")) {
            for (String t : m.group(2).split(",")) if (!t.isBlank()) tables.add(t.strip());
        }
        return new Directive(m.group(1), tables);
    }

    /** 열 정의를 DDL 형태로(비교·추가에 같은 값을 쓴다). */
    static String typeOf(String dt, int len, Integer prec, Integer scale) {
        String t = dt.toUpperCase(Locale.ROOT);
        return switch (t) {
            case "VARCHAR2", "VARCHAR", "CHAR", "NVARCHAR2", "NCHAR", "RAW" -> t + "(" + len + ")";
            case "NUMBER" -> prec == null ? "NUMBER" : (scale == null || scale == 0 ? "NUMBER(" + prec + ")" : "NUMBER(" + prec + "," + scale + ")");
            default -> t;
        };
    }

    public record Col(String type, boolean nullable) {}

    private final Transfer x;
    private final Connection s, d;
    private final Report report;
    private boolean transformed;

    /** 같은 서버(한 연결). */
    public WorkOps(Connection c, Report report) {
        this(new Transfer(c, c, report), report);
    }

    public WorkOps(Transfer x, Report report) {
        Dialect.of(x.src).require(Dialect.Feature.WORK_OPS);
        Dialect.of(x.dst).require(Dialect.Feature.WORK_OPS);
        this.x = x;
        this.s = x.src;
        this.d = x.dst;
        this.report = report;
    }

    // =============================================================== diff / sync

    /** 원본(src) 과 공용(dst) 비교. apply 면 sync 까지. srcMap·dstMap 은 원문 이름 ↔ 각 스키마(코드 원문 비교용). 차이 수. */
    public int diff(String src, String dst, SchemaMap srcMap, SchemaMap dstMap, boolean apply) throws SQLException {
        int n = 0;
        Map<String, Map<String, Col>> a = columns(s, src), b = columns(d, dst);
        for (String t : a.keySet()) {
            if (SKIP_TABLES.contains(t)) continue;
            if (!b.containsKey(t)) {
                n++;
                if (apply && x.sameServer()) {
                    exec("CREATE TABLE " + Applier.q(dst) + "." + Applier.q(t) + " AS SELECT * FROM " + Applier.q(src) + "." + Applier.q(t) + " WHERE 1 = 0");
                    report.ok(null, "표 " + t + " 를 원본 구조로 만들었습니다(제약·인덱스는 없음 — 필요하면 V 스크립트로).");
                } else if (apply) {
                    // 다른 서버: 원본 DDL(제약 포함, 외래키·인덱스 제외)로 만든다
                    if (!transformed) { x.transforms(); transformed = true; }
                    try {
                        x.ddl("TABLE", t, src, srcMap, dstMap);
                        report.ok(null, "표 " + t + " 를 원본 DDL 로 만들었습니다(인덱스·외래키는 없음 — 필요하면 V 스크립트로).");
                    } catch (SQLException e) {
                        report.error(null, "표 " + t + " 만들기 실패: " + e.getMessage());
                    }
                } else report.warn(null, "표 " + t + " 가 원본(" + src + ")에만 있습니다.");
                continue;
            }
            Map<String, Col> ca = a.get(t), cb = b.get(t);
            for (Map.Entry<String, Col> e : ca.entrySet()) {
                Col y = cb.get(e.getKey());
                if (y == null) {
                    n++;
                    if (apply) {
                        exec("ALTER TABLE " + Applier.q(dst) + "." + Applier.q(t) + " ADD (" + Applier.q(e.getKey()) + " " + e.getValue().type() + ")");
                        report.ok(null, t + "." + e.getKey() + " 열을 더했습니다(" + e.getValue().type() + ", NULL 허용).");
                    } else report.warn(null, t + "." + e.getKey() + " 열이 원본에만 있습니다(" + e.getValue().type() + ").");
                } else if (!y.type().equals(e.getValue().type()) || y.nullable() != e.getValue().nullable()) {
                    n++;
                    report.warn(null, t + "." + e.getKey() + " 정의가 다릅니다: 원본 " + desc(e.getValue()) + " / 공용 " + desc(y) + " (공용에 병합 전 변경이 있거나 저장소 밖 변경 — 자동으로 고치지 않음)");
                }
            }
            for (String col : cb.keySet()) {
                if (!ca.containsKey(col)) { n++; report.info(null, t + "." + col + " 열은 공용에만 있습니다(병합 전 V 변경일 수 있음, 지우지 않음)."); }
            }
        }
        for (String t : b.keySet()) {
            if (!a.containsKey(t) && !SKIP_TABLES.contains(t)) { n++; report.info(null, "표 " + t + " 는 공용에만 있습니다(병합 전 V 변경일 수 있음, 지우지 않음)."); }
        }

        n += syncCode(src, dst, srcMap, dstMap, apply);
        if (n == 0) report.ok(null, src + " 와 " + dst + " 의 표·열·코드가 같습니다.");
        return n;
    }

    /** 코드 오브젝트 차이(apply 면 원본 원문으로 맞춤). 차이 수. */
    int syncCode(String src, String dst, SchemaMap srcMap, SchemaMap dstMap, boolean apply) throws SQLException {
        int n = 0;
        Catalog ca = new Catalog(s), cb = new Catalog(d);
        Map<String, Set<String>> oa = codeObjects(s, src), ob = codeObjects(d, dst);
        Applier ap = apply ? new Applier(d, dstMap) : null;
        for (Map.Entry<String, Set<String>> e : oa.entrySet()) {
            String name = e.getKey();
            for (String type : e.getValue()) {
                String sa = ca.source(src, type, name);
                if (sa == null) continue;
                String na = Source.normalize(srcMap.reverse(sa));
                String sb = ob.getOrDefault(name, Set.of()).contains(type) ? cb.source(dst, type, name) : null;
                if (sb != null && na.equals(Source.normalize(dstMap.reverse(sb)))) continue;
                n++;
                String what = type + " " + name + (sb == null ? " 이 원본에만 있습니다." : " 원문이 원본과 다릅니다.");
                if (!apply) { report.warn(null, what); continue; }
                DbFile f = fileOf(dstMap.primarySource(), type, name);
                if (f == null) { report.warn(null, what + " (이 종류는 자동으로 맞추지 않음)"); continue; }
                Applier.Outcome r = ap.applyObject(f, "CREATE OR REPLACE " + na);
                if (r.ok()) report.ok(null, type + " " + name + " 를 원본 원문으로 맞췄습니다.");
                else report.error(null, type + " " + name + " 맞추기 실패: " + r.message());
            }
        }
        for (Map.Entry<String, Set<String>> e : ob.entrySet()) {
            if (!oa.containsKey(e.getKey())) report.info(null, e.getValue() + " " + e.getKey() + " 은 공용에만 있습니다(지우지 않음).");
        }
        return n;
    }

    static DbFile fileOf(String schema, String type, String name) {
        for (Map.Entry<String, String> e : DbFile.OBJECT_TYPES.entrySet()) {
            if (e.getValue().equals(type)) return DbFile.of("db/objects/" + schema + "/" + e.getKey() + "/" + name + ".sql");
        }
        return null;
    }

    private static String desc(Col c) { return c.type() + (c.nullable() ? " NULL" : " NOT NULL"); }

    // =============================================================== reload

    /**
     * 공용 표 데이터 재적재. 표마다 한 트랜잭션: 외래키·트리거 끄고 → 지우고 → 같은 이름 열만 원본에서 넣고 → 커밋.
     * 실패한 표는 되돌리고 계속한 뒤, 마지막에 실패를 모아 알린다. 외래키·트리거는 끝에 다시 켠다.
     */
    public boolean reload(String src, String dst, List<String> only, Set<String> exclude) throws SQLException {
        return reload(src, dst, only, exclude, null);
    }

    /** seqTargets 가 있으면 원본 시퀀스 대신 그 값(운용 DB 반출 때 적은 값)으로 시퀀스를 맞춘다. */
    public boolean reload(String src, String dst, List<String> only, Set<String> exclude, Map<String, Long> seqTargets) throws SQLException {
        Map<String, Map<String, Col>> a = columns(s, src), b = columns(d, dst);
        List<String> tables = new ArrayList<>();
        for (String t : b.keySet()) {
            if (SKIP_TABLES.contains(t) || !a.containsKey(t)) continue;
            if (!only.isEmpty() && !only.contains(t)) continue;
            if (only.isEmpty() && exclude.contains(t)) continue; // 전체일 때만 제외 목록 적용(표를 직접 고르면 그대로)
            tables.add(t);
        }
        for (String t : only) if (!tables.contains(t)) report.warn(null, "표 " + t + " 는 원본·공용 둘 다에 있지 않아 건너뜁니다.");
        if (tables.isEmpty()) { report.info(null, "재적재할 표가 없습니다."); return true; }

        List<String[]> fks = foreignKeys(dst, tables);
        boolean auto = d.getAutoCommit();
        boolean ok = true;
        if (!x.sameServer()) report.info(null, "원본·공용이 다른 서버라 db 도구가 읽어 넣습니다(표마다 한 트랜잭션, 큰 표는 오래 걸림).");
        try {
            for (String[] fk : fks) exec("ALTER TABLE " + Applier.q(dst) + "." + Applier.q(fk[0]) + " DISABLE CONSTRAINT " + Applier.q(fk[1]));
            for (String t : tables) exec("ALTER TABLE " + Applier.q(dst) + "." + Applier.q(t) + " DISABLE ALL TRIGGERS");
            d.setAutoCommit(false);
            for (String t : tables) {
                List<String> cols = new ArrayList<>();
                for (String col : b.get(t).keySet()) if (a.get(t).containsKey(col)) cols.add(col);
                try {
                    int del;
                    long ins;
                    try (Statement st = d.createStatement()) {
                        del = st.executeUpdate("DELETE FROM " + Applier.q(dst) + "." + Applier.q(t));
                    }
                    ins = x.copy(src, dst, t, cols, null, false, 0);
                    d.commit();
                    report.ok(null, t + ": 지움 " + del + "건, 넣음 " + ins + "건");
                } catch (SQLException e) {
                    d.rollback();
                    ok = false;
                    report.error(null, t + " 재적재 실패(이 표는 그대로 둠): " + e.getMessage());
                }
            }
        } finally {
            d.setAutoCommit(auto);
            for (String t : tables) {
                try { exec("ALTER TABLE " + Applier.q(dst) + "." + Applier.q(t) + " ENABLE ALL TRIGGERS"); }
                catch (SQLException e) { report.error(null, t + " 트리거를 다시 켜지 못했습니다: " + e.getMessage()); }
            }
            for (String[] fk : fks) {
                try { exec("ALTER TABLE " + Applier.q(dst) + "." + Applier.q(fk[0]) + " ENABLE CONSTRAINT " + Applier.q(fk[1])); }
                catch (SQLException e) { ok = false; report.error(null, fk[0] + "." + fk[1] + " 외래키를 다시 켜지 못했습니다(데이터가 맞지 않음): " + e.getMessage()); }
            }
        }
        if (!exclude.isEmpty() && only.isEmpty()) report.info(null, "제외 목록 표 " + exclude.size() + "개는 건너뛰었습니다(db/config/reload-exclude.txt).");
        if (seqTargets != null) ok &= syncSequences(seqTargets, dst);
        else {
            Map<String, Long> from = new TreeMap<>();
            sequences(s, src).forEach((k, v) -> from.put(k, v[1]));
            ok &= syncSequences(from, dst);
        }
        return ok;
    }

    // =============================================================== load (조건 적재)

    /**
     * 시험 데이터 적재: 원본(기준) 표에서 조건에 맞는 행만 공용 표로 MERGE(기본 키가 같으면 원본 값으로 고치고, 없으면 넣는다).
     * 공용의 다른 행은 건드리지 않는다. 표 모두 한 트랜잭션(하나라도 실패하면 모두 되돌림), 표 순서는 요청 줄 순서(부모 먼저).
     * 시작 전에 모든 표의 원본 행 수를 세어 maxRows 를 넘는 표가 있으면 아무것도 하지 않는다. 끝나면 시퀀스를 원본 값 이상으로.
     */
    public boolean load(String src, String dst, SchemaMap srcMap, List<LoadRequest.Item> items, long maxRows) throws SQLException {
        if (items.isEmpty()) { report.error(null, "적재할 표가 없습니다(-- @load 줄)."); return false; }
        Map<String, Map<String, Col>> a = columns(s, src), b = columns(d, dst);
        record Plan(String table, List<String> cols, List<String> pk, String where) {}
        List<Plan> plans = new ArrayList<>();
        boolean ok = true;
        long total = 0;
        for (LoadRequest.Item it : items) {
            String t = it.table();
            if (!a.containsKey(t) || !b.containsKey(t)) { report.error(null, t + ": 원본(" + src + ")·공용(" + dst + ") 둘 다에 있는 표가 아닙니다."); ok = false; continue; }
            List<String> pk = primaryKey(d, dst, t);
            if (pk.isEmpty()) { report.error(null, t + ": 기본 키가 없어 행 단위로 맞출 수 없습니다(표 전체는 '데이터 재적재' 요청)."); ok = false; continue; }
            List<String> cols = new ArrayList<>();
            for (String col : b.get(t).keySet()) if (a.get(t).containsKey(col)) cols.add(col);
            if (!cols.containsAll(pk)) { report.error(null, t + ": 기본 키 열 " + pk + " 이 원본에 없습니다."); ok = false; continue; }
            String where = srcMap.forward(it.where());
            long n;
            try (Statement st = s.createStatement()) {
                st.setEscapeProcessing(false);
                try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + Applier.q(src) + "." + Applier.q(t) + " WHERE " + where)) { rs.next(); n = rs.getLong(1); }
            } catch (SQLException e) {
                report.error(null, t + ": 추출 조건을 실행하지 못했습니다: " + e.getMessage()); ok = false; continue;
            }
            if (n > maxRows) { report.error(null, t + ": 원본 " + n + "건 — 한 표 " + maxRows + "건까지입니다(조건을 좁히거나 DB_LOAD_MAX_ROWS)."); ok = false; continue; }
            if (n == 0) report.warn(null, t + ": 조건에 맞는 원본 행이 없습니다.");
            report.info(null, t + ": 원본 " + n + "건 (WHERE " + it.where() + ")");
            total += n;
            plans.add(new Plan(t, cols, pk, where));
        }
        if (!ok) { report.error(null, "검사에서 문제가 있어 아무것도 넣지 않았습니다."); return false; }
        if (!x.sameServer()) report.info(null, "원본·공용이 다른 서버라 db 도구가 읽어 넣습니다.");

        boolean auto = d.getAutoCommit();
        List<String> triggersOff = new ArrayList<>();
        try {
            for (Plan p : plans) { exec("ALTER TABLE " + Applier.q(dst) + "." + Applier.q(p.table()) + " DISABLE ALL TRIGGERS"); triggersOff.add(p.table()); }
            d.setAutoCommit(false);
            for (Plan p : plans) {
                try {
                    long rows = merge(src, dst, p.table(), p.cols(), p.pk(), p.where());
                    report.ok(null, p.table() + ": " + rows + "건 넣거나 고침");
                } catch (SQLException e) {
                    ok = false;
                    report.error(null, p.table() + " 적재 실패: " + e.getMessage()
                            + (e.getMessage() != null && e.getMessage().contains("ORA-02291") ? " (부모 표 행이 공용에 없습니다 — 부모 표 줄을 먼저 넣으세요)" : ""));
                    break;
                }
            }
            if (ok) d.commit(); else { d.rollback(); report.error(null, "모두 되돌렸습니다(공용 데이터는 요청 전 그대로)."); }
        } finally {
            d.setAutoCommit(auto);
            for (String t : triggersOff) {
                try { exec("ALTER TABLE " + Applier.q(dst) + "." + Applier.q(t) + " ENABLE ALL TRIGGERS"); }
                catch (SQLException e) { ok = false; report.error(null, t + " 트리거를 다시 켜지 못했습니다: " + e.getMessage()); }
            }
        }
        if (!ok) return false;
        report.ok(null, "표 " + plans.size() + "개, 원본 " + total + "건을 공용에 맞췄습니다.");
        Map<String, Long> from = new TreeMap<>();
        sequences(s, src).forEach((k, v) -> from.put(k, v[1]));
        return syncSequences(from, dst);
    }

    private long merge(String src, String dst, String table, List<String> cols, List<String> pk, String where) throws SQLException {
        String from = " FROM " + Applier.q(src) + "." + Applier.q(table) + " WHERE " + where;
        String list = String.join(", ", cols.stream().map(Applier::q).toList());
        if (x.sameServer()) {
            try (Statement st = d.createStatement()) {
                st.setEscapeProcessing(false);
                return st.executeUpdate(mergeSql(dst, table, cols, pk, "SELECT " + list + from));
            }
        }
        String using = "SELECT " + String.join(", ", cols.stream().map(c -> "? AS " + Applier.q(c)).toList()) + " FROM DUAL";
        long rows = 0;
        try (Statement q = s.createStatement()) {
            q.setEscapeProcessing(false);
            q.setFetchSize(500);
            try (ResultSet rs = q.executeQuery("SELECT " + list + from);
                 PreparedStatement ps = d.prepareStatement(mergeSql(dst, table, cols, pk, using))) {
                java.sql.ResultSetMetaData md = rs.getMetaData();
                int[] types = new int[cols.size()];
                for (int i = 0; i < types.length; i++) types[i] = md.getColumnType(i + 1);
                int pending = 0;
                while (rs.next()) {
                    for (int i = 1; i <= types.length; i++) Transfer.bind(rs, ps, i, types[i - 1]);
                    ps.addBatch();
                    rows++;
                    if (++pending >= 500) { ps.executeBatch(); pending = 0; }
                }
                if (pending > 0) ps.executeBatch();
            }
        }
        return rows;
    }

    /** MERGE 문: using 은 열 이름이 cols 와 같은 SELECT. 기본 키 말고 열이 없으면 없는 행만 넣는다. */
    static String mergeSql(String dst, String table, List<String> cols, List<String> pk, String using) {
        StringBuilder b = new StringBuilder("MERGE INTO ").append(Applier.q(dst)).append('.').append(Applier.q(table)).append(" D USING (")
                .append(using).append(") S ON (");
        b.append(String.join(" AND ", pk.stream().map(c -> "D." + Applier.q(c) + " = S." + Applier.q(c)).toList())).append(')');
        List<String> rest = cols.stream().filter(c -> !pk.contains(c)).toList();
        if (!rest.isEmpty()) {
            b.append(" WHEN MATCHED THEN UPDATE SET ").append(String.join(", ", rest.stream().map(c -> "D." + Applier.q(c) + " = S." + Applier.q(c)).toList()));
        }
        b.append(" WHEN NOT MATCHED THEN INSERT (").append(String.join(", ", cols.stream().map(c -> "D." + Applier.q(c)).toList()))
                .append(") VALUES (").append(String.join(", ", cols.stream().map(c -> "S." + Applier.q(c)).toList())).append(')');
        return b.toString();
    }

    private static List<String> primaryKey(Connection c, String owner, String table) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT cc.COLUMN_NAME FROM ALL_CONSTRAINTS k JOIN ALL_CONS_COLUMNS cc ON cc.OWNER = k.OWNER AND cc.CONSTRAINT_NAME = k.CONSTRAINT_NAME"
                        + " WHERE k.OWNER = ? AND k.TABLE_NAME = ? AND k.CONSTRAINT_TYPE = 'P' ORDER BY cc.POSITION")) {
            ps.setString(1, owner);
            ps.setString(2, table);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.add(rs.getString(1)); }
        }
        return out;
    }

    /**
     * 재적재 뒤 시퀀스 맞추기(결정 R5): 같은 이름의 원본 시퀀스보다 뒤처진 공용 시퀀스를 원본 값 이상으로 올린다.
     * 데이터를 원본에서 가져왔으므로 원본 시퀀스 값이 그 데이터의 키와 맞다. 내리지는 않는다(올리기만).
     * RESTART 문법이 없는 판에서도 되도록 "증가폭을 잠시 차이만큼 → NEXTVAL 한 번 → 증가폭 되돌림" 으로 한다.
     */
    boolean syncSequences(Map<String, Long> a, String dst) throws SQLException {
        Map<String, long[]> b = sequences(d, dst);
        int n = 0;
        boolean ok = true;
        for (Map.Entry<String, long[]> e : b.entrySet()) {
            Long from = a.get(e.getKey());
            long inc = e.getValue()[0], now = e.getValue()[1];
            if (from == null || inc <= 0) continue; // 원본에 없거나 내려가는 시퀀스는 건드리지 않음
            long gap = bumpBy(now, from, inc);
            if (gap <= 0) continue;
            String seq = Applier.q(dst) + "." + Applier.q(e.getKey());
            try {
                exec("ALTER SEQUENCE " + seq + " INCREMENT BY " + gap);
                try (Statement st = d.createStatement(); ResultSet rs = st.executeQuery("SELECT " + seq + ".NEXTVAL FROM DUAL")) { rs.next(); }
                n++;
            } catch (SQLException ex) {
                ok = false;
                report.error(null, "시퀀스 " + e.getKey() + " 를 올리지 못했습니다: " + ex.getMessage());
            } finally {
                try { exec("ALTER SEQUENCE " + seq + " INCREMENT BY " + inc); }
                catch (SQLException ex) { ok = false; report.error(null, "시퀀스 " + e.getKey() + " 증가폭을 " + inc + " 로 되돌리지 못했습니다. 직접 확인하세요: " + ex.getMessage()); }
            }
        }
        report.ok(null, "시퀀스 " + n + "개를 원본 값 이상으로 올렸습니다(나머지는 이미 같거나 큼).");
        return ok;
    }

    /** 공용 시퀀스(다음 값 now)를 원본 다음 값(target) 이상으로 만들 한 번의 증가폭. 필요 없으면 0. 증가폭의 배수로 맞춘다. */
    static long bumpBy(long now, long target, long inc) {
        if (now >= target) return 0;
        long gap = target - now;
        return ((gap + inc - 1) / inc) * inc;
    }

    /** 이름 → {증가폭, 다음 값(LAST_NUMBER: 캐시를 포함한 상한이라 실제 쓴 값 이상)}. */
    static Map<String, long[]> sequences(Connection c, String owner) throws SQLException {
        Map<String, long[]> out = new TreeMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT SEQUENCE_NAME, INCREMENT_BY, LAST_NUMBER FROM ALL_SEQUENCES WHERE SEQUENCE_OWNER = ?")) {
            ps.setString(1, owner);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) if (Personal.validName(rs.getString(1))) out.put(rs.getString(1), new long[]{rs.getLong(2), rs.getLong(3)});
            }
        }
        return out;
    }

    // ------------------------------------------------------------

    private static Map<String, Map<String, Col>> columns(Connection c, String owner) throws SQLException {
        Map<String, Map<String, Col>> out = new TreeMap<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT c.TABLE_NAME, c.COLUMN_NAME, c.DATA_TYPE, c.DATA_LENGTH, c.DATA_PRECISION, c.DATA_SCALE, c.NULLABLE"
                        + " FROM ALL_TAB_COLUMNS c JOIN ALL_TABLES t ON t.OWNER = c.OWNER AND t.TABLE_NAME = c.TABLE_NAME"
                        + " WHERE c.OWNER = ? ORDER BY c.TABLE_NAME, c.COLUMN_ID")) {
            ps.setString(1, owner);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String t = rs.getString(1);
                    if (!Personal.validName(t)) continue;
                    Integer prec = (Integer) rs.getObject(5, Integer.class);
                    Integer scale = (Integer) rs.getObject(6, Integer.class);
                    out.computeIfAbsent(t, k -> new LinkedHashMap<>())
                            .put(rs.getString(2), new Col(typeOf(rs.getString(3), rs.getInt(4), prec, scale), "Y".equals(rs.getString(7))));
                }
            }
        }
        return out;
    }

    private static Map<String, Set<String>> codeObjects(Connection c, String owner) throws SQLException {
        Map<String, Set<String>> out = new TreeMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT OBJECT_NAME, OBJECT_TYPE FROM ALL_OBJECTS WHERE OWNER = ?")) {
            ps.setString(1, owner);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (CODE_TYPES.contains(rs.getString(2)) && Personal.validName(rs.getString(1))) {
                        out.computeIfAbsent(rs.getString(1), k -> new TreeSet<>()).add(rs.getString(2));
                    }
                }
            }
        }
        return out;
    }

    private List<String[]> foreignKeys(String owner, List<String> tables) throws SQLException {
        List<String[]> out = new ArrayList<>();
        try (PreparedStatement ps = d.prepareStatement(
                "SELECT TABLE_NAME, CONSTRAINT_NAME FROM ALL_CONSTRAINTS WHERE OWNER = ? AND CONSTRAINT_TYPE = 'R' AND STATUS = 'ENABLED'")) {
            ps.setString(1, owner);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    // 재적재 표를 가리키거나 재적재 표에 있는 외래키 모두 꺼야 하지만, 단순하게 대상 스키마의 켜진 외래키를 모두 끈다
                    if (Personal.validName(rs.getString(2))) out.add(new String[]{rs.getString(1), rs.getString(2)});
                }
            }
        }
        return out;
    }

    private void exec(String sql) throws SQLException {
        Transfer.exec(d, sql);
    }
}
