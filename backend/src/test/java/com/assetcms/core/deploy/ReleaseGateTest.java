package com.assetcms.core.deploy;

import com.assetcms.common.ApiException;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReleaseGateTest {
    @Test
    void tagMustStartWithVAndBeSafe() {
        assertEquals("v2026.12.27-1", ReleaseGate.tag(" v2026.12.27-1 "));
        assertEquals("v1", ReleaseGate.tag("v1"));
        for (String bad : new String[]{"", "1.0", "release-1", "v", "v1..2", "v1.lock", "v1.", "v1/2", "v1 2", "v-" + "x".repeat(40)}) {
            assertThrows(ApiException.class, () -> ReleaseGate.tag(bad), bad);
        }
    }

    @Test
    void requesterCannotApproveOwnRequest() {
        assertThrows(ApiException.class, () -> ReleaseGate.notSelf("dev01", "dev01"));
        assertThrows(ApiException.class, () -> ReleaseGate.notSelf("Dev01", "dev01"));
        ReleaseGate.notSelf("dev01", "lead01");
    }

    @Test
    void onlyOpenRequestCanBeDecided() {
        ReleaseRequestRow tagged = row("TAGGED");
        assertThrows(ApiException.class, () -> ReleaseGate.status(tagged, "REQUESTED"));
        ReleaseGate.status(row("REQUESTED"), "REQUESTED");
    }

    @Test
    void notesRequiredAndTagMessageNamesBothPeople() {
        assertThrows(ApiException.class, () -> ReleaseGate.notes("  "));
        String m = ReleaseGate.tagMessage(row("REQUESTED"), "lead01");
        assertTrue(m.contains("Requested by: dev01") && m.contains("Approved by: lead01") && m.contains("정산 수수료"), m);
    }

    private static ReleaseRequestRow row(String status) {
        return new ReleaseRequestRow(7, "ICAM", "icam/icam-db", "v1", "abc", "정산 수수료", status, "dev01",
                OffsetDateTime.now(), null, null, null, null);
    }
}
