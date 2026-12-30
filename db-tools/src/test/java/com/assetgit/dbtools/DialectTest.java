package com.assetgit.dbtools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class DialectTest {

    @Test
    void picksByProduct() {
        assertEquals(Dialect.ORACLE, Dialect.forProduct("Tibero"));
        assertEquals(Dialect.ORACLE, Dialect.forProduct("Oracle"));
        assertEquals(Dialect.POSTGRESQL, Dialect.forProduct("PostgreSQL"));
        assertThrows(ToolException.class, () -> Dialect.forProduct("MySQL"));
    }

    @Test
    void namesAndSchema() {
        assertEquals("\"ICAM_WORK\"", Dialect.ORACLE.ident("icam_work"));
        assertEquals("\"icam_work\"", Dialect.POSTGRESQL.ident("ICAM_WORK"));
        assertEquals("ALTER SESSION SET CURRENT_SCHEMA = \"ICAM\"", Dialect.ORACLE.setSchema("ICAM"));
        assertEquals("SET search_path TO \"icam\"", Dialect.POSTGRESQL.setSchema("ICAM"));
        assertThrows(ToolException.class, () -> Dialect.ORACLE.ident("A\"; DROP"));
        assertTrue(Dialect.POSTGRESQL.firstRow("SELECT 1").endsWith("LIMIT 1"));
    }

    @Test
    void postgresHasNoOracleOnlyFeatures() {
        assertNull(Dialect.POSTGRESQL.source());
        assertNull(Dialect.POSTGRESQL.recompile("PROCEDURE", "A", "B"));
        ToolException e = assertThrows(ToolException.class, () -> Dialect.POSTGRESQL.require(Dialect.Feature.PERSONAL));
        assertTrue(e.getMessage().contains("준비 중"));
        Dialect.ORACLE.require(Dialect.Feature.PERSONAL);
        assertEquals("ALTER PACKAGE \"ICAM\".\"PK_A\" COMPILE BODY", Dialect.ORACLE.recompile("PACKAGE BODY", "ICAM", "PK_A"));
    }

    @Test
    void dollarQuotesKeepSemicolons() {
        List<String> s = SqlScript.split("DO $$ BEGIN PERFORM 1; END $$;\nUPDATE T SET A = 1 WHERE B = 2;");
        assertEquals(List.of("DO $$ BEGIN PERFORM 1; END $$", "UPDATE T SET A = 1 WHERE B = 2"), s);
        List<String> tagged = SqlScript.split("DO $x$ BEGIN RAISE NOTICE '$$;'; END $x$;\nSELECT 1;");
        assertEquals(2, tagged.size());
        // Oracle 이름 안의 $ 는 따옴표가 아니다
        assertEquals(List.of("SELECT * FROM V$SESSION WHERE A$B$C = 1", "SELECT 2"), SqlScript.split("SELECT * FROM V$SESSION WHERE A$B$C = 1;\nSELECT 2;"));
    }
}
