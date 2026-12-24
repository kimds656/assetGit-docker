package com.assetcms.dbtools;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 적용기(구현방안 5장 방법 A): JDBC 로 문장을 실행하고, 컴파일 오류는 ALL_ERRORS·STATUS 로 따로 판정한다.
 * 파일 하나 단위로 성공·실패를 정한다.
 */
public final class Applier {
    private static final Pattern IDENT = Pattern.compile("^[A-Z][A-Z0-9_$#]{0,127}$");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([A-Z][A-Z0-9_]{0,63})}");

    public record Outcome(boolean ok, String message, long elapsedMs) {}

    private final Connection c;
    private final Catalog catalog;
    private final SchemaMap schemas;

    public Applier(Connection c, SchemaMap schemas) {
        this.c = c;
        this.catalog = new Catalog(c);
        this.schemas = schemas;
    }

    public Catalog catalog() { return catalog; }

    /** 오브젝트 파일 하나: 대상 스키마로 바꿔 실행하고 컴파일 오류를 본다. */
    public Outcome applyObject(DbFile f, String text) {
        long t0 = System.currentTimeMillis();
        String owner = targetOf(f);
        try {
            setSchema(owner);
            List<String> stmts = SqlScript.split(schemas.forward(text));
            if (stmts.isEmpty()) return new Outcome(false, "빈 파일입니다.", 0);
            for (String s : stmts) exec(s);
            List<String> errs = catalog.errors(owner, f.objectType(), f.name());
            String st = catalog.status(owner, f.objectType(), f.name());
            if (st == null) return new Outcome(false, "실행했지만 " + owner + "." + f.name() + " (" + f.objectType() + ") 이 없습니다. 파일 이름과 내용의 이름이 같은지 보세요.", ms(t0));
            if (!errs.isEmpty()) return new Outcome(false, "컴파일 오류: " + String.join(" / ", errs.subList(0, Math.min(5, errs.size()))), ms(t0));
            if (!"VALID".equals(st)) return new Outcome(false, "상태 " + st, ms(t0));
            return new Outcome(true, "", ms(t0));
        } catch (SQLException e) {
            return new Outcome(false, msg(e), ms(t0));
        }
    }

    /** 오브젝트 지우기(시험 정리·복원 때 새로 만든 오브젝트를 없앤다). */
    public Outcome dropObject(DbFile f) {
        long t0 = System.currentTimeMillis();
        String owner = targetOf(f);
        String type = f.objectType();
        try {
            if (!catalog.exists(owner, type, f.name())) return new Outcome(true, "이미 없음", 0);
            exec("DROP " + type + " " + q(owner) + "." + q(f.name()));
            return new Outcome(true, "", ms(t0));
        } catch (SQLException e) {
            return new Outcome(false, msg(e), ms(t0));
        }
    }

    /**
     * 변경·관리 스크립트: 기본 스키마에서 문장을 차례로 실행한다. 중간에 실패하면 거기서 멈춘다
     * (표 변경은 되돌릴 수 없으므로 호출하는 쪽이 U 스크립트로 정리한다).
     *
     * @param placeholders 관리 스크립트의 ${이름} 값(비밀번호 등). 없으면 null. 값은 기록·출력하지 않는다.
     */
    public Outcome applyScript(String text, Function<String, String> placeholders) {
        long t0 = System.currentTimeMillis();
        List<String> secrets = new java.util.ArrayList<>();
        try {
            setSchema(schemas.target(schemas.primarySource()));
            String body = schemas.forward(text);
            if (placeholders != null) body = fill(body, k -> { String v = placeholders.apply(k); if (v != null && !v.isEmpty()) secrets.add(v); return v; });
            List<String> stmts = SqlScript.split(body);
            int n = 0;
            for (String s : stmts) {
                exec(s);
                n++;
                Outcome bad = checkCreatedPlsql(s);
                if (bad != null) return new Outcome(false, "문장 " + n + ": " + bad.message(), ms(t0));
            }
            return new Outcome(true, stmts.size() + "문장", ms(t0));
        } catch (SQLException e) {
            String m = msg(e);
            for (String v : secrets) m = m.replace(v, "****"); // 자리표시자 값(비밀번호)은 오류에도 남기지 않는다
            return new Outcome(false, m, ms(t0));
        }
    }

    /**
     * 스모크 시험 한 개: 기본 스키마에서 한 트랜잭션으로 실행하고 끝나면 무조건 되돌린다(ROLLBACK).
     * 실패는 예외(RAISE_APPLICATION_ERROR 등)로 알린다. 시험 안에서 COMMIT·DDL 은 쓰지 않는다(SqlLint.test).
     */
    public Outcome runTest(String text) {
        long t0 = System.currentTimeMillis();
        try {
            c.setAutoCommit(false);
            setSchema(schemas.target(schemas.primarySource()));
            List<String> stmts = SqlScript.split(schemas.forward(text));
            if (stmts.isEmpty()) return new Outcome(false, "빈 시험 파일입니다.", 0);
            int n = 0;
            for (String s : stmts) {
                n++;
                try { exec(s); } catch (SQLException e) { return new Outcome(false, "문장 " + n + ": " + msg(e), ms(t0)); }
            }
            return new Outcome(true, stmts.size() + "문장", ms(t0));
        } catch (SQLException e) {
            return new Outcome(false, msg(e), ms(t0));
        } finally {
            try { c.rollback(); } catch (SQLException ignored) { }
            try { c.setAutoCommit(true); } catch (SQLException ignored) { }
        }
    }

    /** 대상 스키마들의 INVALID 를 없어질 때까지 다시 컴파일(최대 rounds 바퀴). 남은 INVALID 를 돌려준다. */
    public Set<Catalog.ObjRef> recompile(Collection<String> owners, int rounds) throws SQLException {
        Set<Catalog.ObjRef> inv = catalog.invalid(owners);
        for (int r = 0; r < rounds && !inv.isEmpty(); r++) {
            for (Catalog.ObjRef o : inv) {
                String sql = switch (o.type()) {
                    case "PACKAGE BODY" -> "ALTER PACKAGE " + q(o.owner()) + "." + q(o.name()) + " COMPILE BODY";
                    case "TYPE BODY" -> "ALTER TYPE " + q(o.owner()) + "." + q(o.name()) + " COMPILE BODY";
                    case "PROCEDURE", "FUNCTION", "PACKAGE", "TRIGGER", "VIEW", "TYPE", "SYNONYM" ->
                            "ALTER " + o.type() + " " + q(o.owner()) + "." + q(o.name()) + " COMPILE";
                    default -> null;
                };
                if (sql == null) continue;
                try { exec(sql); } catch (SQLException ignored) { /* 오류는 다음 INVALID 조회로 드러난다 */ }
            }
            Set<Catalog.ObjRef> next = catalog.invalid(owners);
            if (next.equals(inv)) break;
            inv = next;
        }
        return inv;
    }

    /** DB 에 있는 원문을 파일 기준 이름으로 되돌려 정규화. 원문을 못 읽는 종류면 null. */
    public String dbSource(DbFile f) throws SQLException {
        String src = catalog.source(targetOf(f), f.objectType(), f.name());
        return src == null ? null : Source.normalize(schemas.reverse(src));
    }

    public boolean dbExists(DbFile f) throws SQLException {
        return catalog.exists(targetOf(f), f.objectType(), f.name());
    }

    /** 변경 스크립트가 들어가는 기본 스키마(스키마 대응의 첫 항목). */
    public String primaryTarget() {
        return schemas.target(schemas.primarySource());
    }

    public String targetOf(DbFile f) {
        String t = schemas.target(f.schema());
        if (t == null) throw new ToolException(f.path() + ": 스키마 " + f.schema() + " 의 대상이 스키마 대응(SCHEMA_MAP)에 없습니다.");
        return t;
    }

    // ------------------------------------------------------------

    /** CREATE PROCEDURE 같은 PL/SQL 을 스크립트 안에서 만들었으면 컴파일 오류를 본다. */
    private Outcome checkCreatedPlsql(String stmt) throws SQLException {
        Matcher m = Pattern.compile("^CREATE\\s+(?:OR\\s+REPLACE\\s+)?(?:(?:NON)?EDITIONABLE\\s+)?(PACKAGE\\s+BODY|TYPE\\s+BODY|PROCEDURE|FUNCTION|PACKAGE|TRIGGER|TYPE)\\s+(?:\"?([A-Za-z][A-Za-z0-9_$#]*)\"?\\.)?\"?([A-Za-z][A-Za-z0-9_$#]*)\"?",
                Pattern.CASE_INSENSITIVE).matcher(stmt);
        if (!m.find()) return null;
        String type = m.group(1).toUpperCase().replaceAll("\\s+", " ");
        String owner = m.group(2) != null ? m.group(2).toUpperCase() : schemas.target(schemas.primarySource());
        String name = m.group(3).toUpperCase();
        List<String> errs = catalog.errors(owner, type, name);
        return errs.isEmpty() ? null : new Outcome(false, owner + "." + name + " 컴파일 오류: " + String.join(" / ", errs.subList(0, Math.min(5, errs.size()))), 0);
    }

    private void setSchema(String owner) throws SQLException {
        exec("ALTER SESSION SET CURRENT_SCHEMA = " + q(owner));
    }

    private void exec(String sql) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.setEscapeProcessing(false); // 본문 안의 { } ? 를 드라이버가 해석하지 않게
            st.execute(sql);
        }
    }

    static String fill(String body, Function<String, String> values) {
        Matcher m = PLACEHOLDER.matcher(body);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String v = values.apply(m.group(1));
            if (v == null) throw new ToolException("관리 스크립트의 ${" + m.group(1) + "} 값이 없습니다(환경변수).");
            m.appendReplacement(sb, Matcher.quoteReplacement(v));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    static String q(String ident) {
        String u = ident.toUpperCase();
        if (!IDENT.matcher(u).matches()) throw new ToolException("이름이 올바르지 않습니다: " + ident);
        return "\"" + u + "\"";
    }

    private static String msg(SQLException e) {
        String m = e.getMessage() == null ? e.toString() : e.getMessage().strip();
        return m.length() > 500 ? m.substring(0, 500) : m;
    }

    private static long ms(long t0) {
        return System.currentTimeMillis() - t0;
    }
}
