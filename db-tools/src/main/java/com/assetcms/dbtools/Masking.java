package com.assetcms.dbtools;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 가림 규칙(결정 R2): db/config/masking.txt. 운용 DB 에서 반출할 때 SELECT 식으로 적용하므로 가리지 않은 값은 운영 서버를 떠나지 않는다.
 * <pre>
 * # 표.열              방법      값(FIXED 만)
 * TB_CUST.CUST_NM      PARTIAL                 홍길동 → 홍*동
 * TB_CUST.RRN          FIXED     000000-0000000
 * TB_CUST.TEL_NO       PHONE                   끝 4자리만 남김
 * TB_CUST.EMAIL        EMAIL                   user행번호@test.invalid
 * TB_CUST.MEMO         NULL                    비움
 * </pre>
 */
public final class Masking {
    public enum Method { FIXED, PARTIAL, PHONE, EMAIL, NULL }

    public record Rule(Method method, String value) {}

    private final Map<String, Rule> rules; // "표.열" → 규칙

    private Masking(Map<String, Rule> rules) { this.rules = rules; }

    public static Masking none() { return new Masking(Map.of()); }

    public static Masking parse(String text) {
        Map<String, Rule> m = new LinkedHashMap<>();
        int no = 0;
        for (String raw : text.replace("\r", "").split("\n")) {
            no++;
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] p = line.split("\\s+", 3);
            String key = p[0].toUpperCase(Locale.ROOT);
            if (!key.matches("[A-Z][A-Z0-9_$#]{0,127}\\.[A-Z][A-Z0-9_$#]{0,127}")) throw new ToolException("가림 규칙 " + no + "줄: 표.열 형식이 아닙니다: " + p[0]);
            if (p.length < 2) throw new ToolException("가림 규칙 " + no + "줄: 방법(FIXED·PARTIAL·PHONE·EMAIL·NULL)이 없습니다.");
            Method method;
            try { method = Method.valueOf(p[1].toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException e) { throw new ToolException("가림 규칙 " + no + "줄: 알 수 없는 방법 " + p[1]); }
            String value = p.length > 2 ? p[2].strip() : null;
            if (method == Method.FIXED && (value == null || value.isEmpty())) throw new ToolException("가림 규칙 " + no + "줄: FIXED 는 값이 필요합니다.");
            if (m.put(key, new Rule(method, value)) != null) throw new ToolException("가림 규칙 " + no + "줄: " + key + " 가 두 번 있습니다.");
        }
        return new Masking(m);
    }

    public Rule rule(String table, String column) { return rules.get(table + "." + column); }

    /** 이 표에 걸린 열 이름(표에 실제로 있는지 반출 때 확인한다). */
    public Set<String> columnsOf(String table) {
        Set<String> out = new TreeSet<>();
        for (String k : rules.keySet()) if (k.startsWith(table + ".")) out.add(k.substring(table.length() + 1));
        return out;
    }

    public Set<String> tables() {
        Set<String> out = new TreeSet<>();
        for (String k : rules.keySet()) out.add(k.substring(0, k.indexOf('.')));
        return out;
    }

    public int size() { return rules.size(); }

    /**
     * SELECT 에 넣을 식. col 은 따옴표 친 열 이름, maxLen 은 문자열 열의 길이(넘지 않게 자름, 0 이면 자르지 않음).
     * 규칙이 없으면 열 그대로.
     */
    public static String expr(Rule r, String col, int maxLen) {
        if (r == null) return col;
        String e = switch (r.method()) {
            case NULL -> "NULL";
            case FIXED -> "CASE WHEN " + col + " IS NULL THEN NULL ELSE '" + r.value().replace("'", "''") + "' END";
            case PARTIAL -> "CASE WHEN " + col + " IS NULL THEN NULL WHEN LENGTH(" + col + ") <= 2 THEN SUBSTR(" + col + ", 1, 1) || '*'"
                    + " ELSE SUBSTR(" + col + ", 1, 1) || RPAD('*', LENGTH(" + col + ") - 2, '*') || SUBSTR(" + col + ", -1) END";
            case PHONE -> "CASE WHEN " + col + " IS NULL THEN NULL WHEN LENGTH(" + col + ") <= 4 THEN RPAD('*', LENGTH(" + col + "), '*')"
                    + " ELSE RPAD('*', LENGTH(" + col + ") - 4, '*') || SUBSTR(" + col + ", -4) END";
            case EMAIL -> "CASE WHEN " + col + " IS NULL THEN NULL ELSE 'user' || ROWNUM || '@test.invalid' END";
        };
        if (maxLen > 0 && r.method() != Method.NULL) e = "SUBSTR(" + e + ", 1, " + maxLen + ")";
        return e;
    }

    /** 재적재 제외 표(결정 R4): db/config/reload-exclude.txt, 한 줄에 표 하나, # 주석. */
    public static Set<String> excludes(String text) {
        Set<String> out = new TreeSet<>();
        if (text == null) return out;
        int no = 0;
        for (String raw : text.replace("\r", "").split("\n")) {
            no++;
            String line = raw.replaceAll("#.*$", "").strip().toUpperCase(Locale.ROOT);
            if (line.isEmpty()) continue;
            if (!line.matches("[A-Z][A-Z0-9_$#]{0,127}")) throw new ToolException("재적재 제외 목록 " + no + "줄: 표 이름이 아닙니다: " + raw.strip());
            out.add(line);
        }
        return out;
    }
}
