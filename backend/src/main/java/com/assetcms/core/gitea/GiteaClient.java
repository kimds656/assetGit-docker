package com.assetcms.core.gitea;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Gitea REST 호출(포털 설계서 5.1).
 * - 일반 기능은 {@link #asUser(String)} 로만 호출한다. Sudo 대상은 호출하는 쪽이 세션에서 꺼낸 값이어야 하며,
 *   이 값을 요청 헤더·본문·쿼리에서 받는 코드를 만들지 않는다({@code CurrentUserService#gitea()}).
 * - 관리 기능은 {@link #admin()} 로 호출한다. 호출 전에 포털 관리자 역할을 확인한다.
 * - 연동 값(주소·토큰)은 호출마다 {@link GiteaSettingsService} 에서 읽어, 관리자가 바꾸면 곧바로 반영된다.
 */
@Component
public class GiteaClient {
    private final GiteaSettingsService settings;

    public GiteaClient(GiteaSettingsService settings) {
        this.settings = settings;
    }

    public Calls asUser(String giteaUsername) {
        if (giteaUsername == null || giteaUsername.isBlank()) throw new IllegalArgumentException("Sudo 대상 없음");
        return new Calls(rest(settings.current(), giteaUsername));
    }

    public Calls admin() {
        return new Calls(rest(settings.current(), null));
    }

    /** 저장 전 연결 시험: 아직 저장하지 않은 값으로 부른다. */
    public static JsonNode probe(GiteaConnection c) {
        Calls calls = new Calls(rest(c, null));
        JsonNode version = calls.get("/version");
        JsonNode me = calls.get("/user");
        return com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
                .put("version", version.path("version").asText())
                .put("serviceUser", me.path("login").asText())
                .put("siteAdmin", me.path("is_admin").asBoolean());
    }

    private static RestClient rest(GiteaConnection c, String sudo) {
        var factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(30));
        RestClient.Builder b = RestClient.builder()
                .requestFactory(factory)
                .baseUrl(stripSlash(c.baseUrl()) + "/api/v1")
                .defaultHeader(HttpHeaders.AUTHORIZATION, "token " + c.token())
                .defaultStatusHandler(HttpStatusCode::isError, (req, res) -> {
                    throw new GiteaException(res.getStatusCode().value(), "Gitea " + res.getStatusCode().value());
                });
        if (sudo != null) b.defaultHeader("Sudo", sudo);
        return b.build();
    }

    private static String stripSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    /** 목록 + 전체 건수(X-Total-Count). */
    public record Page(List<JsonNode> items, long total) {}

    public static final class Calls {
        private final RestClient rest;

        Calls(RestClient rest) { this.rest = rest; }

        public JsonNode get(String path, Object... uriVars) {
            try {
                return rest.get().uri(path, uriVars).retrieve().body(JsonNode.class);
            } catch (ResourceAccessException e) {
                throw new GiteaException(503, "Gitea에 연결할 수 없습니다.");
            }
        }

        public Page page(String path, Map<String, ?> query) {
            try {
                ResponseEntity<JsonNode> res = rest.get().uri(u -> {
                    u.path(path);
                    query.forEach((k, v) -> { if (v != null) u.queryParam(k, v); });
                    return u.build();
                }).retrieve().toEntity(JsonNode.class);
                JsonNode body = res.getBody();
                JsonNode arr = body != null && body.has("data") ? body.get("data") : body;
                List<JsonNode> items = new ArrayList<>();
                if (arr != null && arr.isArray()) arr.forEach(items::add);
                String total = res.getHeaders().getFirst("X-Total-Count");
                return new Page(items, total == null ? items.size() : Long.parseLong(total));
            } catch (ResourceAccessException e) {
                throw new GiteaException(503, "Gitea에 연결할 수 없습니다.");
            }
        }

        public void put(String path, Object body, Object... uriVars) {
            try {
                rest.put().uri(path, uriVars).body(body).retrieve().toBodilessEntity();
            } catch (ResourceAccessException e) {
                throw new GiteaException(503, "Gitea에 연결할 수 없습니다.");
            }
        }
    }
}
