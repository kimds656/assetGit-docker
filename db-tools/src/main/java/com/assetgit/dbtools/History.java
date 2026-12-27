package com.assetgit.dbtools;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;

/**
 * DB_CHANGE_HISTORY(구성도 8.3): 접속 계정 스키마에 둔다. 없으면 처음 쓸 때 만든다.
 * KIND: V 변경, U 되돌리기, R 오브젝트(재적용), A 관리 작업, X 오브젝트 삭제(시험 정리·복원), S 기준 데이터(db/seed).
 * RESULT: OK · FAIL · RUN. 다시 실행하면 안 되는 V·U·A 는 실행 전에 RUN 을 남기고 끝나면 OK·FAIL 로 바꾼다({@link #start}·{@link #finish}).
 * 접속이 끊기는 등으로 RUN 이 남으면 "결과 불명"이다: 사람이 대상 DB 를 확인해 {@link #resolve} 로 정하기 전에는 다시 실행하지 않는다.
 */
public final class History {
    public record Row(String kind, String checksum, String result) {}

    private final Connection c;
    private final Dialect d;
    private final String table;

    public History(Connection c) throws SQLException {
        this.c = c;
        this.d = Dialect.of(c);
        String owner = owner(c, d);
        this.table = d.ident(owner) + "." + d.ident("DB_CHANGE_HISTORY");
        ensure(owner);
    }

