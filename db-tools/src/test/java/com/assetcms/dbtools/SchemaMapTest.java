package com.assetcms.dbtools;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SchemaMapTest {
    private final SchemaMap m = SchemaMap.parse("ICAM=ICAM_WORK, ksd=KSD_WORK");

    @Test
    void 문자열과_주석_밖의_스키마_접두어만_바꾼다() {
        String in = "SELECT * FROM ICAM.TB_A a, \"KSD\".TB_B, icam.tb_c -- ICAM.X\nWHERE a.NOTE = 'ICAM.Y' /* KSD.Z */ AND MYICAM.T = 1 AND ICAM_OLD.T = 1";
        String out = "SELECT * FROM ICAM_WORK.TB_A a, \"KSD_WORK\".TB_B, ICAM_WORK.tb_c -- ICAM.X\nWHERE a.NOTE = 'ICAM.Y' /* KSD.Z */ AND MYICAM.T = 1 AND ICAM_OLD.T = 1";
        assertEquals(out, m.forward(in));
    }

    @Test
    void 되돌리기는_대상_이름을_원래_이름으로() {
        assertEquals("ICAM.TB_A, KSD.TB_B", m.reverse("ICAM_WORK.TB_A, KSD_WORK.TB_B"));
        assertEquals("ICAM", m.primarySource());
        assertEquals("ICAM_WORK", m.target("icam"));
    }

    @Test
    void 형식이_틀리면_거절() {
        assertThrows(IllegalArgumentException.class, () -> SchemaMap.parse("ICAM=ICAM WORK"));
        assertThrows(IllegalArgumentException.class, () -> SchemaMap.parse(""));
    }
}
