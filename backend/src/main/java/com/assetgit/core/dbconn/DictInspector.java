package com.assetgit.core.dbconn;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 딕셔너리 점검(읽기 전용): db 도구가 쓰는 딕셔너리 뷰·열이 대상 DB 에 있는지, DDL 추출이 되는지, 스키마의 오브젝트 수.
 * 연결은 읽기 전용으로 열고 고정된 SELECT 만 실행한다. 행 내용은 개수·열 이름·DDL 첫 줄만 돌려준다.
 * Oracle 계열(Tibero·Oracle) 만 상세 점검. 그 밖의 DB 는 제품·버전만(DB 종류별 구현 준비 중).
 */
final class DictInspector {
    static final Pattern OWNER = Pattern.compile("^[A-Za-z][A-Za-z0-9_$#]{0,29}$");

    /** 뷰 → db 도구가 쓰는 열. "A|B" 는 둘 중 하나만 있으면 됨. */
    static final Map<String, List<String>> NEEDED = new LinkedHashMap<>();
    static {
        NEEDED.put("ALL_OBJECTS", List.of("OWNER", "OBJECT_NAME", "OBJECT_TYPE", "STATUS", "LAST_DDL_TIME"));
        NEEDED.put("ALL_SOURCE", List.of("OWNER", "NAME", "TYPE", "LINE", "TEXT"));
        NEEDED.put("ALL_ERRORS", List.of("OWNER", "NAME", "TYPE", "LINE", "POSITION", "TEXT", "SEQUENCE"));
        NEEDED.put("ALL_TABLES", List.of("OWNER", "TABLE_NAME", "TEMPORARY"));
        NEEDED.put("ALL_INDEXES", List.of("OWNER", "INDEX_NAME", "TABLE_NAME", "INDEX_TYPE"));
        NEEDED.put("ALL_VIEWS", List.of("OWNER", "VIEW_NAME"));
        NEEDED.put("ALL_TAB_COLUMNS", List.of("OWNER", "TABLE_NAME", "COLUMN_NAME", "DATA_TYPE", "DATA_LENGTH", "DATA_PRECISION", "DATA_SCALE", "NULLABLE", "COLUMN_ID"));
        NEEDED.put("ALL_CONSTRAINTS", List.of("OWNER", "TABLE_NAME", "CONSTRAINT_NAME", "CONSTRAINT_TYPE", "STATUS"));
        NEEDED.put("ALL_SEQUENCES", List.of("SEQUENCE_OWNER", "SEQUENCE_NAME", "INCREMENT_BY", "LAST_NUMBER"));
        NEEDED.put("ALL_SYNONYMS", List.of("OWNER", "SYNONYM_NAME", "TABLE_OWNER|ORG_OBJECT_OWNER|OBJECT_OWNER|REF_OWNER"));
        NEEDED.put("ALL_DEPENDENCIES", List.of("OWNER", "NAME", "TYPE", "REFERENCED_OWNER", "REFERENCED_NAME"));
        NEEDED.put("ALL_USERS", List.of("USERNAME"));
        NEEDED.put("USER_TAB_PRIVS_MADE", List.of("GRANTEE", "TABLE_NAME", "PRIVILEGE"));
    }
    static final List<String> DDL_TYPES = List.of("TABLE", "INDEX", "SEQUENCE", "VIEW", "SYNONYM");

    record View(String view, boolean ok, List<String> missing, List<String> columns, String error) {}
    record Ddl(String type, boolean ok, String head) {}
    record Report(String product, String version, String user, boolean oracleFamily, List<View> views,
                  Map<String, Integer> objects, List<Ddl> ddl, String note) {}

    private DictInspector() {}

