package com.assetgit.dbtools;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class SourceTest {
    @Test
    void 파일과_DB_원문을_같은_모양으로() {
        String file = "create or replace editionable procedure SR_X IS\r\nBEGIN\r\n  NULL;  \r\nEND;\r\n/\r\n\r\n";
        String db = "procedure SR_X IS\nBEGIN\n  NULL;  \nEND;";
        assertEquals(Source.normalize(db), Source.normalize(file));
        assertEquals(Source.hash(Source.normalize(db)), Source.hash(Source.normalize(file)));
    }

    @Test
    void 줄_끝_공백은_원문대로_구분한다() {
        assertNotEquals(Source.normalize("PROCEDURE A IS\nBEGIN NULL; END;"), Source.normalize("PROCEDURE A IS \nBEGIN NULL; END;"));
    }
}
