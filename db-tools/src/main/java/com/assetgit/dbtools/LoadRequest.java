package com.assetgit.dbtools;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 시험 데이터 적재 요청(개발 DB 기준 스키마 → 공용 작업 스키마, 조건에 맞는 행만). db/admin 요청 파일의 주석 지시:
 * <pre>
 * -- @work-op load
 * -- @load TB_SETTLE WHERE SETTLE_YM = '202612' AND CUST_ID = 'C001'
 * -- @load ICAM.TB_SETTLE_DTL WHERE SETTLE_NO IN (SELECT SETTLE_NO FROM ICAM.TB_SETTLE WHERE SETTLE_YM = '202612')
 * </pre>
 * 줄 순서대로 넣는다(부모 표를 먼저). 조건은 원본에서 SELECT 할 때 그대로 쓰고, 원문 스키마 이름(ICAM.)은 원본 스키마 이름으로 바꾼다.
 * 조건은 SELECT 하나의 WHERE 만: ';'·주석·DB 링크(@)·데이터를 바꾸는 말·패키지 호출은 받지 않는다(문자열 안은 괜찮음).
 * assetGit 서버(요청 화면)도 같은 규칙으로 미리 검사한다.
 */
public final class LoadRequest {
    public static final int MAX_TABLES = 30;
    static final int MAX_WHERE = 2000;
    private static final Pattern LINE = Pattern.compile(
            "^--\\s*@load\\s+(?:([A-Za-z][A-Za-z0-9_$#]{0,29})\\.)?([A-Za-z][A-Za-z0-9_$#]{0,29})\\s+WHERE\\s+(.+?)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern ANY_LOAD = Pattern.compile("^--\\s*@load\\b.*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DENY = Pattern.compile(
            "\\b(INSERT|UPDATE|DELETE|MERGE|DROP|ALTER|CREATE|TRUNCATE|RENAME|GRANT|REVOKE|EXECUTE|EXEC|CALL|BEGIN|DECLARE|COMMIT|ROLLBACK|SAVEPOINT|LOCK|FOR\\s+UPDATE|DBMS_\\w+|UTL_\\w+|SYS\\.\\w+)\\b",
            Pattern.CASE_INSENSITIVE);

    /** schema 는 원문 스키마 이름(없으면 null = 저장소의 기본 원문 스키마). */
    public record Item(String schema, String table, String where) {}

    private LoadRequest() {}

    public static List<Item> parse(String text) {
        List<Item> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int n = 0;
        for (String raw : text.replace("\r\n", "\n").split("\n")) {
            n++;
            String s = raw.strip();
            if (!ANY_LOAD.matcher(s).matches()) continue;
            Matcher m = LINE.matcher(s);
            if (!m.matches()) throw new ToolException(n + "줄: \"-- @load 표이름 WHERE 조건\" 형식이 아닙니다(조건 없는 표 전체는 '데이터 재적재' 요청을 씁니다).");
            String schema = m.group(1) == null ? null : m.group(1).toUpperCase(Locale.ROOT);
            String table = m.group(2).toUpperCase(Locale.ROOT);
            String where = m.group(3);
            String problem = whereProblem(where);
            if (problem != null) throw new ToolException(n + "줄 " + table + ": " + problem);
            if (!seen.add((schema == null ? "" : schema) + "." + table)) throw new ToolException(n + "줄: 표 " + table + " 가 두 번 나옵니다(조건을 OR 로 묶어 한 줄로).");
            out.add(new Item(schema, table, where));
        }
        if (out.size() > MAX_TABLES) throw new ToolException("한 요청에 표는 " + MAX_TABLES + "개까지입니다(" + out.size() + "개).");
        return out;
    }

    /** 조건 검사. 괜찮으면 null. */
    public static String whereProblem(String where) {
        if (where == null || where.isBlank()) return "WHERE 조건이 비었습니다.";
        if (where.length() > MAX_WHERE) return "조건은 " + MAX_WHERE + "자까지입니다.";
        String code = stripStrings(where);
        if (code == null) return "따옴표(')가 닫히지 않았습니다.";
        if (code.contains(";")) return "조건에 ';' 를 쓸 수 없습니다(한 문장의 조건만).";
        if (code.contains("--") || code.contains("/*") || code.contains("*/")) return "조건에 주석을 쓸 수 없습니다.";
        if (code.contains("@")) return "DB 링크(@)는 쓸 수 없습니다(개발 DB 안의 데이터만).";
        if (code.contains("\"")) return "큰따옴표 이름은 쓸 수 없습니다.";
        if (code.contains("${")) return "${…} 자리표시자는 쓸 수 없습니다.";
        Matcher d = DENY.matcher(code);
        if (d.find()) return "조건에 '" + d.group(1).toUpperCase(Locale.ROOT) + "' 를 쓸 수 없습니다(조회 조건만).";
        int depth = 0;
        for (char c : code.toCharArray()) {
            if (c == '(') depth++;
            if (c == ')' && --depth < 0) return "괄호가 맞지 않습니다.";
        }
        if (depth != 0) return "괄호가 맞지 않습니다.";
        return null;
    }

    /** 문자열 상수('…', '' 는 따옴표 하나)를 '' 로 바꾼 것. 닫히지 않으면 null. */
    static String stripStrings(String s) {
        StringBuilder out = new StringBuilder(s.length());
        boolean in = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\'') {
                if (in && i + 1 < s.length() && s.charAt(i + 1) == '\'') { i++; continue; }
                in = !in;
                out.append('\'');
                continue;
            }
            if (!in) out.append(c);
        }
        return in ? null : out.toString();
    }
}
