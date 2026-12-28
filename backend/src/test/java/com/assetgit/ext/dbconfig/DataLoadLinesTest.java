package com.assetgit.ext.dbconfig;

import com.assetgit.common.ApiException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DataLoadLinesTest {
    @Test
    void 붙여_넣은_줄() {
        List<DataLoadLines.Item> items = DataLoadLines.parse("""
                -- Claude Code: issue #123 settlement test data
                @load TB_SETTLE WHERE SETTLE_YM = '202612' AND CUST_ID = 'C001'
                -- @load icam.tb_settle_dtl WHERE SETTLE_NO IN (SELECT SETTLE_NO FROM ICAM.TB_SETTLE WHERE CUST_ID = 'C001')

                # comment
                """, "ICAM");
        assertEquals(2, items.size());
        assertEquals("ICAM.TB_SETTLE", items.get(0).qualified("ICAM"));
        assertEquals("ICAM.TB_SETTLE_DTL", items.get(1).qualified("ICAM"));
    }

    @Test
    void 거절() {
        assertThrows(ApiException.class, () -> DataLoadLines.parse("@load OTHER.TB_A WHERE A = 1", "ICAM"), "다른 스키마");
        assertThrows(ApiException.class, () -> DataLoadLines.parse("@load TB_A", "ICAM"), "조건 없음");
        assertThrows(ApiException.class, () -> DataLoadLines.parse("SELECT * FROM TB_A", "ICAM"), "형식 아님");
        assertThrows(ApiException.class, () -> DataLoadLines.parse("", "ICAM"));
        assertNotNull(DataLoadLines.whereProblem("A = 1; DELETE FROM TB_A"));
        assertNotNull(DataLoadLines.whereProblem("A IN (SELECT A FROM TB_B@LINK)"));
        assertNotNull(DataLoadLines.whereProblem("A = UTL_HTTP.REQUEST('x')"));
        assertNull(DataLoadLines.whereProblem("NOTE = 'update; --'"));
    }

    @Test
    void 요청_파일과_PR_본문() {
        var items = DataLoadLines.parse("@load TB_SETTLE WHERE SETTLE_YM = '202612'", "ICAM");
        String file = DbWorkRequestController.loadScript("ICAM", items, "issue #123", "dev01");
        assertTrue(file.contains("\n-- @work-op load\n"));
        assertTrue(file.contains("\n-- @load ICAM.TB_SETTLE WHERE SETTLE_YM = '202612'\n"));
        assertTrue(file.lines().allMatch(l -> l.startsWith("--")), "실행할 SQL 은 없다(주석 지시만)");

        Map<String, Object> plan = Map.of("items", List.of(Map.<String, Object>of("table", "ICAM.TB_SETTLE", "sql", "SELECT * FROM ICAM.TB_SETTLE WHERE SETTLE_YM = '202612'", "rows", 12L)));
        String body = DbWorkRequestController.loadPrBody("ICAM", new java.util.HashMap<>(plan), "issue #123", "db/admin/A1__work_load.sql", "dev01");
        assertTrue(body.contains("12 rows"));
        assertTrue(body.contains("```sql\nSELECT * FROM ICAM.TB_SETTLE WHERE SETTLE_YM = '202612'\n```"));
    }
}
