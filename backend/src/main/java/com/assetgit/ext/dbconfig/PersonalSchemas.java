package com.assetgit.ext.dbconfig;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 개인 스키마 현황(DB environments 화면): 관리 계정(ADMIN 접속)으로 딕셔너리와 db 도구 이력(DB_CHANGE_HISTORY)을 읽어 모은다.
 * 개인 스키마 = &lt;기준&gt;_&lt;Gitea 아이디&gt;. 처음 복제 이력(clone-me)이 있거나 아이디가 포털 사용자와 맞는 계정만 보인다.
 * 쿼리는 Oracle 계열(Tibero·Oracle) 딕셔너리다. 이름은 규칙을 통과한 대문자만 SQL 에 넣는다.
 */
final class PersonalSchemas {
    static final Pattern NAME = Pattern.compile("^[A-Z][A-Z0-9_]{0,29}$");

    private PersonalSchemas() {}

    /** prefix(예: ICAM) 로 시작하는 계정, 오브젝트 수, 이력, 크기. admin 은 이력 표를 가진 계정(접속 계정). */
    static List<String> queries(String prefix, String admin) {
        if (!NAME.matcher(prefix).matches()) throw new IllegalArgumentException("prefix");
        String like = "LIKE '" + prefix + "\\_%' ESCAPE '\\'";
        List<String> q = new ArrayList<>();
        q.add("SELECT USERNAME, CREATED FROM ALL_USERS WHERE USERNAME " + like);
        q.add("SELECT OWNER, OBJECT_TYPE, STATUS, COUNT(*) FROM ALL_OBJECTS WHERE OWNER " + like
                + " AND OBJECT_NAME NOT LIKE 'BIN$%' GROUP BY OWNER, OBJECT_TYPE, STATUS");
        q.add(admin != null && NAME.matcher(admin).matches()
                ? "SELECT TARGET_SCHEMA, TOOL_CMD, RESULT, COMMIT_SHA, BRANCH, APPLIED_BY, APPLIED_AT FROM " + admin
                  + ".DB_CHANGE_HISTORY WHERE TOOL_CMD IN ('clone-me', 'apply') AND TARGET_SCHEMA " + like + " ORDER BY APPLIED_AT"
                : "SELECT NULL FROM DUAL WHERE 1 = 0");
        q.add("SELECT OWNER, SUM(BYTES) FROM DBA_SEGMENTS WHERE OWNER " + like + " GROUP BY OWNER");
        return q;
    }

    /** 사용자 아이디 → 스키마 꼬리(화면의 기본 이름과 같은 규칙: 대문자, 영문·숫자 밖은 _). */
    static String suffixOf(String giteaUsername) {
        return giteaUsername.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_]", "_");
    }

    /**
     * @param results  {@link #queries} 순서의 결과(행 목록 또는 오류 문구)
     * @param users    스키마 꼬리 → 포털 로그인 아이디
     * @param exclude  등록된 접속 계정(WORK·CI·DEV 등). 개인 스키마가 아니다
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> assemble(String prefix, List<Object> results, Map<String, String> users, Collection<String> exclude) {
        Map<String, Map<String, Object>> by = new TreeMap<>();
        List<String> warnings = new ArrayList<>();
        Set<String> skip = new java.util.HashSet<>();
        exclude.forEach(e -> skip.add(e.toUpperCase(Locale.ROOT)));
        String head = prefix + "_";

        if (results.get(0) instanceof List<?> rows0) {
            for (Object o : rows0) {
                List<Object> r = (List<Object>) o;
                String u = String.valueOf(r.get(0));
                if (skip.contains(u) || !u.startsWith(head)) continue;
                Map<String, Object> m = item(by, u);
                m.put("createdAt", r.get(1));
            }
        } else {
            return Map.of("ok", false, "message", "Can't list accounts: " + results.get(0));
        }
        if (results.get(1) instanceof List<?> rows1) {
            for (Object o : rows1) {
                List<Object> r = (List<Object>) o;
                Map<String, Object> m = by.get(String.valueOf(r.get(0)));
                if (m == null) continue;
                long n = num(r.get(3));
                add(m, "objects", n);
                if ("TABLE".equals(r.get(1))) add(m, "tables", n);
                if ("SYNONYM".equals(r.get(1))) add(m, "synonyms", n);
                if (!"VALID".equals(r.get(2))) add(m, "invalid", n);
            }
        } else warnings.add("Object counts: " + results.get(1));
        if (results.get(2) instanceof List<?> rows2) {
            for (Object o : rows2) { // 시각 순서이므로 뒤의 것이 최근
                List<Object> r = (List<Object>) o;
                Map<String, Object> m = by.get(String.valueOf(r.get(0)));
                if (m == null) continue;
                Map<String, Object> ev = new LinkedHashMap<>();
                ev.put("result", r.get(2));
                ev.put("commit", r.get(3));
                ev.put("branch", r.get(4));
                ev.put("by", r.get(5));
                ev.put("at", r.get(6));
                m.put("clone-me".equals(r.get(1)) ? "clone" : "lastApply", ev);
            }
        } else warnings.add("Change history: " + results.get(2));
        if (results.get(3) instanceof List<?> rows3) {
            for (Object o : rows3) {
                List<Object> r = (List<Object>) o;
                Map<String, Object> m = by.get(String.valueOf(r.get(0)));
                if (m != null) m.put("bytes", num(r.get(1)));
            }
        } // 크기는 DBA_SEGMENTS 권한이 없으면 비운다(경고 없이)

        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> m : by.values()) {
            String schema = (String) m.get("schema");
            String login = users.get(schema.substring(head.length()));
            if (login == null && !m.containsKey("clone")) continue; // 개인 스키마로 보이지 않는 계정(SNAP·RO 등)
            m.put("developer", login);
            Map<String, Object> clone = (Map<String, Object>) m.get("clone");
            long tables = num(m.get("tables"));
            m.put("state", clone != null ? ("OK".equals(clone.get("result")) ? "READY" : "CLONE_FAILED")
                    : tables == 0 ? "NOT_CLONED" : "UNTRACKED");
            items.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("items", items);
        out.put("warnings", warnings);
        return out;
    }

    private static Map<String, Object> item(Map<String, Map<String, Object>> by, String schema) {
        return by.computeIfAbsent(schema, k -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("schema", k);
            m.put("objects", 0L);
            m.put("tables", 0L);
            m.put("synonyms", 0L);
            m.put("invalid", 0L);
            return m;
        });
    }

    private static void add(Map<String, Object> m, String key, long n) {
        m.put(key, num(m.get(key)) + n);
    }

    static long num(Object o) {
        if (o instanceof Number n) return n.longValue();
        if (o == null) return 0;
        try { return Long.parseLong(o.toString()); } catch (NumberFormatException e) { return 0; }
    }
}
