package com.assetgit.core.api;

import com.assetgit.common.ApiException;
import org.springframework.http.HttpStatus;

import java.util.regex.Pattern;

/** 경로로 받은 저장소 이름·브랜치·파일 경로 확인. Gitea 경로에 끼워 넣기 전에 반드시 거친다. */
public final class RepoNames {
    private static final Pattern NAME = Pattern.compile("^[A-Za-z0-9_.-]{1,100}$");
    private static final Pattern SHA = Pattern.compile("^[0-9a-f]{7,64}$");

    private RepoNames() {}

    public static void check(String owner, String repo) {
        if (!NAME.matcher(owner).matches() || !NAME.matcher(repo).matches() || owner.contains("..") || repo.contains("..")) {
            throw bad("Invalid repository name.");
        }
    }

    /** Gitea 조직·사용자 이름. */
    public static String org(String org) {
        if (org == null || !NAME.matcher(org).matches() || org.contains("..")) throw bad("Invalid organization name.");
        return org;
    }

    /** 경로 템플릿에 그대로 이어 붙이므로 템플릿·쿼리 기호를 막는다(인코딩은 RestClient 가 한다). */
    private static boolean unsafe(String s) {
        return s.chars().anyMatch(c -> c < 0x20 || c == '{' || c == '}' || c == '?' || c == '#' || c == '%' || c == '\\');
    }

    public static String sha(String sha) {
        if (sha == null || !SHA.matcher(sha).matches()) throw bad("Invalid commit SHA.");
        return sha;
    }

    /** 브랜치·태그 이름. git 규칙 중 경로를 벗어나는 것만 막는다. */
    public static String ref(String ref) {
        if (ref == null || ref.isBlank()) return null;
        if (ref.length() > 200 || ref.contains("..") || ref.startsWith("/") || unsafe(ref)) {
            throw bad("Invalid branch name.");
        }
        return ref;
    }

    /** 저장소 안 파일 경로. 빈 값이면 최상위. */
    public static String path(String path) {
        if (path == null || path.isBlank()) return "";
        String p = path.startsWith("/") ? path.substring(1) : path;
        for (String part : p.split("/")) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) throw bad("Invalid file path.");
        }
        if (p.length() > 500 || unsafe(p)) throw bad("Invalid file path.");
        return p;
    }

    private static ApiException bad(String m) {
        return new ApiException(HttpStatus.BAD_REQUEST, "E_BAD_REQUEST", m);
    }
}
