package com.assetgit.core.api;

import com.assetgit.common.ApiException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.assetgit.core.api.GatewayPolicy.Mode.ADMIN;
import static com.assetgit.core.api.GatewayPolicy.Mode.DENY;
import static com.assetgit.core.api.GatewayPolicy.Mode.USER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GatewayPolicyTest {
    private static GatewayPolicy.Mode m(String method, String path) {
        return GatewayPolicy.decide(method, path).mode();
    }

    @Test
    void userFeatures() {
        assertEquals(USER, m("GET", "/repos/icam/icam-web/issues"));
        assertEquals(USER, m("POST", "/repos/icam/icam-web/issues/3/comments"));
        assertEquals(USER, m("PUT", "/repos/icam/icam-web/collaborators/dev01"));
        assertEquals(USER, m("PATCH", "/repos/icam/icam-web"));
        assertEquals(USER, m("POST", "/repos/icam/icam-web/releases"));
        assertEquals(USER, m("GET", "/repos/icam/icam-web/branches"));
        assertEquals(USER, m("PUT", "/teams/3/members/dev01"));
        assertEquals(USER, m("GET", "/notifications"));
        assertEquals(USER, m("POST", "/user/keys"));
        assertEquals(USER, m("GET", "/users/dev01/heatmap"));
    }

    @Test
    void dedicatedOrDangerousAreDenied() {
        assertEquals(DENY, m("POST", "/repos/icam/icam-web/branches"));
        assertEquals(DENY, m("DELETE", "/repos/icam/icam-web/branches/dev"));
        assertEquals(DENY, m("PATCH", "/repos/icam/icam-web/branch_protections/main"));
        assertEquals(DENY, m("POST", "/repos/icam/icam-web/pulls/4/merge"));
        assertEquals(DENY, m("GET", "/repos/icam/icam-web/hooks/git"));
        assertEquals(DENY, m("POST", "/users/dev01/tokens"));
        assertEquals(DENY, m("DELETE", "/orgs/icam"));  // 관리 → 조직 관리(연결 시스템·저장소 확인)
        assertEquals(USER, m("DELETE", "/orgs/icam/members/dev01"));
        assertEquals(DENY, m("DELETE", "/users/dev01"));
        assertEquals(DENY, m("GET", "/swagger"));
    }

    @Test
    void adminOnly() {
        assertEquals(ADMIN, m("GET", "/admin/users"));
        assertEquals(ADMIN, m("DELETE", "/repos/icam/icam-web"));
        assertEquals(ADMIN, m("POST", "/repos/icam/icam-web/transfer"));
        assertEquals(ADMIN, m("POST", "/repos/migrate"));
        assertEquals(ADMIN, m("POST", "/orgs"));
        assertEquals(ADMIN, m("POST", "/orgs/icam/repos"));
    }

    @Test
    void segmentsAreCheckedAndDecoded() {
        assertEquals(List.of("repos", "icam", "w", "wiki", "page", "설치 안내"),
                GiteaGatewayController.segments("/repos/icam/w/wiki/page/%EC%84%A4%EC%B9%98%20%EC%95%88%EB%82%B4"));
        assertEquals(List.of("repos", "a", "b", "tags", "v1+2"), GiteaGatewayController.segments("/repos/a/b/tags/v1+2"));
        assertThrows(ApiException.class, () -> GiteaGatewayController.segments("/repos/a/../admin"));
        assertThrows(ApiException.class, () -> GiteaGatewayController.segments("/repos/a/%2e%2e/x"));
        assertThrows(ApiException.class, () -> GiteaGatewayController.segments("/repos/a/b%2Fc"));
    }
}
