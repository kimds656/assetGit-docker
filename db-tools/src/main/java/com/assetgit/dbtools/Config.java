package com.assetgit.dbtools;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * 설정은 환경변수 → 설정 파일 순으로 읽는다. 접속 정보는 저장소 안에 두지 않는다.
 * 설정 파일 기본 위치: ~/.assetgit/db.properties (키 이름은 환경변수와 같다).
 *
 * 접속 묶음은 접두어로 고른다. assetGit 관리 화면의 "Actions 비밀값 반영"이 만드는 이름과 같다:
 *   &lt;접두어&gt;_JDBC_URL, &lt;접두어&gt;_USER, &lt;접두어&gt;_PASSWORD, &lt;접두어&gt;_SCHEMA_MAP
 * 예: DB_WORK_*(공용 작업 스키마), DB_CI_*(CI 스키마), DB_DEV_*(기준 스키마), DB_PROD_*(운영)
 */
public final class Config {
    private final Properties file = new Properties();

    public Config(Path configFile) {
        Path f = configFile != null ? configFile : defaultFile();
        if (Files.isRegularFile(f)) {
            try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                file.load(r);
            } catch (IOException e) {
                throw new ToolException("설정 파일을 읽을 수 없습니다: " + f);
            }
        }
    }

    /** ~/.assetgit/db.properties, 없으면 예전 이름 ~/.asset-cms/db.properties. */
    private static Path defaultFile() {
        Path home = Path.of(System.getProperty("user.home"));
        Path f = home.resolve(".assetgit").resolve("db.properties");
        Path old = home.resolve(".asset-cms").resolve("db.properties");
        return !Files.isRegularFile(f) && Files.isRegularFile(old) ? old : f;
    }

    public String get(String name) {
        String v = raw(name);
        // 예전 이름(ASSET_CMS_*)도 읽는다: 이미 만든 저장소의 워크플로·설정 파일
        if (v == null && name.startsWith("ASSETGIT_")) v = raw("ASSET_CMS_" + name.substring("ASSETGIT_".length()));
        return v;
    }

    private String raw(String name) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) v = file.getProperty(name);
        return v == null || v.isBlank() ? null : v.strip();
    }

    public String require(String name) {
        String v = get(name);
        if (v == null) throw new ToolException(name + " 설정이 없습니다(환경변수 또는 ~/.assetgit/db.properties).");
        return v;
    }

    /** 접두어 하나의 접속 정보. */
    public Target target(String prefix) {
        String url = require(prefix + "_JDBC_URL");
        if (!url.startsWith("jdbc:")) throw new ToolException(prefix + "_JDBC_URL 은 jdbc: 로 시작해야 합니다.");
        return new Target(prefix, url, require(prefix + "_USER"), require(prefix + "_PASSWORD"), schemaMap(prefix));
    }

    private static final java.util.regex.Pattern ID = java.util.regex.Pattern.compile("[A-Za-z0-9_]{1,24}");

    /**
     * 개인 스키마 아이디(DB_ME_ID). 서버 실행기에서는 push 한 사람의 Gitea 아이디가 들어온다.
     * 스키마 대응의 {ID} 자리에 대문자로 들어간다(예: DB_ME_SCHEMA_MAP=ICAM=ICAM_{ID}, DB_ME_ID=dev01 → ICAM_DEV01).
     */
    public String meId() {
        String id = get("DB_ME_ID");
        if (id == null) return null;
        if (!ID.matcher(id).matches()) throw new ToolException("DB_ME_ID 는 영문·숫자·_ 24자 이하입니다: " + id);
        return id.toUpperCase(java.util.Locale.ROOT);
    }

    /** 접속 없이 스키마 대응만(개인 덧씌움에서 공용 스키마 이름을 알 때). */
    public SchemaMap schemaMap(String prefix) {
        String map = get(prefix + "_SCHEMA_MAP");
        if (map == null) map = get("DB_SCHEMA_MAP");
        if (map != null && map.contains("{ID}")) {
            String id = meId();
            if (id == null) throw new ToolException(prefix + "_SCHEMA_MAP 에 {ID} 가 있는데 DB_ME_ID 가 없습니다.");
            map = map.replace("{ID}", id);
        }
        return SchemaMap.parse(map);
    }

    public boolean has(String prefix) {
        return get(prefix + "_JDBC_URL") != null;
    }

    /**
     * 두 접속 묶음이 같은 서버(같은 DB)인지. 서버 배치는 assetGit 의 DB 접속 정보(용도별 JDBC 주소)로 정한다.
     * 주소의 매개변수(? ; 뒤)를 뺀 나머지가 같으면 같은 서버. 한쪽이 설정되지 않았으면 같은 서버로 본다(예전 한 서버 구성).
     * 같은 서버를 다른 이름(IP·호스트명)으로 적으면 다른 서버로 보아 느린 방식으로 복사한다(틀려도 안전한 쪽).
     */
    public boolean sameServer(String a, String b) {
        if (!has(a) || !has(b)) return true;
        return serverKey(get(a + "_JDBC_URL")).equals(serverKey(get(b + "_JDBC_URL")));
    }

    static String serverKey(String url) {
        String u = url.strip().toLowerCase(java.util.Locale.ROOT);
        int cut = u.length();
        for (char ch : new char[]{'?', ';'}) { int i = u.indexOf(ch); if (i >= 0) cut = Math.min(cut, i); }
        u = u.substring(0, cut);
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    /** 비밀번호는 toString 에 나오지 않는다. */
    public record Target(String prefix, String url, String user, String password, SchemaMap schemas) {
        @Override
        public String toString() {
            return prefix + "(" + user + "@" + url + ")";
        }
    }
}