    static Report inspect(Connection c, String owner) throws SQLException {
        c.setReadOnly(true);
        DatabaseMetaData m = c.getMetaData();
        String product = m.getDatabaseProductName();
        String p = product == null ? "" : product.toLowerCase(Locale.ROOT);
        boolean oracle = p.contains("tibero") || p.contains("oracle");
        if (!oracle) {
            return new Report(product, m.getDatabaseProductVersion(), m.getUserName(), false, List.of(), Map.of(), List.of(),
                    "Not an Oracle-compatible database. db tool support for this DB type is not ready yet.");
        }
        List<View> views = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : NEEDED.entrySet()) views.add(view(c, e.getKey(), e.getValue()));
        Map<String, Integer> objects = new LinkedHashMap<>();
        List<Ddl> ddl = new ArrayList<>();
        if (owner != null) {
            try (PreparedStatement ps = c.prepareStatement("SELECT OBJECT_TYPE, COUNT(*) FROM ALL_OBJECTS WHERE OWNER = ? GROUP BY OBJECT_TYPE ORDER BY 1")) {
                ps.setString(1, owner);
                try (ResultSet rs = ps.executeQuery()) { while (rs.next()) objects.put(rs.getString(1), rs.getInt(2)); }
            }
            for (String t : DDL_TYPES) ddl.add(ddl(c, t, owner));
        }
        return new Report(product, m.getDatabaseProductVersion(), m.getUserName(), true, views, objects, ddl,
                owner == null ? "Specify a schema to also check object counts and DDL extraction." : null);
    }

    static View view(Connection c, String view, List<String> needed) {
        Set<String> cols = new TreeSet<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT * FROM " + view + " WHERE 1 = 0")) {
            ResultSetMetaData md = rs.getMetaData();
            for (int i = 1; i <= md.getColumnCount(); i++) cols.add(md.getColumnLabel(i).toUpperCase(Locale.ROOT));
        } catch (SQLException e) {
            return new View(view, false, needed, List.of(), e.getMessage());
        }
        List<String> missing = missing(cols, needed);
        return new View(view, missing.isEmpty(), missing, List.copyOf(cols), null);
    }

    static List<String> missing(Set<String> cols, List<String> needed) {
        List<String> out = new ArrayList<>();
        for (String n : needed) {
            boolean any = false;
            for (String alt : n.split("\\|")) if (cols.contains(alt)) { any = true; break; }
            if (!any) out.add(n);
        }
        return out;
    }

    private static Ddl ddl(Connection c, String type, String owner) {
        String sql = switch (type) {
            case "TABLE" -> "SELECT TABLE_NAME FROM ALL_TABLES WHERE OWNER = ? AND ROWNUM = 1";
            case "INDEX" -> "SELECT INDEX_NAME FROM ALL_INDEXES WHERE OWNER = ? AND INDEX_TYPE = 'NORMAL' AND ROWNUM = 1";
            case "SEQUENCE" -> "SELECT SEQUENCE_NAME FROM ALL_SEQUENCES WHERE SEQUENCE_OWNER = ? AND ROWNUM = 1";
            case "SYNONYM" -> "SELECT OBJECT_NAME FROM ALL_OBJECTS WHERE OWNER = ? AND OBJECT_TYPE = 'SYNONYM' AND ROWNUM = 1";
            default -> "SELECT VIEW_NAME FROM ALL_VIEWS WHERE OWNER = ? AND ROWNUM = 1";
        };
        try {
            String name;
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, owner);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return new Ddl(type, false, "No objects of this type.");
                    name = rs.getString(1);
                }
            }
            // 별칭을 쓰지 않는다(Tibero 에서 DDL 은 예약어)
            try (PreparedStatement ps = c.prepareStatement("SELECT DBMS_METADATA.GET_DDL(?, ?, ?) FROM DUAL")) {
                ps.setString(1, type);
                ps.setString(2, name);
                ps.setString(3, owner);
                try (ResultSet rs = ps.executeQuery()) {
                    String text = rs.next() ? rs.getString(1) : null;
                    if (text == null) return new Ddl(type, false, "Empty result");
                    String head = text.strip().lines().findFirst().orElse("");
                    return new Ddl(type, true, head.length() > 160 ? head.substring(0, 160) + "…" : head);
                }
            }
        } catch (SQLException e) {
            return new Ddl(type, false, e.getMessage());
        }
    }
}
