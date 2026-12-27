package com.assetgit.common;

import org.springframework.http.HttpStatus;

/** 화면에 그대로 보여 줄 오류. code 는 화면이 문구를 고르는 데 쓴다. */
public class ApiException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }
}
