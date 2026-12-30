package com.assetgit.dbtools;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Set;

/**
 * 개인 스키마(구축설계서 2026-12-30, 전체 구조 복제 + 데이터 선별 적재).
 * <ul>
 *   <li>만들기: assetGit 개인 스키마 요청 PR 하나로 계정을 만들고("db admin"), 이어서 공용 작업 스키마(승인 기준)의
 *       표·인덱스·시퀀스·뷰·코드를 통째로 복제한다("-- @work-op clone-me &lt;스키마&gt;", {@link Clone}). 데이터는 넣지 않는다.</li>
 *   <li>반영: 작업 브랜치 push → db-me 가 그 브랜치의 db/ 변경 전부(V·오브젝트·기준 데이터)를 push 한 사람의 개인 스키마에만 넣는다.
 *       공용 작업 스키마는 dev 병합 뒤 db-deploy-dev 만 바꾼다.</li>
 *   <li>권한: 개인 계정은 공용 작업 스키마의 표·뷰를 SELECT 만 한다(시험 데이터를 가져올 때).</li>
 * </ul>
 */
public final class Personal {
    private Personal() {}

    /** 이 도구가 다루지 않는 이름(이력 표). */
    static final Set<String> IGNORE = Set.of("DB_CHANGE_HISTORY");

    /** 처음 복제의 이력 행(관리 계정 DB_CHANGE_HISTORY): VERSION·KIND·TOOL_CMD. TARGET_SCHEMA = 개인 스키마, COMMIT_SHA = 복제 기준 커밋. */
    static final String CLONE_VERSION = "CLONE-ME";
    static final char CLONE_KIND = 'C';
    static final String CLONE_CMD = "clone-me";

    /** 계정(=스키마)이 있는지. [확인 필요: Tibero ALL_USERS] */
    static boolean userExists(Connection c, String user) throws SQLException {
        Dialect.of(c).require(Dialect.Feature.PERSONAL);
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM ALL_USERS WHERE USERNAME = ?")) {
            ps.setString(1, user);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() && rs.getInt(1) > 0; }
        }
    }

    /** 따옴표로 만든 소문자·특수 이름은 다루지 않는다(도구가 다루는 이름 규칙 밖). */
    static boolean validName(String n) {
        return n != null && n.matches("[A-Z][A-Z0-9_$#]{0,127}") && !n.startsWith("BIN$") && !IGNORE.contains(n);
    }

    /**
     * 공용 작업 스키마 계정(DB_WORK) 연결로: 공용의 표·뷰 SELECT 를 이미 하나라도 받은 계정(개인 스키마·조회 전용 계정)에
     * 아직 안 준 표·뷰 SELECT 를 준다. 병합분(새 표·뷰)을 공용에 넣은 뒤 부른다. 쓰기 권한은 주지 않는다. 준 권한 수.
     * [확인 필요: Tibero 의 USER_TAB_PRIVS_MADE]
     */
    static int grantRead(Connection c, String common, java.util.function.Consumer<String> warn) throws SQLException {
        Dialect.of(c).require(Dialect.Feature.PERSONAL);
        Set<String> grantees = new java.util.TreeSet<>();
        Set<String> made = new java.util.HashSet<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT GRANTEE, TABLE_NAME FROM USER_TAB_PRIVS_MADE WHERE PRIVILEGE = 'SELECT'");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String g = rs.getString(1);
                if ("PUBLIC".equals(g) || common.equals(g)) continue;
                grantees.add(g);
                made.add(g + "|" + rs.getString(2));
            }
        }
        if (grantees.isEmpty()) return 0;
        java.util.List<String> objects = new java.util.ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT OBJECT_NAME FROM ALL_OBJECTS WHERE OWNER = ? AND OBJECT_TYPE IN ('TABLE', 'VIEW')")) {
            ps.setString(1, common);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) if (validName(rs.getString(1))) objects.add(rs.getString(1)); }
        }
        int n = 0;
        try (java.sql.Statement st = c.createStatement()) {
            st.setEscapeProcessing(false);
            for (String g : grantees) {
                for (String o : objects) {
                    if (made.contains(g + "|" + o)) continue;
                    try {
                        st.execute("GRANT SELECT ON " + Applier.q(common) + "." + Applier.q(o) + " TO " + Applier.q(g));
                        n++;
                    } catch (SQLException e) {
                        warn.accept(g + " 에 " + common + "." + o + " SELECT 권한을 주지 못했습니다: " + e.getMessage());
                    }
                }
            }
        }
        return n;
    }

    /**
     * 처음 복제의 대상 검사: 원문 스키마 이름 규칙, 공용·기준 스키마와 다를 것.
     * @return 원문 → 개인 스키마 대응(예: ICAM=ICAM_DEV01)
     */
    static SchemaMap cloneTarget(String schema, SchemaMap work, SchemaMap base) {
        if (schema == null || !schema.matches("[A-Z][A-Z0-9_]{1,29}")) throw new ToolException("개인 스키마 이름이 올바르지 않습니다: " + schema);
        if (work.sources().size() > 1) throw new ToolException("공용 작업 스키마 대응에 원문 스키마가 여럿입니다(" + String.join(",", work.sources())
                + "). 개인 스키마 처음 복제는 원문 스키마 하나만 지원합니다.");
        String src = work.primarySource();
        if (schema.equals(work.target(src)) || schema.equals(base.target(src)) || schema.equals(src)) {
            throw new ToolException(schema + " 는 공용·기준 스키마입니다. 개인 스키마에만 복제합니다.");
        }
        return SchemaMap.parse(src + "=" + schema);
    }
}
