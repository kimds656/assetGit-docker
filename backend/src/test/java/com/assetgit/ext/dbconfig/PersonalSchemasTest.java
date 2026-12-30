package com.assetgit.ext.dbconfig;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PersonalSchemasTest {

    @Test
    void queriesUseValidatedNamesOnly() {
        List<String> q = PersonalSchemas.queries("ICAM", "ICAM_ADMIN");
        assertThat(q).hasSize(4);
        assertThat(q.get(0)).contains("LIKE 'ICAM\\_%' ESCAPE '\\'");
        assertThat(q.get(2)).contains("FROM ICAM_ADMIN.DB_CHANGE_HISTORY");
        assertThat(PersonalSchemas.queries("ICAM", "bad name").get(2)).doesNotContain("DB_CHANGE_HISTORY");
        assertThatThrownBy(() -> PersonalSchemas.queries("ICAM' OR 1=1", "A")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void assemblesStatePerSchema() {
        List<Object> results = List.of(
                List.of(List.of("ICAM_DEV01", "2026-12-30T10:00"), List.of("ICAM_DEV02", "2026-12-30T10:00"),
                        List.of("ICAM_WORK", "2026-01-01T00:00"), List.of("ICAM_SNAP", "2026-01-01T00:00")),
                List.of(List.of("ICAM_DEV01", "TABLE", "VALID", 12L), List.of("ICAM_DEV01", "PROCEDURE", "INVALID", 1L),
                        List.of("ICAM_DEV02", "SYNONYM", "VALID", 40L)),
                List.of(List.of("ICAM_DEV01", "clone-me", "OK", "abc123", "dev", "pipeline:x", "2026-12-30T10:05"),
                        List.of("ICAM_DEV01", "apply", "OK", "def456", "feature/a", "dev01", "2026-12-30T11:00")),
                "ORA-00942: table or view does not exist");
        Map<String, Object> out = PersonalSchemas.assemble("ICAM", results, Map.of("DEV01", "dev01", "DEV02", "dev02"), List.of("icam_work"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) out.get("items");
        assertThat(items).extracting(m -> m.get("schema")).containsExactly("ICAM_DEV01", "ICAM_DEV02"); // WORK 는 접속 계정, SNAP 은 사용자 아님
        assertThat(items.get(0)).containsEntry("state", "READY").containsEntry("tables", 12L).containsEntry("invalid", 1L).containsEntry("developer", "dev01");
        assertThat(items.get(1)).containsEntry("state", "NOT_CLONED").containsEntry("synonyms", 40L);
        assertThat(PersonalSchemas.suffixOf("dev.01")).isEqualTo("DEV_01");
    }
}
