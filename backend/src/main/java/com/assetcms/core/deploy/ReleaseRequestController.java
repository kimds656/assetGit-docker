package com.assetcms.core.deploy;

import com.assetcms.common.ApiException;
import com.assetcms.core.api.RepoNames;
import com.assetcms.core.audit.AuditService;
import com.assetcms.core.auth.CurrentUserService;
import com.assetcms.core.gitea.GiteaClient;
import com.assetcms.core.gitea.GiteaException;
import com.assetcms.core.notice.NoticeService;
import com.assetcms.core.system.SystemMapper;
import com.assetcms.core.system.SystemRow;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 운영 반영 요청·승인(운영 승인 게이트).
 * 운영 DB 반영은 태그 v* 가 시작한다(db-deploy-prod). 태그는 asset-cms 서비스 계정만 만들 수 있게 막아 두고
 * (ops/04-branch-protection.sh 태그 보호), 승인된 요청만 그 계정으로 태그를 만든다. 그래서 태그가 있다는 것이 곧 승인됐다는 뜻이다.
 * - 요청: 저장소를 볼 수 있는 사람. main 의 그 시점 커밋을 고정한다.
 * - 승인·반려: 조직의 release·admins 팀. 요청자 본인은 안 된다.
 */
@RestController
public class ReleaseRequestController {
    private final ReleaseRequestMapper mapper;
    private final CurrentUserService current;
    private final GiteaClient gitea;
    private final SystemMapper systems;
    private final AuditService audit;
    private final NoticeService notices;

    public ReleaseRequestController(ReleaseRequestMapper mapper, CurrentUserService current, GiteaClient gitea,
                                    SystemMapper systems, AuditService audit, NoticeService notices) {
        this.mapper = mapper;
        this.current = current;
        this.gitea = gitea;
        this.systems = systems;
        this.audit = audit;
        this.notices = notices;
    }

    public record CreateInput(String tag, String notes) {}

    public record DecideInput(String note) {}

    @GetMapping("/api/repos/{owner}/{repo}/release-requests")
    public Map<String, Object> list(@PathVariable String owner, @PathVariable String repo) {
        RepoNames.check(owner, repo);
        String me = current.get().giteaUsername();
        String full = owner + "/" + repo;
        current.gitea().get("/repos/{o}/{r}", owner, repo);   // 볼 수 있는 저장소인지
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", mapper.list(full));
        out.put("main", mainHead(owner, repo));
        out.put("me", me);
        out.put("canApprove", approver(owner, me));
        out.put("approverTeams", ReleaseGate.APPROVER_TEAMS);
        return out;
    }

    /** 승인 대기 전체(내가 볼 수 있는 저장소만). */
    @GetMapping("/api/release-requests/pending")
    public List<ReleaseRequestRow> pending() {
        GiteaClient.Calls me = current.gitea();
        return mapper.pending().stream().filter(r -> {
            String[] p = r.repo().split("/", 2);
            return p.length == 2 && me.exists("/repos/{o}/{r}", p[0], p[1]);
        }).toList();
    }

    @PostMapping("/api/repos/{owner}/{repo}/release-requests")
    public ReleaseRequestRow create(@PathVariable String owner, @PathVariable String repo, @RequestBody CreateInput in) {
        RepoNames.check(owner, repo);
        String me = current.get().giteaUsername();
        String tag = ReleaseGate.tag(in.tag());
        String notes = ReleaseGate.notes(in.notes());
        current.gitea().get("/repos/{o}/{r}", owner, repo);
        if (gitea.admin().exists("/repos/{o}/{r}/tags/{t}", owner, repo, tag)) {
            throw new ApiException(HttpStatus.CONFLICT, "E_TAG_EXISTS", "Tag already exists: " + tag);
        }
        Map<String, String> head = mainHead(owner, repo);
        if (head.get("sha") == null) throw new ApiException(HttpStatus.CONFLICT, "E_NO_MAIN", "The main branch doesn't exist.");
        String full = owner + "/" + repo;
        String systemId = systemId(owner);
        Long id = mapper.insert(systemId, full, tag, head.get("sha"), notes, me);
        if (id == null) throw new ApiException(HttpStatus.CONFLICT, "E_TAG_REQUESTED", "An open production release request for this tag already exists: " + tag);
        audit.record(me, "RELEASE_REQUEST", systemId, full + "@" + tag, Map.of("id", id, "sha", head.get("sha")));
        notices.publish(systemId, "RELEASE", "INFO", "Production release request: " + full + " " + tag + " (" + me + ")",
                "Target commit " + head.get("sha").substring(0, 10) + "\n" + notes + "\n\nApprovers: " + String.join(", ", ReleaseGate.APPROVER_TEAMS) + " teams (not the requester)",
                link(owner, repo), me);
        return mapper.find(id);
    }

