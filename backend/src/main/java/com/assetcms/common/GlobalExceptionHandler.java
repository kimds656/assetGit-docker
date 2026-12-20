package com.assetcms.common;

import com.assetcms.core.gitea.GiteaException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

/** 모든 오류를 {code, message} 로 돌려준다. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, String>> api(ApiException e) {
        return ResponseEntity.status(e.status()).body(Map.of("code", e.code(), "message", e.getMessage()));
    }

    /** 본문이 JSON 이 아니거나 UTF-8 이 아닐 때. */
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> unreadable(Exception e) {
        return ResponseEntity.badRequest().body(Map.of("code", "E_BAD_REQUEST", "message", "요청 본문을 읽을 수 없습니다(UTF-8 JSON 인지 확인)."));
    }

    /** 경로·쿼리 값의 형식이 틀렸을 때. */
    @ExceptionHandler({org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.web.bind.MissingServletRequestParameterException.class,
            org.springframework.web.bind.MethodArgumentNotValidException.class})
    public ResponseEntity<Map<String, String>> badInput(Exception e) {
        return ResponseEntity.badRequest().body(Map.of("code", "E_BAD_REQUEST", "message", "입력 값이 올바르지 않습니다."));
    }

    /** 포털 설계서 5.1-5: Gitea 오류는 뜻을 바꾸지 않고 옮긴다. */
    @ExceptionHandler(GiteaException.class)
    public ResponseEntity<Map<String, String>> gitea(GiteaException e) {
        String code;
        String message;
        switch (e.status()) {
            case 401, 403 -> { code = "E_FORBIDDEN"; message = "권한이 없습니다."; }
            case 404 -> { code = "E_NOT_FOUND"; message = "없습니다."; }
            case 409 -> { code = "E_CONFLICT"; message = e.getMessage() != null ? "충돌: " + e.getMessage() : "다른 사람이 먼저 고쳤습니다. 다시 읽어 주세요."; }
            case 405, 422 -> { code = "E_GITEA_REJECTED"; message = "저장소 엔진이 거절했습니다" + (e.getMessage() != null ? ": " + e.getMessage() : "."); }
            case 503 -> { code = "E_GITEA_UNAVAILABLE"; message = e.getMessage(); }
            default -> { code = "E_GITEA"; message = "저장소 엔진 오류(" + e.status() + ")"; }
        }
        HttpStatus status = HttpStatus.resolve(e.status());
        return ResponseEntity.status(status == null ? HttpStatus.BAD_GATEWAY : status)
                .body(Map.of("code", code, "message", message));
    }
}