    /** 이력 표를 둘 스키마: Oracle 계열은 접속 계정, PostgreSQL 은 현재 스키마. */
    private static String owner(Connection c, Dialect d) throws SQLException {
        if (d.sessionSchema() == null) return c.getMetaData().getUserName().toUpperCase(Locale.ROOT);
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(d.sessionSchema())) {
            if (!rs.next() || rs.getString(1) == null) throw new ToolException("현재 스키마를 알 수 없습니다(search_path).");
            return rs.getString(1);
        }
    }

    private void ensure(String owner) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(d.tableExists())) {
            ps.setString(1, d.fold(owner));
            ps.setString(2, d.fold("DB_CHANGE_HISTORY"));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                if (rs.getInt(1) > 0) return;
            }
        }
        try (Statement st = c.createStatement()) {
            st.execute("CREATE TABLE " + table + " (" + d.historyColumns() + ")");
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

    /** 실행 시작(RESULT=RUN). 이 기록을 남기지 못하면 실행하지 않는다(부르는 쪽). */
    public void start(String version, char kind, String file, String checksum, String target, String by, String branch, String commit, String cmd) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + table
                + " (VERSION, KIND, FILE_NAME, CHECKSUM, TARGET_SCHEMA, APPLIED_BY, BRANCH, COMMIT_SHA, TOOL_CMD, RESULT, ELAPSED_MS, MESSAGE)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'RUN', 0, ?)")) {
            ps.setString(1, version);
            ps.setString(2, String.valueOf(kind));
            ps.setString(3, file);
            ps.setString(4, checksum);
            ps.setString(5, target);
            ps.setString(6, cut(by, 100));
            ps.setString(7, cut(branch, 200));
            ps.setString(8, commit);
            ps.setString(9, cmd);
            ps.setString(10, "실행 중(끝 기록이 없으면 결과 불명)");
            ps.executeUpdate();
        }
    }

    /** 실행 끝: start 로 남긴 RUN 을 OK·FAIL 로. 바꾼 행 수(0 이면 RUN 이 없었음). */
    public int finish(String version, char kind, String file, String target, boolean ok, long elapsedMs, String message) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE " + table + " SET RESULT = ?, ELAPSED_MS = ?, MESSAGE = ?"
                + " WHERE VERSION = ? AND KIND = ? AND FILE_NAME = ? AND TARGET_SCHEMA = ? AND RESULT = 'RUN'")) {
            ps.setString(1, ok ? "OK" : "FAIL");
            ps.setLong(2, elapsedMs);
            ps.setString(3, cut(message, 1000));
            ps.setString(4, version);
            ps.setString(5, String.valueOf(kind));
            ps.setString(6, file);
            ps.setString(7, target);
            return ps.executeUpdate();
        }
    }

    /** 이 변경 번호의 마지막 기록(V·U·A, 결과 무관). */
    public record Last(String kind, String file, String checksum, String result) {}

    public Last latest(String version, String target) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(d.firstRow("SELECT KIND, FILE_NAME, CHECKSUM, RESULT FROM " + table
                + " WHERE VERSION = ? AND TARGET_SCHEMA = ? AND KIND IN ('V', 'U', 'A') ORDER BY APPLIED_AT DESC"))) {
            ps.setString(1, version);
            ps.setString(2, target);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new Last(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)) : null;
            }
        }
    }

    /** 결과 불명(마지막 기록이 RUN)이면 그 기록, 아니면 null. */
    public Last unknown(String version, String target) throws SQLException {
        Last l = latest(version, target);
        return l != null && "RUN".equals(l.result()) ? l : null;
    }

    /**
     * 결과 불명을 사람이 확인한 결과로 정한다: 같은 종류·파일·체크섬으로 OK(적용된 것으로 봄) 또는 FAIL(다시 실행 가능) 기록을 더한다.
     * RUN 행은 그대로 두어 무슨 일이 있었는지 남긴다. 결과 불명이 아니면 false.
     */
    public boolean resolve(String version, String target, boolean ok, String by, String branch, String commit, String note) throws SQLException {
        Last l = unknown(version, target);
        if (l == null) return false;
        record(version, l.kind().charAt(0), l.file(), l.checksum(), target, by, branch, commit, "resolve", ok, 0,
                "결과 불명 확인 처리: " + (ok ? "적용됨" : "적용 안 됨(다시 실행)") + (note == null ? "" : " — " + note));
        return true;
    }

    /**
     * 관리 요청 파일(db/admin)의 결과 불명 확인 지시: "-- @history-resolve DB_PROD 20261228090000 OK|FAIL".
     * 대상은 접속 묶음 접두어(DB_DEV·DB_WORK·DB_CI·DB_ADMIN 은 db-admin 이, DB_PROD 는 다음 운영 반영이 처리).
     */
    public record Resolve(String prefix, String version, boolean ok) {}

    private static final java.util.regex.Pattern RESOLVE = java.util.regex.Pattern.compile(
            "(?m)^--\\s*@history-resolve\\s+(DB_[A-Z]+)\\s+(\\d{14})\\s+(OK|FAIL)\\s*$");

    public static java.util.List<Resolve> directives(String text) {
        java.util.List<Resolve> out = new java.util.ArrayList<>();
        if (text == null) return out;
        java.util.regex.Matcher m = RESOLVE.matcher(text);
        while (m.find()) out.add(new Resolve(m.group(1), m.group(2), m.group(3).equals("OK")));
        return out;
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

    /** 대상 스키마에 성공한 V·U 기록(오래된 것부터). 병합되지 않은 채 남은 변경 찾기(db-drift 공용)에 쓴다. */
    public record Applied(String version, String kind, String file, String by, String branch, java.time.Instant at) {}

    public java.util.List<Applied> changes(String target) throws SQLException {
        java.util.List<Applied> out = new java.util.ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT VERSION, KIND, FILE_NAME, APPLIED_BY, BRANCH, APPLIED_AT FROM " + table
                + " WHERE TARGET_SCHEMA = ? AND KIND IN ('V', 'U') AND RESULT = 'OK' ORDER BY APPLIED_AT")) {
            ps.setString(1, target);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    java.sql.Timestamp at = rs.getTimestamp(6);
                    out.add(new Applied(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), at == null ? null : at.toInstant()));
                }
            }
        }
        return out;
    }

    private Row last(String sql, String... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(d.firstRow(sql))) {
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
