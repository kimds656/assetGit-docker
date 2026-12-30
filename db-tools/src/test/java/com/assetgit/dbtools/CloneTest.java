package com.assetgit.dbtools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CloneTest {
    static final DataRules RULES = DataRules.parse("""
            # 주석
            *              ALL
            TB_FILE_LOB    NONE
            TB_SYS_LOG     WHERE LOG_DT >= SYSDATE - 30
            TB_USER_2*     SKIP
            TB_USER_*      NONE
            """);

    @Test
    void rulePicksExactThenLongestPattern() {
        assertEquals(DataRules.Mode.ALL, RULES.of("TB_CODE").mode());
        assertEquals(DataRules.Mode.NONE, RULES.of("TB_FILE_LOB").mode());
        assertEquals("LOG_DT >= SYSDATE - 30", RULES.of("TB_SYS_LOG").where());
        assertEquals(DataRules.Mode.SKIP, RULES.of("TB_USER_20261025").mode()); // TB_USER_2* 가 TB_USER_* 보다 길다
        assertEquals(DataRules.Mode.NONE, RULES.of("TB_USER_X").mode());
        assertEquals(DataRules.Mode.NONE, DataRules.parse("TB_A ALL").of("TB_B").mode()); // 맞는 줄이 없으면 구조만
    }

    @Test
    void ruleFileRejectsUnsafe() {
        assertThrows(ToolException.class, () -> DataRules.parse("TB_A WHERE 1=1; DROP TABLE X"));
        assertThrows(ToolException.class, () -> DataRules.parse("TB_A WHERE A = 1 -- x"));
        assertThrows(ToolException.class, () -> DataRules.parse("TB_A WHERE"));
        assertThrows(ToolException.class, () -> DataRules.parse("TB_A ALL extra"));
        assertThrows(ToolException.class, () -> DataRules.parse("TB-A ALL"));
    }

    @Test
    void planAppliesExcludeAndSkip() {
        Clone.Plan p = Clone.plan(List.of("TB_CODE", "TB_SYS_LOG", "TB_USER_20261025", "TB_LOGIN", "DB_CHANGE_HISTORY"), RULES, Set.of("TB_LOGIN"));
        assertEquals(List.of("TB_CODE", "TB_SYS_LOG", "TB_LOGIN"), p.tables());
        assertEquals(List.of("TB_USER_20261025"), p.skipped());
        assertEquals(DataRules.Mode.NONE, p.rules().get("TB_LOGIN").mode()); // 재적재 제외 표는 구조만
        assertEquals(DataRules.Mode.WHERE, p.rules().get("TB_SYS_LOG").mode());
        assertEquals(DataRules.Mode.NONE, Clone.plan(List.of("TB_CODE"), DataRules.structureOnly(), Set.of()).rules().get("TB_CODE").mode());
    }

    @Test
    void remapsOnlyTheBaseSchema() {
        SchemaMap base = SchemaMap.parse("ICAM=ICAM"), work = SchemaMap.parse("ICAM=ICAM_WORK");
        String ddl = "CREATE TABLE \"ICAM\".\"TB_A\" (\"ID\" NUMBER, CONSTRAINT \"PK_A\" PRIMARY KEY (\"ID\"));\n"
                + "CREATE OR REPLACE SYNONYM \"ICAM\".\"S1\" FOR \"KSD\".\"T\";\nCREATE VIEW ICAM.V AS SELECT 'ICAM.X' FROM ICAM.TB_A;";
        String out = Clone.remap(ddl, base, work);
        assertTrue(out.contains("CREATE TABLE \"ICAM_WORK\".\"TB_A\""));
        assertTrue(out.contains("SYNONYM \"ICAM_WORK\".\"S1\" FOR \"KSD\".\"T\""));
        assertTrue(out.contains("ICAM_WORK.V AS SELECT 'ICAM.X' FROM ICAM_WORK.TB_A")); // 문자열 안은 그대로
    }

    @Test
    void cloneDirective() {
        assertEquals(new WorkOps.Directive("clone", List.of("WORK")), WorkOps.directive("-- @work-op clone WORK\n"));
        assertEquals(new WorkOps.Directive("clone", List.of("CI")), WorkOps.directive("-- @work-op clone CI"));
        assertEquals(null, WorkOps.directive("-- @work-op clone PROD"));
        assertEquals(new WorkOps.Directive("clone-me", List.of("ICAM_DEV01")), WorkOps.directive("-- @work-op clone-me ICAM_DEV01"));
        assertEquals(null, WorkOps.directive("-- @work-op clone-me"));
        assertEquals(null, WorkOps.directive("-- @work-op clone-me A,B"));
    }

    @Test
    void cloneMeTarget() {
        SchemaMap work = SchemaMap.parse("ICAM=ICAM_WORK"), base = SchemaMap.parse("ICAM=ICAM");
        assertEquals("ICAM_DEV01", Personal.cloneTarget("ICAM_DEV01", work, base).target("ICAM"));
        assertThrows(ToolException.class, () -> Personal.cloneTarget("ICAM_WORK", work, base));
        assertThrows(ToolException.class, () -> Personal.cloneTarget("ICAM", work, base));
        assertThrows(ToolException.class, () -> Personal.cloneTarget("ICAM_DEV01", SchemaMap.parse("ICAM=ICAM_WORK,KSD=KSD_WORK"), base));
    }
}
