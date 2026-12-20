package com.assetcms.core.gitea;

/** Gitea 응답 오류. 상태 코드를 그대로 들고 온다. */
public class GiteaException extends RuntimeException {
    private final int status;

    public GiteaException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() { return status; }
}
