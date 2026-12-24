package com.assetcms.core.dbconn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DictInspectorTest {

    @Test
    void alternativesNeedOnlyOne() {
        // Tibero 의 ALL_SYNONYMS 에는 TABLE_OWNER 가 없다: 다른 후보가 있으면 통과
        List<String> need = DictInspector.NEEDED.get("ALL_SYNONYMS");
        assertTrue(DictInspector.missing(Set.of("OWNER", "SYNONYM_NAME", "ORG_OBJECT_OWNER"), need).isEmpty());
        assertEquals(List.of("TABLE_OWNER|ORG_OBJECT_OWNER|OBJECT_OWNER|REF_OWNER"),
                DictInspector.missing(Set.of("OWNER", "SYNONYM_NAME"), need));
    }

    @Test
    void ownerPatternRejectsInjection() {
        assertTrue(DictInspector.OWNER.matcher("ICAM_DEV01").matches());
        assertFalse(DictInspector.OWNER.matcher("ICAM' OR '1'='1").matches());
        assertFalse(DictInspector.OWNER.matcher("").matches());
    }
}
