package com.assetgit.ext.dbconfig;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DbSchemaScriptTest {
    @Test
    void scriptUsesPlaceholderNotPassword() {
        String sql = DbSchemaRequestController.script("WORK", "ICAM_WORK", "TS_ICAM", "WORK_SCHEMA_PW", "admin");
        assertThat(sql).contains("CREATE USER ICAM_WORK IDENTIFIED BY ${WORK_SCHEMA_PW} DEFAULT TABLESPACE TS_ICAM;")
                .contains("GRANT CONNECT, RESOURCE TO ICAM_WORK;")
                .doesNotContain("\"");
    }

    @Test
    void passwordRuleAllowsUnquotedOnly() {
        assertThat(DbSchemaRequestController.PASSWORD.matcher("Work_2026_abc").matches()).isTrue();
        assertThat(DbSchemaRequestController.PASSWORD.matcher("short1").matches()).isFalse();
        assertThat(DbSchemaRequestController.PASSWORD.matcher("1startsDigit").matches()).isFalse();
        assertThat(DbSchemaRequestController.PASSWORD.matcher("has\"quote12").matches()).isFalse();
        assertThat(DbSchemaRequestController.PASSWORD.matcher("has${x}abcde").matches()).isFalse();
    }

    @Test
    void placeholdersMatchDbAdminWorkflow() {
        // template-repo/.gitea/workflows/db-admin.yml 의 env 이름과 같아야 한다
        assertThat(DbSchemaRequestController.PLACEHOLDER).containsEntry("WORK", "WORK_SCHEMA_PW").containsEntry("CI", "CI_SCHEMA_PW").containsEntry("ME", "ME_SCHEMA_PW");
        java.nio.file.Path wf = java.nio.file.Path.of("../deploy/assetgit/template-repo/.gitea/workflows/db-admin.yml");
        if (java.nio.file.Files.exists(wf)) {
            String yml = assertDoesNotThrowRead(wf);
            DbSchemaRequestController.PLACEHOLDER.values().forEach(v -> assertThat(yml).contains(v + ": ${{ secrets." + v + " }}"));
        }
    }

    private static String assertDoesNotThrowRead(java.nio.file.Path p) {
        try { return java.nio.file.Files.readString(p); } catch (java.io.IOException e) { throw new AssertionError(e); }
    }

    @Test
    void readOnlyScriptGrantsSelectOnly() {
        String sql = DbSchemaRequestController.readOnlyScript("ICAM_RO", java.util.List.of("ICAM", "ICAM_WORK"), "RO_SCHEMA_PW", "admin");
        assertThat(sql).contains("CREATE USER ICAM_RO IDENTIFIED BY ${RO_SCHEMA_PW};")
                .contains("GRANT CREATE SESSION TO ICAM_RO;")
                .contains("WHERE OWNER IN ('ICAM', 'ICAM_WORK')")
                .contains("'GRANT SELECT ON \"' || r.OWNER")
                .doesNotContain("RESOURCE").doesNotContain("EXECUTE ON").doesNotContain("INSERT")
                .endsWith("END;\n/\n");
    }

    @Test
    void personalScriptGrantsReadOnlyAndClones() {
        String sql = DbSchemaRequestController.personalScript("ICAM_DEV01", "ICAM_WORK", null, null, "ME_SCHEMA_PW", "admin");
        assertThat(sql).contains("CREATE USER ICAM_DEV01 IDENTIFIED BY ${ME_SCHEMA_PW};")
                .contains("CREATE TABLE, CREATE VIEW, CREATE SEQUENCE, CREATE SYNONYM, CREATE PROCEDURE, CREATE TRIGGER, CREATE TYPE TO ICAM_DEV01;")
                .contains("WHERE OWNER = 'ICAM_WORK'")
                .contains("'GRANT SELECT ON ICAM_WORK.\"' || r.OBJECT_NAME || '\" TO ICAM_DEV01'")
                .doesNotContain("INSERT").doesNotContain("UPDATE").doesNotContain("EXECUTE ON").doesNotContain("QUOTA")
                .endsWith("-- @work-op clone-me ICAM_DEV01\n");
        assertThat(DbSchemaRequestController.personalScript("ICAM_DEV01", "ICAM_WORK", "TS_DEV", 2048, "ME_SCHEMA_PW", "admin"))
                .contains("DEFAULT TABLESPACE TS_DEV;").contains("ALTER USER ICAM_DEV01 QUOTA 2048M ON TS_DEV;");
    }
}
