package com.assetcms.core.notice;

import com.assetcms.core.system.SystemMapper;
import com.assetcms.core.system.SystemRow;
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
    static final String[] PR_MARKS = {"(SYNC)", "(RELOAD)", "(SNAPSHOT)", "(REBUILD)"};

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
            publish(systemId, "DB_WORK", "WARN", "병합됨, 곧 실행: " + title,
                    "dba 승인·병합이 끝났습니다. 파이프라인이 곧 실행합니다. 실행이 끝날 때까지 공용 작업 스키마(필요하면 기준 스키마) 사용을 멈추세요.",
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
                publish(systemId, "DB_PROD", ok ? "OK" : "ERROR", "운영 DB 반영 " + (ok ? "끝" : "실패(" + conclusion + ")") + " — " + repo,
                        ok ? "릴리스 태그의 DB 변경이 운영 DB 에 들어갔습니다." : "운영 DB 반영이 멈췄습니다. 실행 기록을 확인하세요(저장소 밖 변경이면 흡수 후 다시 태그).",
                        "/repos/" + repo + "?tab=runs", "gitea");
                return;
            }
            publish(systemId, "DB_WORK", ok ? "OK" : "ERROR", name + (ok ? " 실행 끝" : " 실행 실패(" + conclusion + ")") + " — " + repo,
                    ok ? "공용 작업 스키마를 다시 써도 됩니다. 개인 스키마는 다음 db apply(또는 db overlay sync) 때 맞춰집니다."
                            : "실행 기록을 확인하세요. 실패한 표는 그대로 두었습니다.",
                    "/repos/" + repo + "?tab=runs", "gitea");
        }
    }

    static String checkTitle(String name) {
        return "db-drift".equals(name) ? "저장소 밖 DB 변경 발견" : "오래된 개인 스키마 덧씌움";
    }

    static String checkBody(String name) {
        return "db-drift".equals(name)
                ? "매일 대조에서 기준 스키마(또는 운영) 원문이 저장소와 다릅니다. 흡수 PR(drift/dev)을 검토해 병합하거나, 닫고 되돌리세요."
                : "공용과 다른 채로 오래 남은 개인 스키마 덧씌움이 있습니다. 실행 기록에서 이름을 보고 병합하거나 db overlay clean --all 로 푸세요.";
    }

    static boolean isDbOpsTitle(String title) {
        if (!title.startsWith("[DB 관리]")) return false;
        for (String m : PR_MARKS) if (title.endsWith(m)) return true;
        return false;
    }

    private String systemOf(String repo) {
        int i = repo.indexOf('/');
        SystemRow s = i < 0 ? null : systems.findByOrg(repo.substring(0, i));
        return s == null ? null : s.systemId();
    }

    static String levelText(String level) {
        return switch (level) { case "WARN" -> "공지"; case "OK" -> "완료"; case "ERROR" -> "실패"; default -> "알림"; };
    }

    private static String cut(String s, int n) { return s == null ? null : s.length() > n ? s.substring(0, n) : s; }
}
