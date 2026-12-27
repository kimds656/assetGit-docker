package com.assetcms.core.admin;

import com.assetcms.common.ApiException;
import com.assetcms.config.AssetCmsProperties;
import com.assetcms.config.SecretFiles;
import com.assetcms.core.api.RepoNames;
import com.assetcms.core.audit.AuditService;
import com.assetcms.core.gitea.GiteaClient;
import com.assetcms.core.gitea.GiteaSettingsService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 조직 웹훅 → asset-cms 연결(SCM-960 보조). 비밀값을 화면에 보이지 않고 서버가 직접 넣는다.
 * asset-cms 가 받는 이벤트: PR 병합(DB 선점 해제), 프로젝트 알림 메일(PR·리뷰·릴리스·파이프라인·push·이슈).
 */
@RestController
@RequestMapping("/api/admin/webhooks")
public class WebhookAdminController {
    static final String DEFAULT_URL = "http://backend:8080/api/hooks/gitea";
    static final List<String> EVENTS = List.of("push", "pull_request", "pull_request_review_approved", "pull_request_review_rejected",
            "pull_request_review_comment", "release", "issues", "workflow_run");

    private final GiteaClient gitea;
    private final GiteaSettingsService settings;
    private final AssetCmsProperties props;
    private final AdminActor admin;
    private final AuditService audit;

    public WebhookAdminController(GiteaClient gitea, GiteaSettingsService settings, AssetCmsProperties props, AdminActor admin, AuditService audit) {
        this.gitea = gitea;
        this.settings = settings;
        this.props = props;
        this.admin = admin;
        this.audit = audit;
    }

    /** 조직의 asset-cms 웹훅이 있는지. */
    @GetMapping("/orgs/{org}")
    public Map<String, Object> status(@PathVariable String org) {
        admin.require();
        JsonNode hooks = gitea.admin().get("/orgs/{o}/hooks", RepoNames.org(org));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("defaultUrl", DEFAULT_URL);
        out.put("connected", false);
        for (JsonNode h : hooks) {
            if (h.path("config").path("url").asText("").endsWith("/api/hooks/gitea")) {
                out.put("connected", true);
                out.put("hookId", h.path("id").asLong());
                out.put("url", h.path("config").path("url").asText());
                out.put("active", h.path("active").asBoolean());
                out.put("events", h.path("events"));
            }
        }
        return out;
    }

    public record ConnectRequest(String url) {}

    /** 만들거나(없으면) 고친다(있으면). */
    @PostMapping("/orgs/{org}")
    public Map<String, Object> connect(@PathVariable String org, @RequestBody ConnectRequest in) {
        String actor = admin.require();
        String o = RepoNames.org(org);
        String url = in.url() == null || in.url().isBlank() ? DEFAULT_URL : in.url().strip();
        if (!url.matches("^https?://[A-Za-z0-9.-]+(:\\d+)?/api/hooks/gitea$")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "E_URL", "The URL must look like http(s)://<asset-cms server>/api/hooks/gitea.");
        }
        String secret = settings.webhookSecretOrNull();
        if (secret == null) secret = SecretFiles.read(props.webhook() == null ? null : props.webhook().secretFile()).orElse(null);
        if (secret == null) throw new ApiException(HttpStatus.CONFLICT, "E_NO_SECRET", "No webhook secret is set. Set one first in Admin → Gitea server.");

        Map<String, Object> config = new LinkedHashMap<>();
        config.put("url", url);
        config.put("content_type", "json");
        config.put("secret", secret);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "gitea");
        body.put("config", config);
        body.put("events", EVENTS);
        body.put("active", true);
        body.put("branch_filter", "*");

        GiteaClient.Calls g = gitea.admin();
        Map<String, Object> st = status(o);
        if (Boolean.TRUE.equals(st.get("connected"))) {
            g.patch("/orgs/{o}/hooks/{id}", body, o, st.get("hookId"));
        } else {
            g.post("/orgs/{o}/hooks", body, o);
        }
        audit.record(actor, "ORG_WEBHOOK_CONNECT", null, o, Map.of("url", url, "events", EVENTS));
        return status(o);
    }
}
