package com.assetcms.dbtools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 공용 작업 스키마 보호: 호환 안 되는 표 변경 보류, 열 목록 없는 INSERT, 병합되지 않은 변경. */
class SharedSafetyTest {
    private static List<String> rules(List<SqlLint.Finding> fs) {
        return fs.stream().map(f -> f.level() + ":" + f.rule()).toList();
    }

    @Test
    void 호환_안_되는_표_변경() {
        assertNull(SqlLint.breaking("ALTER TABLE ICAM.TB_A ADD (FEE_RATE NUMBER(5,4))"));
        assertNull(SqlLint.breaking("ALTER TABLE ICAM.TB_A ADD (FLAG CHAR(1) DEFAULT 'N' NOT NULL)"));
        assertNull(SqlLint.breaking("ALTER TABLE ICAM.TB_A ADD CONSTRAINT CK_A CHECK (X IS NOT NULL)"));
        assertTrue(SqlLint.breaking("ALTER TABLE ICAM.TB_A ADD (FLAG CHAR(1) NOT NULL)").contains("NOT NULL"));
        assertTrue(SqlLint.breaking("ALTER TABLE ICAM.TB_A MODIFY (AMT NUMBER(20,2))").contains("MODIFY"));
        assertTrue(SqlLint.breaking("ALTER TABLE ICAM.TB_A RENAME COLUMN AMT TO AMOUNT").contains("RENAME"));
        assertTrue(SqlLint.breaking("RENAME TB_A TO TB_B").contains("RENAME"));
        assertNull(SqlLint.breaking("CREATE INDEX IX_A ON ICAM.TB_A (AMT)"));
    }

    @Test
    void 개인_push_로_공용에_넣지_않을_V() {
        assertEquals(List.of(), SqlLint.holdReasons("db/changes/V20261228090000__add_fee_rate.sql", "ALTER TABLE ICAM.TB_A ADD (FEE_RATE NUMBER);\n"));
        assertEquals(1, SqlLint.holdReasons("db/changes/V20261228090000__risk_drop_x.sql", "ALTER TABLE ICAM.TB_A DROP COLUMN X;\n").size());
        assertEquals(1, SqlLint.holdReasons("db/changes/V20261228090000__flag.sql", "ALTER TABLE ICAM.TB_A ADD (F CHAR(1) NOT NULL);\n").size());
        // 주석 안의 MODIFY 는 보지 않는다
        assertEquals(List.of(), SqlLint.holdReasons("db/changes/V20261228090000__c.sql", "-- MODIFY 는 다음에\nALTER TABLE ICAM.TB_A ADD (X NUMBER);\n"));
        assertEquals(List.of("WARN:breaking"), rules(SqlLint.change("db/changes/V20261228090000__m.sql", "ALTER TABLE ICAM.TB_A MODIFY (AMT NUMBER(20,2));\n")));
    }

    @Test
    void 열_목록_없는_INSERT() {
        assertEquals(List.of("WARN:insert-columns"), rules(SqlLint.change("db/changes/V20261228090000__d.sql", "INSERT INTO ICAM.TB_A VALUES (1, 'A');\n")));
        assertEquals(List.of(), rules(SqlLint.change("db/changes/V20261228090000__d.sql", "INSERT INTO ICAM.TB_A (ID, NM) VALUES (1, 'A');\n")));
        assertEquals(List.of("WARN:insert-columns"), rules(SqlLint.change("db/changes/V20261228090000__d.sql", "INSERT INTO ICAM.TB_A a\n  SELECT * FROM ICAM.TB_B;\n")));
        // 코드는 새로 늘어난 것만, 행 변수(VALUES v_rec)는 괜찮다
        String before = "CREATE OR REPLACE PROCEDURE P IS BEGIN INSERT INTO TB_A VALUES (1); END;\n/\n";
        assertEquals(List.of(), rules(SqlLint.object("procedure", before, before)));
        assertEquals(List.of("WARN:insert-columns"), rules(SqlLint.object("procedure",
                "CREATE OR REPLACE PROCEDURE P IS BEGIN INSERT INTO TB_A VALUES (1); INSERT INTO TB_B SELECT * FROM TB_C; END;\n/\n", before)));
        assertEquals(List.of(), rules(SqlLint.object("procedure",
                "CREATE OR REPLACE PROCEDURE P IS r TB_A%ROWTYPE; BEGIN INSERT INTO TB_A VALUES r; END;\n/\n", null)));
    }

    @Test
    void 병합되지_않은_공용_변경() {
        Instant now = Instant.parse("2026-12-28T00:00:00Z");
        Instant old = now.minus(20, ChronoUnit.DAYS), fresh = now.minus(2, ChronoUnit.DAYS);
        List<History.Applied> rows = List.of(
                new History.Applied("20261201000000", "V", "db/changes/V20261201000000__a.sql", "dev01", "feature/1-a", old),  // dev 에 있음
                new History.Applied("20261202000000", "V", "db/changes/V20261202000000__b.sql", "dev02", "feature/2-b", old),  // 버려짐
                new History.Applied("20261203000000", "V", "db/changes/V20261203000000__c.sql", "dev03", "feature/3-c", old),
                new History.Applied("20261203000000", "U", "db/changes/U20261203000000__c.sql", "dev03", "feature/3-c", fresh), // 되돌림
                new History.Applied("20261226000000", "V", "db/changes/V20261226000000__d.sql", "dev04", "feature/4-d", fresh)); // 아직 새것
        List<Drift.Orphan> o = Drift.orphans(rows, Set.of("20261201000000"), now, 14);
        assertEquals(1, o.size());
        assertEquals("20261202000000", o.get(0).version());
        assertEquals("dev02", o.get(0).by());
        assertEquals(20, o.get(0).days());
    }
}
