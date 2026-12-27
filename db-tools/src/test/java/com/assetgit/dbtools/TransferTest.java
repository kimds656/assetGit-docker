package com.assetgit.dbtools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Types;
import org.junit.jupiter.api.Test;

class TransferTest {
    @Test
    void serverKeyIgnoresParamsAndCase() {
        assertEquals(Config.serverKey("jdbc:tibero:thin:@DEV-DB:8629:tibero"), Config.serverKey(" jdbc:tibero:thin:@dev-db:8629:tibero "));
        assertEquals(Config.serverKey("jdbc:postgresql://h:5432/app?ssl=true"), Config.serverKey("jdbc:postgresql://h:5432/app/"));
        assertEquals(Config.serverKey("jdbc:sqlserver://h:1433;databaseName=a"), Config.serverKey("jdbc:sqlserver://h:1433"));
    }

    @Test
    void differentHostOrDatabaseIsDifferentServer() {
        assertNotEquals(Config.serverKey("jdbc:tibero:thin:@dev-db:8629:tibero"), Config.serverKey("jdbc:tibero:thin:@work-db:8629:tibero"));
        // PostgreSQL 은 데이터베이스가 다르면 서로 조회할 수 없으니 다른 서버로 본다
        assertNotEquals(Config.serverKey("jdbc:postgresql://h:5432/dev"), Config.serverKey("jdbc:postgresql://h:5432/work"));
    }

    @Test
    void lobTypesUseSmallBatch() {
        assertTrue(Transfer.isLob(Types.CLOB));
        assertTrue(Transfer.isLob(Types.BLOB));
        assertFalse(Transfer.isLob(Types.VARCHAR));
        assertTrue(Transfer.BATCH_LOB < Transfer.BATCH);
    }
}
