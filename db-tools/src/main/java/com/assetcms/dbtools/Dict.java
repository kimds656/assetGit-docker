package com.assetcms.dbtools;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 딕셔너리 뷰의 열 이름이 DB 종류마다 다를 때 실제 있는 열을 골라 쓴다.
 * 예: Oracle ALL_SYNONYMS.TABLE_OWNER 가 Tibero 에는 없다(2026-12-24 실제 DB 에서 확인) → 후보 중 있는 열.
 * 열 목록은 "SELECT * FROM 뷰 WHERE 1 = 0" 의 메타데이터로 읽는다(행을 읽지 않음).
 */
final class Dict {
    /** 동의어가 가리키는 오브젝트의 스키마. */
    static final List<String> SYNONYM_TARGET_OWNER = List.of("TABLE_OWNER", "ORG_OBJECT_OWNER", "OBJECT_OWNER", "REF_OWNER");

    private static final Map<String, Set<String>> COLUMNS = new ConcurrentHashMap<>();

    private Dict() {}

    static String column(Connection c, String view, List<String> candidates) throws SQLException {
        Set<String> have = columns(c, view);
        for (String k : candidates) if (have.contains(k)) return k;
        throw new ToolException(view + " 에 " + candidates + " 중 맞는 열이 없습니다(있는 열: " + have
                + "). 대상 DB 종류의 딕셔너리를 확인하세요(asset-cms 관리 → DB 접속 정보 → 딕셔너리 점검).");
    }

    static Set<String> columns(Connection c, String view) throws SQLException {
        String key = view.toUpperCase(Locale.ROOT);
        Set<String> cached = COLUMNS.get(key);
        if (cached != null) return cached;
        Set<String> out = new TreeSet<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT * FROM " + key + " WHERE 1 = 0")) {
            ResultSetMetaData md = rs.getMetaData();
            for (int i = 1; i <= md.getColumnCount(); i++) out.add(md.getColumnLabel(i).toUpperCase(Locale.ROOT));
        }
        COLUMNS.put(key, out);
        return out;
    }

    /** 시험용. */
    static void clear() { COLUMNS.clear(); }
}
