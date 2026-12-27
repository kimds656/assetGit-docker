package com.assetgit.core.api;

import com.assetgit.common.ApiException;
import com.assetgit.core.audit.AuditService;
import com.assetgit.core.auth.CurrentUserService;
import com.assetgit.core.gitea.GiteaClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * SCM-130 브랜치 관리(GitHub 의 Branches 화면)와 SCM-920 브랜치 보호 규칙(GitHub 의 Settings → Branches).
 * 모두 사용자로서(Sudo) 부른다. 만들기·지우기는 쓰기 권한, 보호 규칙은 저장소 관리 권한이 있어야 Gitea 가 받아 준다.
 */
@RestController
@RequestMapping("/api/repos/{owner}/{repo}")
public class BranchController {
    /** 만들 수 있는 브랜치 이름. 고정 브랜치(dev·main)는 저장소를 만들 때만 생긴다(Git 브랜치 관리 규칙). */
    static final Pattern NEW_BRANCH = Pattern.compile("^(feature|fix|hotfix|release)/[A-Za-z0-9][A-Za-z0-9._-]{0,80}(/[A-Za-z0-9._-]{1,80})?$");
    static final Set<String> FIXED = Set.of("dev", "main");
    /** 보호 규칙 이름: 브랜치 이름이나 glob(release/*). */
    static final Pattern RULE = Pattern.compile("^[A-Za-z0-9._/*-]{1,100}$");
    /** 화면에서 바꿀 수 있는 보호 항목(Gitea CreateBranchProtectionOption 이름 그대로). */
    static final Set<String> RULE_FIELDS = Set.of(
            "priority", "enable_push", "enable_push_whitelist", "push_whitelist_teams", "push_whitelist_usernames",
            "enable_force_push", "required_approvals", "enable_approvals_whitelist", "approvals_whitelist_teams",
            "approvals_whitelist_username", "block_on_rejected_reviews", "block_on_official_review_requests",
            "block_on_codeowner_reviews", "block_on_outdated_branch", "dismiss_stale_approvals",
            "enable_status_check", "status_check_contexts", "protected_file_patterns", "unprotected_file_patterns",
            "block_admin_merge_override", "require_signed_commits");

    private final CurrentUserService current;
    private final AuditService audit;

    public BranchController(CurrentUserService current, AuditService audit) {
        this.current = current;
        this.audit = audit;
    }

    public record NewBranch(String name, String from) {}

    /** 새 브랜치(GitHub "New branch"). from 은 브랜치·태그·커밋. */
    @PostMapping("/branches")
    @ResponseStatus(HttpStatus.CREATED)
    public JsonNode create(@PathVariable String owner, @PathVariable String repo, @RequestBody NewBranch in) {
        RepoNames.check(owner, repo);
        if (in.name() == null || !NEW_BRANCH.matcher(in.name()).matches() || in.name().contains("..")) {
            throw bad("E_BRANCH_NAME", "Branch name must start with feature/, fix/, hotfix/ or release/ and contain only letters, digits, '.', '_', '-'. Example: feature/SR-1234-acct-inquiry");
        }
        String from = RepoNames.ref(in.from());
        if (from == null) throw bad("E_BRANCH_FROM", "Choose a source branch to branch from.");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("new_branch_name", in.name());
        body.put("old_ref_name", from);
        JsonNode created = current.gitea().post("/repos/" + owner + "/" + repo + "/branches", body);
        audit.record(current.get().loginName(), "BRANCH_CREATE", null, owner + "/" + repo + "@" + in.name(), Map.of("from", from));
        return created;
    }

    /** 브랜치 지우기(GitHub 휴지통 단추). 고정 브랜치·기본 브랜치는 지우지 않는다. 보호 브랜치는 Gitea 가 거절한다. */
    @DeleteMapping("/branches")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String owner, @PathVariable String repo, @RequestParam String name) {
        RepoNames.check(owner, repo);
        String b = RepoNames.ref(name);
        if (b == null || FIXED.contains(b)) throw bad("E_BRANCH_FIXED", "dev and main can't be deleted.");
        GiteaClient.Calls g = current.gitea();
        String base = "/repos/" + owner + "/" + repo;
        if (b.equals(g.get(base).path("default_branch").asText())) throw bad("E_BRANCH_DEFAULT", "The default branch can't be deleted.");
        g.delete(base + "/branches/" + b);
        audit.record(current.get().loginName(), "BRANCH_DELETE", null, owner + "/" + repo + "@" + b, Map.of());
    }

    // ------------------------------------------------------------------ 보호 규칙

    @GetMapping("/branch-protections")
    public JsonNode protections(@PathVariable String owner, @PathVariable String repo) {
        RepoNames.check(owner, repo);
        return current.gitea().get("/repos/" + owner + "/" + repo + "/branch_protections");
    }

    /** 규칙 저장: 같은 이름이 있으면 고치고, 없으면 만든다. 본문은 rule_name + RULE_FIELDS 만 받는다. */
    @PutMapping("/branch-protections")
    public JsonNode saveProtection(@PathVariable String owner, @PathVariable String repo, @RequestBody Map<String, Object> in) {
        RepoNames.check(owner, repo);
        String rule = String.valueOf(in.get("rule_name"));
        if (!RULE.matcher(rule).matches() || rule.contains("..")) throw bad("E_RULE_NAME", "Invalid rule name (use a branch name or a pattern such as release/*).");
        Map<String, Object> body = new LinkedHashMap<>();
        in.forEach((k, v) -> { if (RULE_FIELDS.contains(k)) body.put(k, v); });
        GiteaClient.Calls g = current.gitea();
        String base = "/repos/" + owner + "/" + repo + "/branch_protections";
        JsonNode out;
        boolean exists = g.exists(base + "/" + rule);
        if (exists) {
            out = g.patch(base + "/" + rule, body);
        } else {
            body.put("rule_name", rule);
            out = g.post(base, body);
        }
        audit.record(current.get().loginName(), exists ? "BRANCH_PROTECTION_UPDATE" : "BRANCH_PROTECTION_CREATE", null,
                owner + "/" + repo + "@" + rule, Map.of("fields", List.copyOf(body.keySet())));
        return out;
    }

    @DeleteMapping("/branch-protections")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteProtection(@PathVariable String owner, @PathVariable String repo, @RequestParam String rule) {
        RepoNames.check(owner, repo);
        if (!RULE.matcher(rule).matches() || rule.contains("..")) throw bad("E_RULE_NAME", "Invalid rule name.");
        if (FIXED.contains(rule)) throw bad("E_RULE_FIXED", "dev and main rules can't be deleted. Edit their settings instead.");
        current.gitea().delete("/repos/" + owner + "/" + repo + "/branch_protections/" + rule);
        audit.record(current.get().loginName(), "BRANCH_PROTECTION_DELETE", null, owner + "/" + repo + "@" + rule, Map.of());
    }

    private static ApiException bad(String code, String msg) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, msg);
    }
}
