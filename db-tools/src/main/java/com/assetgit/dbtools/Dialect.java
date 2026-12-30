package com.assetgit.dbtools;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

/**
 * DB 종류별 차이. 접속한 DB 의 제품 이름으로 고른다(대상 시스템마다 DB 종류가 다를 수 있다).
 * <ul>
 *   <li>{@link #ORACLE} Oracle 계열(Tibero·Oracle): 모든 기능.</li>
 *   <li>{@link #POSTGRESQL}: 변경·관리·기준 데이터 스크립트, 오브젝트 파일 적용, 스모크 시험, 이력.
 *       원문 대조·개인 덧씌움·재적재·공용 운영은 준비 중({@link #require}). [확인 필요: 실제 PostgreSQL 시험]</li>
 * </ul>
 * 이름 규칙: 저장소·스키마 대응은 대문자로 쓰고, PostgreSQL 에서는 소문자로 바꿔 쓴다(따옴표 없는 이름의 기본).
 */
public enum Dialect {
    ORACLE("Oracle 계열") {
        @Override public String fold(String name) { return name.toUpperCase(Locale.ROOT); }
        @Override public String setSchema(String owner) { return "ALTER SESSION SET CURRENT_SCHEMA = " + ident(owner); }
        @Override public String firstRow(String sql) { return "SELECT * FROM (" + sql + ") WHERE ROWNUM = 1"; }
        @Override public String tableExists() { return "SELECT COUNT(*) FROM ALL_TABLES WHERE OWNER = ? AND TABLE_NAME = ?"; }
        @Override public String historyColumns() {
            return " VERSION VARCHAR2(20), KIND CHAR(1) NOT NULL, FILE_NAME VARCHAR2(400) NOT NULL, CHECKSUM VARCHAR2(64) NOT NULL,"
                    + " TARGET_SCHEMA VARCHAR2(128) NOT NULL, APPLIED_BY VARCHAR2(100) NOT NULL, BRANCH VARCHAR2(200), COMMIT_SHA VARCHAR2(64),"
                    + " TOOL_CMD VARCHAR2(20) NOT NULL, RESULT VARCHAR2(10) NOT NULL, ELAPSED_MS NUMBER(10), MESSAGE VARCHAR2(1000),"
                    + " APPLIED_AT TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL";
        }
        @Override public String sessionSchema() { return null; } // 접속 계정 = 스키마
        @Override public String source() { return "SELECT TEXT FROM ALL_SOURCE WHERE OWNER = ? AND NAME = ? AND TYPE = ? ORDER BY LINE"; }
        @Override public String exists() { return "SELECT COUNT(*) FROM ALL_OBJECTS WHERE OWNER = ? AND OBJECT_NAME = ? AND OBJECT_TYPE = ?"; }
        @Override public String status() { return "SELECT STATUS FROM ALL_OBJECTS WHERE OWNER = ? AND OBJECT_NAME = ? AND OBJECT_TYPE = ?"; }
        @Override public String errors() { return "SELECT LINE, POSITION, TEXT FROM ALL_ERRORS WHERE OWNER = ? AND NAME = ? AND TYPE = ? ORDER BY SEQUENCE"; }
        @Override public String invalid() { return "SELECT OBJECT_TYPE, OBJECT_NAME FROM ALL_OBJECTS WHERE OWNER = ? AND STATUS = 'INVALID'"; }
        @Override public String objects() { return "SELECT OBJECT_NAME, OBJECT_TYPE FROM ALL_OBJECTS WHERE OWNER = ?"; }
        @Override public String recompile(String type, String owner, String name) {
            String on = ident(owner) + "." + ident(name);
            return switch (type) {
                case "PACKAGE BODY" -> "ALTER PACKAGE " + on + " COMPILE BODY";
                case "TYPE BODY" -> "ALTER TYPE " + on + " COMPILE BODY";
                case "PROCEDURE", "FUNCTION", "PACKAGE", "TRIGGER", "VIEW", "TYPE", "SYNONYM" -> "ALTER " + type + " " + on + " COMPILE";
                default -> null;
            };
        }
        @Override public boolean supports(Feature f) { return true; }
    },

