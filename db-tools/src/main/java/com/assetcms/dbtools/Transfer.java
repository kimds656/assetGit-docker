package com.assetcms.dbtools;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 원본(기준 스키마)과 대상(공용·CI 스키마) 사이의 DDL·데이터 옮기기. 두 스키마가 같은 서버면 한 연결로 하고,
 * 다른 서버면 원본 연결에서 읽어 대상 연결에 넣는다(서버 배치는 asset-cms 의 DB 접속 정보로 정한다).
 * <ul>
 *   <li>같은 서버: INSERT … SELECT(서버 안에서 끝남)</li>
 *   <li>다른 서버: 원본에서 읽어 대상에 묶음 입력. 실행기를 거치므로 느리다. LOB 은 값을 메모리에 올리므로 묶음을 작게 한다</li>
 * </ul>
 * [확인 필요: 실제 Tibero 드라이버의 TIMESTAMP WITH TIME ZONE·LONG 처리]
 */
public final class Transfer {
    /** 다른 서버 복사의 묶음 크기(LOB 이 있는 표는 작게). */
    static final int BATCH = 1000, BATCH_LOB = 50;

    public final Connection src, dst;
    private final Report report;

    public Transfer(Connection src, Connection dst, Report report) {
        this.src = src;
        this.dst = dst;
        this.report = report;
    }

    public boolean sameServer() { return src == dst; }

    /** 서버 배치를 실행 기록에 남긴다. */
    public void describe() {
        report.info(null, sameServer() ? "원본·대상이 같은 서버입니다(서버 안에서 복사)."
                : "원본·대상이 다른 서버입니다. 데이터는 db 도구가 읽어 넣으므로 같은 서버보다 느립니다.");
    }

