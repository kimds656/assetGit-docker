package com.assetcms.ext.dbconfig;

import com.assetcms.common.ApiException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DbWorkRequestTest {
    private static DbWorkRequestController.Col col(String action, String type, Boolean notNull, String def, String comment) {
        return DbWorkRequestController.Col.of(new DbWorkRequestController.ColumnInput(null, "tb_settle", action, "remark", type, notNull, def, comment, null, null), "icam");
    }

    @Test
    void addNullableIsCompatible() {
        var c = col("ADD", "varchar2( 200 char )", false, null, "비고's");
        assertThat(c.breaking()).isFalse();
        assertThat(c.forward()).contains("ALTER TABLE ICAM.TB_SETTLE ADD (REMARK VARCHAR2(200 CHAR));")
                .contains("COMMENT ON COLUMN ICAM.TB_SETTLE.REMARK IS '비고''s';");
        assertThat(c.backward()).contains("ALTER TABLE ICAM.TB_SETTLE DROP COLUMN REMARK;");
    }

    @Test
    void notNullWithoutDefaultAndDropAreBreaking() {
        assertThat(col("ADD", "NUMBER(15,2)", true, null, null).breaking()).isTrue();
        var withDefault = col("ADD", "NUMBER(15,2)", true, "0", null);
        assertThat(withDefault.breaking()).isFalse();
        assertThat(withDefault.forward()).contains("ADD (REMARK NUMBER(15,2) DEFAULT 0 NOT NULL);");
        var drop = col("DROP", "DATE", null, null, null);
        assertThat(drop.breaking()).isTrue();
        assertThat(drop.backward()).contains("ADD (REMARK DATE);");
    }

    @Test
    void rejectsUnsafeInput() {
        assertThatThrownBy(() -> col("ADD", "VARCHAR2(10)); DROP TABLE X; --", false, null, null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> col("ADD", "VARCHAR2(10)", false, "1); DROP", null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> col("RENAME", "DATE", false, null, null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> DbWorkRequestController.tables(List.of("TB_A", "x y"))).isInstanceOf(ApiException.class);
    }

    @Test
    void workScriptCarriesDirectiveOnly() {
        String s = DbWorkRequestController.workScript("RELOAD", List.of("TB_A", "TB_B"), "시험 데이터 초기화", "admin");
        assertThat(s).contains("\n-- @work-op reload TB_A,TB_B\n");
        assertThat(s.lines().filter(l -> !l.isBlank() && !l.startsWith("--"))).isEmpty();
        assertThat(DbWorkRequestController.workScript("SYNC", List.of(), "x", "admin")).contains("\n-- @work-op sync\n");
        assertThat(DbWorkRequestController.oneLine("a\n-- @work-op sync|b")).isEqualTo("a -- @work-op sync b");
    }

    @Test
    void snapshotRequestHasNoSqlAndNoDirective() {
        String s = DbWorkRequestController.workScript("SNAPSHOT", List.of(), "분기 갱신", "admin");
        assertThat(s.lines().filter(l -> !l.isBlank() && !l.startsWith("--"))).isEmpty();
        assertThat(s).doesNotContain("@work-op");
        assertThat(DbWorkRequestController.workPrBody("SNAPSHOT", List.of(), "분기 갱신", "db/admin/A1__prod_snapshot.sql")).contains("masking.txt");
    }

    @Test
    void rebuildRequestsCarryOneDirective() {
        String w = DbWorkRequestController.workScript("REBUILD", List.of(), "스키마 새로 만듦", "admin");
        assertThat(w).contains("\n-- @work-op rebuild WORK\n");
        assertThat(w.lines().filter(l -> l.matches("^--\\s*@work-op.*"))).hasSize(1);
        assertThat(w.lines().filter(l -> !l.isBlank() && !l.startsWith("--"))).isEmpty();
        assertThat(DbWorkRequestController.workScript("REBUILD_CI", List.of(), "x", "admin")).contains("\n-- @work-op rebuild CI\n");
        assertThat(DbWorkRequestController.workPrBody("REBUILD_CI", List.of(), "x", "db/admin/A1__ci_rebuild.sql")).contains("No data is loaded");
        assertThat(DbWorkRequestController.OPS).contains("REBUILD", "REBUILD_CI");
    }

    @Test
    void historyResolveFileCarriesDirectiveForDbTools() {
        String sql = DbWorkRequestController.resolveScript("PROD", "20261228090000", "OK", "FEE_RATE 열이 있음을 확인", "dba01");
        // db-tools History.directives 와 같은 모양: "-- @history-resolve DB_<대상> <14자리> OK|FAIL"
        assertThat(sql).containsPattern("(?m)^-- @history-resolve DB_PROD 20261228090000 OK$");
        assertThat(sql.lines().allMatch(l -> l.startsWith("--"))).isTrue(); // 실행할 SQL 없음
        assertThat(DbWorkRequestController.resolvePrBody("PROD", "20261228090000", "OK", "확인", "db/admin/A1__history_resolve.sql")).contains("release tag");
        assertThat(DbWorkRequestController.RESOLVE_TARGETS).containsExactlyInAnyOrder("DEV", "WORK", "CI", "ADMIN", "PROD");
    }
}
