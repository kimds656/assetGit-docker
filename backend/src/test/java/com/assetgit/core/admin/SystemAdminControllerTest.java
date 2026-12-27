package com.assetgit.core.admin;

import com.assetgit.common.ApiException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SystemAdminControllerTest {
    @Test
    void dbKinds() {
        assertEquals("tibero", SystemAdminController.dbKind("Tibero"));
        assertEquals("postgresql", SystemAdminController.dbKind(" postgresql "));
        assertNull(SystemAdminController.dbKind(""));
        assertThrows(ApiException.class, () -> SystemAdminController.dbKind("mysql"));
    }

    @Test
    void systemIdAndTeams() {
        assertTrue(SystemAdminController.ID.matcher("icam").matches());
        assertFalse(SystemAdminController.ID.matcher("ICAM").matches());
        assertEquals(5, SystemAdminController.TEAMS.size());
        assertEquals("admin", SystemAdminController.TEAMS.get("admins"));
    }
}
