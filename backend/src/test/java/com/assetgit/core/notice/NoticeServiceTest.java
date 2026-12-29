package com.assetgit.core.notice;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NoticeServiceTest {
    @Test
    void onlyDbOpsRequestTitles() {
        assertThat(NoticeService.isDbOpsTitle("[DB 관리] 공용 작업 스키마 데이터 재적재(전체) (RELOAD)")).isTrue();
        assertThat(NoticeService.isDbOpsTitle("[DB 관리] 운용 데이터 재적재: 운용 → 기준 → 공용 (SNAPSHOT)")).isTrue();
        assertThat(NoticeService.isDbOpsTitle("[DB 관리] ICAM_WORK 스키마 만들기 (WORK)")).isFalse();
        assertThat(NoticeService.isDbOpsTitle("기능 추가 (RELOAD)")).isFalse();
        assertThat(NoticeService.isDbOpsTitle("[DB admin] Reload shared work schema data (all) (RELOAD)")).isTrue();
        assertThat(NoticeService.isDbOpsTitle("[DB admin] Create schema ICAM_WORK (WORK)")).isFalse();
        assertThat(NoticeService.isDbOpsTitle("[DB 관리] 공용 작업 스키마 다시 채우기: 동기화 + 전체 재적재 (REBUILD)")).isTrue();
    }

    @Test
    void assetTalkLinkUsesPublicUrlAndSkipsWhenUnset() {
        var on = new AssetTalkSender("http://talk.invalid/hook", "", "https://assetgit.example.invalid/", new ObjectMapper());
        assertThat(on.body("t", "x", "/repos/icam/app/pulls/3")).containsEntry("link", "https://assetgit.example.invalid/repos/icam/app/pulls/3");
        var off = new AssetTalkSender("", "", "", new ObjectMapper());
        assertThat(off.configured()).isFalse();
        assertThat(off.send("t", "x", null)).contains("not configured");
    }

    @Test
    void checkWorkflowsNotifyOnlyOnFailure() {
        var published = new java.util.ArrayList<String>();
        var svc = new NoticeService(null, null, null) {
            @Override public long publish(String systemId, String kind, String level, String title, String body, String link, String actor) {
                published.add(kind + "|" + level + "|" + title);
                return 0;
            }
        };
        var om = new ObjectMapper();
        java.util.function.BiFunction<String, String, com.fasterxml.jackson.databind.JsonNode> run = (name, concl) -> om.createObjectNode()
                .put("action", "completed").set("workflow_run", om.createObjectNode().put("name", name).put("conclusion", concl));
        svc.onGiteaEvent("workflow_run", run.apply("db-drift", "success"), "x");
        svc.onGiteaEvent("workflow_run", run.apply("db-drift", "failure"), "x");
        svc.onGiteaEvent("workflow_run", run.apply("db-overlay-report", "failure"), "x");
        svc.onGiteaEvent("workflow_run", run.apply("db-deploy-prod", "success"), "x");
        svc.onGiteaEvent("workflow_run", run.apply("db-pr", "failure"), "x");
        assertThat(published).hasSize(3);
        assertThat(published.get(0)).startsWith("DB_CHECK|WARN|DB changes found outside");
        assertThat(published.get(1)).startsWith("DB_CHECK|WARN|Stale personal schema");
        assertThat(published.get(2)).startsWith("DB_PROD|OK|Production DB release done");
    }
}
