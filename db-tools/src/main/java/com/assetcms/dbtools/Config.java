package com.assetcms.dbtools;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * 설정은 환경변수 → 설정 파일 순으로 읽는다. 접속 정보는 저장소 안에 두지 않는다.
 * 설정 파일 기본 위치: ~/.asset-cms/db.properties (키 이름은 환경변수와 같다).
 *
 * 접속 묶음은 접두어로 고른다. asset-cms 관리 화면의 "Actions 비밀값 반영"이 만드는 이름과 같다:
 *   &lt;접두어&gt;_JDBC_URL, &lt;접두어&gt;_USER, &lt;접두어&gt;_PASSWORD, &lt;접두어&gt;_SCHEMA_MAP
 * 예: DB_WORK_*(공용 작업 스키마), DB_CI_*(CI 스키마), DB_DEV_*(기준 스키마), DB_PROD_*(운영)
 */
public final class Config {
    private final Properties file = new Properties();

    public Config(Path configFile) {
        Path f = configFile != null ? configFile : Path.of(System.getProperty("user.home"), ".asset-cms", "db.properties");
        if (Files.isRegularFile(f)) {
            try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                file.load(r);
            } catch (IOException e) {
                throw new ToolException("설정 파일을 읽을 수 없습니다: " + f);
            }
        }
    }

    public String get(String name) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) v = file.getProperty(name);
        return v == null || v.isBlank() ? null : v.strip();
    }

    public String require(String name) {
        String v = get(name);
        if (v == null) throw new ToolException(name + " 설정이 없습니다(환경변수 또는 ~/.asset-cms/db.properties).");
        return v;
    }

    /** 접두어 하나의 접속 정보. */
    public Target target(String prefix) {
        String url = require(prefix + "_JDBC_URL");
        if (!url.startsWith("jdbc:")) throw new ToolException(prefix + "_JDBC_URL 은 jdbc: 로 시작해야 합니다.");
        String map = get(prefix + "_SCHEMA_MAP");
        if (map == null) map = get("DB_SCHEMA_MAP");
        return new Target(prefix, url, require(prefix + "_USER"), require(prefix + "_PASSWORD"), SchemaMap.parse(map));
    }

    /** 접속 없이 스키마 대응만(개인 덧씌움에서 공용 스키마 이름을 알 때). */
    public SchemaMap schemaMap(String prefix) {
        String map = get(prefix + "_SCHEMA_MAP");
        if (map == null) map = get("DB_SCHEMA_MAP");
        return SchemaMap.parse(map);
    }

    public boolean has(String prefix) {
        return get(prefix + "_JDBC_URL") != null;
    }

    /** 비밀번호는 toString 에 나오지 않는다. */
    public record Target(String prefix, String url, String user, String password, SchemaMap schemas) {
        @Override
        public String toString() {
            return prefix + "(" + user + "@" + url + ")";
        }
    }
}
