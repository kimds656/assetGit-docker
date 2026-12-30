package com.assetgit.core.dbconn;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Driver;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.ServiceLoader;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * DB 접속 시험. 연결 → isValid → 메타데이터만 읽고 닫는다. SQL 로 읽거나 쓰지 않는다.
 * 상용 드라이버(Tibero JDBC)는 이미지·저장소에 넣지 않고 driver-dir(읽기 전용 볼륨)에서 불러온다.
 */
@Component
public class JdbcProbe {
    /** ServiceLoader 등록이 없을 수 있는 드라이버. */
    private static final List<String> KNOWN = List.of("com.tmax.tibero.jdbc.TbDriver", "oracle.jdbc.OracleDriver");
    private final Path driverDir;

    public JdbcProbe(@Value("${assetgit.jdbc.driver-dir:/opt/jdbc}") String driverDir) {
        this.driverDir = Path.of(driverDir);
    }

    public record Result(boolean ok, String message, String product, String version, String user) {}

    public Result test(String url, String user, String password) {
        try {
            return CompletableFuture.supplyAsync(() -> connect(url, user, password)).get(15, TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            return fail("No response within 15 seconds (check the URL and firewall).");
        } catch (Exception e) {
            Throwable c = e.getCause() != null ? e.getCause() : e;
            return fail(c.getClass().getSimpleName() + ": " + safe(c.getMessage(), password));
        }
    }

    /** 딕셔너리 점검(읽기 전용, DictInspector). owner 는 오브젝트 수·DDL 추출을 볼 스키마(없으면 뷰·열만). */
    public Object inspect(String url, String user, String password, String owner) {
        if (owner != null && !DictInspector.OWNER.matcher(owner).matches()) return Map.of("ok", false, "message", "Invalid schema name.");
        String own = owner == null ? null : owner.toUpperCase(java.util.Locale.ROOT);
        try {
            return CompletableFuture.supplyAsync(() -> {
                Driver driver = findDriver(url);
                if (driver == null) return Map.of("ok", false, "message", "No JDBC driver accepts this URL. Put the driver jar in " + driverDir + ".");
                Properties p = new Properties();
                p.setProperty("user", user);
                p.setProperty("password", password == null ? "" : password);
                try (Connection c = driver.connect(url, p)) {
                    return (Object) DictInspector.inspect(c, own);
                } catch (Exception e) {
                    return Map.of("ok", false, "message", safe(e.getMessage(), password));
                }
            }).get(60, TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            return Map.of("ok", false, "message", "Did not finish within 60 seconds.");
        } catch (Exception e) {
            Throwable c = e.getCause() != null ? e.getCause() : e;
            return Map.of("ok", false, "message", c.getClass().getSimpleName() + ": " + safe(c.getMessage(), password));
        }
    }

    /**
     * 읽기 전용 건수 세기(시험 데이터 적재 요청 미리보기). sqls 는 "SELECT COUNT(*) …" 한 문장씩, 결과는 같은 순서로 Long 또는 오류 문구.
     * 연결은 읽기 전용으로 열고 문장마다 20초 제한, 전체 60초.
     */
    public List<Object> counts(String url, String user, String password, List<String> sqls) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                List<Object> out = new ArrayList<>();
                Driver driver = findDriver(url);
                if (driver == null) { sqls.forEach(s -> out.add("No JDBC driver for this URL")); return out; }
                Properties p = new Properties();
                p.setProperty("user", user);
                p.setProperty("password", password == null ? "" : password);
                try (Connection c = driver.connect(url, p)) {
                    c.setReadOnly(true);
                    c.setAutoCommit(false);
                    for (String sql : sqls) {
                        try (java.sql.Statement st = c.createStatement()) {
                            st.setEscapeProcessing(false);
                            st.setQueryTimeout(20);
                            try (java.sql.ResultSet rs = st.executeQuery(sql)) { rs.next(); out.add(rs.getLong(1)); }
                        } catch (Exception e) {
                            out.add(safe(e.getMessage(), password));
                        }
                    }
                    c.rollback();
                } catch (Exception e) {
                    while (out.size() < sqls.size()) out.add(safe(e.getMessage(), password));
                }
                return out;
            }).get(60, TimeUnit.SECONDS);
        } catch (Exception e) {
            List<Object> out = new ArrayList<>();
            sqls.forEach(s -> out.add(e instanceof java.util.concurrent.TimeoutException ? "Did not finish within 60 seconds" : "Count failed"));
            return out;
        }
    }

    /**
     * 읽기 전용 조회(딕셔너리 현황 등). sqls 는 SELECT 한 문장씩, 결과는 같은 순서로 행 목록(List&lt;List&lt;Object&gt;&gt;) 또는 오류 문구.
     * 날짜·시각 값은 문자열(ISO)로 바꾼다. 문장마다 20초, 전체 60초, 문장마다 최대 2000행.
     */
    public List<Object> rows(String url, String user, String password, List<String> sqls) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                List<Object> out = new ArrayList<>();
                Driver driver = findDriver(url);
                if (driver == null) { sqls.forEach(s -> out.add("No JDBC driver for this URL")); return out; }
                Properties p = new Properties();
                p.setProperty("user", user);
                p.setProperty("password", password == null ? "" : password);
                try (Connection c = driver.connect(url, p)) {
                    c.setReadOnly(true);
                    c.setAutoCommit(false);
                    for (String sql : sqls) {
                        try (java.sql.Statement st = c.createStatement()) {
                            st.setEscapeProcessing(false);
                            st.setQueryTimeout(20);
                            st.setMaxRows(2000);
                            List<List<Object>> rs = new ArrayList<>();
                            try (java.sql.ResultSet r = st.executeQuery(sql)) {
                                int n = r.getMetaData().getColumnCount();
                                while (r.next()) {
                                    List<Object> row = new ArrayList<>(n);
                                    for (int i = 1; i <= n; i++) row.add(plain(r.getObject(i)));
                                    rs.add(row);
                                }
                            }
                            out.add(rs);
                        } catch (Exception e) {
                            out.add(safe(e.getMessage(), password));
                        }
                    }
                    c.rollback();
                } catch (Exception e) {
                    while (out.size() < sqls.size()) out.add(safe(e.getMessage(), password));
                }
                return out;
            }).get(60, TimeUnit.SECONDS);
        } catch (Exception e) {
            List<Object> out = new ArrayList<>();
            sqls.forEach(s -> out.add(e instanceof java.util.concurrent.TimeoutException ? "Did not finish within 60 seconds" : "Query failed"));
            return out;
        }
    }

    /** JSON 으로 내보낼 수 있는 값으로(드라이버 전용 날짜·숫자 형식). */
    static Object plain(Object v) {
        if (v == null || v instanceof String || v instanceof Boolean) return v;
        if (v instanceof java.sql.Timestamp t) return t.toLocalDateTime().toString();
        if (v instanceof java.sql.Date d) return d.toLocalDate().toString();
        if (v instanceof java.math.BigDecimal b) return b.scale() <= 0 ? (Object) b.longValue() : b.doubleValue();
        if (v instanceof Number n) return n.longValue();
        if (v instanceof java.time.temporal.TemporalAccessor) return v.toString();
        return v.toString();
    }

    private Result connect(String url, String user, String password) {
        Driver driver = findDriver(url);
        if (driver == null) return fail("No JDBC driver accepts this URL. Put the driver jar in " + driverDir + ".");
        Properties p = new Properties();
        p.setProperty("user", user);
        p.setProperty("password", password == null ? "" : password);
        try (Connection c = driver.connect(url, p)) {
            if (c == null || !c.isValid(5)) return fail("Connected, but the connection is not valid.");
            DatabaseMetaData m = c.getMetaData();
            return new Result(true, "Connection succeeded.", m.getDatabaseProductName(), m.getDatabaseProductVersion(), m.getUserName());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private Driver findDriver(String url) {
        ClassLoader loader = driverLoader();
        List<Driver> candidates = new ArrayList<>();
        ServiceLoader.load(Driver.class, loader).forEach(candidates::add);
        for (String cls : KNOWN) {
            try {
                candidates.add((Driver) Class.forName(cls, true, loader).getDeclaredConstructor().newInstance());
            } catch (ReflectiveOperationException | LinkageError ignored) {
                // 그 드라이버 jar 가 없음
            }
        }
        for (Driver d : candidates) {
            try {
                if (d.acceptsURL(url)) return d;
            } catch (Exception ignored) {
                // 다음 후보
            }
        }
        return null;
    }

    private ClassLoader driverLoader() {
        ClassLoader parent = getClass().getClassLoader();
        if (!Files.isDirectory(driverDir)) return parent;
        try (Stream<Path> s = Files.list(driverDir)) {
            URL[] jars = s.filter(f -> f.toString().endsWith(".jar")).map(f -> {
                try { return f.toUri().toURL(); } catch (IOException e) { throw new RuntimeException(e); }
            }).toArray(URL[]::new);
            return jars.length == 0 ? parent : new URLClassLoader(jars, parent);
        } catch (IOException e) {
            return parent;
        }
    }

    private static Result fail(String msg) {
        return new Result(false, msg, null, null, null);
    }

    /** 오류 문구에 비밀번호가 섞여 나오지 않게. */
    static String safe(String msg, String password) {
        if (msg == null) return "";
        return password == null || password.isEmpty() ? msg : msg.replace(password, "***");
    }
}
