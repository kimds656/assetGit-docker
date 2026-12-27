package com.assetcms.core.notice;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * assetTalk 메시지 보내기(결정 R3). 연동 방식이 정해지기 전이라 "웹훅 URL 에 JSON POST" 로 둔다.
 * 본문: {"title", "text", "link"} — assetTalk 의 실제 형식이 정해지면 body() 만 바꾼다.
 * 설정: ASSETTALK_WEBHOOK_URL(없으면 보내지 않음), ASSETTALK_TOKEN(있으면 Authorization: Bearer).
 */
@Component
public class AssetTalkSender {
    private static final Logger log = LoggerFactory.getLogger(AssetTalkSender.class);
    private final String url;
    private final String token;
    private final String publicUrl;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public AssetTalkSender(@Value("${asset-cms.notify.assettalk.url:}") String url,
                           @Value("${asset-cms.notify.assettalk.token:}") String token,
                           @Value("${asset-cms.public-url:}") String publicUrl, ObjectMapper json) {
        this.url = url == null ? "" : url.strip();
        this.token = token == null ? "" : token.strip();
        this.publicUrl = publicUrl == null ? "" : publicUrl.replaceAll("/+$", "");
        this.json = json;
    }

    public boolean configured() { return !url.isEmpty(); }

    /** 결과 글귀(화면에 남김). 실패해도 예외를 던지지 않는다. */
    public String send(String title, String text, String link) {
        if (!configured()) return "assetTalk not configured (ASSETTALK_WEBHOOK_URL)";
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body(title, text, link))));
            if (!token.isEmpty()) b.header("Authorization", "Bearer " + token);
            HttpResponse<Void> r = http.send(b.build(), HttpResponse.BodyHandlers.discarding());
            return r.statusCode() / 100 == 2 ? "Sent" : "Failed: HTTP " + r.statusCode();
        } catch (Exception e) {
            log.warn("assetTalk 발송 실패: {}", e.toString());
            return "Failed: " + e.getClass().getSimpleName();
        }
    }

    Map<String, Object> body(String title, String text, String link) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", title);
        m.put("text", text == null ? "" : text);
        if (link != null && !link.isBlank()) m.put("link", link.startsWith("/") && !publicUrl.isEmpty() ? publicUrl + link : link);
        return m;
    }
}
