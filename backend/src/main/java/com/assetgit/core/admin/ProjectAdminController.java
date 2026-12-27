package com.assetgit.core.admin;

import com.assetgit.common.ApiException;
import com.assetgit.core.api.RepoNames;
import com.assetgit.core.audit.AuditService;
import com.assetgit.core.gitea.GiteaClient;
import com.assetgit.core.gitea.GiteaException;
import com.assetgit.core.system.SystemMapper;
import com.assetgit.core.system.SystemRow;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * SCM-910 프로젝트(저장소) 추가 — GitHub 의 "New repository"와 빈 저장소의 초기 설정.
 * <ol>
 *   <li>만들기: 시스템 템플릿이 있으면 템플릿으로(보호 규칙·워크플로·CODEOWNERS 복사), 없거나 끄면 빈 저장소(기본 브랜치 main).</li>
 *   <li>최초 원본: 저장소 화면의 Quick setup(git push) 또는 파일·압축 올리기(UploadController)로 main 에 올린다.</li>
 *   <li>마무리(finalize): main 에서 dev 를 만들고, 기본 브랜치를 dev 로, dev·main 보호 규칙을 건다(ops/04 와 같은 값).</li>
 * </ol>
 * 관리 토큰으로 부른다(조직에 저장소를 만들고 보호 규칙을 거는 일). 누가 했는지는 감사 기록에 남긴다.
 */
@RestController
@RequestMapping("/api/admin/projects")
public class ProjectAdminController {
    private static final Pattern NAME = Pattern.compile("^[a-z0-9][a-z0-9._-]{0,99}$");
    /** ops/03-repos.sh 의 REPO_SETTINGS 와 같다. */
    private static final Map<String, Object> REPO_SETTINGS = Map.of(
            "has_wiki", true, "has_projects", true, "has_actions", true, "has_packages", false,
            "allow_merge_commits", true, "allow_squash_merge", true, "allow_rebase", false,
            "allow_rebase_explicit", false, "default_merge_style", "merge", "default_delete_branch_after_merge", true);

    private final GiteaClient gitea;
    private final SystemMapper systems;
    private final AuditService audit;
    private final AdminActor admin;
    private final ObjectMapper json;

    public ProjectAdminController(GiteaClient gitea, SystemMapper systems, AuditService audit, AdminActor admin, ObjectMapper json) {
        this.gitea = gitea;
        this.systems = systems;
        this.audit = audit;
        this.admin = admin;
        this.json = json;
    }

    public record Input(String systemId, String name, String description, Boolean isPrivate, Boolean useTemplate) {}

    public record Created(String owner, String name, boolean fromTemplate, String templateRepo, boolean empty, String cloneUrl) {}

