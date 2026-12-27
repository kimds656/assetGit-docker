package com.assetgit.dbtools;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DictTest {
    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type, java.util.function.BiFunction<String, Object[], Object> h) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> h.apply(m.getName(), a));
    }

    /** 열 이름만 돌려주는 가짜 연결. */
    private static Connection db(String... cols) {
        ResultSetMetaData md = fake(ResultSetMetaData.class, (m, a) -> switch (m) {
            case "getColumnCount" -> cols.length;
            case "getColumnLabel" -> cols[(Integer) a[0] - 1];
            default -> null;
        });
        ResultSet rs = fake(ResultSet.class, (m, a) -> m.equals("getMetaData") ? md : null);
        Statement st = fake(Statement.class, (m, a) -> m.equals("executeQuery") ? rs : null);
        return fake(Connection.class, (m, a) -> m.equals("createStatement") ? st : null);
    }

    @Test
    void 있는_열을_고른다() throws Exception {
        Dict.clear();
        assertEquals("ORG_OBJECT_OWNER", Dict.column(db("OWNER", "SYNONYM_NAME", "ORG_OBJECT_OWNER", "ORG_OBJECT_NAME"), "ALL_SYNONYMS", Dict.SYNONYM_TARGET_OWNER));
        Dict.clear();
        assertEquals("TABLE_OWNER", Dict.column(db("OWNER", "SYNONYM_NAME", "TABLE_OWNER", "TABLE_NAME"), "ALL_SYNONYMS", Dict.SYNONYM_TARGET_OWNER));
    }

    @Test
    void 없으면_있는_열을_알려준다() {
        Dict.clear();
        ToolException e = assertThrows(ToolException.class, () -> Dict.column(db("OWNER", "SYNONYM_NAME"), "ALL_SYNONYMS", List.of("TABLE_OWNER")));
        assertEquals(true, e.getMessage().contains("SYNONYM_NAME"));
        Dict.clear();
    }
}
