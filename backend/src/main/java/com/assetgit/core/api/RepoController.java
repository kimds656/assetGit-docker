package com.assetgit.core.api;

import com.assetgit.core.auth.CurrentUserService;
import com.assetgit.core.gitea.GiteaClient;
import com.assetgit.core.gitea.GiteaException;
import com.assetgit.core.system.SystemMapper;
import com.assetgit.core.system.SystemRow;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * SCM-100 프로젝트(저장소) 목록. 권한 판단은 Gitea 가 한다(Sudo).
 * 시스템을 고르면 그 조직의 저장소. 전체(All systems)면 Gitea 전체 검색에 등록된 시스템 조직들의 저장소를 더해
 * 합친다 — 전체 검색이 팀으로만 볼 수 있는 private 조직 저장소를 빠뜨리는 경우가 있어서.
 */
@RestController
@RequestMapping("/api/repos")
public class RepoController {
    static final int MAX_PER_SOURCE = 50;
    private final CurrentUserService current;
    private final SystemMapper systems;

    public RepoController(CurrentUserService current, SystemMapper systems) {
        this.current = current;
        this.systems = systems;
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
        Map<String, JsonNode> byName = new LinkedHashMap<>();
        Map<String, Object> all = new LinkedHashMap<>();
        all.put("limit", MAX_PER_SOURCE);
        if (q != null && !q.isBlank()) all.put("q", q);
        add(byName, g.page("/repos/search", all).items());
        for (SystemRow s : systems.findActive()) {
            try {
                add(byName, g.page("/orgs/" + RepoNames.org(s.giteaOrg()) + "/repos", Map.of("limit", MAX_PER_SOURCE)).items());
            } catch (GiteaException e) {
                // 볼 수 없는 조직(구성원 아님)·없는 조직은 건너뜀
            }
        }
        String k = q == null ? "" : q.strip().toLowerCase(Locale.ROOT);
        List<JsonNode> list = new ArrayList<>(byName.values().stream().filter(r -> matches(r, k)).toList());
        list.sort(Comparator.comparing((JsonNode r) -> r.path("updated_at").asText()).reversed());
        int size = (Integer) query.get("limit");
        int from = Math.min((Math.max(page, 1) - 1) * size, list.size());
        return new GiteaClient.Page(list.subList(from, Math.min(from + size, list.size())), list.size());
    }

    private static void add(Map<String, JsonNode> byName, List<JsonNode> items) {
        for (JsonNode r : items) byName.putIfAbsent(r.path("full_name").asText(), r);
    }

    static boolean matches(JsonNode r, String k) {
        if (k.isEmpty()) return true;
        return (r.path("full_name").asText() + " " + r.path("description").asText()).toLowerCase(Locale.ROOT).contains(k);
    }
}