    /** 시스템별 새 저장소 기본값(화면의 Owner 고르기). */
    @GetMapping("/options")
    public List<Map<String, Object>> options() {
        admin.require();
        List<Map<String, Object>> out = new ArrayList<>();
        for (SystemRow s : systems.findActive()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("systemId", s.systemId());
            m.put("name", s.name());
            m.put("giteaOrg", s.giteaOrg());
            m.put("templateRepo", systems.templateRepo(s.systemId()));
            out.add(m);
        }
        return out;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Created create(@RequestBody Input in) {
        String actor = admin.require();
        SystemRow sys = in.systemId() == null ? null : systems.find(in.systemId());
        if (sys == null) throw bad("E_SYSTEM", "Choose a registered target system.");
        if (in.name() == null || !NAME.matcher(in.name()).matches() || in.name().contains("..")) {
            throw bad("E_REPO_NAME", "Repository name may only contain lowercase letters, digits, '.', '_', '-' (e.g. my-app).");
        }
        String org = sys.giteaOrg();
        GiteaClient.Calls g = gitea.admin();
        if (g.exists("/repos/" + org + "/" + in.name())) {
            throw new ApiException(HttpStatus.CONFLICT, "E_REPO_EXISTS", org + "/" + in.name() + " already exists.");
        }
        String tpl = systems.templateRepo(sys.systemId());
        boolean fromTemplate = !Boolean.FALSE.equals(in.useTemplate()) && tpl != null;
        boolean priv = !Boolean.FALSE.equals(in.isPrivate());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", in.name());
        body.put("description", in.description() == null ? "" : in.description());
        body.put("private", priv);
        JsonNode repo;
        if (fromTemplate) {
            body.put("owner", org);
            body.put("git_content", true);
            body.put("protected_branch", true);
            body.put("webhooks", true);
            body.put("labels", true);
            body.put("topics", true);
            body.put("git_hooks", false);
            body.put("avatar", false);
            repo = g.post("/repos/" + org + "/" + tpl + "/generate", body);
        } else {
            body.put("auto_init", false);
            body.put("default_branch", "main");
            repo = g.post("/orgs/" + org + "/repos", body);
        }
        g.patch("/repos/" + org + "/" + in.name(), REPO_SETTINGS);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("template", fromTemplate ? tpl : null);
        detail.put("private", priv);
        audit.record(actor, "PROJECT_CREATE", sys.systemId(), org + "/" + in.name(), detail);
        return new Created(org, in.name(), fromTemplate, fromTemplate ? tpl : null,
                repo.path("empty").asBoolean(!fromTemplate), repo.path("clone_url").asText(null));
    }

    /** 초기 설정 상태(GitHub 의 빈 저장소 안내 + 설정 점검표). */
    @GetMapping("/{owner}/{repo}/setup")
    public Map<String, Object> setup(@PathVariable String owner, @PathVariable String repo) {
        admin.require();
        String base = repoBase(owner, repo);
        GiteaClient.Calls g = gitea.admin();
        JsonNode info = g.get(base);
        List<String> rules = new ArrayList<>();
        g.get(base + "/branch_protections").forEach(r -> rules.add(r.path("rule_name").asText()));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("empty", info.path("empty").asBoolean(false));
        m.put("defaultBranch", info.path("default_branch").asText());
        m.put("hasMain", g.exists(base + "/branches/main"));
        m.put("hasDev", g.exists(base + "/branches/dev"));
        m.put("protections", rules);
        return m;
    }

    public record Finalize(Boolean createDev, Boolean defaultDev, Boolean protect) {}

    public record Step(String step, boolean ok, String message) {}

    /** 마무리: dev 만들기 → 기본 브랜치 dev → dev·main 보호. 단계마다 결과를 돌려준다(앞 단계가 실패해도 뒤 단계는 시도). */
    @PostMapping("/{owner}/{repo}/finalize")
    public List<Step> finalizeSetup(@PathVariable String owner, @PathVariable String repo, @RequestBody Finalize in) {
        String actor = admin.require();
        String base = repoBase(owner, repo);
        GiteaClient.Calls g = gitea.admin();
        if (g.get(base).path("empty").asBoolean(false)) throw bad("E_EMPTY_REPO", "The repository is empty. Upload the initial source first.");
        List<Step> steps = new ArrayList<>();
        boolean hasMain = g.exists(base + "/branches/main");
        boolean hasDev = g.exists(base + "/branches/dev");
        if (!Boolean.FALSE.equals(in.createDev())) {
            steps.add(run("dev and main branches", () -> {
                if (hasMain && hasDev) return "Already exists";
                if (!hasMain && !hasDev) throw bad("E_NO_BASE", "Neither main nor dev exists. Upload the initial source to main.");
                String from = hasMain ? "main" : "dev";
                String to = hasMain ? "dev" : "main";
                g.post(base + "/branches", Map.of("new_branch_name", to, "old_ref_name", from));
                return to + " created (from " + from + ")";
            }));
        }
        if (!Boolean.FALSE.equals(in.defaultDev())) {
            steps.add(run("Default branch", () -> { g.patch(base, Map.of("default_branch", "dev")); return "dev"; }));
        }
        if (!Boolean.FALSE.equals(in.protect())) {
            for (String rule : List.of("dev", "main")) {
                steps.add(run(rule + " protection rule", () -> {
                    Map<String, Object> payload = payload(rule);
                    if (g.exists(base + "/branch_protections/" + rule)) {
                        payload.remove("rule_name");
                        g.patch(base + "/branch_protections/" + rule, payload);
                        return "Updated";
                    }
                    g.post(base + "/branch_protections", payload);
                    return "Created";
                }));
            }
        }
        audit.record(actor, "PROJECT_FINALIZE", systemOf(owner).systemId(), owner + "/" + repo,
                Map.of("steps", steps.stream().map(s -> s.step() + ":" + (s.ok() ? "OK" : "FAIL")).toList()));
        return steps;
    }

    private interface Action { String run(); }

    private static Step run(String name, Action a) {
        try {
            return new Step(name, true, a.run());
        } catch (ApiException e) {
            return new Step(name, false, e.getMessage());
        } catch (GiteaException e) {
            return new Step(name, false, "Gitea " + e.status() + (e.getMessage() != null ? ": " + e.getMessage() : ""));
        }
    }

    /** ops/payloads/protect-*.json 과 같은 값(classpath:gitea/). 둘을 고칠 때는 함께 고친다. */
    private Map<String, Object> payload(String rule) {
        try (InputStream in = new ClassPathResource("gitea/protect-" + rule + ".json").getInputStream()) {
            return json.readValue(in, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (IOException e) {
            throw new IllegalStateException("Could not read the default protection rule: " + rule, e);
        }
    }

    private String repoBase(String owner, String repo) {
        RepoNames.check(owner, repo);
        systemOf(owner);
        return "/repos/" + owner + "/" + repo;
    }

    private SystemRow systemOf(String org) {
        SystemRow s = systems.findByOrg(org);
        if (s == null) throw new ApiException(HttpStatus.NOT_FOUND, "E_NOT_FOUND", "This repository doesn't belong to a registered target system.");
        return s;
    }

    private static ApiException bad(String code, String msg) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, msg);
    }
}
