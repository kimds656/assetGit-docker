package com.assetcms.ext.dbconfig;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class DbPrAnalyzerTest {
    private static DbPrAnalyzer.PrFile f(String path, String status) { return new DbPrAnalyzer.PrFile(path, status); }

    private static List<String> messages(DbPrAnalyzer.Result r, String path) {
        return r.items().stream().filter(i -> i.path().equals(path)).findFirst().orElseThrow()
                .findings().stream().map(x -> x.level() + ":" + x.message()).toList();
    }

    @Test
    void 오브젝트_경로에서_선점_키를_만든다() {
        assertThat(DbPaths.classify("db/objects/icam/Procedure/sr_xxx.sql").key()).isNull(); // 종류는 소문자 폴더
        assertThat(DbPaths.classify("db/objects/icam/procedure/sr_xxx.sql").key()).isEqualTo("ICAM/procedure/SR_XXX");
        assertThat(DbPaths.normalizeKey("icam/PROCEDURE/Sr_Xxx")).isEqualTo("ICAM/procedure/SR_XXX");
        assertThat(DbPaths.normalizeKey("ICAM/procedure")).isNull();
        assertThat(DbPaths.normalizeKey("ICAM/procedure/A;DROP")).isNull();
        assertThat(DbPaths.classify("web/backend/x.java")).isNull();
    }

    @Test
    void 선점_상태에_따라_판정한다() {
        var files = List.of(
                f("db/objects/ICAM/procedure/MINE.sql", "modified"),
                f("db/objects/ICAM/procedure/OTHER.sql", "modified"),
                f("db/objects/ICAM/procedure/NONE.sql", "modified"),
                f("db/objects/ICAM/procedure/BRANCH.sql", "modified"));
        var locks = Map.of(
                "ICAM/procedure/MINE", new DbPrAnalyzer.Lock("dev01", "feature/1-a"),
                "ICAM/procedure/OTHER", new DbPrAnalyzer.Lock("dev02", "feature/2-b"),
                "ICAM/procedure/BRANCH", new DbPrAnalyzer.Lock("dev01", "feature/old"));
        var r = DbPrAnalyzer.analyze(files, "dev01", "feature/1-a", locks, Set.of());
        assertThat(messages(r, "db/objects/ICAM/procedure/MINE.sql")).containsExactly("INFO:Object lock OK");
        assertThat(messages(r, "db/objects/ICAM/procedure/OTHER.sql").get(0)).startsWith("ERROR:Locked by dev02");
        assertThat(messages(r, "db/objects/ICAM/procedure/NONE.sql").get(0)).startsWith("WARN:Changed without an object lock");
        assertThat(messages(r, "db/objects/ICAM/procedure/BRANCH.sql").get(0)).startsWith("WARN:The object lock is on a different branch");
        assertThat(r.errors()).isEqualTo(1);
        assertThat(r.dbApproval()).isTrue();
        assertThat(r.dbaApproval()).isFalse();
    }

    @Test
    void 변경_스크립트는_짝과_번호와_수정금지를_본다() {
        var files = List.of(
                f("db/changes/V20261220100000__add_col.sql", "added"),
                f("db/changes/U20261220100000__add_col.sql", "added"),
                f("db/changes/V20261220110000__no_undo.sql", "added"),
                f("db/changes/V20261201000000__old.sql", "modified"),
                f("db/changes/V20261219000000__dup.sql", "added"),
                f("db/changes/U20261219000000__dup.sql", "added"),
                f("db/changes/add_col.sql", "added"));
        var r = DbPrAnalyzer.analyze(files, "dev01", "feature/1-a", Map.of(), Set.of("20261219000000"));
        assertThat(messages(r, "db/changes/V20261220100000__add_col.sql")).isEmpty();
        assertThat(messages(r, "db/changes/V20261220110000__no_undo.sql").get(0)).contains("Missing undo script");
        assertThat(messages(r, "db/changes/V20261201000000__old.sql").get(0)).contains("can't be modified");
        assertThat(messages(r, "db/changes/V20261219000000__dup.sql").get(0)).contains("already exists");
        assertThat(messages(r, "db/changes/add_col.sql").get(0)).contains("Invalid file name");
    }

    @Test
    void 관리_스크립트는_dba_승인으로_표시한다() {
        var r = DbPrAnalyzer.analyze(List.of(f("db/admin/A20261220100100__create_work_schema.sql", "added")),
                "admin1", "feature/work", Map.of(), Set.of());
        assertThat(r.dbaApproval()).isTrue();
        assertThat(r.errors()).isZero();
        var bad = DbPrAnalyzer.analyze(List.of(f("db/admin/create.sql", "added")), "admin1", "feature/work", Map.of(), Set.of());
        assertThat(bad.errors()).isEqualTo(1);
    }

    @Test
    void db_밖_파일은_보지_않는다() {
        var r = DbPrAnalyzer.analyze(List.of(f("web/backend/A.java", "modified"), f("db/README.md", "modified")),
                "dev01", "feature/1-a", Map.of(), Set.of());
        assertThat(r.items()).isEmpty();
        assertThat(r.dbApproval()).isFalse();
    }

    @Test
    void 파괴적_변경은_dba_승인_스모크_시험은_안내() {
        var r = DbPrAnalyzer.analyze(List.of(
                f("db/changes/V20261224100000__risk_drop_tb_a_x.sql", "added"),
                f("db/changes/U20261224100000__risk_drop_tb_a_x.sql", "added"),
                f("db/tests/ICAM/SP_A.sql", "added"),
                f("db/tests/sp_a.sql", "added")), "dev01", "feature/1-a", Map.of(), Set.of());
        assertThat(r.dbaApproval()).isTrue();
        assertThat(messages(r, "db/changes/V20261224100000__risk_drop_tb_a_x.sql")).anyMatch(m -> m.startsWith("WARN:Destructive change"));
        assertThat(messages(r, "db/changes/U20261224100000__risk_drop_tb_a_x.sql")).noneMatch(m -> m.contains("Destructive"));
        assertThat(messages(r, "db/tests/ICAM/SP_A.sql")).containsExactly("INFO:Smoke test: db-pr runs it in the CI schema and rolls it back.");
        assertThat(messages(r, "db/tests/sp_a.sql")).allMatch(m -> m.startsWith("ERROR:"));
        var plain = DbPrAnalyzer.analyze(List.of(f("db/changes/V20261224100000__add_x.sql", "added"), f("db/changes/U20261224100000__add_x.sql", "added")),
                "dev01", "feature/1-a", Map.of(), Set.of());
        assertThat(plain.dbaApproval()).isFalse();
    }

    @Test
    void 기준_데이터_이름_규칙() {
        var r = DbPrAnalyzer.analyze(List.of(f("db/seed/R__menu.sql", "modified"), f("db/seed/menu.sql", "added")), "dev01", "feature/1-a", Map.of(), Set.of());
        assertThat(messages(r, "db/seed/R__menu.sql")).allMatch(m -> m.startsWith("INFO:Seed data"));
        assertThat(messages(r, "db/seed/menu.sql")).allMatch(m -> m.startsWith("ERROR:"));
    }
}
