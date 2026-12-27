package com.assetcms.dbtools;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 처음 복제의 데이터 규칙(db/config/data-rules.txt). 한 줄에 "표 이름(또는 * 무늬) 규칙".
 * <pre>
 * # 기본: 나머지 표는 데이터까지
 * *                 ALL
 * # 구조만(큰 LOB 표)
 * SZM0FD_DOC_LOB    NONE
 * # 조건에 맞는 행만
 * FW_SYS_LOG        WHERE LOG_DT &gt;= SYSDATE - 30
 * # 표도 만들지 않음(백업 표)
 * UZM0UI_2*         SKIP
 * </pre>
 * 고르는 순서: 이름이 정확히 같은 줄 → 무늬 중 * 를 뺀 글자가 가장 긴 줄 → 아무 줄도 맞지 않으면 NONE(구조만, 안전한 기본).
 * WHERE 조건에는 ';'·주석을 쓸 수 없다(한 문장의 조건만).
 */
public final class DataRules {
    public enum Mode { ALL, NONE, WHERE, SKIP }

    public record Rule(String pattern, Mode mode, String where) {
        boolean exact() { return pattern.indexOf('*') < 0; }
        int weight() { return pattern.replace("*", "").length(); }
        boolean matches(String table) {
            return exact() ? pattern.equals(table) : table.matches(pattern.replace("$", "\\$").replace("*", ".*"));
        }
    }

    private static final Pattern LINE = Pattern.compile("^([A-Z0-9_$#*]{1,128})\\s+(ALL|NONE|SKIP|WHERE)(?:\\s+(.+))?$", Pattern.CASE_INSENSITIVE);
    static final Rule DEFAULT = new Rule("*", Mode.NONE, null);

    private final List<Rule> rules;

    private DataRules(List<Rule> rules) { this.rules = rules; }

    /** 모든 표 구조만(CI 스키마). */
    public static DataRules structureOnly() { return new DataRules(List.of(new Rule("*", Mode.NONE, null))); }

    public static DataRules parse(String text) {
        List<Rule> out = new ArrayList<>();
        int n = 0;
        for (String raw : text.replace("\r\n", "\n").split("\n")) {
            n++;
            String s = raw.strip();
            if (s.isEmpty() || s.startsWith("#")) continue;
            Matcher m = LINE.matcher(s);
            if (!m.matches()) throw new ToolException("data-rules.txt " + n + "줄: \"표이름 ALL|NONE|SKIP|WHERE 조건\" 형식이 아닙니다.");
            Mode mode = Mode.valueOf(m.group(2).toUpperCase(Locale.ROOT));
            String where = m.group(3) == null ? null : m.group(3).strip();
            if (mode == Mode.WHERE) {
                if (where == null || where.isEmpty()) throw new ToolException("data-rules.txt " + n + "줄: WHERE 뒤에 조건이 필요합니다.");
                if (where.contains(";") || where.contains("--") || where.contains("/*") || where.length() > 1000)
                    throw new ToolException("data-rules.txt " + n + "줄: WHERE 조건에는 ';'·주석을 쓸 수 없습니다(1000자 이내).");
            } else if (where != null) {
                throw new ToolException("data-rules.txt " + n + "줄: " + mode + " 뒤에는 아무것도 쓰지 않습니다.");
            }
            out.add(new Rule(m.group(1).toUpperCase(Locale.ROOT), mode, where));
        }
        return new DataRules(out);
    }

    /** 표 하나의 규칙. */
    public Rule of(String table) {
        Rule best = null;
        for (Rule r : rules) {
            if (!r.matches(table)) continue;
            if (r.exact()) return r;
            if (best == null || r.weight() > best.weight()) best = r;
        }
        return best == null ? DEFAULT : best;
    }
}
