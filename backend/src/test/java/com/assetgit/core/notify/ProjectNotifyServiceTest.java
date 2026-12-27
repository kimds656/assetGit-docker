package com.assetgit.core.notify;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectNotifyServiceTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void parseEmails() {
        assertEquals(List.of("a@x.com", "b@y.co.kr"), ProjectNotifyService.parseEmails("a@x.com, b@y.co.kr;a@x.com"));
        assertThrows(IllegalArgumentException.class, () -> ProjectNotifyService.parseEmails("not-mail"));
    }

    @Test
    void mergedPullRequest() throws Exception {
        var root = json.readTree("""
                {"action":"closed","sender":{"login":"dev01"},
                 "pull_request":{"number":7,"title":"계좌 조회","merged":true,"base":{"ref":"dev"},"head":{"ref":"feature/a"},"html_url":"http://g/pr/7"}}
                """);
        String[] m = ProjectNotifyService.message("pull_request", root, "icam/icam-web");
        assertEquals("[icam/icam-web] PR #7 merged: 계좌 조회", m[0]);
        assertTrue(m[1].contains("dev ← feature/a"));
    }

    @Test
    void onlyFailedRunsAndFixedBranchPushes() throws Exception {
        assertNull(ProjectNotifyService.message("workflow_run",
                json.readTree("{\"action\":\"completed\",\"workflow_run\":{\"conclusion\":\"success\"}}"), "o/r"));
        assertEquals("[o/r] Pipeline failure: build", ProjectNotifyService.message("workflow_run",
                json.readTree("{\"action\":\"completed\",\"workflow_run\":{\"conclusion\":\"failure\",\"display_title\":\"build\"}}"), "o/r")[0]);
        assertNull(ProjectNotifyService.message("push", json.readTree("{\"ref\":\"refs/heads/feature/x\",\"commits\":[]}"), "o/r"));
        assertEquals("[o/r] 0 commit(s) pushed to main", ProjectNotifyService.message("push", json.readTree("{\"ref\":\"refs/heads/main\",\"commits\":[]}"), "o/r")[0]);
    }
}
