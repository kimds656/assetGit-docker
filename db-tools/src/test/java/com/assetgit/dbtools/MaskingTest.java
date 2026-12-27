package com.assetgit.dbtools;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MaskingTest {
    private static final String RULES = """
            # 표.열            방법     값
            tb_cust.cust_nm    PARTIAL
            TB_CUST.RRN        FIXED    000000-0000000
            TB_CUST.TEL_NO     phone
            TB_CUST.EMAIL      EMAIL
            TB_CUST.MEMO       NULL
            TB_ACCT.OWNER_NM   FIXED    O'Neil
            """;

    @Test
    void 규칙_읽기() {
        Masking m = Masking.parse(RULES);
        assertEquals(6, m.size());
        assertEquals(Set.of("TB_ACCT", "TB_CUST"), m.tables());
        assertEquals(Set.of("CUST_NM", "EMAIL", "MEMO", "RRN", "TEL_NO"), m.columnsOf("TB_CUST"));
        assertEquals(new Masking.Rule(Masking.Method.FIXED, "000000-0000000"), m.rule("TB_CUST", "RRN"));
        assertNull(m.rule("TB_CUST", "AMT"));
    }

    @Test
    void 틀린_규칙은_거절() {
        assertThrows(ToolException.class, () -> Masking.parse("TB_CUST RRN FIXED x"));
        assertThrows(ToolException.class, () -> Masking.parse("TB_CUST.RRN HASH"));
        assertThrows(ToolException.class, () -> Masking.parse("TB_CUST.RRN FIXED"));
        assertThrows(ToolException.class, () -> Masking.parse("TB_CUST.RRN NULL\nTB_CUST.RRN NULL"));
    }

    @Test
    void 가림_식() {
        Masking m = Masking.parse(RULES);
        assertEquals("\"AMT\"", Masking.expr(null, "\"AMT\"", 0));
        assertEquals("NULL", Masking.expr(m.rule("TB_CUST", "MEMO"), "\"MEMO\"", 100));
        assertEquals("SUBSTR(CASE WHEN \"OWNER_NM\" IS NULL THEN NULL ELSE 'O''Neil' END, 1, 50)", Masking.expr(m.rule("TB_ACCT", "OWNER_NM"), "\"OWNER_NM\"", 50));
        assertTrue(Masking.expr(m.rule("TB_CUST", "TEL_NO"), "\"TEL_NO\"", 0).contains("SUBSTR(\"TEL_NO\", -4)"));
        assertTrue(Masking.expr(m.rule("TB_CUST", "EMAIL"), "\"EMAIL\"", 0).contains("@test.invalid"));
    }

    @Test
    void 제외_목록() {
        assertEquals(Set.of("TB_LOG", "TB_BATCH_HIST"), Masking.excludes("# 로그\ntb_log  # 접속 로그\n\nTB_BATCH_HIST\n"));
        assertThrows(ToolException.class, () -> Masking.excludes("TB LOG"));
    }

    @Test
    void 값_종류() {
        assertEquals('N', Snapshot.kindOf("NUMBER"));
        assertEquals('T', Snapshot.kindOf("TIMESTAMP(6)"));
        assertEquals('T', Snapshot.kindOf("DATE"));
        assertEquals('S', Snapshot.kindOf("VARCHAR2"));
        assertEquals('C', Snapshot.kindOf("CLOB"));
        assertEquals('X', Snapshot.kindOf("BLOB"));
    }
}
