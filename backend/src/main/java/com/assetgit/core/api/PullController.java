package com.assetgit.core.api;

import com.assetgit.common.ApiException;
import com.assetgit.core.audit.AuditService;
import com.assetgit.core.auth.CurrentUser;
import com.assetgit.core.auth.CurrentUserService;
import com.assetgit.core.gitea.GiteaClient;
import com.assetgit.core.gitea.GiteaException;
import com.assetgit.core.system.SystemMapper;
import com.assetgit.core.system.SystemRow;
import com.assetgit.ext.dbconfig.DbLockMapper;
import com.assetgit.ext.dbconfig.DbPaths;
import com.assetgit.ext.dbconfig.DbPrAnalyzer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PR: SCM-200 목록, SCM-210 상세, SCM-211 리뷰, SCM-212 병합, SCM-220 만들기.
 * 승인 규칙(코드 소유자·승인 수·검사 통과)은 Gitea 브랜치 보호가 판단하고, 여기서는 그 결과를 그대로 전한다.
 */
@RestController
@RequestMapping("/api/repos/{owner}/{repo}/pulls")
public class PullController {
    private static final Set<String> STATES = Set.of("open", "closed", "all");
    private static final Set<String> REVIEW_EVENTS = Set.of("APPROVED", "REQUEST_CHANGES", "COMMENT");
    private static final Set<String> MERGE_STYLES = Set.of("merge", "squash", "rebase");

    private final CurrentUserService current;
    private final AuditService audit;
    private final SystemMapper systems;
    private final DbLockMapper locks;

    public PullController(CurrentUserService current, AuditService audit, SystemMapper systems, DbLockMapper locks) {
        this.current = current;
        this.audit = audit;
        this.systems = systems;
        this.locks = locks;
    }

    public record CreateRequest(String base, String head, String title, String body) {}
    public record CommentRequest(String body) {}
    public record ReviewRequest(String event, String body) {}
    public record MergeRequest(String style, Boolean deleteBranch, String message) {}

    @GetMapping
    public GiteaClient.Page list(@PathVariable String owner, @PathVariable String repo,
                                 @RequestParam(defaultValue = "open") String state,
                                 @RequestParam(defaultValue = "1") int page) {
        RepoNames.check(owner, repo);
        if (!STATES.contains(state)) throw bad("state must be open, closed or all.");
        return current.gitea().page(base(owner, repo) + "/pulls",
                Map.of("state", state, "page", Math.max(page, 1), "limit", 20, "sort", "recentupdate"));
    }

    /** 상세: PR, 리뷰, 대화(댓글), 머리 커밋의 검사 결과. */
    @GetMapping("/{n}")
    public JsonNode get(@PathVariable String owner, @PathVariable String repo, @PathVariable long n) {
        RepoNames.check(owner, repo);
        GiteaClient.Calls g = current.gitea();
        JsonNode pr = g.get(base(owner, repo) + "/pulls/" + num(n));
        ObjectNode out = JsonNodeFactory.instance.objectNode();
        out.set("pull", pr);
        out.set("reviews", g.get(base(owner, repo) + "/pulls/" + n + "/reviews"));
        out.set("comments", g.get(base(owner, repo) + "/issues/" + n + "/comments"));
        String sha = pr.path("head").path("sha").asText("");
        if (!sha.isEmpty()) out.set("status", g.get(base(owner, repo) + "/commits/" + RepoNames.sha(sha) + "/status"));
        return out;
    }

    @GetMapping("/{n}/files")
    public List<JsonNode> files(@PathVariable String owner, @PathVariable String repo, @PathVariable long n) {
        RepoNames.check(owner, repo);
        return allFiles(current.gitea(), owner, repo, num(n));
    }

    @GetMapping("/{n}/diff")
    public Map<String, String> diff(@PathVariable String owner, @PathVariable String repo, @PathVariable long n) {
        RepoNames.check(owner, repo);
        String d = current.gitea().text(base(owner, repo) + "/pulls/" + num(n) + ".diff");
        return Map.of("diff", d == null ? "" : d);
    }

