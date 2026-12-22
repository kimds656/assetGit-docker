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
 * 처리: PR 병합 → 그 브랜치의 DB 작업 선점 해제(확장 DB 형상이 켜진 시스템), 프로젝트 알림 메일.
 * 다음 차수: SSE 발행, push 면 git 사본 갱신.
 */
@RestController
@RequestMapping("/api/hooks")
public class WebhookController {


    private final WebhookEventMapper events;
    private final GiteaSettingsService settings;
    private final AssetCmsProperties props;
    private final com.fasterxml.jackson.databind.ObjectMapper json;
    private final com.assetcms.core.system.SystemMapper systems;
    private final com.assetcms.ext.dbconfig.DbLockService dbLocks;
    private final com.assetcms.core.notify.ProjectNotifyService notify;
    private final com.assetcms.core.notice.NoticeService notices;

    public WebhookController(WebhookEventMapper events, GiteaSettingsService settings, AssetCmsProperties props,
                             com.fasterxml.jackson.databind.ObjectMapper json, com.assetcms.core.system.SystemMapper systems,
                             com.assetcms.ext.dbconfig.DbLockService dbLocks, com.assetcms.core.notify.ProjectNotifyService notify,
                             com.assetcms.core.notice.NoticeService notices) {
        this.notify = notify;
        this.notices = notices;
        this.systems = systems;
        this.dbLocks = dbLocks;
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
        var root = json.readTree(body);
        String repo = root.path("repository").path("full_name").asText(null);
        if (events.insert(delivery, event == null ? "unknown" : event, repo) == 0) {
            return ResponseEntity.noContent().build(); // 이미 처리한 전달
        }
        if ("pull_request".equals(event)) onPullRequest(root, repo);
        notify.onEvent(event, root, repo); // 프로젝트 대표 메일(실패해도 웹훅 처리는 끝낸다)
        try { notices.onGiteaEvent(event, root, repo); } // 형상관리 공지(DB 관리 요청 병합·실행 결과)
        catch (RuntimeException e) { org.slf4j.LoggerFactory.getLogger(WebhookController.class).warn("공지 처리 실패: {}", e.toString()); }
        return ResponseEntity.noContent().build();
    }

    /** PR 이 병합되면 그 브랜치로 잡은 선점을 푼다(DB 3단계 3장 6). 닫기만 한 PR 은 그대로 둔다(다시 열 수 있음). */
    private void onPullRequest(com.fasterxml.jackson.databind.JsonNode root, String repo) {
        var pr = root.path("pull_request");
        if (!"closed".equals(root.path("action").asText()) || !pr.path("merged").asBoolean()) return;
        var owner = root.path("repository").path("owner");
        String org = owner.path("username").asText(owner.path("login").asText(""));
        var system = systems.findByOrg(org);
        if (system == null || !systems.enabledExtensions(system.systemId()).contains("dbconfig")) return;
        String branch = pr.path("head").path("ref").asText("");
        if (!branch.isEmpty()) dbLocks.releaseMerged(system.systemId(), branch, repo, pr.path("number").asLong());
    }
}