    @PostMapping("/api/release-requests/{id}/approve")
    public ReleaseRequestRow approve(@PathVariable long id, @RequestBody(required = false) DecideInput in) {
        String me = current.get().giteaUsername();
        ReleaseRequestRow r = load(id);
        String[] p = r.repo().split("/", 2);
        ReleaseGate.status(r, "REQUESTED");
        ReleaseGate.notSelf(r.requestedBy(), me);
        requireApprover(p[0], me);
        current.gitea().get("/repos/{o}/{r}", p[0], p[1]);
        String note = ReleaseGate.note(in == null ? null : in.note());
        if (mapper.decide(id, "REQUESTED", "TAGGING", me, note) != 1) {
            throw new ApiException(HttpStatus.CONFLICT, "E_STATUS", "Someone else already processed this request.");
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("tag_name", r.tag());
            body.put("target", r.targetSha());
            body.put("message", ReleaseGate.tagMessage(r, me));
            gitea.admin().post("/repos/{o}/{r}/tags", body, p[0], p[1]);
        } catch (GiteaException e) {
            String msg = e.getMessage() == null ? "Could not create the tag." : e.getMessage();
            mapper.finish(id, "FAILED", msg.length() > 500 ? msg.substring(0, 500) : msg);
            audit.record(me, "RELEASE_TAG_FAILED", r.systemId(), r.repo() + "@" + r.tag(), Map.of("id", id, "status", e.status()));
            throw new ApiException(HttpStatus.BAD_GATEWAY, "E_TAG", "Approved, but could not create the tag: " + msg
                    + " (Check that the asset-cms service account is allowed in tag protection. The request is marked as failed; submit a new one.)");
        }
        mapper.finish(id, "TAGGED", null);
        audit.record(me, "RELEASE_APPROVE", r.systemId(), r.repo() + "@" + r.tag(),
                Map.of("id", id, "sha", r.targetSha(), "requestedBy", r.requestedBy()));
        notices.publish(r.systemId(), "RELEASE", "OK", "Production release approved: " + r.repo() + " " + r.tag() + " (" + me + ")",
                "Tag created. The production release pipeline (db-deploy-prod) will start." + (note.isEmpty() ? "" : "\n" + note),
                link(p[0], p[1]), me);
        return mapper.find(id);
    }

    @PostMapping("/api/release-requests/{id}/reject")
    public ReleaseRequestRow reject(@PathVariable long id, @RequestBody(required = false) DecideInput in) {
        String me = current.get().giteaUsername();
        ReleaseRequestRow r = load(id);
        String[] p = r.repo().split("/", 2);
        ReleaseGate.status(r, "REQUESTED");
        ReleaseGate.notSelf(r.requestedBy(), me);   // 본인 요청은 '취소'
        requireApprover(p[0], me);
        String note = ReleaseGate.note(in == null ? null : in.note());
        if (note.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "E_NOTE", "Enter a reason for rejecting.");
        if (mapper.decide(id, "REQUESTED", "REJECTED", me, note) != 1) {
            throw new ApiException(HttpStatus.CONFLICT, "E_STATUS", "Someone else already processed this request.");
        }
        audit.record(me, "RELEASE_REJECT", r.systemId(), r.repo() + "@" + r.tag(), Map.of("id", id));
        notices.publish(r.systemId(), "RELEASE", "WARN", "Production release rejected: " + r.repo() + " " + r.tag() + " (" + me + ")", note, link(p[0], p[1]), me);
        return mapper.find(id);
    }

    @PostMapping("/api/release-requests/{id}/cancel")
    public ReleaseRequestRow cancel(@PathVariable long id) {
        String me = current.get().giteaUsername();
        ReleaseRequestRow r = load(id);
        ReleaseGate.status(r, "REQUESTED");
        if (!r.requestedBy().equalsIgnoreCase(me)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "E_FORBIDDEN", "Only the requester can cancel this request.");
        }
        if (mapper.decide(id, "REQUESTED", "CANCELLED", me, null) != 1) {
            throw new ApiException(HttpStatus.CONFLICT, "E_STATUS", "Someone else already processed this request.");
        }
        audit.record(me, "RELEASE_CANCEL", r.systemId(), r.repo() + "@" + r.tag(), Map.of("id", id));
        return mapper.find(id);
    }

    // ------------------------------------------------------------

    private ReleaseRequestRow load(long id) {
        ReleaseRequestRow r = mapper.find(id);
        if (r == null) throw new ApiException(HttpStatus.NOT_FOUND, "E_NOT_FOUND", "Request not found.");
        return r;
    }

    private Map<String, String> mainHead(String owner, String repo) {
        Map<String, String> m = new LinkedHashMap<>();
        try {
            JsonNode b = current.gitea().get("/repos/{o}/{r}/branches/{b}", owner, repo, "main");
            JsonNode c = b.path("commit");
            m.put("sha", c.path("id").asText(null));
            m.put("message", c.path("message").asText("").lines().findFirst().orElse(""));
            m.put("author", c.path("author").path("name").asText(""));
            m.put("at", c.path("timestamp").asText(""));
        } catch (GiteaException e) {
            if (e.status() != 404) throw e;
            m.put("sha", null);
        }
        return m;
    }

    /** 조직의 승인 팀(release·admins)에 있는지. 팀 목록은 일반 사용자가 못 볼 수 있어 서비스 계정으로 본다. */
    private boolean approver(String org, String user) {
        GiteaClient.Calls admin = gitea.admin();
        for (String team : ReleaseGate.APPROVER_TEAMS) {
            for (JsonNode t : admin.page("/orgs/" + org + "/teams/search", Map.of("q", team, "limit", 50)).items()) {
                if (!team.equalsIgnoreCase(t.path("name").asText())) continue;
                if (admin.exists("/teams/{id}/members/{u}", t.path("id").asLong(), user)) return true;
            }
        }
        return false;
    }

    private void requireApprover(String org, String user) {
        if (!approver(org, user)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "E_FORBIDDEN",
                    "Only the " + String.join(" or ", ReleaseGate.APPROVER_TEAMS) + " team can approve production release requests.");
        }
    }

    private String systemId(String org) {
        SystemRow s = systems.findByOrg(org);
        return s == null ? null : s.systemId();
    }

    private static String link(String owner, String repo) {
        return "/repos/" + owner + "/" + repo + "?tab=prod";
    }
}
