package com.assetgit.dbtools;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoadRequestTest {
    static final String FILE = """
            -- 공용 작업 스키마 시험 데이터 적재 요청
            -- @work-op load
            -- @load ICAM.TB_SETTLE WHERE SETTLE_YM = '202612' AND CUST_ID IN ('C001', 'C002')
            -- @load ICAM.TB_SETTLE_DTL WHERE SETTLE_NO IN (SELECT SETTLE_NO FROM ICAM.TB_SETTLE WHERE SETTLE_YM = '202612')
            -- @load tb_code where GRP = 'it''s; -- not a comment'
            """;

    @Test
    void 지시와_줄() {
        assertEquals(new WorkOps.Directive("load", List.of()), WorkOps.directive(FILE));
        List<LoadRequest.Item> items = LoadRequest.parse(FILE);
        assertEquals(3, items.size());
        assertEquals(new LoadRequest.Item("ICAM", "TB_SETTLE", "SETTLE_YM = '202612' AND CUST_ID IN ('C001', 'C002')"), items.get(0));
        assertEquals("TB_SETTLE_DTL", items.get(1).table());
        assertNull(items.get(2).schema());
        assertEquals("TB_CODE", items.get(2).table(), "이름은 대문자로");
        assertEquals("GRP = 'it''s; -- not a comment'", items.get(2).where(), "문자열 안의 ; -- 는 괜찮다");
        assertTrue(SqlScript.split(FILE).isEmpty(), "요청 파일은 주석뿐이라 관리 스크립트로는 실행할 문장이 없다");
        assertNotNull(LoadRequest.whereProblem("A = ${DB_ADMIN_PASSWORD}"));
    }

    @Test
    void 조회_조건만() {
        assertNull(LoadRequest.whereProblem("A = 1 AND B IN (SELECT B FROM ICAM.TB_X WHERE C > SYSDATE - 7)"));
        assertNull(LoadRequest.whereProblem("NOTE LIKE '%delete%'"), "문자열 안의 말은 괜찮다");
        assertNotNull(LoadRequest.whereProblem("1 = 1; DELETE FROM TB_A"));
        assertNotNull(LoadRequest.whereProblem("A = 1 -- x"));
        assertNotNull(LoadRequest.whereProblem("A IN (SELECT A FROM TB_B@PROD_LINK)"));
        assertNotNull(LoadRequest.whereProblem("A = DBMS_RANDOM.VALUE"));
        assertNotNull(LoadRequest.whereProblem("A IN (SELECT A FROM TB_B FOR UPDATE)"));
        assertNotNull(LoadRequest.whereProblem("A = 'x"));
        assertNotNull(LoadRequest.whereProblem("(A = 1"));
        assertNotNull(LoadRequest.whereProblem("PASSWORD IN (SELECT PASSWORD FROM SYS.USER$)"));
    }

    @Test
    void 잘못된_줄() {
        assertThrows(ToolException.class, () -> LoadRequest.parse("-- @load TB_A"), "조건 없는 표 전체는 재적재로");
        assertThrows(ToolException.class, () -> LoadRequest.parse("-- @load TB_A WHERE A = 1\n-- @load TB_A WHERE A = 2"), "같은 표 두 번");
        assertThrows(ToolException.class, () -> LoadRequest.parse("-- @load TB_A WHERE A = 1; DROP TABLE TB_A"));
    }

    @Test
    void merge_문() {
        String sql = WorkOps.mergeSql("ICAM_WORK", "TB_SETTLE", List.of("SETTLE_NO", "AMT", "REMARK"), List.of("SETTLE_NO"), "SELECT 1");
        assertEquals("MERGE INTO \"ICAM_WORK\".\"TB_SETTLE\" D USING (SELECT 1) S ON (D.\"SETTLE_NO\" = S.\"SETTLE_NO\")"
                + " WHEN MATCHED THEN UPDATE SET D.\"AMT\" = S.\"AMT\", D.\"REMARK\" = S.\"REMARK\""
                + " WHEN NOT MATCHED THEN INSERT (D.\"SETTLE_NO\", D.\"AMT\", D.\"REMARK\") VALUES (S.\"SETTLE_NO\", S.\"AMT\", S.\"REMARK\")", sql);
        String keyOnly = WorkOps.mergeSql("W", "TB_MAP", List.of("A", "B"), List.of("A", "B"), "SELECT 1");
        assertTrue(!keyOnly.contains("WHEN MATCHED"), "열이 모두 키면 없는 행만 넣는다");
        assertTrue(keyOnly.contains("ON (D.\"A\" = S.\"A\" AND D.\"B\" = S.\"B\")"));
    }
}
