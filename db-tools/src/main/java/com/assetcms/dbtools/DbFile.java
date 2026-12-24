package com.assetcms.dbtools;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 저장소 db/ 파일 한 개(구성방안 3.3). asset-cms 서버의 DbPaths 와 같은 규칙이다.
 * objects: db/objects/&lt;스키마&gt;/&lt;종류&gt;/&lt;이름&gt;.sql, changes: V|U&lt;14자리&gt;__설명.sql, admin: A&lt;14자리&gt;__설명.sql
 */
public record DbFile(String path, Kind kind, String schema, String type, String name, String version) {
    public enum Kind { OBJECT, CHANGE_V, CHANGE_U, ADMIN, SEED, TEST, OTHER }

    /** 폴더 종류 → 데이터 사전 OBJECT_TYPE. 여기 없는 종류(table 등)는 objects 에 두지 않는다(changes 로). */
    public static final Map<String, String> OBJECT_TYPES = Map.of(
            "procedure", "PROCEDURE", "function", "FUNCTION", "package", "PACKAGE", "package_body", "PACKAGE BODY",
            "trigger", "TRIGGER", "type", "TYPE", "type_body", "TYPE BODY", "view", "VIEW", "synonym", "SYNONYM");

    private static final Pattern OBJECT = Pattern.compile("^db/objects/([A-Za-z][A-Za-z0-9_$#]*)/([a-z_]+)/([A-Za-z][A-Za-z0-9_$#]*)\\.sql$");
    private static final Pattern CHANGE = Pattern.compile("^db/changes/([VU])(\\d{14})__[A-Za-z0-9_]+\\.sql$");
    /** 스모크 시험: db/tests/&lt;스키마&gt;/&lt;오브젝트 이름&gt;.sql — 그 오브젝트가 바뀌면 함께 돈다. */
    private static final Pattern TEST = Pattern.compile("^db/tests/([A-Za-z][A-Za-z0-9_$#]*)/([A-Za-z][A-Za-z0-9_$#]*)\\.sql$");
    /** 기준 데이터(코드·메뉴): db/seed/R__설명.sql — 바뀔 때마다 다시 실행되므로 MERGE 로 멱등하게. */
    private static final Pattern SEED = Pattern.compile("^db/seed/R__[A-Za-z0-9_]+\\.sql$");
    private static final Pattern ADMIN = Pattern.compile("^db/admin/A(\\d{14})__[A-Za-z0-9_]+\\.sql$");

    /** db/ 밖이거나 README 면 null. 형식이 틀리면 OTHER. */
    public static DbFile of(String path) {
        if (path == null || !path.startsWith("db/") || path.endsWith(".md")) return null;
        if (path.startsWith("db/config/") || path.startsWith("db/meta/")) return null; // 설정·자동 생성 파일: DB 에 넣는 것이 아님
        Matcher m = OBJECT.matcher(path);
        if (m.matches() && OBJECT_TYPES.containsKey(m.group(2))) {
            return new DbFile(path, Kind.OBJECT, m.group(1).toUpperCase(Locale.ROOT), m.group(2), m.group(3).toUpperCase(Locale.ROOT), null);
        }
        m = CHANGE.matcher(path);
        if (m.matches()) return new DbFile(path, m.group(1).equals("V") ? Kind.CHANGE_V : Kind.CHANGE_U, null, null, null, m.group(2));
        m = ADMIN.matcher(path);
        if (m.matches()) return new DbFile(path, Kind.ADMIN, null, null, null, m.group(1));
        if (SEED.matcher(path).matches()) return new DbFile(path, Kind.SEED, null, null, null, null);
        m = TEST.matcher(path);
        if (m.matches()) return new DbFile(path, Kind.TEST, m.group(1).toUpperCase(Locale.ROOT), null, m.group(2).toUpperCase(Locale.ROOT), null);
        return new DbFile(path, Kind.OTHER, null, null, null, null);
    }

    public String objectType() { return type == null ? null : OBJECT_TYPES.get(type); }

    /** 이 오브젝트의 스모크 시험 파일 경로. */
    public String testPath() { return kind == Kind.OBJECT ? "db/tests/" + schema + "/" + name + ".sql" : null; }

    public String key() { return kind == Kind.OBJECT ? schema + "/" + type + "/" + name : null; }

    /** 패키지 명세 → 본문 순서가 되도록 적용 순서 값. */
    public int applyOrder() {
        if (kind != Kind.OBJECT) return 9;
        return switch (type) {
            case "type", "synonym" -> 0;
            case "package" -> 1;
            case "function", "procedure" -> 2;
            case "view" -> 3;
            case "package_body", "type_body" -> 4;
            case "trigger" -> 5;
            default -> 6;
        };
    }

    /** U 파일의 짝 V 파일 경로(같은 설명). */
    public String pairPath() {
        if (kind == Kind.CHANGE_V) return path.replaceFirst("db/changes/V", "db/changes/U");
        if (kind == Kind.CHANGE_U) return path.replaceFirst("db/changes/U", "db/changes/V");
        return null;
    }
}
