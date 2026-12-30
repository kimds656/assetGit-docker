package com.assetgit.dbtools;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 반출 파일(결정 R1): 운용 DB 표 데이터를 가림 규칙을 적용해 파일로 내보내고, 개발 서버의 적재용 스키마에 넣는다.
 * 구조는 옮기지 않는다(개발 DB 구조의 원본은 저장소). 적재용 스키마에는 반출 때의 열 형식 그대로 표를 다시 만든다.
 * 파일: &lt;표&gt;.snap.gz (머리: 표 이름·열(이름·형식·종류), 몸: 행) + manifest.txt(표별 행 수, 가림 규칙 수).
 */
public final class Snapshot {
    /** 파일 형식 표시. 새로 쓰는 파일은 MAGIC, 읽을 때는 예전 이름(asset-cms 때 만든 파일)도 받는다. */
    private static final String MAGIC = "ASSETGIT-SNAP-1";
    private static final String MAGIC_OLD = "ASSETCMS-SNAP-1";
    /** 값 종류: S 문자열, N 숫자, T 날짜·시각, C 긴 문자열. 그 밖(BLOB 등)은 비워서 내보낸다. */
    record Column(String name, String ddl, char kind, int maxLen) {}

    private final Report report;

    public Snapshot(Report report) { this.report = report; }

    // =============================================================== 반출 (운영 쪽 실행기)