    /** DBMS_METADATA 모양(원본 세션): 테이블스페이스·저장 절 빼기, 문장 끝 표시, 외래키는 따로. 지원하지 않는 설정은 경고만. */
    public void transforms() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("SEGMENT_ATTRIBUTES", "FALSE");
        params.put("STORAGE", "FALSE");
        params.put("SQLTERMINATOR", "TRUE");
        params.put("REF_CONSTRAINTS", "FALSE");
        for (Map.Entry<String, String> e : params.entrySet()) {
            try {
                exec(src, "BEGIN DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM, '" + e.getKey() + "', " + e.getValue() + "); END;");
            } catch (SQLException ex) {
                report.warn(null, "DDL 변형 설정 " + e.getKey() + " 을 쓸 수 없습니다(" + ex.getMessage() + ")"
                        + (e.getKey().equals("SEGMENT_ATTRIBUTES") ? " — 원본 테이블스페이스 절이 그대로 들어가므로 대상 계정에 그 테이블스페이스 할당량이 필요합니다." : "."));
            }
        }
    }

    /** 원본에서 GET_DDL → 스키마 이름 바꿈 → 대상에서 실행. 실패하면 예외(메시지에 단계). */
    public void ddl(String type, String name, String srcSchema, SchemaMap srcMap, SchemaMap dstMap) throws SQLException {
        String text;
        try (PreparedStatement ps = src.prepareStatement("SELECT DBMS_METADATA.GET_DDL(?, ?, ?) FROM DUAL")) { // 별칭 없이(Tibero 에서 DDL 은 예약어)
            ps.setString(1, type);
            ps.setString(2, name);
            ps.setString(3, srcSchema);
            try (ResultSet rs = ps.executeQuery()) { text = rs.next() ? rs.getString(1) : null; }
        } catch (SQLException e) {
            throw new SQLException("DDL 추출 실패: " + e.getMessage(), e);
        }
        if (text == null || text.isBlank()) throw new SQLException("DDL 이 비었습니다");
        for (String s : SqlScript.split(Clone.remap(text, srcMap, dstMap))) exec(dst, s);
    }

    /**
     * 원본 표 → 대상 표 행 복사(열 목록 지정, where 는 원본에 거는 조건). 대상 연결의 트랜잭션은 부르는 쪽이 정한다:
     * commitEvery > 0 이면 그 행 수마다 커밋(처음 복제처럼 빈 표에 넣을 때), 0 이면 커밋하지 않는다(다시 채우기처럼 한 트랜잭션).
     * 넣은 행 수.
     */
    public long copy(String srcSchema, String dstSchema, String table, List<String> cols, String where, boolean append, long commitEvery) throws SQLException {
        String list = String.join(", ", cols.stream().map(Applier::q).toList());
        String from = " FROM " + Applier.q(srcSchema) + "." + Applier.q(table) + (where == null ? "" : " WHERE " + where);
        String into = Applier.q(dstSchema) + "." + Applier.q(table) + " (" + list + ")";
        if (sameServer()) {
            try (Statement st = dst.createStatement()) {
                st.setEscapeProcessing(false);
                return st.executeUpdate("INSERT " + (append ? "/*+ APPEND */ " : "") + "INTO " + into + " SELECT " + list + from);
            }
        }
        String marks = String.join(", ", cols.stream().map(x -> "?").toList());
        long rows = 0, pending = 0, since = 0;
        try (Statement q = src.createStatement()) {
            q.setEscapeProcessing(false);
            q.setFetchSize(BATCH);
            try (ResultSet rs = q.executeQuery("SELECT " + list + from);
                 PreparedStatement ins = dst.prepareStatement("INSERT INTO " + into + " VALUES (" + marks + ")")) {
                ResultSetMetaData md = rs.getMetaData();
                int n = md.getColumnCount();
                int[] types = new int[n];
                boolean lob = false;
                for (int i = 0; i < n; i++) {
                    types[i] = md.getColumnType(i + 1);
                    lob |= isLob(types[i]);
                }
                int batch = lob ? BATCH_LOB : BATCH;
                while (rs.next()) {
                    for (int i = 1; i <= n; i++) bind(rs, ins, i, types[i - 1]);
                    ins.addBatch();
                    rows++;
                    if (++pending >= batch) {
                        ins.executeBatch();
                        since += pending;
                        pending = 0;
                        if (commitEvery > 0 && since >= commitEvery) { dst.commit(); since = 0; }
                    }
                }
                if (pending > 0) ins.executeBatch();
            }
        }
        return rows;
    }

    static boolean isLob(int type) {
        return Set.of(Types.BLOB, Types.CLOB, Types.NCLOB, Types.LONGVARBINARY, Types.LONGVARCHAR, Types.LONGNVARCHAR).contains(type);
    }

    /** 값 하나 옮기기: 드라이버 고유 객체(oracle.sql.*, LOB 핸들)가 다른 연결로 넘어가지 않게 표준 자바 값으로 꺼낸다. */
    static void bind(ResultSet rs, PreparedStatement ps, int i, int type) throws SQLException {
        switch (type) {
            case Types.CLOB, Types.NCLOB, Types.LONGVARCHAR, Types.LONGNVARCHAR -> {
                String v = rs.getString(i);
                if (v == null) ps.setNull(i, type); else ps.setCharacterStream(i, new java.io.StringReader(v), v.length());
            }
            case Types.BLOB, Types.LONGVARBINARY, Types.VARBINARY, Types.BINARY -> {
                byte[] v = rs.getBytes(i);
                if (v == null) ps.setNull(i, type); else ps.setBytes(i, v);
            }
            case Types.DATE, Types.TIMESTAMP, Types.TIME -> {
                java.sql.Timestamp v = rs.getTimestamp(i);
                if (v == null) ps.setNull(i, Types.TIMESTAMP); else ps.setTimestamp(i, v);
            }
            case Types.NUMERIC, Types.DECIMAL -> {
                java.math.BigDecimal v = rs.getBigDecimal(i);
                if (v == null) ps.setNull(i, type); else ps.setBigDecimal(i, v);
            }
            case Types.CHAR, Types.VARCHAR, Types.NCHAR, Types.NVARCHAR -> {
                String v = rs.getString(i);
                if (v == null) ps.setNull(i, type); else ps.setString(i, v);
            }
            default -> {
                Object v = rs.getObject(i);
                if (v == null) ps.setNull(i, type); else ps.setObject(i, v);
            }
        }
    }

    static void exec(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.setEscapeProcessing(false);
            st.execute(sql);
        }
    }
}