    @GetMapping("/{n}/commits")
    public GiteaClient.Page commits(@PathVariable String owner, @PathVariable String repo, @PathVariable long n) {
        RepoNames.check(owner, repo);
        return current.gitea().page(base(owner, repo) + "/pulls/" + num(n) + "/commits",
                Map.of("limit", 50, "files", false, "verification", false));
    }

    /**
     * 확장 DB 형상: PR 의 db/ 변경을 파일 이름·선점 기준으로 미리 본다.
     * 작업 스키마 대조·INVALID·CI 스키마 적용은 db-pr 워크플로 검사 결과(상세의 status)로 본다.
     */
    @GetMapping("/{n}/db")
    public Map<String, Object> db(@PathVariable String owner, @PathVariable String repo, @PathVariable long n) {
        RepoNames.check(owner, repo);
        SystemRow system = systems.findByOrg(owner);
        if (system == null || !systems.enabledExtensions(system.systemId()).contains("dbconfig")) {
            return Map.of("enabled", false);
        }
        GiteaClient.Calls g = current.gitea();
        JsonNode pr = g.get(base(owner, repo) + "/pulls/" + num(n));
        List<DbPrAnalyzer.PrFile> files = new ArrayList<>();
        for (JsonNode f : allFiles(g, owner, repo, n)) {
            files.add(new DbPrAnalyzer.PrFile(f.path("filename").asText(), f.path("status").asText()));
        }
        Map<String, DbPrAnalyzer.Lock> lockMap = new HashMap<>();
        locks.list(system.systemId()).forEach(l -> lockMap.put(l.objectKey(), new DbPrAnalyzer.Lock(l.holder(), l.branch())));
        Set<String> baseVersions = baseChangeVersions(g, owner, repo, pr.path("base").path("ref").asText(null));

        DbPrAnalyzer.Result r = DbPrAnalyzer.analyze(files, pr.path("user").path("login").asText(),
                pr.path("head").path("ref").asText(), lockMap, baseVersions);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", true);
        out.put("systemId", system.systemId());
        out.put("result", r);
        return out;
    }

    @PostMapping
    public JsonNode create(@PathVariable String owner, @PathVariable String repo, @RequestBody CreateRequest req) {
        RepoNames.check(owner, repo);
        String baseRef = RepoNames.ref(req.base());
        String headRef = RepoNames.ref(req.head());
        if (baseRef == null || headRef == null) throw bad("Choose a base branch and a compare branch.");
        if (baseRef.equals(headRef)) throw bad("The base and compare branches are the same.");
        String title = req.title() == null ? "" : req.title().strip();
        if (title.isEmpty() || title.length() > 255) throw bad("Enter a title (up to 255 characters).");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("base", baseRef);
        body.put("head", headRef);
        body.put("title", title);
        body.put("body", req.body() == null ? "" : req.body());
        JsonNode pr = current.gitea().post(base(owner, repo) + "/pulls", body);
        record("PR_CREATE", owner, repo, pr.path("number").asLong(), Map.of("base", baseRef, "head", headRef));
        return pr;
    }

    @PostMapping("/{n}/comments")
    public JsonNode comment(@PathVariable String owner, @PathVariable String repo, @PathVariable long n,
                            @RequestBody CommentRequest req) {
        RepoNames.check(owner, repo);
        String b = req.body() == null ? "" : req.body().strip();
        if (b.isEmpty()) throw bad("Comment can't be empty.");
        return current.gitea().post(base(owner, repo) + "/issues/" + num(n) + "/comments", Map.of("body", b));
    }

