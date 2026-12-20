// 개인 스키마 적재 실행기 — load_personal.py 가 만든 명세(TSV)를 받아 계획을 보이거나(plan) 적재한다(apply).
//   java -cp <JDBC 드라이버 jar> db/tools/LoadPersonal.java plan|apply <spec.tsv>
// 접속정보는 환경변수 ICAM_PERSONAL_JDBC_URL / ICAM_PERSONAL_USER / ICAM_PERSONAL_PWD 로만 받는다(파일·출력에 남기지 않음).
//
// 안전장치(이 실행기가 최종 판정 — Python 쪽 검사와 별개로 다시 확인한다)
//  1. 접속 계정이 개인·CI 계정(ICAM_<ID>, KSD_<ID>, ICOM_<ID>)이어야 한다. 공용·특수 계정(ICAM, ICAM_FA, ICAM_DEPLOY 등)은 거절.
//  2. 쓰는 곳은 내 스키마(ICAM_<ID>, KSD_<ID>, ICOM_<ID>, ICAM_FA_<ID>)뿐이다. 읽는 곳은 공용 ICAM·KSD·ICOM·ICAM_FA 뿐이다.
//     ICAM_FA 는 ICAM 이 동의어로 쓰는 표 7개(WGRPCODE 공통코드 등)의 소유자다(2026-12-20 확인).
//  3. 복사는 실행기가 직접 만든 INSERT … SELECT 만 실행한다. 조건식에는 ; @ 주석 DML·DDL 키워드를 허용하지 않는다.
//  4. 행 수 상한(cap), 대형 표(통계 100만 행 초과) 통째 복사 금지, 남은 QUOTA 초과 금지.
//  5. 가짜 데이터 파일은 INSERT/UPDATE/DELETE 만, 대상은 ${ICAM}.표·${ICAM_FA}.표 처럼 내 스키마로 한정한 것만 실행한다.
//  6. 기록(~/.icam/load-personal.log)에는 표·조건·건수만 남기고 데이터 값은 남기지 않는다.
// 마지막 방어선은 DB 권한이다: 개인 계정은 공용 스키마에 SELECT 만 가진다(형상관리방안 3장).

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class LoadPersonal {

    static final Set<String> SOURCES = Set.of("ICAM", "KSD", "ICOM", "ICAM_FA");
    static final Set<String> DENY_IDS = Set.of("FA", "EA", "DEPLOY", "WEB", "RO", "ADMIN", "DBA", "SYS");
    static final long BIG_TABLE_ROWS = 1_000_000L;
    static final Pattern USER_RE = Pattern.compile("^(ICAM|KSD|ICOM)_([A-Z0-9_]{1,20})$");
    static final Pattern IDENT = Pattern.compile("^[A-Z][A-Z0-9_$#]{0,127}$");
    static final Pattern BAD_WORD = Pattern.compile(
        "(?i)(?<![\\w$#])(insert|update|delete|merge|upsert|create|alter|drop|truncate|rename|grant|revoke|commit|rollback|"
            + "savepoint|exec|execute|call|begin|declare|into|nextval|currval|lock|purge|flashback)(?![\\w$#])");
    static final Pattern FAKE_STMT = Pattern.compile(
        "(?is)^\\s*(insert\\s+into|update|delete\\s+from)\\s+([A-Z0-9_$#]+)\\s*\\.\\s*([A-Z0-9_$#]+)\\b.*");

    record Copy(String owner, String table, String where) {}
    record Mask(String owner, String table, String column, String expr) {}

    String id;
    long cap = 100_000;
    boolean replace;
    boolean sample;
    final List<Copy> copies = new ArrayList<>();
    final Map<String, List<String>> filters = new LinkedHashMap<>();
    final List<Mask> masks = new ArrayList<>();
    final List<Path> fakes = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !(args[0].equals("plan") || args[0].equals("apply"))) {
            System.err.println("사용법: LoadPersonal plan|apply <spec.tsv>");
            System.exit(2);
        }
        LoadPersonal lp = new LoadPersonal();
        lp.readSpec(Path.of(args[1]));
        System.exit(lp.run(args[0].equals("apply")));
    }

    static void out(String... cols) {
        System.out.println(String.join("\t", cols));
    }

    static void fail(String msg) {
        out("ERROR", msg);
        System.exit(3);
    }

    void readSpec(Path p) throws IOException {
        for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] f = line.split("\t", -1);
            switch (f[0]) {
                case "id" -> id = f[1].toUpperCase(Locale.ROOT);
                case "cap" -> cap = Long.parseLong(f[1]);
                case "replace" -> replace = f[1].equals("1");
                case "sample" -> sample = f[1].equals("1");
                case "copy" -> copies.add(new Copy(f[1].toUpperCase(Locale.ROOT), f[2].toUpperCase(Locale.ROOT), f.length > 3 ? f[3] : ""));
                case "filter" -> filters.put(f[1].toUpperCase(Locale.ROOT), List.of(f[2].split(",", -1)));
                case "mask" -> { checkWhere(f[4]); masks.add(new Mask(f[1].toUpperCase(Locale.ROOT), f[2].toUpperCase(Locale.ROOT), f[3].toUpperCase(Locale.ROOT), f[4])); }
                case "fake" -> fakes.add(Path.of(f[1]));
                default -> fail("명세 줄을 알 수 없습니다: " + f[0]);
            }
        }
        if (id == null) fail("명세에 id 가 없습니다");
    }

    String target(String srcOwner) {
        return srcOwner + "_" + id;
    }

    List<String> mine() {
        return List.of(target("ICAM"), target("KSD"), target("ICOM"), target("ICAM_FA"));
    }

    int run(boolean apply) throws Exception {
        String url = System.getenv("ICAM_PERSONAL_JDBC_URL");
        String user = System.getenv("ICAM_PERSONAL_USER");
        String pwd = System.getenv("ICAM_PERSONAL_PWD");
        if (url == null || user == null || pwd == null) fail("환경변수 ICAM_PERSONAL_JDBC_URL/USER/PWD 가 필요합니다");
        if (url.startsWith("jdbc:tibero:")) {
            try { Class.forName("com.tmax.tibero.jdbc.TbDriver"); } catch (ClassNotFoundException e) { fail("Tibero JDBC 드라이버가 classpath 에 없습니다(TIBERO_JDBC_JAR)"); }
        }
        try (Connection c = DriverManager.getConnection(url, user, pwd)) {
            c.setAutoCommit(false);
            checkAccount(c);
            long quotaLeft = quotaLeft(c);
            out("ACCOUNT", c.getMetaData().getUserName().toUpperCase(Locale.ROOT), "쓰기 대상: " + String.join(", ", mine()),
                quotaLeft < 0 ? "QUOTA 정보 없음" : "남은 QUOTA " + (quotaLeft / 1048576) + "MB");
            if (masks.isEmpty() && !copies.isEmpty()) out("WARN", "마스킹 규칙 0건 — 공용 데이터를 그대로 복사합니다(마스킹 방식 결정 필요)");
            long estTotal = 0;
            List<String[]> todo = new ArrayList<>();
            for (Copy cp : copies) {
                String[] r = planCopy(c, cp);
                // 사전 QUOTA 검사는 접속 계정(ICAM_<ID>) 소유 표만 — KSD_<ID> 등 다른 스키마 사용자의 QUOTA 는 볼 수 없고, 넘으면 DB가 거절한다(표 단위 롤백)
                if (r != null) { todo.add(r); if (r[0].equals("ICAM")) estTotal += Long.parseLong(r[4]); }
            }
            if (quotaLeft >= 0 && estTotal > quotaLeft) {
                out("REFUSE", "*", "예상 크기 " + (estTotal / 1048576) + "MB 가 남은 QUOTA " + (quotaLeft / 1048576) + "MB 를 넘습니다");
                return 4;
            }
            for (Path f : fakes) out("FAKE", f.toString(), checkFake(f).size() + "문장");
            if (!apply) {
                out("DONE", "plan", "적재할 표 " + todo.size() + "개, 예상 " + (estTotal / 1024) + "KB — 적재하려면 apply");
                return 0;
            }
            int n = 0;
            for (String[] t : todo) n += applyCopy(c, t);
            for (Path f : fakes) applyFake(c, f);
            out("DONE", "apply", "표 " + todo.size() + "개, " + n + "행 복사, 가짜 데이터 파일 " + fakes.size() + "개");
            return 0;
        }
    }

    void checkAccount(Connection c) throws SQLException {
        String u = c.getMetaData().getUserName().toUpperCase(Locale.ROOT);
        Matcher m = USER_RE.matcher(u);
        if (!m.matches()) fail("개인·CI 계정이 아닙니다: " + u + " — 공용 계정으로는 적재하지 않습니다");
        if (DENY_IDS.contains(m.group(2)) || m.group(2).startsWith("FA_") || m.group(2).startsWith("EA_")) fail("특수 계정은 쓸 수 없습니다: " + u);
        if (!m.group(2).equals(id)) fail("접속 계정 " + u + " 와 --id " + id + " 가 다릅니다");
    }

    long quotaLeft(Connection c) {
        try (Statement s = c.createStatement();
             ResultSet r = s.executeQuery("SELECT SUM(MAX_BYTES - BYTES) FROM USER_TS_QUOTAS WHERE MAX_BYTES > 0")) {
            if (r.next()) { long v = r.getLong(1); return r.wasNull() ? -1 : v; }
        } catch (SQLException e) {
            try { c.rollback(); } catch (SQLException ignore) { }
        }
        return -1;
    }

    static void checkWhere(String w) {
        if (w.isBlank()) return;
        if (w.contains(";") || w.contains("@") || w.contains("--") || w.contains("/*")) fail("조건식에 ; @ 주석은 쓸 수 없습니다: " + w);
        Matcher m = BAD_WORD.matcher(w.replaceAll("'[^']*'", "''"));
        if (m.find()) fail("조건식에 금지 단어 " + m.group(1).toUpperCase(Locale.ROOT) + ": " + w);
        if (w.toLowerCase(Locale.ROOT).matches("(?s).*\\bfor\\s+update\\b.*")) fail("조건식에 FOR UPDATE 는 쓸 수 없습니다");
    }

    static List<String> columns(DatabaseMetaData md, String owner, String table) throws SQLException {
        List<String> cols = new ArrayList<>();
        try (ResultSet r = md.getColumns(null, owner, table, null)) {
            while (r.next()) cols.add(r.getString("COLUMN_NAME").toUpperCase(Locale.ROOT));
        }
        return cols;
    }

    static String lit(String v) {
        return "'" + v.replace("'", "''") + "'";
    }

    long[] stats(Connection c, String owner, String table) {
        try (PreparedStatement p = c.prepareStatement("SELECT NUM_ROWS, AVG_ROW_LEN FROM ALL_TABLES WHERE OWNER = ? AND TABLE_NAME = ?")) {
            p.setString(1, owner);
            p.setString(2, table);
            try (ResultSet r = p.executeQuery()) {
                if (r.next()) {
                    long n = r.getLong(1); boolean nn = r.wasNull();
                    long a = r.getLong(2); boolean an = r.wasNull();
                    return new long[] {nn ? -1 : n, an ? -1 : a};
                }
            }
        } catch (SQLException e) {
            try { c.rollback(); } catch (SQLException ignore) { }
        }
        return new long[] {-1, -1};
    }

    /** 반환: {owner, table, colsCsv, where, estBytes, copyRows, selectExprCsv} 또는 null(건너뜀) */
    String[] planCopy(Connection c, Copy cp) throws SQLException {
        String name = cp.owner() + "." + cp.table();
        if (!SOURCES.contains(cp.owner())) { out("REFUSE", name, "원천은 공용 ICAM·KSD·ICOM·ICAM_FA 만 됩니다"); return null; }
        if (!IDENT.matcher(cp.table()).matches()) { out("REFUSE", name, "표 이름이 올바르지 않습니다"); return null; }
        checkWhere(cp.where());
        DatabaseMetaData md = c.getMetaData();
        String tgt = target(cp.owner());
        List<String> src = columns(md, cp.owner(), cp.table());
        List<String> dst = columns(md, tgt, cp.table());
        if (src.isEmpty()) { out("SKIP", name, "공용 DB에 표가 없거나 읽을 권한이 없습니다"); return null; }
        if (dst.isEmpty()) { out("SKIP", name, "내 스키마(" + tgt + ")에 표가 없습니다 — 기준선을 먼저 적용하십시오"); return null; }
        List<String> cols = new ArrayList<>();
        for (String d : dst) if (src.contains(d)) cols.add(d);
        List<String> conds = new ArrayList<>();
        if (!cp.where().isBlank()) conds.add("(" + cp.where() + ")");
        for (Map.Entry<String, List<String>> f : filters.entrySet()) {
            if (!src.contains(f.getKey())) continue;
            List<String> vs = new ArrayList<>();
            for (String v : f.getValue()) vs.add(lit(v));
            conds.add(f.getKey() + (vs.size() == 1 ? " = " + vs.get(0) : " IN (" + String.join(", ", vs) + ")"));
        }
        String where = String.join(" AND ", conds);
        long[] st = stats(c, cp.owner(), cp.table());
        if (st[0] > BIG_TABLE_ROWS && where.isEmpty()) {
            out("REFUSE", name, "대형 표(통계 " + st[0] + "행)는 조건 없이 복사하지 않습니다 — --where/--filter 로 좁히십시오");
            return null;
        }
        long count;
        try (Statement s = c.createStatement();
             ResultSet r = s.executeQuery("SELECT COUNT(*) FROM " + name + (where.isEmpty() ? "" : " WHERE " + where))) {
            r.next();
            count = r.getLong(1);
        }
        long rows = count;
        if (count > cap) {
            if (!sample) { out("REFUSE", name, "조건에 맞는 행 " + count + "건이 상한 " + cap + "건을 넘습니다 — 조건을 좁히거나 --sample"); return null; }
            rows = cap;
        }
        List<String> exprs = new ArrayList<>();
        for (String col : cols) {
            String e = col;
            for (Mask m : masks) if (m.owner().equals(cp.owner()) && m.table().equals(cp.table()) && m.column().equals(col)) e = m.expr();
            exprs.add(e);
        }
        long est = st[1] > 0 ? rows * st[1] : rows * 200;
        out("PLAN", name, "→ " + tgt + "." + cp.table(), "조건: " + (where.isEmpty() ? "(전체)" : where),
            "행 " + rows + (rows < count ? " (표본, 전체 " + count + ")" : ""), "열 " + cols.size() + "/" + src.size(),
            "예상 " + (est / 1024) + "KB", replace ? "기존 행 지움" : "기존 행 유지");
        return new String[] {cp.owner(), cp.table(), String.join(",", cols), where, Long.toString(est), Long.toString(rows), String.join(",", exprs)};
    }

    int applyCopy(Connection c, String[] t) throws SQLException {
        String src = t[0] + "." + t[1];
        String tgt = target(t[0]) + "." + t[1];
        String where = t[3];
        long rows = Long.parseLong(t[5]);
        String sql = "INSERT INTO " + tgt + " (" + t[2] + ") SELECT " + t[6] + " FROM " + src
            + " WHERE " + (where.isEmpty() ? "1 = 1" : where) + " AND ROWNUM <= " + rows;
        try (Statement s = c.createStatement()) {
            int del = replace ? s.executeUpdate("DELETE FROM " + tgt) : 0;
            int n = s.executeUpdate(sql);
            c.commit();
            out("LOADED", tgt, n + "행", replace ? "지운 행 " + del : "");
            log("copy", tgt, "src=" + src + " where=" + where + " rows=" + n + " deleted=" + del);
            return n;
        } catch (SQLException e) {
            c.rollback();
            out("FAILED", tgt, e.getMessage().replace('\n', ' '));
            return 0;
        }
    }

    List<String> checkFake(Path f) throws IOException {
        String text = Files.readString(f, StandardCharsets.UTF_8).replace("${ICAM_FA}", target("ICAM_FA"))
            .replace("${ICAM}", target("ICAM")).replace("${KSD}", target("KSD")).replace("${ICOM}", target("ICOM"));
        List<String> stmts = split(text);
        Set<String> mine = Set.copyOf(mine());
        for (String st : stmts) {
            if (st.contains("@")) fail(f + ": DB 링크(@)는 쓸 수 없습니다");
            Matcher m = FAKE_STMT.matcher(st);
            if (!m.matches()) fail(f + ": INSERT INTO / UPDATE / DELETE FROM <내 스키마>.<표> 만 됩니다: " + abbreviate(st));
            if (!mine.contains(m.group(2).toUpperCase(Locale.ROOT))) fail(f + ": 내 스키마가 아닌 곳에 쓰려 합니다: " + m.group(2));
        }
        return stmts;
    }

    void applyFake(Connection c, Path f) throws IOException, SQLException {
        List<String> stmts = checkFake(f);
        int n = 0;
        try (Statement s = c.createStatement()) {
            for (String st : stmts) n += s.executeUpdate(st);
            c.commit();
            out("LOADED", f.toString(), stmts.size() + "문장, " + n + "행");
            log("fake", f.toString(), "statements=" + stmts.size() + " rows=" + n);
        } catch (SQLException e) {
            c.rollback();
            out("FAILED", f.toString(), e.getMessage().replace('\n', ' ') + " — 파일 전체를 되돌렸습니다");
        }
    }

    static String abbreviate(String s) {
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() > 80 ? t.substring(0, 80) + "…" : t;
    }

    /** ; 로 문장을 나눈다(작은따옴표 안의 ; 와 -- 주석 줄은 처리). */
    static List<String> split(String text) {
        List<String> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (!q && ch == '-' && i + 1 < text.length() && text.charAt(i + 1) == '-') {
                while (i < text.length() && text.charAt(i) != '\n') i++;
                continue;
            }
            if (ch == '\'') q = !q;
            if (ch == ';' && !q) {
                if (!sb.toString().isBlank()) out.add(sb.toString().trim());
                sb.setLength(0);
            } else {
                sb.append(ch);
            }
        }
        if (!sb.toString().isBlank()) out.add(sb.toString().trim());
        return out;
    }

    void log(String kind, String target, String detail) {
        try {
            String env = System.getenv("ICAM_LOAD_LOG");
            Path p = env != null ? Path.of(env) : Path.of(System.getProperty("user.home"), ".icam", "load-personal.log");
            Files.createDirectories(p.getParent());
            Files.writeString(p, LocalDateTime.now() + "\t" + id + "\t" + kind + "\t" + target + "\t" + detail + System.lineSeparator(),
                StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignore) {
            // 기록 실패는 적재를 막지 않는다
        }
    }
}
