package com.assetgit.dbtools;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 개인 덧씌움 스키마(ICAM_WORK 공용 + ICAM_&lt;아이디&gt; 개인, 연계 문서 2.5).
 * 개인 스키마에는 내가 고친 코드 오브젝트만 실제로 두고, 나머지 이름은 모두 공용 스키마를 가리키는 개인 동의어로 채운다.
 * 연결은 개인 스키마 계정(DB_ME)이다. 공용 오브젝트에는 역할이 아니라 계정에 직접 권한이 있어야 컴파일된다.
 */
public final class Overlay {
    /** 개인 스키마로 가는 폴더 종류. 트리거(공용 표에 붙음)·동의어는 공용으로 간다. */
    static final Set<String> CODE_TYPES = Set.of("procedure", "function", "package", "package_body", "view", "type", "type_body");

    /** 동의어로 채울 공용 오브젝트 종류. */
    static final Set<String> SHARED_TYPES = Set.of("TABLE", "VIEW", "SEQUENCE", "PROCEDURE", "FUNCTION", "PACKAGE", "TYPE", "SYNONYM");

    /** 개인 스키마에 있어도 덧씌움으로 보지 않는 것. */
    static final Set<String> IGNORE = Set.of("DB_CHANGE_HISTORY");

    public static boolean isCode(DbFile f) {
        return f.kind() == DbFile.Kind.OBJECT && CODE_TYPES.contains(f.type());
    }

    public record Sync(int created, int dropped) {}

    private final Connection c;
    private final Map<String, String> pairs; // 개인 스키마 → 공용 스키마(원문 스키마 이름별)

    /** me·shared 는 같은 원문 스키마(예: ICAM)를 각각 개인·공용으로 바꾸는 대응이다. */
    public Overlay(Connection c, SchemaMap me, SchemaMap shared) {
        Dialect.of(c).require(Dialect.Feature.OVERLAY);
        this.c = c;
        this.pairs = pairsOf(me, shared);
    }

