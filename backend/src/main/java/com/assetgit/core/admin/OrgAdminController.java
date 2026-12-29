package com.assetgit.core.admin;

import com.assetgit.common.ApiException;
import com.assetgit.core.audit.AuditService;
import com.assetgit.core.auth.CurrentUser;
import com.assetgit.core.gitea.GiteaClient;
import com.assetgit.core.system.SystemMapper;
import com.assetgit.core.system.SystemRow;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Set;

/**
 * 관리 → 조직 관리: 조직 삭제. Gitea 를 바로 부르지 않고 여기를 거쳐서
 *  - 대상 시스템에 연결된 조직은 거절(시스템 삭제에서 함께 지움)
 *  - 플랫폼 조직(platform: db-tools 배포본)은 거절
 *  - 저장소가 남아 있으면 거절(저장소는 자동으로 지우지 않음)
 * 하고 감사 기록을 남긴다.
 */
@RestController
@RequestMapping("/api/admin/orgs")
public class OrgAdminController {
    static final Set<String> RESERVED = Set.of("platform");

    private final SystemMapper systems;
    private final GiteaClient gitea;
    private final AuditService audit;
    private final AdminActor admin;

    public OrgAdminController(SystemMapper systems, GiteaClient gitea, AuditService audit, AdminActor admin) {
        this.systems = systems;
        this.gitea = gitea;
        this.audit = audit;
        this.admin = admin;
    }

    @DeleteMapping("/{org}")
    public void delete(@PathVariable String org) {
        CurrentUser me = admin.requireUser();
        if (RESERVED.contains(org)) throw new ApiException(HttpStatus.BAD_REQUEST, "E_ORG_RESERVED",
                "Organization " + org + " is used by assetGit itself and cannot be deleted.");
        SystemRow linked = systems.findByOrg(org);
        if (linked != null) throw new ApiException(HttpStatus.CONFLICT, "E_ORG_LINKED",
                "Organization " + org + " belongs to target system " + linked.systemId()
                        + ". Delete it in Administration → Target systems (tick 'Also delete the Gitea organization').");
        GiteaClient.Calls g = gitea.admin();
        if (!g.exists("/orgs/{o}", org)) throw new ApiException(HttpStatus.NOT_FOUND, "E_ORG", "Organization not found: " + org);
        SystemAdminController.requireNoRepos(g, org);
        g.delete("/orgs/{o}", org);
        audit.record(me.loginName(), "ORG_DELETE", null, org, Map.of());
    }
}
