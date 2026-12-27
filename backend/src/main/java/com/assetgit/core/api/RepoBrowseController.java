package com.assetgit.core.api;

import com.assetgit.core.auth.CurrentUserService;
import com.assetgit.core.gitea.GiteaClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 저장소 보기: SCM-110 코드, SCM-120 커밋, SCM-130 브랜치, SCM-400 파이프라인 실행 목록.
 * 모두 사용자로서(Sudo) 부르므로 볼 권한은 Gitea 가 판단한다.
 */
@RestController
@RequestMapping("/api/repos/{owner}/{repo}")
public class RepoBrowseController {
    /** 화면에 글자로 보여 줄 파일 크기 한도. 넘으면 "너무 큼"만 알린다. */
    static final long MAX_VIEW_BYTES = 1024 * 1024;

    private final CurrentUserService current;

    public RepoBrowseController(CurrentUserService current) {
        this.current = current;
    }

    @GetMapping
    public JsonNode repo(@PathVariable String owner, @PathVariable String repo) {
        RepoNames.check(owner, repo);
        return current.gitea().get("/repos/" + owner + "/" + repo);
    }

    @GetMapping("/branches")
    public GiteaClient.Page branches(@PathVariable String owner, @PathVariable String repo,
                                     @RequestParam(defaultValue = "1") int page) {
        RepoNames.check(owner, repo);
        return current.gitea().page("/repos/" + owner + "/" + repo + "/branches", Map.of("page", Math.max(page, 1), "limit", 50));
    }

    /** 폴더면 {type:"dir", entries:[…]}, 파일이면 {type:"file", content(UTF-8 글자) 또는 binary/tooLarge}. */
    @GetMapping("/contents")
    public JsonNode contents(@PathVariable String owner, @PathVariable String repo,
                             @RequestParam(required = false) String path,
                             @RequestParam(required = false) String ref) {
        RepoNames.check(owner, repo);
        String p = RepoNames.path(path);
        String r = RepoNames.ref(ref);
        String url = "/repos/" + owner + "/" + repo + "/contents" + (p.isEmpty() ? "" : "/" + p);
        JsonNode node = r == null ? current.gitea().get(url) : current.gitea().get(url + "?ref={ref}", r);

        ObjectNode out = JsonNodeFactory.instance.objectNode();
        out.put("path", p);
        if (node != null && node.isArray()) {
            out.put("type", "dir");
            var entries = out.putArray("entries");
            node.forEach(e -> entries.addObject()
                    .put("name", e.path("name").asText())
                    .put("path", e.path("path").asText())
                    .put("type", e.path("type").asText())
                    .put("size", e.path("size").asLong()));
            return out;
        }
        out.put("type", "file");
        out.put("name", node.path("name").asText());
        out.put("size", node.path("size").asLong());
        out.put("sha", node.path("sha").asText());
        if (node.path("size").asLong() > MAX_VIEW_BYTES || node.path("content").isNull()) {
            out.put("tooLarge", true);
            return out;
        }
        byte[] bytes = Base64.getMimeDecoder().decode(node.path("content").asText(""));
        String text = utf8OrNull(bytes);
        if (text == null) out.put("binary", true);
        else out.put("content", text);
        return out;
    }

    @GetMapping("/commits")
    public GiteaClient.Page commits(@PathVariable String owner, @PathVariable String repo,
                                    @RequestParam(required = false) String sha,
                                    @RequestParam(required = false) String path,
                                    @RequestParam(defaultValue = "1") int page) {
        RepoNames.check(owner, repo);
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("sha", RepoNames.ref(sha));
        String p = RepoNames.path(path);
        q.put("path", p.isEmpty() ? null : p);
        q.put("page", Math.max(page, 1));
        q.put("limit", 30);
        q.put("stat", false);
        q.put("files", false);
        q.put("verification", false);
        return current.gitea().page("/repos/" + owner + "/" + repo + "/commits", q);
    }

    /** 커밋 상세 + 통합 diff 글자. */
    @GetMapping("/commits/{sha}")
    public JsonNode commit(@PathVariable String owner, @PathVariable String repo, @PathVariable String sha) {
        RepoNames.check(owner, repo);
        RepoNames.sha(sha);
        GiteaClient.Calls g = current.gitea();
        ObjectNode out = JsonNodeFactory.instance.objectNode();
        out.set("commit", g.get("/repos/" + owner + "/" + repo + "/git/commits/" + sha));
        out.put("diff", g.text("/repos/" + owner + "/" + repo + "/git/commits/" + sha + ".diff"));
        return out;
    }

    /** SCM-400 파이프라인 실행 목록. */
    @GetMapping("/actions/runs")
    public GiteaClient.Page runs(@PathVariable String owner, @PathVariable String repo,
                                 @RequestParam(defaultValue = "1") int page) {
        RepoNames.check(owner, repo);
        return current.gitea().page("/repos/" + owner + "/" + repo + "/actions/runs", Map.of("page", Math.max(page, 1), "limit", 20));
    }

    static String utf8OrNull(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }
}
