package com.assetcms.dbtools;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class WorkOpsTest {
    @Test
    void 요청_파일_지시() {
        assertEquals(new WorkOps.Directive("reload", List.of()), WorkOps.directive("-- 설명\n-- @work-op reload ALL\n"));
        assertEquals(new WorkOps.Directive("reload", List.of("TB_A", "TB_B")), WorkOps.directive("-- @work-op reload TB_A,TB_B"));
        assertEquals(new WorkOps.Directive("sync", List.of()), WorkOps.directive("-- @work-op sync\r\n"));
        assertNull(WorkOps.directive("-- @work-op drop ALL"));
        assertNull(WorkOps.directive("CREATE USER X IDENTIFIED BY ${P};"));
        assertEquals(new WorkOps.Directive("rebuild", List.of("WORK")), WorkOps.directive("-- @work-op rebuild"));
        assertEquals(new WorkOps.Directive("rebuild", List.of("CI")), WorkOps.directive("-- @work-op rebuild CI\n"));
        assertNull(WorkOps.directive("-- @work-op rebuild PROD"));
    }

    @Test
    void 열_정의() {
        assertEquals("VARCHAR2(100)", WorkOps.typeOf("VARCHAR2", 100, null, null));
        assertEquals("NUMBER", WorkOps.typeOf("NUMBER", 22, null, null));
        assertEquals("NUMBER(10)", WorkOps.typeOf("NUMBER", 22, 10, 0));
        assertEquals("NUMBER(15,2)", WorkOps.typeOf("NUMBER", 22, 15, 2));
        assertEquals("DATE", WorkOps.typeOf("DATE", 7, null, null));
    }

    @Test
    void 종류에서_파일_경로() {
        assertEquals("db/objects/ICAM/package_body/PK_A.sql", WorkOps.fileOf("ICAM", "PACKAGE BODY", "PK_A").path());
        assertNull(WorkOps.fileOf("ICAM", "TABLE", "TB_A"));
    }

    @Test
    void 시퀀스_올릴_폭() {
        assertEquals(0, WorkOps.bumpBy(500, 300, 1), "이미 크면 그대로");
        assertEquals(0, WorkOps.bumpBy(300, 300, 1));
        assertEquals(200, WorkOps.bumpBy(100, 300, 1));
        assertEquals(210, WorkOps.bumpBy(100, 305, 10), "증가폭의 배수");
    }
}
