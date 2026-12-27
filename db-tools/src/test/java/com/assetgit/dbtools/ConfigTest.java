package com.assetgit.dbtools;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConfigTest {
    @TempDir Path dir;

    private Config config(String body) throws Exception {
        Path f = dir.resolve("db.properties");
        Files.writeString(f, body);
        return new Config(f);
    }

    @Test
    void 개인_스키마_아이디_자리() throws Exception {
        Config c = config("DB_ME_SCHEMA_MAP=ICAM=ICAM_{ID},KSD=KSD_{ID}\nDB_ME_ID=dev01\n");
        SchemaMap m = c.schemaMap("DB_ME");
        assertEquals("ICAM_DEV01", m.target("ICAM"));
        assertEquals("KSD_DEV01", m.target("KSD"));
    }

    @Test
    void 아이디가_없거나_틀리면_오류() throws Exception {
        assertThrows(ToolException.class, () -> config("DB_ME_SCHEMA_MAP=ICAM=ICAM_{ID}\n").schemaMap("DB_ME"));
        assertThrows(ToolException.class, () -> config("DB_ME_SCHEMA_MAP=ICAM=ICAM_{ID}\nDB_ME_ID=a-b\n").schemaMap("DB_ME"));
    }

    @Test
    void 자리가_없으면_그대로() throws Exception {
        assertEquals("ICAM_WORK", config("DB_WORK_SCHEMA_MAP=ICAM=ICAM_WORK\n").schemaMap("DB_WORK").target("ICAM"));
    }
}
