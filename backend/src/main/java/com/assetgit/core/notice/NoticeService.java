package com.assetgit.core.notice;

import com.assetgit.core.system.SystemMapper;
import com.assetgit.core.system.SystemRow;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.util.Set;

/**
 * 형상관리 공지(결정 R3): 화면(scm_notice) + assetTalk. 공용 작업 스키마 재적재·동기화·운용 반출처럼 함께 쓰는 DB 에 영향을 주는 일을 알린다.
 * 요청할 때(PR 열림), 병합될 때(곧 실행), 실행이 끝날 때(성공·실패) 세 번.
 */
@Service
public class NoticeService {
    /** 공지 대상 워크플로(실행 결과를 알린다). */
    static final Set<String> WORKFLOWS = Set.of("db-admin", "db-prod-snapshot", "db-deploy-prod");
    /** 실패했을 때만 알리는 점검 워크플로(성공은 매일·매주라 알리지 않는다). */
    static final Set<String> CHECKS = Set.of("db-drift", "db-overlay-report");
    /** 공지 대상 요청 PR 제목 표시. */
    static final String[] PR_MARKS = {"(SYNC)", "(RELOAD)", "(SNAPSHOT)", "(REBUILD)", "(LOAD)"};
    /** DB 관리 요청 PR 제목 접두어. 웹훅이 제목으로 알아본다. */
    public static final String DB_OPS_PREFIX = "[DB admin]";
    /** 이전 버전이 만든(아직 열려 있을 수 있는) PR 제목 접두어. 웹훅·중복 검사에서 함께 받는다. */
    public static final String LEGACY_DB_OPS_PREFIX = "[DB 관리]";

    private final NoticeMapper mapper;
    private final AssetTalkSender talk;
    private final SystemMapper systems;

    public NoticeService(NoticeMapper mapper, AssetTalkSender talk, SystemMapper systems) {
        this.mapper = mapper;
        this.talk = talk;
        this.systems = systems;
    }

    public long publish(String systemId, String kind, String level, String title, String body, String link, String actor) {
        NoticeMapper.New n = new NoticeMapper.New();
        n.systemId = systemId;
        n.kind = kind;
        n.level = level;
        n.title = cut(title, 300);
        n.body = body;
        n.link = link == null ? null : cut(link, 500);
        n.createdBy = actor;
        mapper.insert(n);
        mapper.markTalk(n.noticeId, cut(talk.send("[" + levelText(level) + "] " + title, body, link), 200));
        return n.noticeId;
    }

    /** Gitea 웹훅: DB 관리 요청 PR 병합, DB 워크플로 실행 결과. */
    public void onGiteaEvent(String event, JsonNode root, String repo) {
        if (repo == null || event == null) return;
        String systemId = systemOf(repo);
        if ("pull_request".equals(event)) {
            JsonNode pr = root.path("pull_request");
            String title = pr.path("title").asText("");
            if (!"closed".equals(root.path("action").asText()) || !pr.path("merged").asBoolean() || !isDbOpsTitle(title)) return;
            publish(systemId, "DB_WORK", "WARN", "Merged, running soon: " + title,
                    "Approved by dba and merged. The pipeline will run shortly. Stop using the shared work schema (and the base schema, if affected) until it finishes.",
                    "/repos/" + repo + "/pulls/" + pr.path("number").asText(), root.path("sender").path("login").asText("gitea"));
        } else if ("workflow_run".equals(event)) {
            JsonNode run = root.path("workflow_run");
            String name = run.path("name").asText("");
            if (!"completed".equals(root.path("action").asText())) return;
            String conclusion = run.path("conclusion").asText("");
            if ("skipped".equals(conclusion) || "cancelled".equals(conclusion)) return;
            boolean ok = "success".equals(conclusion);
            if (CHECKS.contains(name)) {
                if (ok) return;
                publish(systemId, "DB_CHECK", "WARN", checkTitle(name) + " — " + repo, checkBody(name), "/repos/" + repo + "?tab=runs", "gitea");
                return;
            }
            if (!WORKFLOWS.contains(name)) return;
            if ("db-deploy-prod".equals(name)) {
                publish(systemId, "DB_PROD", ok ? "OK" : "ERROR", "Production DB release " + (ok ? "done" : "failed (" + conclusion + ")") + " — " + repo,
                        ok ? "The DB changes in the release tag were applied to the production DB." : "The production DB release stopped. Check the run log (if a change was made outside the repository, absorb it and tag again).",
                        "/repos/" + repo + "?tab=runs", "gitea");
                return;
            }
            publish(systemId, "DB_WORK", ok ? "OK" : "ERROR", name + (ok ? " run finished" : " run failed (" + conclusion + ")") + " — " + repo,
                    ok ? "You can use the shared work schema again. Personal schemas are updated on the next push (db-me)."
                            : "Check the run log. Failed tables were left unchanged.",
                    "/repos/" + repo + "?tab=runs", "gitea");
        }
    }

    static String checkTitle(String name) {
        return "db-drift".equals(name) ? "DB changes found outside the repository" : "Stale personal schema overlays";
    }

    static String checkBody(String name) {
        return "db-drift".equals(name)
                ? "The daily comparison found that the base schema (or production) source differs from the repository. Review and merge the absorb PR (drift/dev), or close it and revert."
                : "Some personal schema overlays have differed from the shared work schema for a long time. Find them in the run log and merge them, or remove them with db overlay clean --all.";
    }

    static boolean isDbOpsTitle(String title) {
        if (!title.startsWith(DB_OPS_PREFIX) && !title.startsWith(LEGACY_DB_OPS_PREFIX)) return false;
        for (String m : PR_MARKS) if (title.endsWith(m)) return true;
        return false;
    }

    private String systemOf(String repo) {
        int i = repo.indexOf('/');
        SystemRow s = i < 0 ? null : systems.findByOrg(repo.substring(0, i));
        return s == null ? null : s.systemId();
    }

    static String levelText(String level) {
        return switch (level) { case "WARN" -> "Notice"; case "OK" -> "Done"; case "ERROR" -> "Failed"; default -> "Info"; };
    }

    private static String cut(String s, int n) { return s == null ? null : s.length() > n ? s.substring(0, n) : s; }
}