    /** 승인·변경 요청·의견. 자기 PR 승인 금지 같은 규칙은 Gitea 가 거절하면 그 사유를 그대로 보인다. */
    @PostMapping("/{n}/reviews")
    public JsonNode review(@PathVariable String owner, @PathVariable String repo, @PathVariable long n,
                           @RequestBody ReviewRequest req) {
        RepoNames.check(owner, repo);
        if (req.event() == null || !REVIEW_EVENTS.contains(req.event())) throw bad("Invalid review type.");
        String b = req.body() == null ? "" : req.body();
        if (!"APPROVED".equals(req.event()) && b.isBlank()) throw bad("Add a comment when requesting changes or commenting.");
        JsonNode r = current.gitea().post(base(owner, repo) + "/pulls/" + num(n) + "/reviews", Map.of("event", req.event(), "body", b));
        record("PR_REVIEW", owner, repo, n, Map.of("event", req.event()));
        return r;
    }

    /** 병합. 보호 규칙(승인 수·코드 소유자·검사)을 못 채우면 Gitea 가 거절한다. */
    @PostMapping("/{n}/merge")
    public Map<String, Object> merge(@PathVariable String owner, @PathVariable String repo, @PathVariable long n,
                                     @RequestBody MergeRequest req) {
        RepoNames.check(owner, repo);
        String style = req.style() == null ? "squash" : req.style();
        if (!MERGE_STYLES.contains(style)) throw bad("Invalid merge style.");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("Do", style);
        body.put("delete_branch_after_merge", Boolean.TRUE.equals(req.deleteBranch()));
        if (req.message() != null && !req.message().isBlank()) body.put("merge_message_field", req.message());
        try {
            current.gitea().post(base(owner, repo) + "/pulls/" + num(n) + "/merge", body);
        } catch (GiteaException e) {
            if (e.status() == 405) {
                throw new ApiException(HttpStatus.CONFLICT, "E_NOT_MERGEABLE",
                        "This pull request can't be merged yet (check approvals, status checks and conflicts)" + (e.getMessage() != null ? ": " + e.getMessage() : "."));
            }
            throw e;
        }
        record("PR_MERGE", owner, repo, n, Map.of("style", style));
        return Map.of("merged", true);
    }

    // ---------------------------------------------------------------

    private static List<JsonNode> allFiles(GiteaClient.Calls g, String owner, String repo, long n) {
        List<JsonNode> all = new ArrayList<>();
        for (int page = 1; page <= 20; page++) {
            GiteaClient.Page p = g.page(base(owner, repo) + "/pulls/" + n + "/files", Map.of("page", page, "limit", 50));
            all.addAll(p.items());
            if (p.items().size() < 50 || all.size() >= p.total()) break;
        }
        return all;
    }

    /** 기준 브랜치의 db/changes 에 이미 있는 버전 번호. 폴더가 없으면 빈 집합. */
    private static Set<String> baseChangeVersions(GiteaClient.Calls g, String owner, String repo, String baseRef) {
        Set<String> out = new HashSet<>();
        String ref = RepoNames.ref(baseRef);
        if (ref == null) return out;
        try {
            JsonNode list = g.get(base(owner, repo) + "/contents/db/changes?ref={ref}", ref);
            if (list != null && list.isArray()) {
                list.forEach(e -> {
                    DbPaths.DbFile d = DbPaths.classify(e.path("path").asText());
                    if (d != null && d.version() != null) out.add(d.version());
                });
            }
        } catch (GiteaException e) {
            if (e.status() != 404) throw e;
        }
        return out;
    }

    private void record(String action, String owner, String repo, long n, Map<String, ?> detail) {
        CurrentUser me = current.get();
        SystemRow s = systems.findByOrg(owner);
        audit.record(me.loginName(), action, s == null ? null : s.systemId(), owner + "/" + repo + "#" + n, detail);
    }

    private static String base(String owner, String repo) {
        return "/repos/" + owner + "/" + repo;
    }

    private static long num(long n) {
        if (n <= 0) throw bad("Invalid pull request number.");
        return n;
    }

    private static ApiException bad(String m) {
        return new ApiException(HttpStatus.BAD_REQUEST, "E_BAD_REQUEST", m);
    }
}