    public void export(Connection c, String owner, Path dir, Masking masking, Set<String> exclude) throws SQLException, IOException {
        Dialect.of(c).require(Dialect.Feature.SNAPSHOT);
        Files.createDirectories(dir);
        Map<String, List<Column>> tables = tableColumns(c, owner);
        for (String t : masking.tables()) {
            if (!tables.containsKey(t)) throw new ToolException("가림 규칙의 표 " + t + " 가 " + owner + " 에 없습니다(규칙이 낡음). 규칙을 고친 뒤 반출하세요.");
            for (String col : masking.columnsOf(t)) {
                if (tables.get(t).stream().noneMatch(x -> x.name().equals(col))) throw new ToolException("가림 규칙의 열 " + t + "." + col + " 이 없습니다(규칙이 낡음).");
            }
        }
        StringBuilder manifest = new StringBuilder("# assetGit 반출 파일. 원본 스키마 " + owner + ", 가림 규칙 " + masking.size() + "개\n");
        for (Map.Entry<String, List<Column>> e : tables.entrySet()) {
            String t = e.getKey();
            if (exclude.contains(t)) { report.info(null, t + ": 제외 목록이라 건너뜀"); continue; }
            List<Column> cols = e.getValue();
            List<String> sel = new ArrayList<>();
            for (Column col : cols) {
                String q = Applier.q(col.name());
                if (col.kind() == 'X') sel.add("NULL");
                else sel.add(Masking.expr(masking.rule(t, col.name()), q, col.kind() == 'S' ? col.maxLen() : 0));
            }
            long rows = 0;
            Path f = dir.resolve(t + ".snap.gz");
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(f)), 1 << 16));
                 Statement st = c.createStatement()) {
                st.setFetchSize(1000);
                out.writeUTF(MAGIC);
                out.writeUTF(t);
                out.writeInt(cols.size());
                for (Column col : cols) { out.writeUTF(col.name()); out.writeUTF(col.ddl()); out.writeChar(col.kind()); }
                try (ResultSet rs = st.executeQuery("SELECT " + String.join(", ", sel) + " FROM " + Applier.q(owner) + "." + Applier.q(t))) {
                    while (rs.next()) {
                        out.writeByte(1);
                        for (int i = 0; i < cols.size(); i++) write(out, cols.get(i).kind(), rs, i + 1);
                        rows++;
                    }
                }
                out.writeByte(0);
            }
            manifest.append(t).append('\t').append(rows).append('\n');
            int masked = masking.columnsOf(t).size();
            report.ok(null, t + ": " + rows + "행" + (masked > 0 ? ", 가린 열 " + masked + "개" : ""));
        }
        // 시퀀스 값(적재 뒤 기준 스키마 시퀀스를 이 값 이상으로 올린다, 결정 R5)
        try (PreparedStatement ps = c.prepareStatement("SELECT SEQUENCE_NAME, LAST_NUMBER FROM ALL_SEQUENCES WHERE SEQUENCE_OWNER = ?")) {
            ps.setString(1, owner);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) if (Personal.validName(rs.getString(1))) manifest.append("SEQ\t").append(rs.getString(1)).append('\t').append(rs.getLong(2)).append('\n');
            }
        }
        Files.writeString(dir.resolve("manifest.txt"), manifest.toString(), StandardCharsets.UTF_8);
    }

    /** manifest.txt 의 시퀀스 값. */
    public static Map<String, Long> sequences(Path dir) throws IOException {
        Map<String, Long> out = new TreeMap<>();
        Path m = dir.resolve("manifest.txt");
        if (!Files.isRegularFile(m)) return out;
        for (String line : Files.readAllLines(m, StandardCharsets.UTF_8)) {
            String[] p = line.split("\t");
            if (p.length == 3 && p[0].equals("SEQ") && Personal.validName(p[1]) && p[2].matches("-?\\d{1,30}")) out.put(p[1], Long.parseLong(p[2]));
        }
        return out;
    }

    private static void write(DataOutputStream out, char kind, ResultSet rs, int i) throws SQLException, IOException {
        switch (kind) {
            case 'N' -> { BigDecimal v = rs.getBigDecimal(i); if (nul(out, v)) return; out.writeUTF(v.toPlainString()); }
            case 'T' -> { Timestamp v = rs.getTimestamp(i); if (nul(out, v)) return; out.writeLong(v.getTime()); out.writeInt(v.getNanos()); }
            case 'C' -> { String v = clob(rs, i); if (nul(out, v)) return; writeLong(out, v); }
            case 'S' -> { String v = rs.getString(i); if (nul(out, v)) return; writeLong(out, v); }
            default -> out.writeBoolean(false);
        }
    }

    private static boolean nul(DataOutputStream out, Object v) throws IOException {
        out.writeBoolean(v != null);
        return v == null;
    }

    /** writeUTF 는 64KB 까지라 길이 + 바이트로. */
    private static void writeLong(DataOutputStream out, String v) throws IOException {
        byte[] b = v.getBytes(StandardCharsets.UTF_8);
        out.writeInt(b.length);
        out.write(b);
    }

    private static String clob(ResultSet rs, int i) throws SQLException {
        Clob cl = rs.getClob(i);
        if (cl == null) return null;
        try (Reader r = cl.getCharacterStream()) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[8192];
            for (int n; (n = r.read(buf)) > 0; ) sb.append(buf, 0, n);
            return sb.toString();
        } catch (IOException e) {
            throw new SQLException("CLOB 읽기 실패: " + e.getMessage(), e);
        }
    }

    // =============================================================== 적재 (개발 서버 실행기)

    /** 반출 파일을 적재용 스키마에 넣는다. 표마다 지우고(DROP) 반출 때 형식으로 다시 만든 뒤 넣는다. 넣은 표 이름들. */
    public List<String> load(Connection c, String snapOwner, Path dir) throws SQLException, IOException {
        Dialect.of(c).require(Dialect.Feature.SNAPSHOT);
        List<String> loaded = new ArrayList<>();
        List<Path> files;
        try (var s = Files.list(dir)) { files = s.filter(p -> p.getFileName().toString().endsWith(".snap.gz")).sorted().toList(); }
        if (files.isEmpty()) throw new ToolException("반출 파일(*.snap.gz)이 없습니다: " + dir);
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            for (Path f : files) loaded.add(loadOne(c, snapOwner, f));
        } finally {
            c.setAutoCommit(auto);
        }
        return loaded;
    }

    private String loadOne(Connection c, String owner, Path f) throws SQLException, IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(f)), 1 << 16))) {
            String magic = in.readUTF();
            if (!MAGIC.equals(magic) && !MAGIC_OLD.equals(magic)) throw new ToolException("반출 파일 형식이 아닙니다: " + f.getFileName());
            String t = in.readUTF();
            Applier.q(t);
            int n = in.readInt();
            List<Column> cols = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                String name = in.readUTF(), ddl = in.readUTF();
                char kind = in.readChar();
                Applier.q(name);
                if (!ddl.matches("[A-Z0-9_ (),]+")) throw new ToolException(f.getFileName() + ": 열 형식이 올바르지 않습니다: " + ddl);
                cols.add(new Column(name, ddl, kind, 0));
            }
            String full = Applier.q(owner) + "." + Applier.q(t);
            try (Statement st = c.createStatement()) {
                try { st.execute("DROP TABLE " + full + " PURGE"); } catch (SQLException ignored) { /* 처음이면 없음 */ }
                List<String> defs = new ArrayList<>();
                for (Column col : cols) defs.add(Applier.q(col.name()) + " " + col.ddl());
                st.execute("CREATE TABLE " + full + " (" + String.join(", ", defs) + ")");
            }
            List<String> names = cols.stream().map(x -> Applier.q(x.name())).toList();
            long rows = 0;
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + full + " (" + String.join(", ", names) + ") VALUES ("
                    + String.join(", ", java.util.Collections.nCopies(cols.size(), "?")) + ")")) {
                while (true) {
                    byte more;
                    try { more = in.readByte(); } catch (EOFException e) { throw new ToolException(f.getFileName() + ": 파일이 중간에 끊겼습니다."); }
                    if (more == 0) break;
                    for (int i = 0; i < cols.size(); i++) read(in, cols.get(i).kind(), ps, i + 1);
                    ps.addBatch();
                    if (++rows % 1000 == 0) ps.executeBatch();
                }
                ps.executeBatch();
            }
            c.commit();
            report.ok(null, "적재용 " + owner + "." + t + ": " + rows + "행");
            return t;
        } catch (SQLException e) {
            c.rollback();
            throw e;
        }
    }

    private static void read(DataInputStream in, char kind, PreparedStatement ps, int i) throws IOException, SQLException {
        if (!in.readBoolean()) {
            ps.setNull(i, switch (kind) { case 'N' -> Types.NUMERIC; case 'T' -> Types.TIMESTAMP; case 'C' -> Types.CLOB; default -> Types.VARCHAR; });
            return;
        }
        switch (kind) {
            case 'N' -> ps.setBigDecimal(i, new BigDecimal(in.readUTF()));
            case 'T' -> { Timestamp ts = new Timestamp(in.readLong()); ts.setNanos(in.readInt()); ps.setTimestamp(i, ts); }
            case 'S', 'C' -> { byte[] b = new byte[in.readInt()]; in.readFully(b); ps.setString(i, new String(b, StandardCharsets.UTF_8)); }
            default -> ps.setNull(i, Types.VARCHAR);
        }
    }

    // ------------------------------------------------------------

    static char kindOf(String dataType) {
        String t = dataType.toUpperCase();
        if (t.equals("NUMBER") || t.equals("FLOAT") || t.equals("BINARY_DOUBLE") || t.equals("BINARY_FLOAT")) return 'N';
        if (t.equals("DATE") || t.startsWith("TIMESTAMP")) return 'T';
        if (t.equals("CLOB") || t.equals("NCLOB") || t.equals("LONG")) return 'C';
        if (t.equals("VARCHAR2") || t.equals("VARCHAR") || t.equals("CHAR") || t.equals("NVARCHAR2") || t.equals("NCHAR")) return 'S';
        return 'X';
    }

    private static Map<String, List<Column>> tableColumns(Connection c, String owner) throws SQLException {
        Map<String, List<Column>> out = new TreeMap<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT c.TABLE_NAME, c.COLUMN_NAME, c.DATA_TYPE, c.DATA_LENGTH, c.DATA_PRECISION, c.DATA_SCALE"
                        + " FROM ALL_TAB_COLUMNS c JOIN ALL_TABLES t ON t.OWNER = c.OWNER AND t.TABLE_NAME = c.TABLE_NAME"
                        + " WHERE c.OWNER = ? ORDER BY c.TABLE_NAME, c.COLUMN_ID")) {
            ps.setString(1, owner);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String t = rs.getString(1), col = rs.getString(2);
                    if (!Personal.validName(t) || !Personal.validName(col) || WorkOps.SKIP_TABLES.contains(t)) continue;
                    String dt = rs.getString(3);
                    char kind = kindOf(dt);
                    String ddl = kind == 'X' ? "VARCHAR2(1)" : kind == 'T' ? (dt.toUpperCase().equals("DATE") ? "DATE" : "TIMESTAMP")
                            : WorkOps.typeOf(dt, rs.getInt(4), (Integer) rs.getObject(5, Integer.class), (Integer) rs.getObject(6, Integer.class));
                    if (ddl.equals("LONG")) ddl = "CLOB";
                    out.computeIfAbsent(t, k -> new ArrayList<>()).add(new Column(col, ddl, kind, kind == 'S' ? rs.getInt(4) : 0));
                }
            }
        }
        return out;
    }
}
