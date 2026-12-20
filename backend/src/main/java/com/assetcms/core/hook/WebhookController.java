package com.assetcms.core.hook;

import com.assetcms.config.AssetCmsProperties;
import com.assetcms.config.SecretFiles;
import com.assetcms.core.gitea.GiteaSettingsService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Gitea 웹훅 수신(포털 설계서 5.3): 서명 검증 → 전달 ID 중복 제거 → 기록.
 * 다음 차수: SSE 발행, push 면 git 사본 갱신, 켜진 확장에 이벤트 전달.
 */
@RestController
@RequestMapping("/api/hooks")
public class WebhookController {


    private final WebhookEventMapper events;
    private final GiteaSettingsService settings;
    private final AssetCmsProperties props;
    private final com.fasterxml.jackson.databind.ObjectMapper json;

    public WebhookController(WebhookEventMapper events, GiteaSettingsService settings, AssetCmsProperties props,
                             com.fasterxml.jackson.databind.ObjectMapper json) {
        this.events = events;
        this.settings = settings;
        this.props = props;
        this.json = json;
    }

    @PostMapping("/gitea")
    public ResponseEntity<Void> receive(@RequestHeader(value = "X-Gitea-Signature", required = false) String signature,
                                        @RequestHeader(value = "X-Gitea-Delivery", required = false) String delivery,
                                        @RequestHeader(value = "X-Gitea-Event", required = false) String event,
                                        @RequestBody byte[] body) throws java.io.IOException {
        String secret = settings.webhookSecretOrNull();
        if (secret == null) secret = SecretFiles.read(props.webhook() == null ? null : props.webhook().secretFile()).orElse(null);
        if (!WebhookSignature.verify(secret, body, signature)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        if (delivery == null || delivery.isBlank()) return ResponseEntity.badRequest().build();
        String repo = json.readTree(body).path("repository").path("full_name").asText(null);
        events.insert(delivery, event == null ? "unknown" : event, repo);
        return ResponseEntity.noContent().build();
    }
}
