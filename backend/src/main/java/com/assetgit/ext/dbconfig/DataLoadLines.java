package com.assetgit.ext.dbconfig;

import com.assetgit.common.ApiException;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 시험 데이터 적재 요청 줄(개발 DB → 공용, 조건에 맞는 행만). db 도구 LoadRequest 와 같은 규칙으로 요청 단계에서 미리 거른다.
 * 받는 줄: "@load 표 WHERE 조건" 또는 "-- @load …"(Claude Code 가 만든 그대로 붙여 넣기), 빈 줄·"--"/"#" 주석은 무시.
 */
public final class DataLoadLines {
    static final int MAX_TABLES = 30;
    static final int MAX_WHERE = 2000;
    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_$#]{0,29}");
    private static final Pattern LINE = Pattern.compile(
            "^(?:--\\s*)?@load\\s+(?:(" + NAME + ")\\.)?(" + NAME + ")\\s+WHERE\\s+(.+?)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DENY = Pattern.compile(
            "\\b(INSERT|UPDATE|DELETE|MERGE|DROP|ALTER|CREATE|TRUNCATE|RENAME|GRANT|REVOKE|EXECUTE|EXEC|CALL|BEGIN|DECLARE|COMMIT|ROLLBACK|SAVEPOINT|LOCK|FOR\\s+UPDATE|DBMS_\\w+|UTL_\\w+|SYS\\.\\w+)\\b",
            Pattern.CASE_INSENSITIVE);

    public record Item(String schema, String table, String where) {
        String qualified(String defaultSchema) { return (schema == null ? defaultSchema : schema) + "." + table; }
    }

    private DataLoadLines() {}

    /** schema 는 저장소의 원문 스키마(대문자). 다른 스키마를 적으면 거절. */
    public static List<Item> parse(String text, String schema) {
        if (text == null || text.isBlank()) throw bad("Paste the @load lines (one table per line: @load TABLE WHERE condition).");
        List<Item> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int n = 0;
        for (String raw : text.replace("\r\n", "\n").split("\n")) {
            n++;
            String s = raw.strip();
            if (s.isEmpty() || s.startsWith("#") || (s.startsWith("--") && !s.matches("(?i)^--\\s*@load\\b.*"))) continue;
            Matcher m = LINE.matcher(s);
            if (!m.matches()) throw bad("Line " + n + ": expected \"@load TABLE WHERE condition\". To reload whole tables, use the shared work schema reload request.");
            String sch = m.group(1) == null ? null : m.group(1).toUpperCase(Locale.ROOT);
            if (sch != null && !sch.equals(schema)) throw bad("Line " + n + ": schema " + sch + " is not this repository's schema (" + schema + ").");
            String table = m.group(2).toUpperCase(Locale.ROOT);
            String where = m.group(3);
            String problem = whereProblem(where);
            if (problem != null) throw bad("Line " + n + " (" + table + "): " + problem);
            if (!seen.add(table)) throw bad("Line " + n + ": table " + table + " appears twice. Combine the conditions with OR on one line.");
            out.add(new Item(sch, table, where));
        }
        if (out.isEmpty()) throw bad("No @load lines found.");
        if (out.size() > MAX_TABLES) throw bad("Up to " + MAX_TABLES + " tables per request (" + out.size() + " given).");
        return out;
    }

    static String whereProblem(String where) {
        if (where.length() > MAX_WHERE) return "The condition can be up to " + MAX_WHERE + " characters.";
        String code = stripStrings(where);
        if (code == null) return "A quote (') is not closed.";
        if (code.contains(";")) return "';' is not allowed (one condition only).";
        if (code.contains("--") || code.contains("/*") || code.contains("*/")) return "Comments are not allowed in the condition.";
        if (code.contains("@")) return "DB links (@) are not allowed (dev DB data only).";
        if (code.contains("\"")) return "Double-quoted names are not allowed.";
        if (code.contains("${")) return "${...} placeholders are not allowed.";
        Matcher d = DENY.matcher(code);
        if (d.find()) return "'" + d.group(1).toUpperCase(Locale.ROOT) + "' is not allowed (query conditions only).";
        int depth = 0;
        for (char c : code.toCharArray()) {
            if (c == '(') depth++;
            if (c == ')' && --depth < 0) return "Parentheses don't match.";
        }
        return depth == 0 ? null : "Parentheses don't match.";
    }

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

    private static ApiException bad(String msg) {
        return new ApiException(HttpStatus.BAD_REQUEST, "E_LOAD_LINES", msg);
    }
}
