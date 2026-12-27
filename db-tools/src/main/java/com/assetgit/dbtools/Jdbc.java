package com.assetgit.dbtools;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.SQLException;
import java.util.List;
import java.util.Properties;
import java.util.ServiceLoader;
import java.util.stream.Stream;

/** 드라이버 폴더(DB_DRIVER_DIR)의 jar 로 접속한다. DB 드라이버(Tibero·Oracle·PostgreSQL)는 도구에 넣지 않는다. */
public final class Jdbc {
    private static final List<String> KNOWN = List.of("com.tmax.tibero.jdbc.TbDriver", "oracle.jdbc.OracleDriver", "org.postgresql.Driver");

    private Jdbc() {}

    public static Connection connect(Config.Target t, String driverDir) {
        Driver d = driver(t.url(), driverDir);
        Properties p = new Properties();
        p.setProperty("user", t.user());
        p.setProperty("password", t.password());
        try {
            Connection c = d.connect(t.url(), p);
            if (c == null) throw new ToolException(t.prefix() + ": 이 주소를 받는 드라이버가 없습니다.");
            c.setAutoCommit(true);
            return c;
        } catch (SQLException e) {
            throw new ToolException(t.prefix() + " 접속 실패: " + safe(e.getMessage(), t.password()));
        }
    }

    private static Driver driver(String url, String driverDir) {
        ClassLoader cl = Jdbc.class.getClassLoader();
        if (driverDir != null) {
            try (Stream<Path> s = Files.list(Path.of(driverDir))) {
                URL[] jars = s.filter(f -> f.toString().endsWith(".jar")).map(f -> {
                    try { return f.toUri().toURL(); } catch (IOException e) { throw new ToolException(e.getMessage()); }
                }).toArray(URL[]::new);
                cl = new URLClassLoader(jars, cl);
            } catch (IOException e) {
                throw new ToolException("드라이버 폴더를 읽을 수 없습니다: " + driverDir);
            }
        }
        for (Driver d : ServiceLoader.load(Driver.class, cl)) {
            try { if (d.acceptsURL(url)) return d; } catch (SQLException ignored) { }
        }
        for (String name : KNOWN) {
            try {
                Driver d = (Driver) Class.forName(name, true, cl).getDeclaredConstructor().newInstance();
                if (d.acceptsURL(url)) return d;
            } catch (ReflectiveOperationException | SQLException | LinkageError ignored) { }
        }
        throw new ToolException("JDBC 드라이버가 없습니다. DB_DRIVER_DIR 폴더에 대상 DB(Tibero·Oracle·PostgreSQL) 드라이버 jar 를 두세요.");
    }

    static String safe(String msg, String password) {
        if (msg == null) return "";
        return password == null || password.isEmpty() ? msg : msg.replace(password, "****");
    }
}
