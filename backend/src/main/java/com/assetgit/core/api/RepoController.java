package com.assetgit.core.api;

import com.assetgit.core.auth.CurrentUserService;
import com.assetgit.core.gitea.GiteaClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/** SCM-100 프로젝트(저장소) 목록. 권한 판단은 Gitea 가 한다(Sudo). */
@RestController
@RequestMapping("/api/repos")
public class RepoController {
    private final CurrentUserService current;

    public RepoController(CurrentUserService current) {
        this.current = current;
    }

    @GetMapping
    public GiteaClient.Page search(@RequestParam(required = false) String q,
                                   @RequestParam(required = false) String org,
                                   @RequestParam(defaultValue = "1") int page,
                                   @RequestParam(defaultValue = "20") int limit) {
        GiteaClient.Calls g = current.gitea();
        Map<String, Object> query = new LinkedHashMap<>();
        query.put("page", Math.max(page, 1));
        query.put("limit", Math.min(Math.max(limit, 1), 50));
        if (org != null && !org.isBlank()) {
            return g.page("/orgs/" + RepoNames.org(org) + "/repos", query);
        }
        query.put("q", q);
        return g.page("/repos/search", query);
    }
}
