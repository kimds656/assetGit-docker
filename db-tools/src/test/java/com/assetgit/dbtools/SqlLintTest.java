package com.assetgit.dbtools;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqlLintTest {
    private static List<String> rules(List<SqlLint.Finding> fs) {
        return fs.stream().map(f -> f.level() + ":" + f.rule()).toList();
    }

    @Test
    void V_파괴적_구문은_risk_파일에만() {
        String sql = "-- DROP TABLE 은 주석이라 괜찮다\nALTER TABLE ICAM.TB_A DROP COLUMN X;\nTRUNCATE TABLE ICAM.TB_B;\nALTER TABLE ICAM.TB_A ADD (Y NUMBER);\n";
        assertEquals(List.of("ERROR:destructive", "ERROR:destructive"), rules(SqlLint.change("db/changes/V20261224100000__drop_x.sql", sql)));
        assertEquals(List.of("WARN:destructive", "WARN:destructive"), rules(SqlLint.change("db/changes/V20261224100000__risk_drop_x.sql", sql)));
    }

    @Test
    void WHERE_없는_UPDATE_DELETE() {
        String sql = "UPDATE ICAM.TB_A SET X = 'WHERE';\nDELETE FROM ICAM.TB_B WHERE ID = 1;\nDELETE ICAM.TB_C;\n"
                + "MERGE INTO ICAM.TB_D d USING DUAL ON (d.ID = 1) WHEN MATCHED THEN UPDATE SET d.X = 1;\n";
        assertEquals(List.of("ERROR:no-where", "ERROR:no-where"), rules(SqlLint.change("db/changes/V20261224100000__fix.sql", sql)));
        assertEquals(List.of("WARN:no-where", "WARN:no-where"), rules(SqlLint.change("db/changes/V20261224100000__fix.sql", "-- @lint-allow no-where: 새 열로 옮기기\n" + sql)));
    }

    @Test
    void GRANT_ALL_은_V_U_모두_금지() {
        assertEquals(List.of("ERROR:grant-all"), rules(SqlLint.change("db/changes/V20261224100000__g.sql", "GRANT ALL ON ICAM.TB_A TO X;")));
        assertEquals(List.of("ERROR:grant-all"), rules(SqlLint.undo("GRANT ALL ON ICAM.TB_A TO X;")));
        assertTrue(SqlLint.undo("DROP TABLE ICAM.TB_NEW;").isEmpty());
    }

    @Test
    void 코드는_늘어난_COMMIT만_막는다() {
        String old = "CREATE OR REPLACE PROCEDURE SP_A IS BEGIN UPDATE T SET X = 1 WHERE 1 = 1; COMMIT; END;\n/\n";
        String same = old.replace("X = 1", "X = 2");
        String more = old.replace("COMMIT;", "COMMIT; ROLLBACK TO SP1; COMMIT; -- COMMIT 주석\n DBMS_OUTPUT.PUT_LINE('COMMIT');");
        assertTrue(SqlLint.object("procedure", same, old).isEmpty());
        assertEquals(List.of("ERROR:commit"), rules(SqlLint.object("procedure", more, old)));
        assertEquals(List.of("WARN:commit"), rules(SqlLint.object("procedure", "-- @lint-allow commit: 배치 중간 커밋\n" + more, old)));
        assertEquals(List.of("ERROR:commit"), rules(SqlLint.object("procedure", old, null)));
        assertTrue(SqlLint.object("package", "PACKAGE P IS PROCEDURE COMMIT_X; END;", null).isEmpty());
    }

    @Test
    void 자율_트랜잭션과_동적_DDL() {
        String s = "PROCEDURE SP_LOG IS PRAGMA AUTONOMOUS_TRANSACTION; BEGIN EXECUTE IMMEDIATE 'TRUNCATE TABLE TB_TMP'; END;";
        assertEquals(List.of("ERROR:autonomous", "ERROR:dynamic-ddl"), rules(SqlLint.object("procedure", s, null)));
    }

    @Test
    void 계약_변경_감지() {
        String a = "CREATE OR REPLACE PROCEDURE SP_A (\n  P_ID IN NUMBER, -- 번호\n  P_OUT OUT SYS_REFCURSOR\n) IS\nBEGIN NULL; END;\n/\n";
        String bodyOnly = a.replace("NULL;", "SELECT 1 INTO V FROM DUAL;");
        String spaced = a.replace("P_ID IN NUMBER,", "p_id   IN   number ,");
        String changed = a.replace("P_ID IN NUMBER,", "P_ID IN NUMBER, P_FLAG IN VARCHAR2 DEFAULT 'N',");
        assertNull(SqlLint.contract("procedure", bodyOnly, a));
        assertNull(SqlLint.contract("procedure", spaced, a));
        SqlLint.Finding f = SqlLint.contract("procedure", changed, a);
        assertNotNull(f);
        assertEquals("contract", f.rule());
        assertEquals("FUNCTION FN_X(P IN NUMBER)RETURN NUMBER", SqlLint.signature("function", "CREATE FUNCTION FN_X (P IN NUMBER) RETURN NUMBER AS BEGIN RETURN 1; END;"));
        assertNotNull(SqlLint.contract("package", "PACKAGE P IS PROCEDURE A(X NUMBER); END;", "PACKAGE P IS PROCEDURE A; END;"));
        assertNull(SqlLint.contract("package_body", "x", "y"));
    }

    @Test
    void 시험_파일은_COMMIT_DDL_금지() {
        assertTrue(SqlLint.test("BEGIN SP_A(1); IF 1 = 0 THEN RAISE_APPLICATION_ERROR(-20001, 'x'); END IF; END;\n/\n").isEmpty());
        assertEquals(List.of("ERROR:test-commit"), rules(SqlLint.test("INSERT INTO TB_A VALUES (1);\nCOMMIT;\n")));
        assertEquals(List.of("ERROR:test-commit"), rules(SqlLint.test("CREATE TABLE TB_X (A NUMBER);")));
    }

    @Test
    void 시험_파일_경로() {
        DbFile t = DbFile.of("db/tests/icam/sp_a.sql");
        assertEquals(DbFile.Kind.TEST, t.kind());
        assertEquals("db/tests/ICAM/SP_A.sql", DbFile.of("db/objects/ICAM/procedure/SP_A.sql").testPath());
    }

    @Test
    void 기준_데이터_파일() {
        String ok = "MERGE INTO ICAM.TB_CODE c USING (SELECT 'A' CD FROM DUAL) s ON (c.CD = s.CD)\n"
                + "WHEN NOT MATCHED THEN INSERT (CD) VALUES (s.CD);\nUPDATE ICAM.TB_CODE SET NM = 'x' WHERE CD = 'A';\n";
        assertTrue(SqlLint.seed(ok).isEmpty());
        assertEquals(List.of("ERROR:seed-ddl", "ERROR:no-where", "WARN:seed-insert"),
                rules(SqlLint.seed("ALTER TABLE ICAM.TB_CODE ADD (X NUMBER);\nDELETE FROM ICAM.TB_CODE;\nINSERT INTO ICAM.TB_CODE (CD) VALUES ('B');\n")));
        assertEquals(DbFile.Kind.SEED, DbFile.of("db/seed/R__menu_codes.sql").kind());
        assertEquals(DbFile.Kind.OTHER, DbFile.of("db/seed/menu.sql").kind());
    }
}
