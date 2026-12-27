package com.assetcms.core.notify;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** 웹훅 이벤트 → 프로젝트 대표 메일. 고른 이벤트만, 보낼 만한 동작만 보낸다. */
@Service
public class ProjectNotifyService {
    public static final Set<String> EVENTS = Set.of("pull_request", "pull_request_review", "release", "workflow_run", "push", "issues");
    static final Pattern EMAIL = Pattern.compile("^[^@\\s,;]{1,64}@[^@\\s,;]+\\.[^@\\s,;]{2,}$");

    private final ProjectNotifyMapper mapper;
    private final NotifyMailer mailer;

    public ProjectNotifyService(ProjectNotifyMapper mapper, NotifyMailer mailer) {
        this.mapper = mapper;
        this.mailer = mailer;
    }

    public static List<String> parseEmails(String csv) {
        List<String> out = new ArrayList<>();
        if (csv == null) return out;
        for (String e : csv.split("[,;\\s]+")) {
            if (e.isBlank()) continue;
            if (!EMAIL.matcher(e).matches()) throw new IllegalArgumentException(e);
            if (!out.contains(e)) out.add(e);
        }
        return out;
    }

    public void onEvent(String event, JsonNode root, String repo) {
        if (repo == null || event == null) return;
        ProjectNotifyMapper.Row row = mapper.find(repo);
        if (row == null || !row.enabled() || !Arrays.asList(row.events().split(",")).contains(event)) return;
        String[] msg = message(event, root, repo);
        if (msg == null) return;
        String result = mailer.send(parseEmails(row.emails()), msg[0], msg[1]);
        mapper.markSent(repo, result);
    }

    /** [제목, 본문]. 보낼 만하지 않으면 null. */
    static String[] message(String event, JsonNode root, String repo) {
        String action = root.path("action").asText("");
        String sender = root.path("sender").path("login").asText("");
        switch (event) {
            case "pull_request" -> {
                JsonNode pr = root.path("pull_request");
                String what;
                if ("opened".equals(action)) what = "opened";
                else if ("closed".equals(action) && pr.path("merged").asBoolean()) what = "merged";
                else if ("closed".equals(action)) what = "closed";
                else if ("reopened".equals(action)) what = "reopened";
                else if ("review_requested".equals(action)) what = "review requested";
                else return null;
                return new String[]{
                        "[" + repo + "] PR #" + pr.path("number").asText() + " " + what + ": " + pr.path("title").asText(),
                        lines("PR #" + pr.path("number").asText() + " " + pr.path("title").asText(),
                                "Status: " + what + " (" + sender + ")",
                                "Branch: " + pr.path("base").path("ref").asText() + " ← " + pr.path("head").path("ref").asText(),
                                pr.path("html_url").asText())};
            }
            case "pull_request_review", "pull_request_approved", "pull_request_rejected" -> {
                JsonNode pr = root.path("pull_request");
                String type = root.path("review").path("type").asText(event);
                return new String[]{
                        "[" + repo + "] PR #" + pr.path("number").asText() + " review: " + type,
                        lines("PR #" + pr.path("number").asText() + " " + pr.path("title").asText(),
                                "Review: " + type + " (" + sender + ")", root.path("review").path("content").asText(""),
                                pr.path("html_url").asText())};
            }
            case "release" -> {
                if (!"published".equals(action)) return null;
                JsonNode r = root.path("release");
                return new String[]{
                        "[" + repo + "] Release " + r.path("tag_name").asText() + " published",
                        lines("Release: " + r.path("name").asText(r.path("tag_name").asText()), "Tag: " + r.path("tag_name").asText(),
                                "Published by: " + sender, r.path("body").asText(""), r.path("html_url").asText())};
            }
            case "workflow_run" -> {
                JsonNode run = root.path("workflow_run");
                if (!"completed".equals(action)) return null;
                String c = run.path("conclusion").asText("");
                if ("success".equals(c) || "skipped".equals(c)) return null; // 실패만 알린다
                return new String[]{
                        "[" + repo + "] Pipeline " + c + ": " + run.path("display_title").asText(run.path("name").asText()),
                        lines("Workflow: " + run.path("name").asText(), "Result: " + c, "Branch: " + run.path("head_branch").asText(),
                                run.path("html_url").asText())};
            }
            case "push" -> {
                String ref = root.path("ref").asText("");
                if (!ref.equals("refs/heads/main") && !ref.equals("refs/heads/dev")) return null; // 고정 브랜치만
                int n = root.path("commits").size();
                return new String[]{
                        "[" + repo + "] " + n + " commit(s) pushed to " + ref.substring(11),
                        lines("Branch: " + ref.substring(11), "Pushed by: " + sender, "Commits: " + n, root.path("compare_url").asText(""))};
            }
            case "issues" -> {
                if (!"opened".equals(action) && !"closed".equals(action)) return null;
                JsonNode is = root.path("issue");
                return new String[]{
                        "[" + repo + "] Issue #" + is.path("number").asText() + " " + ("opened".equals(action) ? "opened" : "closed") + ": " + is.path("title").asText(),
                        lines("Issue #" + is.path("number").asText() + " " + is.path("title").asText(), "By: " + sender, is.path("html_url").asText())};
            }
            default -> { return null; }
        }
    }

    private static String lines(String... ls) {
        StringBuilder b = new StringBuilder();
        for (String l : ls) if (l != null && !l.isBlank()) b.append(l).append('\n');
        b.append("\n-- asset-cms project notification. Change recipients in repository Settings → Notification email.\n");
        return b.toString();
    }
}
