package com.assetcms.dbtools;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SqlScriptTest {
    @Test
    void 일반_문장은_세미콜론으로_나누고_뺀다() {
        List<String> s = SqlScript.split("ALTER TABLE A ADD (X NUMBER);\n-- 설명; 주석 안 세미콜론\nINSERT INTO A VALUES ('a;b', 'it''s');\n");
        // 문장 앞 주석은 버린다. 주석 안 ';' 로 나누지 않는다.
        assertEquals(List.of("ALTER TABLE A ADD (X NUMBER)", "INSERT INTO A VALUES ('a;b', 'it''s')"), s);
    }

    @Test
    void PLSQL_은_슬래시_줄까지_한_문장() {
        String sql = """
                CREATE OR REPLACE PROCEDURE P IS
                BEGIN
                  UPDATE A SET X = 1; -- 안의 ; 는 그대로
                END;
                /
                CREATE TABLE B (Y NUMBER);
                BEGIN NULL; END;
                /
                """;
        List<String> s = SqlScript.split(sql);
        assertEquals(3, s.size());
        assertEquals("CREATE OR REPLACE PROCEDURE P IS\nBEGIN\n  UPDATE A SET X = 1; -- 안의 ; 는 그대로\nEND;", s.get(0));
        assertEquals("CREATE TABLE B (Y NUMBER)", s.get(1));
        assertEquals("BEGIN NULL; END;", s.get(2));
    }

    @Test
    void 슬래시_줄로_끝나는_일반_문장과_CRLF_BOM() {
        List<String> s = SqlScript.split("\uFEFFCREATE VIEW V AS SELECT 1 X FROM DUAL\r\n/\r\n");
        assertEquals(List.of("CREATE VIEW V AS SELECT 1 X FROM DUAL"), s);
    }

    @Test
    void 블록_주석_안의_세미콜론() {
        assertEquals(List.of("SELECT 1 /* a; b */ FROM DUAL"), SqlScript.split("/* 앞 */ SELECT 1 /* a; b */ FROM DUAL;"));
    }
}
