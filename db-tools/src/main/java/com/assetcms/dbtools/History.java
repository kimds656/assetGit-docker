package com.assetcms.dbtools;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;

/**
 * DB_CHANGE_HISTORY(구성도 8.3): 접속 계정 스키마에 둔다. 없으면 처음 쓸 때 만든다.
 * KIND: V 변경, U 되돌리기, R 오브젝트(재적용), A 관리 작업, X 오브젝트 삭제(시험 정리·복원), S 기준 데이터(db/seed).
 */
public final class History {
    public record Row(String kind, String checksum, String result) {}

    private final Connection c;
    private final String table;

    public History(Connection c) throws SQLException {
        this.c = c;
        String owner = c.getMetaData().getUserName().toUpperCase(Locale.ROOT);
        this.table = "\"" + owner.replace("\"", "") + "\".DB_CHANGE_HISTORY";
        ensure(owner);
    }

    private void ensure(String owner) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM ALL_TABLES WHERE OWNER = ? AND TABLE_NAME = 'DB_CHANGE_HISTORY'")) {
            ps.setString(1, owner);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                if (rs.getInt(1) > 0) return;
            }
        }
        try (Statement st = c.createStatement()) {
            st.execute("CREATE TABLE " + table + " ("
                    + " VERSION VARCHAR2(20),"
                    + " KIND CHAR(1) NOT NULL,"
                    + " FILE_NAME VARCHAR2(400) NOT NULL,"
                    + " CHECKSUM VARCHAR2(64) NOT NULL,"
                    + " TARGET_SCHEMA VARCHAR2(128) NOT NULL,"
                    + " APPLIED_BY VARCHAR2(100) NOT NULL,"
                    + " BRANCH VARCHAR2(200),"
                    + " COMMIT_SHA VARCHAR2(64),"
                    + " TOOL_CMD VARCHAR2(20) NOT NULL,"
                    + " RESULT VARCHAR2(10) NOT NULL,"
                    + " ELAPSED_MS NUMBER(10),"
                    + " MESSAGE VARCHAR2(1000),"
                    + " APPLIED_AT TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL)");
        }
    }

    public void record(String version, char kind, String file, String checksum, String target, String by, String branch,
                       String commit, String cmd, boolean ok, long elapsedMs, String message) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + table
                + " (VERSION, KIND, FILE_NAME, CHECKSUM, TARGET_SCHEMA, APPLIED_BY, BRANCH, COMMIT_SHA, TOOL_CMD, RESULT, ELAPSED_MS, MESSAGE)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, version);
            ps.setString(2, String.valueOf(kind));
            ps.setString(3, file);
            ps.setString(4, checksum);
            ps.setString(5, target);
            ps.setString(6, cut(by, 100));
            ps.setString(7, cut(branch, 200));
            ps.setString(8, commit);
            ps.setString(9, cmd);
            ps.setString(10, ok ? "OK" : "FAIL");
            ps.setLong(11, elapsedMs);
            ps.setString(12, cut(message, 1000));
            ps.executeUpdate();
        }
    }

    /** 변경 번호의 마지막 성공 기록(V 면 적용된 상태, U 면 되돌린 상태). 없으면 null. */
    public Row lastChange(String version, String target) throws SQLException {
        return last("SELECT KIND, CHECKSUM, RESULT FROM " + table
                + " WHERE VERSION = ? AND TARGET_SCHEMA = ? AND KIND IN ('V', 'U', 'A') AND RESULT = 'OK' ORDER BY APPLIED_AT DESC", version, target);
    }

    /** 기준 데이터 파일의 마지막 성공 실행(S). 내용(체크섬)이 같으면 다시 돌리지 않는다. */
    public Row lastSeed(String file, String target) throws SQLException {
        return last("SELECT KIND, CHECKSUM, RESULT FROM " + table
                + " WHERE FILE_NAME = ? AND TARGET_SCHEMA = ? AND KIND = 'S' AND RESULT = 'OK' ORDER BY APPLIED_AT DESC", file, target);
    }

    /** 이 사람이 이 파일을 마지막으로 넣은 기록(R). 적용 전 비교에 쓴다. */
    public Row lastObjectBy(String file, String target, String by) throws SQLException {
        return last("SELECT KIND, CHECKSUM, RESULT FROM " + table
                + " WHERE FILE_NAME = ? AND TARGET_SCHEMA = ? AND APPLIED_BY = ? AND KIND = 'R' AND RESULT = 'OK' ORDER BY APPLIED_AT DESC", file, target, by);
    }

    private Row last(String sql, String... args) throws SQLException {
        // ROWNUM 으로 감싸 Oracle·Tibero 모두에서 첫 줄만
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM (" + sql + ") WHERE ROWNUM = 1")) {
            for (int i = 0; i < args.length; i++) ps.setString(i + 1, args[i]);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new Row(rs.getString(1), rs.getString(2), rs.getString(3)) : null;
            }
        }
    }

    private static String cut(String s, int n) {
        return s == null || s.length() <= n ? s : s.substring(0, n);
    }
}
