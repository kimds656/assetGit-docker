package com.assetcms.dbtools;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OverlayTest {
    @Test
    void 코드만_개인_스키마로() {
        assertTrue(Overlay.isCode(DbFile.of("db/objects/ICAM/procedure/SP_SETTLE_SAVE.sql")));
        assertTrue(Overlay.isCode(DbFile.of("db/objects/ICAM/package_body/PK_A.sql")));
        assertTrue(Overlay.isCode(DbFile.of("db/objects/ICAM/view/V_A.sql")));
        assertFalse(Overlay.isCode(DbFile.of("db/objects/ICAM/trigger/TR_A.sql")), "트리거는 공용 표에 붙으므로 공용");
        assertFalse(Overlay.isCode(DbFile.of("db/objects/ICAM/synonym/S_A.sql")));
        assertFalse(Overlay.isCode(DbFile.of("db/changes/V20261222090000__add_remark.sql")));
    }

    @Test
    void 개인_공용_스키마_짝() {
        Map<String, String> p = Overlay.pairsOf(SchemaMap.parse("ICAM=ICAM_DEV01,KSD=KSD_DEV01"), SchemaMap.parse("ICAM=ICAM_WORK,KSD=KSD_WORK"));
        assertEquals(Map.of("ICAM_DEV01", "ICAM_WORK", "KSD_DEV01", "KSD_WORK"), p);
        assertThrows(ToolException.class, () -> Overlay.pairsOf(SchemaMap.parse("ICAM=ICAM_WORK"), SchemaMap.parse("ICAM=ICAM_WORK")));
        assertThrows(ToolException.class, () -> Overlay.pairsOf(SchemaMap.parse("KSD=KSD_DEV01"), SchemaMap.parse("ICAM=ICAM_WORK")));
    }

    @Test
    void 동의어로_옮길_이름() {
        assertTrue(Overlay.validName("TB_SETTLE"));
        assertFalse(Overlay.validName("BIN$abc"));
        assertFalse(Overlay.validName("lower_name"));
        assertFalse(Overlay.validName("DB_CHANGE_HISTORY"));
    }
}
