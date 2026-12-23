package com.assetcms.dbtools;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DriftTest {
    @Test
    void 저장소_스키마_대조() {
        Map<String, String> repo = Map.of(
                "db/objects/ICAM/procedure/A.sql", "PROCEDURE A IS BEGIN NULL; END;",
                "db/objects/ICAM/procedure/B.sql", "PROCEDURE B IS BEGIN NULL; END;",
                "db/objects/ICAM/procedure/C.sql", "PROCEDURE C IS BEGIN NULL; END;");
        Map<String, String> db = Map.of(
                "db/objects/ICAM/procedure/A.sql", "PROCEDURE A IS BEGIN NULL; END;",
                "db/objects/ICAM/procedure/B.sql", "PROCEDURE B IS BEGIN X; END;",
                "db/objects/ICAM/procedure/D.sql", "PROCEDURE D IS BEGIN NULL; END;");
        List<Drift.Entry> r = Drift.compare(repo, db);
        assertEquals(List.of(Drift.State.SAME, Drift.State.DIFF, Drift.State.MISSING, Drift.State.EXTRA),
                r.stream().map(Drift.Entry::state).toList());
        assertEquals("db/objects/ICAM/procedure/D.sql", r.get(3).path());
    }

    @Test
    void 흡수_파일은_정규화하면_같은_원문() {
        String n = "PROCEDURE A IS BEGIN NULL; END;";
        assertEquals("CREATE OR REPLACE PROCEDURE A IS BEGIN NULL; END;\n/\n", Drift.fileText(n));
        assertEquals(n, Source.normalize(Drift.fileText(n)));
    }

    @Test
    void 덧씌움_주간_판정() {
        assertEquals("CLEAN", Overlay.verdict(true, 30, 14));
        assertEquals("STALE", Overlay.verdict(false, 15, 14));
        assertEquals("OK", Overlay.verdict(false, 14, 14));
    }
}
