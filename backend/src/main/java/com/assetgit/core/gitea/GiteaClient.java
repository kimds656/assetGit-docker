package com.assetgit.core.gitea;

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
        if (giteaUsername == null || giteaUsername.isBlank()) throw new IllegalArgumentException("No Sudo user");
        return new Calls(rest(settings.current(), giteaUsername));
    }

    /** 사용자 본인의 토큰으로 부른다(도구 API 의 인증 확인용). 서비스 토큰·Sudo 를 쓰지 않는다. */
    public Calls withUserToken(String userToken) {
        if (userToken == null || userToken.isBlank()) throw new IllegalArgumentException("No token");
        GiteaConnection c = settings.current();
        return new Calls(rest(new GiteaConnection(c.baseUrl(), c.gitUrl(), userToken, c.source()), null));
    }

    public Calls admin() {
        return new Calls(rest(settings.current(), null));
    }

    /**
     * 사용자 아이디·비밀번호(Basic)로 부른다. Gitea 의 개인 토큰 API(/users/{u}/tokens)는 Basic 만 받는다
     * (서비스 토큰·Sudo 는 401). 비밀번호는 {@code GitTokenService} 가 그때 만든 무작위 값만 넘긴다.
     */
    public Calls withPassword(String username, String password) {
        if (username == null || username.isBlank() || password == null || password.isEmpty()) throw new IllegalArgumentException("No credentials");
        String basic = java.util.Base64.getEncoder().encodeToString((username + ":" + password).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return new Calls(rest(settings.current().baseUrl(), "Basic " + basic, null));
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
        return rest(c.baseUrl(), "token " + c.token(), sudo);
    }

    private static RestClient rest(String baseUrl, String authorization, String sudo) {
        // JDK HttpClient: PATCH 를 지원한다(HttpURLConnection 기반 SimpleClientHttpRequestFactory 는 PATCH 를 못 보냄).
        var http = java.net.http.HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(java.net.http.HttpClient.Redirect.NEVER)
                .build();
        var factory = new org.springframework.http.client.JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(30));
        RestClient.Builder b = RestClient.builder()
                .requestFactory(factory)
                .baseUrl(stripSlash(baseUrl) + "/api/v1")
                .defaultHeader(HttpHeaders.AUTHORIZATION, authorization)
                .defaultStatusHandler(HttpStatusCode::isError, (req, res) -> {
                    throw new GiteaException(res.getStatusCode().value(), giteaMessage(res.getBody()));
                });
        if (sudo != null) b.defaultHeader("Sudo", sudo);
        return b.build();
    }

    /** Gitea 오류 본문의 message. 비밀값이 들어갈 자리가 아니므로 그대로 옮긴다(최대 300자). */
    private static String giteaMessage(java.io.InputStream body) {
        try (body) {
            byte[] b = body.readNBytes(8192);
            JsonNode n = new com.fasterxml.jackson.databind.ObjectMapper().readTree(b);
            String m = n == null ? null : n.path("message").asText(null);
            if (m == null || m.isBlank()) return null;
            return m.length() > 300 ? m.substring(0, 300) : m;
        } catch (Exception e) {
            return null;
        }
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
                throw new GiteaException(503, "Can't connect to Gitea.");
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
                JsonNode arr = body;
                if (body != null && body.has("data")) arr = body.get("data");
                else if (body != null && body.has("workflow_runs")) arr = body.get("workflow_runs");
                List<JsonNode> items = new ArrayList<>();
                if (arr != null && arr.isArray()) arr.forEach(items::add);
                String total = res.getHeaders().getFirst("X-Total-Count");
                if (total == null && body != null && body.has("total_count")) total = body.get("total_count").asText();
                return new Page(items, total == null ? items.size() : Long.parseLong(total));
            } catch (ResourceAccessException e) {
                throw new GiteaException(503, "Can't connect to Gitea.");
            }
        }

        /** diff·raw 처럼 글자로 받는 것. */
        public String text(String path, Object... uriVars) {
            try {
                return rest.get().uri(path, uriVars).retrieve().body(String.class);
            } catch (ResourceAccessException e) {
                throw new GiteaException(503, "Can't connect to Gitea.");
            }
        }

        public JsonNode post(String path, Object body, Object... uriVars) {
            try {
                return rest.post().uri(path, uriVars).body(body == null ? Map.of() : body).retrieve().body(JsonNode.class);
            } catch (ResourceAccessException e) {
                throw new GiteaException(503, "Can't connect to Gitea.");
            }
        }

        public void put(String path, Object body, Object... uriVars) {
            try {
                rest.put().uri(path, uriVars).body(body).retrieve().toBodilessEntity();
            } catch (ResourceAccessException e) {
                throw new GiteaException(503, "Can't connect to Gitea.");
            }
        }

        public JsonNode patch(String path, Object body, Object... uriVars) {
            try {
                return rest.patch().uri(path, uriVars).body(body).retrieve().body(JsonNode.class);
            } catch (ResourceAccessException e) {
                throw new GiteaException(503, "Can't connect to Gitea.");
            }
        }

        public void delete(String path, Object... uriVars) {
            try {
                rest.delete().uri(path, uriVars).retrieve().toBodilessEntity();
            } catch (ResourceAccessException e) {
                throw new GiteaException(503, "Can't connect to Gitea.");
            }
        }

        /**
         * 그대로 넘기기(Gitea 통로). 경로 조각은 하나씩 인코딩한다. 응답은 상태·본문을 고치지 않고 out 으로 옮긴다.
         * Gitea 오류도 그 상태·본문({message}) 그대로 간다.
         */
        public void forward(org.springframework.http.HttpMethod method, List<String> segments, Map<String, List<String>> query,
                            Object body, org.springframework.http.MediaType contentType, jakarta.servlet.http.HttpServletResponse out) {
            try {
                RestClient.RequestBodySpec spec = rest.method(method).uri(u -> {
                    u.pathSegment(segments.toArray(String[]::new));
                    query.forEach((k, vs) -> vs.forEach(v -> u.queryParam(k, v)));
                    return u.build();
                });
                if (body != null) {
                    if (contentType != null) spec.contentType(contentType);
                    spec.body(body);
                }
                spec.exchange((req, res) -> {
                    out.setStatus(res.getStatusCode().value());
                    for (String h : List.of(HttpHeaders.CONTENT_TYPE, HttpHeaders.CONTENT_DISPOSITION, "X-Total-Count", HttpHeaders.LINK)) {
                        String v = res.getHeaders().getFirst(h);
                        if (v != null) out.setHeader(h, v);
                    }
                    try (var in = res.getBody()) {
                        in.transferTo(out.getOutputStream());
                    }
                    return null;
                }, true);
            } catch (ResourceAccessException e) {
                throw new GiteaException(503, "Can't connect to Gitea.");
            }
        }

        /** 있으면 true, 404 면 false. 그 밖의 오류는 그대로 던진다. */
        public boolean exists(String path, Object... uriVars) {
            try {
                get(path, uriVars);
                return true;
            } catch (GiteaException e) {
                if (e.status() == 404) return false;
                throw e;
            }
        }
    }
}
