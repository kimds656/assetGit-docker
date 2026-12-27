package com.assetcms.core.admin;

import com.assetcms.common.ApiException;
import com.assetcms.core.audit.AuditService;
import com.assetcms.core.gitea.GiteaClient;
import com.assetcms.core.gitea.GiteaConnection;
import com.assetcms.core.gitea.GiteaException;
import com.assetcms.core.gitea.GiteaServerMapper;
import com.assetcms.core.gitea.GiteaServerRow;
import com.assetcms.core.gitea.GiteaSettingsService;
import com.assetcms.core.crypto.SecretCipher;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * SCM-960 관리 → Gitea 서버 연동.
 * - 토큰·웹훅 비밀값은 입력만 받고 돌려주지 않는다(설정됨 여부만).
 * - 저장 전에 연결 시험을 하고, 서비스 계정이 사이트 관리자가 아니면(Sudo 불가) 저장하지 않는다.
 */
@RestController
@RequestMapping("/api/admin/gitea-server")
public class GiteaServerAdminController {
    private final GiteaServerMapper mapper;
    private final GiteaSettingsService settings;
    private final SecretCipher cipher;
    private final AuditService audit;
    private final AdminActor admin;

    public GiteaServerAdminController(GiteaServerMapper mapper, GiteaSettingsService settings, SecretCipher cipher,
                                      AuditService audit, AdminActor admin) {
        this.mapper = mapper;
        this.settings = settings;
        this.cipher = cipher;
        this.audit = audit;
        this.admin = admin;
    }

    public record View(String baseUrl, String gitUrl, String sshUrl, String serviceUser, boolean tokenSet,
                       boolean webhookSecretSet, String source, String lastTestResult, OffsetDateTime lastTestAt,
                       String updatedBy, OffsetDateTime updatedAt, boolean masterKeyReady) {}

    /** token·webhookSecret 이 비어 있으면 "바꾸지 않음". */
    public record Input(String baseUrl, String gitUrl, String sshUrl, String token, String webhookSecret) {}

    @GetMapping
    public View get() {
        admin.require();
        GiteaServerRow r = mapper.find();
        String source;
        try {
            source = settings.current().source();
        } catch (RuntimeException e) {
            source = "NONE";
        }
        if (r == null) {
            return new View(null, null, null, null, !"NONE".equals(source), false, source,
                    null, null, null, null, cipher.available());
        }
        return new View(r.baseUrl(), r.gitUrl(), r.sshUrl(), r.serviceUser(), r.tokenEnc() != null || !"NONE".equals(source),
                r.webhookSecretEnc() != null, source, r.lastTestResult(), r.lastTestAt(), r.updatedBy(), r.updatedAt(),
                cipher.available());
    }

    @PostMapping("/test")
    public Map<String, Object> test(@RequestBody Input in) {
        String actor = admin.require();
        Map<String, Object> res = probe(resolve(in));
        audit.record(actor, "GITEA_SERVER_TEST", null, "gitea-server", Map.of("ok", res.get("ok")));
        return res;
    }

    @PutMapping
    @Transactional
    public View save(@RequestBody Input in) {
        String actor = admin.require();
        if (in.baseUrl() == null || !in.baseUrl().matches("^https?://.+")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "E_URL", "The API URL must start with http:// or https://.");
        }
        GiteaConnection c = resolve(in);
        Map<String, Object> res = probe(c);
        if (!Boolean.TRUE.equals(res.get("ok"))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "E_GITEA_TEST_FAILED", "Connection test failed: " + res.get("message"));
        }
        if (!Boolean.TRUE.equals(res.get("siteAdmin"))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "E_NOT_SITE_ADMIN",
                    "The service account (" + res.get("serviceUser") + ") is not a Gitea site administrator, so it can't act on behalf of users (Sudo).");
        }
        boolean tokenChanged = notBlank(in.token());
        boolean hookChanged = notBlank(in.webhookSecret());
        mapper.upsert(new GiteaServerRow(in.baseUrl().strip(), trim(in.gitUrl()), trim(in.sshUrl()),
                (String) res.get("serviceUser"),
                // 처음 저장인데 토큰을 안 넣었으면 지금 쓰는 값(설정 파일)을 DB로 옮긴다
                tokenChanged ? cipher.encrypt(in.token().strip()) : (mapper.find() == null ? cipher.encrypt(c.token()) : null),
                hookChanged ? cipher.encrypt(in.webhookSecret().strip()) : null,
                null, null, actor, null));
        mapper.recordTest("OK " + res.get("version"));
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("baseUrl", in.baseUrl());
        detail.put("gitUrl", in.gitUrl());
        detail.put("tokenChanged", tokenChanged);
        detail.put("webhookSecretChanged", hookChanged);
        audit.record(actor, "GITEA_SERVER_UPDATE", null, "gitea-server", detail);
        return get();
    }

    /** 입력에 토큰이 없으면 지금 쓰는 토큰으로 시험한다. */
    private GiteaConnection resolve(Input in) {
        String token = notBlank(in.token()) ? in.token().strip() : null;
        if (token == null) {
            try {
                token = settings.current().token();
            } catch (RuntimeException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "E_TOKEN_REQUIRED", "Enter the service account token.");
            }
        }
        String url = notBlank(in.baseUrl()) ? in.baseUrl().strip() : settings.current().baseUrl();
        return new GiteaConnection(url, in.gitUrl(), token, "INPUT");
    }

    private static Map<String, Object> probe(GiteaConnection c) {
        Map<String, Object> m = new LinkedHashMap<>();
        try {
            JsonNode r = GiteaClient.probe(c);
            m.put("ok", true);
            m.put("version", r.path("version").asText());
            m.put("serviceUser", r.path("serviceUser").asText());
            m.put("siteAdmin", r.path("siteAdmin").asBoolean());
            m.put("message", "Connection succeeded.");
        } catch (GiteaException e) {
            m.put("ok", false);
            m.put("message", e.status() == 401 ? "Invalid token." : e.getMessage());
        } catch (RuntimeException e) {
            m.put("ok", false);
            m.put("message", "Can't connect: " + e.getClass().getSimpleName());
        }
        return m;
    }

    private static boolean notBlank(String s) { return s != null && !s.isBlank(); }
    private static String trim(String s) { return s == null || s.isBlank() ? null : s.strip(); }
}
