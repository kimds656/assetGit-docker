package com.assetcms.ext.dbconfig;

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
    }

    @Test
    void personalScriptGrantsDirectlyOnShared() {
        String sql = DbSchemaRequestController.personalScript("ICAM_DEV01", "ICAM_WORK", null, "ME_SCHEMA_PW", "admin");
        assertThat(sql).contains("CREATE USER ICAM_DEV01 IDENTIFIED BY ${ME_SCHEMA_PW};")
                .contains("GRANT CREATE VIEW, CREATE SYNONYM, CREATE PROCEDURE, CREATE TYPE TO ICAM_DEV01;")
                .contains("WHERE OWNER = 'ICAM_WORK'")
                .contains("' ON ICAM_WORK.\"' || r.OBJECT_NAME || '\" TO ICAM_DEV01'")
                .doesNotContain(" ROLE ")
                .endsWith("END;\n/\n");
    }
}
