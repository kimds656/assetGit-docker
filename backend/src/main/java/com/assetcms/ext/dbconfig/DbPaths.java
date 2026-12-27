package com.assetcms.ext.dbconfig;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 저장소 db/ 폴더 규칙(구성방안 3.3).
 * <pre>
 * db/objects/&lt;스키마&gt;/&lt;종류&gt;/&lt;이름&gt;.sql   → 선점 키 "스키마/종류/이름" (예: ICAM/procedure/SR_XXX)
 * db/changes/V&lt;시각14자리&gt;__설명.sql · U…   표·인덱스·데이터, 되돌리기 짝
 * db/admin/A&lt;시각14자리&gt;__설명.sql          계정·스키마·권한 (dba 승인)
 * db/changes/V…__risk_설명.sql               파괴적 변경(DROP·TRUNCATE 등), dba 승인
 * db/seed/R__설명.sql                         기준 데이터(코드·메뉴), 바뀔 때마다 다시 실행 → MERGE 로 멱등하게
 * db/tests/&lt;스키마&gt;/&lt;오브젝트 이름&gt;.sql      스모크 시험(db-pr 이 CI 스키마에서 실행하고 되돌림)
 * db/meta/                                   자동 생성
 * </pre>
 */
public final class DbPaths {
    public enum Kind { OBJECT, CHANGE, ADMIN, SEED, TEST, META, CONFIG, OTHER }

    /** 파일 하나의 분류. key 는 OBJECT 일 때만, version·undo 는 CHANGE 일 때만. */
    public record DbFile(String path, Kind kind, String key, String version, boolean undo, boolean wellFormed) {}

    static final Pattern NAME = Pattern.compile("^[A-Za-z][A-Za-z0-9_$#]{0,127}$");
    static final Pattern TYPE = Pattern.compile("^[a-z][a-z_]{1,29}$");
    private static final Pattern OBJECT = Pattern.compile("^db/objects/([^/]+)/([^/]+)/([^/]+)\\.sql$");
    private static final Pattern CHANGE = Pattern.compile("^db/changes/([VU])(\\d{14})__[A-Za-z0-9_]+\\.sql$");
    private static final Pattern RISK = Pattern.compile("^db/changes/[VU]\\d{14}__risk_[A-Za-z0-9_]+\\.sql$");
    private static final Pattern TEST = Pattern.compile("^db/tests/[A-Za-z][A-Za-z0-9_$#]*/[A-Za-z][A-Za-z0-9_$#]*\\.sql$");
    private static final Pattern ADMIN = Pattern.compile("^db/admin/A\\d{14}__[A-Za-z0-9_]+\\.sql$");

    private DbPaths() {}

    /** db/ 밖이면 null. */
    public static DbFile classify(String path) {
        if (path == null || !path.startsWith("db/")) return null;
        if (path.startsWith("db/objects/")) {
            Matcher m = OBJECT.matcher(path);
            if (m.matches() && NAME.matcher(m.group(1)).matches() && TYPE.matcher(m.group(2)).matches() && NAME.matcher(m.group(3)).matches()) {
                return new DbFile(path, Kind.OBJECT, key(m.group(1), m.group(2), m.group(3)), null, false, true);
            }
            return new DbFile(path, Kind.OBJECT, null, null, false, false);
        }
        if (path.startsWith("db/changes/")) {
            Matcher m = CHANGE.matcher(path);
            return m.matches()
                    ? new DbFile(path, Kind.CHANGE, null, m.group(2), m.group(1).equals("U"), true)
                    : new DbFile(path, Kind.CHANGE, null, null, false, false);
        }
        if (path.startsWith("db/admin/")) return new DbFile(path, Kind.ADMIN, null, null, false, ADMIN.matcher(path).matches());
        if (path.startsWith("db/seed/")) return new DbFile(path, Kind.SEED, null, null, false, path.matches("^db/seed/R__[A-Za-z0-9_]+\\.sql$"));
        if (path.startsWith("db/tests/")) return new DbFile(path, Kind.TEST, null, null, false, TEST.matcher(path).matches());
        if (path.startsWith("db/meta/")) return new DbFile(path, Kind.META, null, null, false, true);
        if (path.startsWith("db/config/")) return new DbFile(path, Kind.CONFIG, null, null, false, path.matches("^db/config/(masking|reload-exclude|data-rules)\\.txt$"));
        if (path.equals("db/README.md")) return null;
        return new DbFile(path, Kind.OTHER, null, null, false, false);
    }

    /** 파괴적 변경 표시가 붙은 변경 스크립트(CODEOWNERS 로 dba 승인). */
    public static boolean risky(String path) { return path != null && RISK.matcher(path).matches(); }

    /** 선점 키 표준형: 스키마·이름은 대문자, 종류는 소문자. 형식이 틀리면 null. */
    public static String key(String schema, String type, String name) {
        if (schema == null || type == null || name == null) return null;
        String t = type.toLowerCase(Locale.ROOT);
        if (!NAME.matcher(schema).matches() || !TYPE.matcher(t).matches() || !NAME.matcher(name).matches()) return null;
        return schema.toUpperCase(Locale.ROOT) + "/" + t + "/" + name.toUpperCase(Locale.ROOT);
    }

    /** "ICAM/procedure/SR_XXX" 같은 입력을 표준형으로. 틀리면 null. */
    public static String normalizeKey(String key) {
        if (key == null) return null;
        String[] p = key.strip().split("/");
        return p.length == 3 ? key(p[0], p[1], p[2]) : null;
    }
}
