package com.assetgit.dbtools;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MiscTest {
    @Test
    void 선점_응답_읽기() {
        LockClient.Locks l = LockClient.parse("""
                {"me":"dev01","locks":[{"systemId":"icam","objectKey":"ICAM/procedure/SR_A","holder":"dev02","branch":"feature/2-b","lockedAt":"2026-12-20T00:00:00Z"},
                {"systemId":"icam","objectKey":"ICAM/package/PK","holder":"dev01","branch":"feature/1-a","lockedAt":null}]}""");
        assertEquals("dev01", l.me());
        assertEquals(new LockClient.Lock("dev02", "feature/2-b"), l.byKey().get("ICAM/procedure/SR_A"));
        assertEquals(2, l.byKey().size());
    }

    @Test
    void 관리_스크립트_자리표시자() {
        Map<String, String> env = Map.of("WORK_SCHEMA_PW", "p@$$\\1");
        assertEquals("CREATE USER ICAM_WORK IDENTIFIED BY \"p@$$\\1\"", Applier.fill("CREATE USER ICAM_WORK IDENTIFIED BY \"${WORK_SCHEMA_PW}\"", env::get));
        assertThrows(ToolException.class, () -> Applier.fill("${NOPE}", env::get));
    }

    @Test
    void 이름_따옴표_처리() {
        assertEquals("\"ICAM_WORK\"", Applier.q("icam_work"));
        assertThrows(ToolException.class, () -> Applier.q("A\"; DROP"));
    }

    @Test
    void 첫_차이_보기() {
        assertTrue(Commands.firstDiff("a\nb\nc", "a\nB\nc").startsWith("첫 차이 2줄"));
    }

    @Test
    void 비밀번호는_오류_문구에서_가린다() {
        assertEquals("login denied for x/****", Jdbc.safe("login denied for x/s3cret", "s3cret"));
    }

    @Test
    void 표_변경_선점_키() {
        String v = """
                -- ALTER TABLE ICAM.TB_IGNORED 주석은 무시
                ALTER TABLE ICAM.TB_SETTLE ADD (REMARK VARCHAR2(200 CHAR));
                COMMENT ON COLUMN ICAM.TB_SETTLE.REMARK IS 'ALTER TABLE TB_IN_STRING';
                COMMENT ON COLUMN TB_CODE.CODE_NM IS '이름';
                create table "TB_NEW" (ID NUMBER);
                CREATE UNIQUE INDEX ICAM.IX_A ON ICAM.TB_LOG (ID);
                UPDATE ICAM.TB_DATA SET X = 1;
                """;
        assertEquals(java.util.Set.of("ICAM/table/TB_SETTLE", "ICAM/table/TB_CODE", "ICAM/table/TB_NEW", "ICAM/table/TB_LOG"), Commands.tablesOf(v, "ICAM"));
    }
}
