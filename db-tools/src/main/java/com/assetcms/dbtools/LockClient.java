package com.assetcms.dbtools;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * asset-cms 의 선점 조회(도구용 API). 인증은 개인 Gitea 토큰(asset-cms 내 설정에서 발급)으로 하며,
 * 서버가 그 토큰으로 Gitea 에 물어 누구인지 확인한다. 응답의 me 가 토큰 주인이다.
 */
public final class LockClient {
    public record Lock(String holder, String branch) {}
    public record Locks(String me, Map<String, Lock> byKey) {}

    private static final Pattern ME = Pattern.compile("\"me\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern ITEM = Pattern.compile(
            "\\{[^{}]*?\"objectKey\"\\s*:\\s*\"([^\"]*)\"[^{}]*?\"holder\"\\s*:\\s*\"([^\"]*)\"[^{}]*?\"branch\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"[^{}]*}");

    private LockClient() {}

    public static Locks fetch(String baseUrl, String systemId, String token) {
        String url = baseUrl.replaceAll("/+$", "") + "/api/tool/dbconfig/" + URLEncoder.encode(systemId, StandardCharsets.UTF_8) + "/locks";
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", "token " + token)
                .header("Accept", "application/json")
                .GET().build();
        try {
            HttpResponse<String> res = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
                    .send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() == 401) throw new ToolException("asset-cms 가 토큰을 거절했습니다(ASSET_CMS_TOKEN 확인).");
            if (res.statusCode() != 200) throw new ToolException("asset-cms 선점 조회 실패: HTTP " + res.statusCode());
            return parse(res.body());
        } catch (java.io.IOException e) {
            throw new ToolException("asset-cms 에 연결할 수 없습니다: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ToolException("중단됨");
        }
    }

    /** {"me":"dev01","locks":[{"objectKey":..,"holder":..,"branch":..}]} 를 읽는다(라이브러리 없이). */
    static Locks parse(String json) {
        Matcher m = ME.matcher(json);
        String me = m.find() ? m.group(1) : null;
        Map<String, Lock> map = new HashMap<>();
        Matcher it = ITEM.matcher(json);
        while (it.find()) map.put(it.group(1), new Lock(it.group(2), it.group(3).replace("\\/", "/").replace("\\\"", "\"")));
        return new Locks(me, map);
    }
}
