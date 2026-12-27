package com.assetcms.core.notify;

import com.assetcms.common.ApiException;
import com.assetcms.core.api.RepoNames;
import com.assetcms.core.audit.AuditService;
import com.assetcms.core.auth.CurrentUser;
import com.assetcms.core.auth.CurrentUserService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** SCM-925 프로젝트 알림 메일: 저장소 관리자(또는 포털 관리자)가 대표 메일과 보낼 이벤트를 정한다. */
@RestController
@RequestMapping("/api/repos/{owner}/{repo}/notify")
public class ProjectNotifyController {
    private final ProjectNotifyMapper mapper;
    private final NotifyMailer mailer;
    private final CurrentUserService current;
    private final AuditService audit;

    public ProjectNotifyController(ProjectNotifyMapper mapper, NotifyMailer mailer, CurrentUserService current, AuditService audit) {
        this.mapper = mapper;
        this.mailer = mailer;
        this.current = current;
        this.audit = audit;
    }

    @GetMapping
    public Map<String, Object> get(@PathVariable String owner, @PathVariable String repo) {
        RepoNames.check(owner, repo);
        requireRepoAdmin(owner, repo);
        ProjectNotifyMapper.Row r = mapper.find(owner + "/" + repo);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("emails", r == null ? "" : r.emails());
        out.put("events", r == null ? List.of("pull_request", "release", "workflow_run") : List.of(r.events().split(",")));
        out.put("enabled", r == null || r.enabled());
        out.put("lastSentAt", r == null ? null : r.lastSentAt());
        out.put("lastResult", r == null ? null : r.lastResult());
        out.put("updatedBy", r == null ? null : r.updatedBy());
        out.put("mailConfigured", mailer.configured());
        out.put("allEvents", ProjectNotifyService.EVENTS.stream().sorted().toList());
        return out;
    }

    public record SaveRequest(String emails, List<String> events, Boolean enabled) {}

    @PutMapping
    public Map<String, Object> save(@PathVariable String owner, @PathVariable String repo, @RequestBody SaveRequest in) {
        RepoNames.check(owner, repo);
        CurrentUser u = requireRepoAdmin(owner, repo);
        List<String> emails;
        try {
            emails = ProjectNotifyService.parseEmails(in.emails());
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "E_EMAIL", "Invalid email address: " + e.getMessage());
        }
        if (emails.size() > 30) throw new ApiException(HttpStatus.BAD_REQUEST, "E_EMAIL", "Up to 30 recipients (use a group address).");
        List<String> events = new ArrayList<>();
        for (String e : in.events() == null ? List.<String>of() : in.events()) {
            if (!ProjectNotifyService.EVENTS.contains(e)) throw new ApiException(HttpStatus.BAD_REQUEST, "E_EVENT", "Unknown event: " + e);
            if (!events.contains(e)) events.add(e);
        }
        mapper.upsert(owner + "/" + repo, String.join(",", emails), String.join(",", events), in.enabled() == null || in.enabled(), u.loginName());
        audit.record(u.loginName(), "PROJECT_NOTIFY_SAVE", null, owner + "/" + repo, Map.of("count", emails.size(), "events", events));
        return get(owner, repo);
    }

    /** 시험 메일. */
    @PostMapping("/test")
    public Map<String, String> test(@PathVariable String owner, @PathVariable String repo) {
        RepoNames.check(owner, repo);
        CurrentUser u = requireRepoAdmin(owner, repo);
        ProjectNotifyMapper.Row r = mapper.find(owner + "/" + repo);
        if (r == null || r.emails().isBlank()) throw new ApiException(HttpStatus.BAD_REQUEST, "E_EMAIL", "Save the recipient addresses first.");
        String result = mailer.send(ProjectNotifyService.parseEmails(r.emails()), "[" + owner + "/" + repo + "] asset-cms test notification",
                "This is a test project notification email. Sent by: " + u.loginName() + "\n");
        mapper.markSent(owner + "/" + repo, result);
        return Map.of("result", result);
    }

    private CurrentUser requireRepoAdmin(String owner, String repo) {
        CurrentUser u = current.get();
        if (u.roles().contains("PORTAL_ADMIN")) return u;
        boolean admin = current.gitea().get("/repos/{o}/{r}", owner, repo).path("permissions").path("admin").asBoolean();
        if (!admin) throw new ApiException(HttpStatus.FORBIDDEN, "E_FORBIDDEN", "Only repository admins can change this.");
        return u;
    }
}
