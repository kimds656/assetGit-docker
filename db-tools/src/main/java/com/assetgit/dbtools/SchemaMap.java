package com.assetgit.dbtools;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 원문 스키마 이름 → 실제 넣을 스키마(DB 3단계 6.3). 예: ICAM=ICAM_WORK,KSD=KSD_WORK.
 * 파일에는 원래 이름(ICAM)으로 두고, 적용기가 넣을 때만 바꾼다. 기준 스키마·운영은 ICAM=ICAM 처럼 그대로.
 * 바꾸는 곳은 문자열·주석 밖의 "스키마." 와 "\"스키마\"." 뿐이다.
 */
public final class SchemaMap {
    private final Map<String, String> map; // 대문자 → 대문자, 순서 유지(첫 항목 = 기본 스키마)

    private SchemaMap(Map<String, String> map) {
        this.map = map;
    }

    public static SchemaMap parse(String spec) {
        Map<String, String> m = new LinkedHashMap<>();
        if (spec != null) {
            for (String part : spec.split(",")) {
                if (part.isBlank()) continue;
                String[] kv = part.split("=", 2);
                String k = kv[0].strip().toUpperCase(Locale.ROOT);
                String v = (kv.length == 2 ? kv[1] : kv[0]).strip().toUpperCase(Locale.ROOT);
                if (!k.matches("[A-Z][A-Z0-9_$#]{0,127}") || !v.matches("[A-Z][A-Z0-9_$#]{0,127}")) {
                    throw new IllegalArgumentException("스키마 대응 형식이 틀렸습니다: " + part);
                }
                m.put(k, v);
            }
        }
        if (m.isEmpty()) throw new IllegalArgumentException("스키마 대응(DB_SCHEMA_MAP, 예: ICAM=ICAM_WORK)이 필요합니다.");
        return new SchemaMap(m);
    }

    public String primarySource() { return map.keySet().iterator().next(); }

    /** 원문 스키마 → 대상. 대응에 없으면 null. */
    public String target(String sourceSchema) { return map.get(sourceSchema.toUpperCase(Locale.ROOT)); }

    public java.util.Collection<String> targets() { return map.values(); }

    /** 원문 스키마 이름들(순서 유지). */
    public java.util.Collection<String> sources() { return map.keySet(); }

    /** 원문 → 대상 이름으로. */
    public String forward(String sql) { return replace(sql, map); }

    /** 대상 → 원문 이름으로(DB에서 읽은 원문을 파일과 비교할 때). */
    public String reverse(String sql) {
        Map<String, String> r = new LinkedHashMap<>();
        map.forEach((k, v) -> r.put(v, k));
        return replace(sql, r);
    }

    static String replace(String t, Map<String, String> m) {
        StringBuilder out = new StringBuilder(t.length() + 16);
        boolean inString = false;
        boolean inBlock = false;
        boolean inLine = false;
        int i = 0;
        while (i < t.length()) {
            char c = t.charAt(i);
            char n = i + 1 < t.length() ? t.charAt(i + 1) : '\0';
            if (inLine) { out.append(c); if (c == '\n') inLine = false; i++; continue; }
            if (inBlock) { out.append(c); if (c == '*' && n == '/') { out.append(n); i += 2; inBlock = false; } else i++; continue; }
            if (inString) { out.append(c); if (c == '\'') inString = false; i++; continue; }
            if (c == '-' && n == '-') { inLine = true; out.append(c); i++; continue; }
            if (c == '/' && n == '*') { inBlock = true; out.append("/*"); i += 2; continue; }
            if (c == '\'') { inString = true; out.append(c); i++; continue; }
            boolean boundary = i == 0 || !isIdent(t.charAt(i - 1));
            if (boundary && (Character.isLetter(c) || c == '"')) {
                boolean quoted = c == '"';
                int s = quoted ? i + 1 : i;
                int e = s;
                while (e < t.length() && isIdent(t.charAt(e))) e++;
                int after = quoted ? e + 1 : e;
                boolean closeOk = !quoted || (e < t.length() && t.charAt(e) == '"');
                if (closeOk && after < t.length() && t.charAt(after) == '.' && e > s) {
                    String name = t.substring(s, e);
                    String to = m.get(name.toUpperCase(Locale.ROOT));
                    if (to != null) {
                        out.append(quoted ? "\"" + to + "\"" : to);
                        i = after;
                        continue;
                    }
                }
                // 식별자 전체를 그대로 옮긴다(중간에서 다시 경계로 보지 않게)
                int end = quoted ? (closeOk ? e + 1 : e) : e;
                if (end == i) end = i + 1;
                out.append(t, i, end);
                i = end;
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static boolean isIdent(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
    }
}