    static Map<String, String> pairsOf(SchemaMap me, SchemaMap shared) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String src : me.sources()) {
            String mine = me.target(src);
            String common = shared.target(src);
            if (common == null) throw new ToolException("공용(DB_WORK) 스키마 대응에 " + src + " 가 없습니다.");
            if (mine.equals(common)) throw new ToolException("개인 스키마가 공용 스키마와 같습니다(" + mine + "). DB_ME_SCHEMA_MAP 을 <기준>=<기준>_{ID} 로 두세요(예: ICAM=ICAM_{ID}).");
            m.put(mine, common);
        }
        return m;
    }

    public Map<String, String> pairs() { return pairs; }

    /**
     * 공용 스키마의 이름마다 개인 동의어를 만든다(개인 스키마에 실제 오브젝트가 있는 이름은 건너뜀).
     * 공용에서 사라진 이름을 가리키던 동의어는 지운다.
     */
    /** 계정(=스키마)이 있는지. [확인 필요: Tibero ALL_USERS] */
    static boolean userExists(Connection c, String user) throws SQLException {
        Dialect.of(c).require(Dialect.Feature.OVERLAY);
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM ALL_USERS WHERE USERNAME = ?")) {
            ps.setString(1, user);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() && rs.getInt(1) > 0; }
        }
    }

    public Sync sync() throws SQLException {
        int created = 0, dropped = 0;
        for (Map.Entry<String, String> p : pairs.entrySet()) {
            String mine = p.getKey(), common = p.getValue();
            Set<String> sharedNames = names(common, SHARED_TYPES);
            Set<String> real = realObjects(mine).keySet();
            Map<String, String> syn = synonyms(mine);
            for (String n : sharedNames) {
                if (real.contains(n) || IGNORE.contains(n)) continue;
                if (common.equals(syn.get(n))) continue;
                exec("CREATE OR REPLACE SYNONYM " + Applier.q(mine) + "." + Applier.q(n) + " FOR " + Applier.q(common) + "." + Applier.q(n));
                created++;
            }
            for (Map.Entry<String, String> s : syn.entrySet()) {
                if (common.equals(s.getValue()) && !sharedNames.contains(s.getKey())) {
                    exec("DROP SYNONYM " + Applier.q(mine) + "." + Applier.q(s.getKey()));
                    dropped++;
                }
            }
        }
        return new Sync(created, dropped);
    }

    /** 오브젝트를 개인 스키마에 넣기 전: 같은 이름의 동의어를 지운다(이름이 겹치면 만들 수 없다). */
    public void prepare(String mine, String name) throws SQLException {
        if (synonyms(mine).containsKey(name)) exec("DROP SYNONYM " + Applier.q(mine) + "." + Applier.q(name));
    }

    /** 덧씌운 오브젝트: 이름 → 종류들(PACKAGE·PACKAGE BODY 처럼 여럿일 수 있음). */
    public Map<String, Set<String>> realObjects(String mine) throws SQLException {
        Map<String, Set<String>> out = new TreeMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT OBJECT_NAME, OBJECT_TYPE FROM ALL_OBJECTS WHERE OWNER = ? AND OBJECT_TYPE <> 'SYNONYM'")) {
            ps.setString(1, mine);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String n = rs.getString(1);
                    if (IGNORE.contains(n) || n.startsWith("BIN$") || n.startsWith("SYS_")) continue;
                    out.computeIfAbsent(n, k -> new TreeSet<>()).add(rs.getString(2));
                }
            }
        }
        return out;
    }

    /** 개인 스키마에서 이름 하나를 지우고(덧씌움 해제) 동의어로 되돌린다. */
    public void release(String mine, String name, Set<String> types) throws SQLException {
        String common = pairs.get(mine);
        for (String t : types) {
            if (t.endsWith(" BODY") && types.contains(t.replace(" BODY", ""))) continue; // 명세를 지우면 본문도 같이 지워진다
            if (t.equals("INDEX") || t.equals("LOB")) continue;
            exec("DROP " + t + " " + Applier.q(mine) + "." + Applier.q(name));
        }
        if (names(common, SHARED_TYPES).contains(name)) {
            exec("CREATE OR REPLACE SYNONYM " + Applier.q(mine) + "." + Applier.q(name) + " FOR " + Applier.q(common) + "." + Applier.q(name));
        }
    }

    /**
     * 부르는 쪽 안내: 공용 스키마에서 name 을 부르는 코드 오브젝트. 이것들을 거쳐 시험하면 공용(바뀌기 전) name 이 불린다.
     * 이미 개인 스키마에 덧씌운 것은 뺀다.
     */
    public List<String> callers(String mine, String name) throws SQLException {
        String common = pairs.get(mine);
        Set<String> mineReal = realObjects(mine).keySet();
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT DISTINCT NAME, TYPE FROM ALL_DEPENDENCIES WHERE OWNER = ? AND REFERENCED_OWNER = ? AND REFERENCED_NAME = ? AND NAME <> ?"
                        + " AND TYPE IN ('PROCEDURE','FUNCTION','PACKAGE','PACKAGE BODY','VIEW','TRIGGER','TYPE BODY') ORDER BY NAME")) {
            ps.setString(1, common);
            ps.setString(2, common);
            ps.setString(3, name);
            ps.setString(4, name);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String n = rs.getString(1);
                    if (!mineReal.contains(n)) out.add(n + " (" + rs.getString(2) + ")");
                }
            }
        }
        return out;
    }

    /** 공용 오브젝트 종류별로 개인 스키마 계정에 직접 줄 권한(역할로 주면 PL/SQL 컴파일에 쓰이지 않는다). */
    static final Map<String, List<String>> GRANTS = Map.of(
            "TABLE", List.of("SELECT", "INSERT", "UPDATE", "DELETE"),
            "VIEW", List.of("SELECT"),
            "SEQUENCE", List.of("SELECT"),
            "PROCEDURE", List.of("EXECUTE"), "FUNCTION", List.of("EXECUTE"), "PACKAGE", List.of("EXECUTE"), "TYPE", List.of("EXECUTE"));

    /**
     * 공용 스키마 계정(DB_WORK) 연결로: 공용 오브젝트 중 개인 스키마 계정에 아직 안 준 권한을 준다.
     * 개인 스키마 계정은 공용을 가리키는 동의어를 가진 계정으로 찾는다(처음 만들 때 권한은 스키마 만들기 요청 스크립트가 준다).
     * 표를 새로 만든 V 스크립트 뒤에 부른다. 준 권한 수.
     * [확인 필요: Tibero 의 USER_TAB_PRIVS_MADE. ALL_SYNONYMS 의 대상 스키마 열은 Dict 가 고른다]
     */
    static int grantMissing(Connection c, String common, java.util.function.Consumer<String> warn) throws SQLException {
        Set<String> grantees = personalSchemas(c, common);
        if (grantees.isEmpty()) return 0;
        Set<String> made = new java.util.HashSet<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT GRANTEE, TABLE_NAME, PRIVILEGE FROM USER_TAB_PRIVS_MADE")) {
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) made.add(rs.getString(1) + "|" + rs.getString(2) + "|" + rs.getString(3)); }
        }
        Map<String, String> objects = new TreeMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT OBJECT_NAME, OBJECT_TYPE FROM ALL_OBJECTS WHERE OWNER = ?")) {
            ps.setString(1, common);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) if (GRANTS.containsKey(rs.getString(2)) && validName(rs.getString(1))) objects.put(rs.getString(1), rs.getString(2));
            }
        }
        int n = 0;
        try (Statement st = c.createStatement()) {
            st.setEscapeProcessing(false);
            for (String g : grantees) {
                for (Map.Entry<String, String> o : objects.entrySet()) {
                    for (String priv : GRANTS.get(o.getValue())) {
                        if (made.contains(g + "|" + o.getKey() + "|" + priv)) continue;
                        try {
                            st.execute("GRANT " + priv + " ON " + Applier.q(common) + "." + Applier.q(o.getKey()) + " TO " + Applier.q(g));
                            n++;
                        } catch (SQLException e) {
                            warn.accept(g + " 에 " + common + "." + o.getKey() + " " + priv + " 권한을 주지 못했습니다: " + e.getMessage());
                        }
                    }
                }
            }
        }
        return n;
    }

    // ------------------------------------------------------------

    private Set<String> names(String owner, Set<String> types) throws SQLException {
        Set<String> out = new TreeSet<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT DISTINCT OBJECT_NAME, OBJECT_TYPE FROM ALL_OBJECTS WHERE OWNER = ?")) {
            ps.setString(1, owner);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String n = rs.getString(1);
                    if (types.contains(rs.getString(2)) && validName(n)) out.add(n);
                }
            }
        }
        return out;
    }

    /** 개인 스키마의 동의어: 이름 → 가리키는 스키마. */
    private Map<String, String> synonyms(String owner) throws SQLException {
        Map<String, String> out = new TreeMap<>();
        String to = Dict.column(c, "ALL_SYNONYMS", Dict.SYNONYM_TARGET_OWNER);
        try (PreparedStatement ps = c.prepareStatement("SELECT SYNONYM_NAME, " + to + " FROM ALL_SYNONYMS WHERE OWNER = ?")) {
            ps.setString(1, owner);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.put(rs.getString(1), rs.getString(2));
            }
        }
        return out;
    }

    /** 개인 스키마들: 공용 스키마를 가리키는 개인 동의어를 가진 스키마(PUBLIC·공용 자신 제외). */
    static Set<String> personalSchemas(Connection c, String common) throws SQLException {
        Dialect.of(c).require(Dialect.Feature.OVERLAY);
        Set<String> out = new TreeSet<>();
        String to = Dict.column(c, "ALL_SYNONYMS", Dict.SYNONYM_TARGET_OWNER);
        try (PreparedStatement ps = c.prepareStatement("SELECT DISTINCT OWNER FROM ALL_SYNONYMS WHERE " + to + " = ? AND OWNER <> 'PUBLIC' AND OWNER <> ?")) {
            ps.setString(1, common);
            ps.setString(2, common);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.add(rs.getString(1)); }
        }
        return out;
    }

    /** 주간 덧씌움 현황 판정: 공용과 같으면 CLEAN(정리 대상), days 일보다 오래 다르면 STALE, 아니면 OK(시험 중). */
    static String verdict(boolean sameAsShared, long ageDays, int days) {
        if (sameAsShared) return "CLEAN";
        return ageDays > days ? "STALE" : "OK";
    }

    /** 따옴표로 만든 소문자·특수 이름은 동의어로 옮기지 않는다(도구가 다루는 이름 규칙 밖). */
    static boolean validName(String n) {
        return n != null && n.matches("[A-Z][A-Z0-9_$#]{0,127}") && !n.startsWith("BIN$") && !IGNORE.contains(n);
    }

    private void exec(String sql) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.setEscapeProcessing(false);
            st.execute(sql);
        }
    }
}
