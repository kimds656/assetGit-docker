package com.assetcms.core.deploy;

import com.assetcms.common.ApiException;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 운영 반영 요청의 규칙(Gitea·DB 없이 시험할 수 있게 따로 둔다). */
final class ReleaseGate {
    /** 승인할 수 있는 Gitea 팀(조직 안). 요청자 본인은 이 팀에 있어도 승인할 수 없다. */
    static final List<String> APPROVER_TEAMS = List.of("release", "admins");
    /** db-deploy-prod 가 듣는 태그 모양(on.push.tags: v*). */
    private static final Pattern TAG = Pattern.compile("^v[0-9A-Za-z][0-9A-Za-z._-]{0,39}$");

    private ReleaseGate() {}

    static String tag(String in) {
        String t = in == null ? "" : in.strip();
        if (!TAG.matcher(t).matches() || t.contains("..") || t.endsWith(".") || t.endsWith(".lock")) {
            throw bad("E_TAG", "Tag must start with v and contain only letters, digits, '.', '_', '-' (e.g. v2026.12.27-1).");
        }
        return t;
    }

    static String notes(String in) {
        String n = in == null ? "" : in.strip();
        if (n.isEmpty()) throw bad("E_NOTES", "Describe what is going to production.");
        if (n.length() > 4000) throw bad("E_NOTES", "Release notes can be up to 4000 characters.");
        return n;
    }

    static String note(String in) {
        String n = in == null ? "" : in.strip();
        return n.length() > 1000 ? n.substring(0, 1000) : n;
    }

    /** 요청자 ≠ 승인자. 대소문자만 다른 아이디도 같은 사람으로 본다. */
    static void notSelf(String requester, String approver) {
        if (requester != null && approver != null && requester.toLowerCase(Locale.ROOT).equals(approver.toLowerCase(Locale.ROOT))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "E_SELF_APPROVAL", "You can't approve your own production release request. Another approver (release or admins team) must approve it.");
        }
    }

    static void status(ReleaseRequestRow r, String expected) {
        if (!expected.equals(r.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "E_STATUS", "This request has already been processed (" + r.status() + ").");
        }
    }

    /** 태그 주석: 누가 요청·승인했는지 태그에도 남긴다. */
    static String tagMessage(ReleaseRequestRow r, String approver) {
        return "Production release #" + r.requestId() + "\nRequested by: " + r.requestedBy() + "\nApproved by: " + approver + "\n\n" + r.notes();
    }

    private static ApiException bad(String code, String msg) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, msg);
    }
}