    POSTGRESQL("PostgreSQL") {
        /** 오브젝트 목록(owner, name, type, status). 함수·프로시저는 만들 때 검사되므로 늘 VALID. */
        private static final String OBJECTS = "(SELECT n.nspname AS owner, p.proname AS name,"
                + " CASE p.prokind WHEN 'p' THEN 'PROCEDURE' ELSE 'FUNCTION' END AS type FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace"
                + " UNION ALL SELECT schemaname, viewname, 'VIEW' FROM pg_views"
                + " UNION ALL SELECT schemaname, tablename, 'TABLE' FROM pg_tables"
                + " UNION ALL SELECT schemaname, sequencename, 'SEQUENCE' FROM pg_sequences) o";

        @Override public String fold(String name) { return name.toLowerCase(Locale.ROOT); }
        @Override public String setSchema(String owner) { return "SET search_path TO " + ident(owner); }
        @Override public String firstRow(String sql) { return sql + " LIMIT 1"; }
        @Override public String tableExists() { return "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = ? AND table_name = ?"; }
        @Override public String historyColumns() {
            return " version VARCHAR(20), kind CHAR(1) NOT NULL, file_name VARCHAR(400) NOT NULL, checksum VARCHAR(64) NOT NULL,"
                    + " target_schema VARCHAR(128) NOT NULL, applied_by VARCHAR(100) NOT NULL, branch VARCHAR(200), commit_sha VARCHAR(64),"
                    + " tool_cmd VARCHAR(20) NOT NULL, result VARCHAR(10) NOT NULL, elapsed_ms NUMERIC(10), message VARCHAR(1000),"
                    + " applied_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL";
        }
        @Override public String sessionSchema() { return "SELECT current_schema()"; }
        /** 원문 대조는 준비 중: pg_get_functiondef 는 머리를 다시 써 저장소 원문과 모양이 달라진다. */
        @Override public String source() { return null; }
        @Override public String exists() { return "SELECT COUNT(*) FROM " + OBJECTS + " WHERE owner = ? AND name = ? AND type = ?"; }
        @Override public String status() { return "SELECT 'VALID' FROM " + OBJECTS + " WHERE owner = ? AND name = ? AND type = ?"; }
        @Override public String errors() { return null; } // 컴파일 오류는 CREATE 가 바로 예외로 낸다
        @Override public String invalid() { return null; }
        @Override public String objects() { return "SELECT name, type FROM " + OBJECTS + " WHERE owner = ?"; }
        @Override public String recompile(String type, String owner, String name) { return null; }
        @Override public boolean supports(Feature f) { return false; }
    };

    /** Oracle 계열에만 있는 기능. */
    public enum Feature {
        PERSONAL("개인 스키마(db-me·처음 복제)"),
        DRIFT("원문 대조(drift·verify·diff)"),
        WORK_OPS("공용 스키마 운영(비교·동기화·재적재)"),
        SNAPSHOT("운용 데이터 반출·적재");

        final String label;
        Feature(String label) { this.label = label; }
    }

    private static final Pattern IDENT = Pattern.compile("^[A-Za-z][A-Za-z0-9_$#]{0,127}$");
    private static final Map<Connection, Dialect> CACHE = new WeakHashMap<>();
    private static final Set<String> ORACLE_PRODUCTS = Set.of("tibero", "oracle");

    private final String label;

    Dialect(String label) { this.label = label; }

    public String label() { return label; }

    /** 사전·이름 비교에 쓰는 모양(대·소문자). */
    public abstract String fold(String name);
    public abstract String setSchema(String owner);
    /** 정렬된 조회의 첫 줄만. */
    public abstract String firstRow(String sql);
    /** (스키마, 표) → 개수. */
    public abstract String tableExists();
    public abstract String historyColumns();
    /** 이력 표를 둘 스키마를 묻는 SQL. null 이면 접속 계정 이름. */
    public abstract String sessionSchema();
    /** (owner, name, type) → 원문 줄. null 이면 원문을 읽지 않는다. */
    public abstract String source();
    public abstract String exists();
    public abstract String status();
    /** (owner, name, type) → LINE, POSITION, TEXT. null 이면 따로 보지 않는다. */
    public abstract String errors();
    /** (owner) → type, name. null 이면 INVALID 개념이 없다. */
    public abstract String invalid();
    /** (owner) → name, type. */
    public abstract String objects();
    public abstract String recompile(String type, String owner, String name);
    public abstract boolean supports(Feature f);

    /** 따옴표 붙인 이름(이 DB 의 대·소문자로). */
    public String ident(String name) {
        if (name == null || !IDENT.matcher(name).matches()) throw new ToolException("이름이 올바르지 않습니다: " + name);
        return "\"" + fold(name) + "\"";
    }

    /** 이 DB 에서 못 쓰는 기능이면 멈춘다. */
    public void require(Feature f) {
        if (!supports(f)) throw new ToolException(label + " 대상 DB 에서는 " + f.label + " 기능이 아직 준비 중입니다.");
    }

    public static Dialect of(Connection c) {
        synchronized (CACHE) {
            Dialect d = CACHE.get(c);
            if (d != null) return d;
        }
        String product;
        try {
            product = c.getMetaData().getDatabaseProductName();
        } catch (SQLException e) {
            throw new ToolException("DB 종류를 알 수 없습니다: " + e.getMessage());
        }
        Dialect d = forProduct(product);
        synchronized (CACHE) { CACHE.put(c, d); }
        return d;
    }

    static Dialect forProduct(String product) {
        String p = product == null ? "" : product.toLowerCase(Locale.ROOT);
        for (String o : ORACLE_PRODUCTS) if (p.contains(o)) return ORACLE;
        if (p.contains("postgres")) return POSTGRESQL;
        throw new ToolException("지원하지 않는 DB 종류입니다: " + product + " (Oracle 계열·PostgreSQL)");
    }
}
