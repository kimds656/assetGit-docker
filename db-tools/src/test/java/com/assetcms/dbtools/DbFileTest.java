package com.assetcms.dbtools;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DbFileTest {
    @Test
    void 분류() {
        DbFile o = DbFile.of("db/objects/icam/package_body/pk_settle.sql");
        assertEquals(DbFile.Kind.OBJECT, o.kind());
        assertEquals("ICAM/package_body/PK_SETTLE", o.key());
        assertEquals("PACKAGE BODY", o.objectType());
        assertTrue(DbFile.of("db/objects/ICAM/package/PK_SETTLE.sql").applyOrder() < o.applyOrder());

        DbFile v = DbFile.of("db/changes/V20261220100000__add_col.sql");
        assertEquals(DbFile.Kind.CHANGE_V, v.kind());
        assertEquals("20261220100000", v.version());
        assertEquals("db/changes/U20261220100000__add_col.sql", v.pairPath());

        assertEquals(DbFile.Kind.ADMIN, DbFile.of("db/admin/A20261220100100__create_work.sql").kind());
        assertEquals(DbFile.Kind.OTHER, DbFile.of("db/objects/ICAM/table/TB_A.sql").kind()); // 표는 changes 로
        assertEquals(DbFile.Kind.OTHER, DbFile.of("db/changes/add.sql").kind());
        assertNull(DbFile.of("db/README.md"));
        assertNull(DbFile.of("web/a.java"));
    }
}
