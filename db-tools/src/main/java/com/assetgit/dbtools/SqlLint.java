package com.assetgit.dbtools;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 위험 구문 검사(파일 내용만 보는 검사, DB 접속 없음). db apply·db-pr 이 파일 규칙 다음에 돈다.
 * <ul>
 *   <li>V 변경 스크립트: DROP TABLE·DROP COLUMN·TRUNCATE·DROP USER → 파일 이름이 V…__risk_….sql 일 때만 허용
 *       (CODEOWNERS 로 dba 승인 필수). GRANT ALL 은 금지. WHERE 없는 UPDATE·DELETE 는 오류(열 옮기기처럼 맞는 경우 "-- @lint-allow no-where: 사유").</li>
 *   <li>코드 오브젝트: 새로 늘어난 COMMIT·ROLLBACK·PRAGMA AUTONOMOUS_TRANSACTION·동적 DROP/TRUNCATE 는 오류.
 *       꼭 필요하면 파일에 "-- @lint-allow commit: 사유" 처럼 적는다(경고로 바뀌고 검토자가 본다). 원래 있던 것은 늘지 않으면 통과.</li>
 *   <li>V 의 호환 안 되는 표 변경(기본값 없는 NOT NULL 추가, MODIFY, 이름 바꾸기)은 경고. risk 파일과 함께
 *       개인 push(db-me)로는 공용 작업 스키마에 넣지 않고, 병합(dba·db-approvers 승인) 때 넣는다({@link #holdReasons}).</li>
 *   <li>열 목록 없는 INSERT(… VALUES (…) / … SELECT)는 표에 열이 늘면 깨지므로 경고(코드 오브젝트는 새로 늘어난 것만).</li>
 *   <li>U 스크립트는 되돌리기라 DROP 이 자연스러워 GRANT ALL 만 본다.</li>
 * </ul>
 * 주석·문자열 안의 낱말은 보지 않는다(동적 SQL 규칙만 문자열을 본다).
 */
public final class SqlLint {
    public enum Level { ERROR, WARN }

    public record Finding(Level level, String rule, String message) {}

    /** 위험 V 스크립트 이름 표시. CODEOWNERS 의 ^db/changes/V\d{14}__risk_ 줄과 같아야 한다. */
    static final Pattern RISK_FILE = Pattern.compile("^db/changes/V\\d{14}__risk_[A-Za-z0-9_]+\\.sql$");
    private static final Pattern ALLOW = Pattern.compile("(?im)^\\s*--\\s*@lint-allow\\s+([a-z-]+)\\s*:?\\s*(.*)$");

    private static final Pattern DROP_TABLE = Pattern.compile("^\\s*DROP\\s+TABLE\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DROP_COLUMN = Pattern.compile("^\\s*ALTER\\s+TABLE\\b.*\\bDROP\\s+(COLUMN\\b|\\()", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TRUNCATE = Pattern.compile("^\\s*TRUNCATE\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DROP_USER = Pattern.compile("^\\s*DROP\\s+(USER|TABLESPACE)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern GRANT_ALL = Pattern.compile("^\\s*GRANT\\s+ALL\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern UPD_DEL = Pattern.compile("^\\s*(UPDATE|DELETE)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern WHERE = Pattern.compile("\\bWHERE\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ALTER_TABLE = Pattern.compile("^\\s*ALTER\\s+TABLE\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ADD = Pattern.compile("\\bADD\\b", Pattern.CASE_INSENSITIVE);
    /** "IS NOT NULL"(검사 제약 안)은 빼고 열 정의의 NOT NULL 만. */
    private static final Pattern NOT_NULL = Pattern.compile("(?<!\\bIS\\s{1,5})\\bNOT\\s+NULL\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DEFAULT = Pattern.compile("\\bDEFAULT\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern MODIFY = Pattern.compile("\\bMODIFY\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern RENAME = Pattern.compile("^\\s*(ALTER\\s+TABLE\\b.*\\bRENAME\\b|RENAME\\b)", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    /** 열 목록 없는 INSERT: INSERT INTO 표 [별칭] VALUES ( … ) 또는 SELECT·WITH. "VALUES 레코드"(PL/SQL 행 변수)는 뺀다. */
    static final Pattern INSERT_NO_COLS = Pattern.compile(
            "\\bINSERT\\s+INTO\\s+[A-Za-z0-9_$#.\"]+(?:\\s+[A-Za-z][A-Za-z0-9_$#]*)?\\s+(?:VALUES\\s*\\(|SELECT\\b|WITH\\b)", Pattern.CASE_INSENSITIVE);

    private static final Pattern COMMIT = Pattern.compile("\\bCOMMIT\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ROLLBACK = Pattern.compile("\\bROLLBACK\\b(?!\\s+TO\\b)", Pattern.CASE_INSENSITIVE);
    private static final Pattern AUTONOMOUS = Pattern.compile("\\bPRAGMA\\s+AUTONOMOUS_TRANSACTION\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DYNAMIC_DDL = Pattern.compile("\\bEXECUTE\\s+IMMEDIATE\\s+'\\s*(DROP|TRUNCATE)\\b", Pattern.CASE_INSENSITIVE);

    /** 커밋·되돌리기를 볼 코드 종류(명세·뷰·동의어·타입 명세는 실행문이 없다). */
    static final Set<String> BODY_TYPES = Set.of("procedure", "function", "package_body", "trigger", "type_body");

    private SqlLint() {}

    /** V 스크립트 검사. */
    public static List<Finding> change(String path, String text) {
        List<Finding> out = new ArrayList<>();
        boolean risky = RISK_FILE.matcher(path).matches();
        boolean allAllowed = allowed(text).contains("no-where");
        int n = 0;
        for (String raw : SqlScript.split(text)) {
            n++;
            String s = strip(raw, false);
            String which = which(s);
            if (which != null) {
                if (risky) out.add(new Finding(Level.WARN, "destructive", "문장 " + n + ": " + which + " — 데이터가 사라지는 변경입니다(risk 파일, dba 승인 대상)."));
                else out.add(new Finding(Level.ERROR, "destructive", "문장 " + n + ": " + which + " 문은 V…__risk_설명.sql 이름의 파일에만 둡니다(dba 승인 필수)."));
            }
            if (GRANT_ALL.matcher(s).find()) out.add(new Finding(Level.ERROR, "grant-all", "문장 " + n + ": GRANT ALL 은 쓰지 않습니다. 필요한 권한만 주세요(권한은 db/admin)."));
            if (UPD_DEL.matcher(s).find() && !WHERE.matcher(s).find()) {
                String m = "문장 " + n + ": WHERE 없는 " + UPD_DEL.matcher(s).results().findFirst().map(r -> r.group(1).toUpperCase(Locale.ROOT)).orElse("") + " 입니다";
                // 열 옮기기처럼 모든 행을 고치는 것이 맞을 때: 파일에 "-- @lint-allow no-where: 사유"
                if (allAllowed) out.add(new Finding(Level.WARN, "no-where", m + "(@lint-allow no-where — 검토자가 사유를 확인)."));
                else out.add(new Finding(Level.ERROR, "no-where", m + ". 모든 행을 고치는 것이 맞으면 파일에 \"-- @lint-allow no-where: 사유\" 를 적으세요."));
            }
            String br = breaking(s);
            if (br != null) out.add(new Finding(Level.WARN, "breaking", "문장 " + n + ": " + br + " — 공용 작업 스키마를 쓰는 모두에게 영향이 있어 개인 push 로는 공용에 넣지 않고 병합 때 넣습니다."));
            if (INSERT_NO_COLS.matcher(s).find()) out.add(insertNoCols("문장 " + n + ": "));
        }
        return out;
    }

    /** 호환 안 되는 표 변경이면 그 설명, 아니면 null(문장 하나, 주석·문자열을 지운 것). */
    static String breaking(String s) {
        if (!ALTER_TABLE.matcher(s).find()) return RENAME.matcher(s).find() ? "이름 바꾸기(RENAME)" : null;
        if (RENAME.matcher(s).find()) return "이름 바꾸기(RENAME)";
        if (MODIFY.matcher(s).find()) return "열 정의 바꾸기(MODIFY)";
        if (ADD.matcher(s).find() && NOT_NULL.matcher(s).find() && !DEFAULT.matcher(s).find()) return "기본값 없는 NOT NULL 열 추가(기존 INSERT 가 깨짐)";
        return null;
    }

    /**
     * 개인 push(db-me)로 공용 작업 스키마에 넣지 않을 V 의 사유(없으면 빈 목록): risk 파일(DROP·TRUNCATE 등 dba 승인 대상),
     * 호환 안 되는 표 변경. 이런 V 는 PR(db-pr 이 CI 스키마에서 시험) → 승인 → 병합 때 db-deploy-dev 가 공용에 넣는다.
     */
    public static List<String> holdReasons(String path, String text) {
        List<String> out = new ArrayList<>();
        if (RISK_FILE.matcher(path).matches()) out.add("데이터가 사라지는 변경(risk 파일, dba 승인 대상)");
        for (String raw : SqlScript.split(text)) {
            String br = breaking(strip(raw, false));
            if (br != null && !out.contains(br)) out.add(br);
        }
        return out;
    }

    private static Finding insertNoCols(String where) {
        return new Finding(Level.WARN, "insert-columns", where + "열 목록 없는 INSERT 입니다. 표에 열이 늘면 깨지므로 INSERT INTO 표 (열, …) 처럼 열을 적으세요.");
    }

    private static final Pattern TEST_FORBIDDEN = Pattern.compile("^\\s*(COMMIT|CREATE|ALTER|DROP|TRUNCATE|GRANT|REVOKE|RENAME)\\b", Pattern.CASE_INSENSITIVE);

    /** 스모크 시험 검사: 끝나면 되돌리므로 COMMIT·DDL(자동 커밋)은 쓰지 않는다. */
    public static List<Finding> test(String text) {
        List<Finding> out = new ArrayList<>();
        int n = 0;
        for (String raw : SqlScript.split(text)) {
            n++;
            String s = strip(raw, false);
            Matcher m = TEST_FORBIDDEN.matcher(s);
            if (m.find()) out.add(new Finding(Level.ERROR, "test-commit", "문장 " + n + ": 시험에서는 " + m.group(1).toUpperCase(Locale.ROOT) + " 문을 쓰지 않습니다(끝나면 되돌리는데 DDL·COMMIT 은 되돌릴 수 없음)."));
            else if (count(COMMIT, s) > 0) out.add(new Finding(Level.ERROR, "test-commit", "문장 " + n + ": 시험 블록 안에 COMMIT 이 있습니다."));
        }
        return out;
    }

    private static final Pattern SEED_DDL = Pattern.compile("^\\s*(CREATE|ALTER|DROP|TRUNCATE|GRANT|REVOKE|RENAME)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern INSERT = Pattern.compile("^\\s*INSERT\\b", Pattern.CASE_INSENSITIVE);

    /** 기준 데이터(db/seed/R__) 검사: 데이터만(DDL 금지), WHERE 없는 UPDATE·DELETE 금지, 그냥 INSERT 는 두 번 돌면 겹치므로 MERGE 권장. */
    public static List<Finding> seed(String text) {
        List<Finding> out = new ArrayList<>();
        int n = 0;
        for (String raw : SqlScript.split(text)) {
            n++;
            String s = strip(raw, false);
            Matcher d = SEED_DDL.matcher(s);
            if (d.find()) out.add(new Finding(Level.ERROR, "seed-ddl", "문장 " + n + ": 기준 데이터 파일에는 " + d.group(1).toUpperCase(Locale.ROOT) + " 문을 쓰지 않습니다(구조 변경은 V 로)."));
            if (UPD_DEL.matcher(s).find() && !WHERE.matcher(s).find()) out.add(new Finding(Level.ERROR, "no-where", "문장 " + n + ": WHERE 없는 UPDATE·DELETE 입니다."));
            if (INSERT_NO_COLS.matcher(s).find()) out.add(insertNoCols("문장 " + n + ": "));
            if (INSERT.matcher(s).find()) out.add(new Finding(Level.WARN, "seed-insert", "문장 " + n + ": INSERT 는 다시 실행하면 행이 겹칩니다. MERGE INTO … WHEN NOT MATCHED THEN INSERT 로 쓰세요."));
            if (COMMIT.matcher(s).find() && s.strip().toUpperCase(Locale.ROOT).startsWith("COMMIT")) out.add(new Finding(Level.WARN, "seed-commit", "문장 " + n + ": COMMIT 은 쓰지 않아도 됩니다(도구가 문장마다 커밋)."));
        }
        return out;
    }

    /** U 스크립트 검사(되돌리기라 DROP 은 허용). */
    public static List<Finding> undo(String text) {
        List<Finding> out = new ArrayList<>();
        int n = 0;
        for (String raw : SqlScript.split(text)) {
            n++;
            if (GRANT_ALL.matcher(strip(raw, false)).find()) out.add(new Finding(Level.ERROR, "grant-all", "문장 " + n + ": GRANT ALL 은 쓰지 않습니다."));
        }
        return out;
    }

    /**
     * 코드 오브젝트 검사. before 는 기준 브랜치 원문(새 파일이면 null) — 원래 있던 COMMIT 등은 늘지 않으면 통과.
     * @param folderType db/objects 의 종류 폴더 이름(procedure·package_body …)
     */
    public static List<Finding> object(String folderType, String text, String before) {
        List<Finding> out = new ArrayList<>();
        if (!BODY_TYPES.contains(folderType)) return out;
        Set<String> allowed = allowed(text);
        String now = strip(text, false), was = before == null ? "" : strip(before, false);
        String nowS = strip(text, true), wasS = before == null ? "" : strip(before, true);
        rule(out, allowed, "commit", "COMMIT", count(COMMIT, now), count(COMMIT, was));
        rule(out, allowed, "rollback", "ROLLBACK", count(ROLLBACK, now), count(ROLLBACK, was));
        rule(out, allowed, "autonomous", "PRAGMA AUTONOMOUS_TRANSACTION", count(AUTONOMOUS, now), count(AUTONOMOUS, was));
        rule(out, allowed, "dynamic-ddl", "EXECUTE IMMEDIATE 'DROP/TRUNCATE …'", count(DYNAMIC_DDL, nowS), count(DYNAMIC_DDL, wasS));
        int ins = count(INSERT_NO_COLS, now) - count(INSERT_NO_COLS, was);
        if (ins > 0) out.add(insertNoCols(ins + "곳 늘었습니다: "));
        return out;
    }

    private static void rule(List<Finding> out, Set<String> allowed, String id, String what, int now, int was) {
        if (now <= was) return;
        String m = what + " 문이 " + (now - was) + "곳 늘었습니다";
        if (allowed.contains(id)) out.add(new Finding(Level.WARN, id, m + "(@lint-allow " + id + " — 검토자가 사유를 확인)."));
        else out.add(new Finding(Level.ERROR, id, m + ". 트랜잭션은 부르는 쪽이 정합니다. 꼭 필요하면 파일에 \"-- @lint-allow " + id + ": 사유\" 를 적으세요."));
    }

    // ------------------------------------------------------------ 계약(시그니처)

    private static final Pattern HEAD = Pattern.compile(
            "^\\s*(CREATE\\s+(OR\\s+REPLACE\\s+)?)?((NON)?EDITIONABLE\\s+)?(PROCEDURE|FUNCTION)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern IS_AS = Pattern.compile("\\b(IS|AS)\\b", Pattern.CASE_INSENSITIVE);
    /** 부르는 쪽이 보는 모양: 프로시저·함수의 머리(파라미터·RETURN), 패키지·타입 명세 전체. */
    static final Set<String> CONTRACT_TYPES = Set.of("procedure", "function", "package", "type");

    /**
     * 부르는 쪽이 보는 모양(계약)을 비교용 한 줄로. 주석·공백 차이는 무시한다. 볼 수 없는 종류면 null.
     * 프로시저·함수: 이름부터 첫 IS/AS 앞까지(괄호 밖). 패키지·타입 명세: 전체.
     */
    static String signature(String folderType, String text) {
        if (text == null || !CONTRACT_TYPES.contains(folderType)) return null;
        String t = strip(text, true);
        if (folderType.equals("package") || folderType.equals("type")) return squash(Source.normalize(t));
        Matcher h = HEAD.matcher(t);
        if (!h.find()) return null;
        int depth = 0;
        for (int i = h.end(); i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '\'') { int j = t.indexOf('\'', i + 1); i = j < 0 ? t.length() : j; continue; }
            if (c == '(') depth++;
            else if (c == ')') depth--;
            else if (depth == 0 && (c == 'I' || c == 'i' || c == 'A' || c == 'a')) {
                Matcher m = IS_AS.matcher(t).region(i, t.length());
                if (m.lookingAt() && (i == 0 || !Character.isLetterOrDigit(t.charAt(i - 1)) && t.charAt(i - 1) != '_')) {
                    return squash(t.substring(h.start(5), i));
                }
            }
        }
        return null;
    }

    /** 계약이 바뀌었는지. 새 파일·지운 파일·볼 수 없는 종류면 null. */
    public static Finding contract(String folderType, String text, String before) {
        if (before == null || text == null) return null;
        String a = signature(folderType, before), b = signature(folderType, text);
        if (a == null || b == null || a.equals(b)) return null;
        String what = folderType.equals("package") || folderType.equals("type") ? "명세가" : "파라미터·반환형이";
        return new Finding(Level.WARN, "contract", what + " 바뀌었습니다(호출 계약 변경). 화면·배치·다른 DB 코드의 호출부를 함께 고쳤는지 확인하세요. 전: "
                + cut(a) + " / 후: " + cut(b));
    }

    private static String squash(String s) {
        return s.replaceAll("\\s+", " ").replaceAll("\\s*([(),;])\\s*", "$1").strip().toUpperCase(Locale.ROOT);
    }

    private static String cut(String s) { return s.length() > 160 ? s.substring(0, 160) + "…" : s; }

    /** 파일에 적힌 @lint-allow 규칙 이름들. */
    static Set<String> allowed(String text) {
        Set<String> out = new HashSet<>();
        Matcher m = ALLOW.matcher(text);
        while (m.find()) out.add(m.group(1).toLowerCase(Locale.ROOT));
        return out;
    }

    private static String which(String s) {
        if (DROP_TABLE.matcher(s).find()) return "DROP TABLE";
        if (DROP_COLUMN.matcher(s).find()) return "DROP COLUMN";
        if (TRUNCATE.matcher(s).find()) return "TRUNCATE";
        if (DROP_USER.matcher(s).find()) return "DROP USER/TABLESPACE";
        return null;
    }

    private static int count(Pattern p, String s) {
        return (int) p.matcher(s).results().count();
    }

    /**
     * 주석을 지우고(줄바꿈은 남김), keepStrings 가 아니면 문자열 안도 비운다('' 만 남김).
     * q'[...]' 같은 대체 따옴표는 다루지 않는다.
     */
    static String strip(String t, boolean keepStrings) {
        StringBuilder out = new StringBuilder(t.length());
        int i = 0;
        while (i < t.length()) {
            char c = t.charAt(i);
            char n = i + 1 < t.length() ? t.charAt(i + 1) : '\0';
            if (c == '-' && n == '-') {
                while (i < t.length() && t.charAt(i) != '\n') i++;
                continue;
            }
            if (c == '/' && n == '*') {
                int e = t.indexOf("*/", i + 2);
                int stop = e < 0 ? t.length() : e + 2;
                for (int k = i; k < stop; k++) if (t.charAt(k) == '\n') out.append('\n');
                out.append(' ');
                i = stop;
                continue;
            }
            if (c == '\'') {
                int j = i + 1;
                while (j < t.length()) {
                    if (t.charAt(j) == '\'') {
                        if (j + 1 < t.length() && t.charAt(j + 1) == '\'') { j += 2; continue; }
                        break;
                    }
                    j++;
                }
                int stop = Math.min(t.length(), j + 1);
                if (keepStrings) out.append(t, i, stop);
                else out.append("''");
                i = stop;
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }
}
