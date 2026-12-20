package com.assetcms.core.system;

import com.assetcms.core.auth.CurrentUserService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** SCM-005 시스템 선택: 내가 속한 Gitea 조직과 등록된 시스템이 겹치는 것만. */
@RestController
@RequestMapping("/api/systems")
public class SystemController {
    private final SystemMapper systems;
    private final CurrentUserService current;

    public SystemController(SystemMapper systems, CurrentUserService current) {
        this.systems = systems;
        this.current = current;
    }

    public record SystemView(String systemId, String name, String giteaOrg, List<String> extensions) {}

    @GetMapping
    public List<SystemView> mine() {
        Set<String> myOrgs = new HashSet<>();
        current.gitea().page("/user/orgs", java.util.Map.of("limit", 50)).items()
                .forEach(o -> myOrgs.add(o.path("username").asText()));
        return systems.findActive().stream()
                .filter(s -> myOrgs.contains(s.giteaOrg()))
                .map(s -> new SystemView(s.systemId(), s.name(), s.giteaOrg(), systems.enabledExtensions(s.systemId())))
                .toList();
    }
}
