package com.assetgit.core.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Map;

/**
 * 감사 기록. 표에는 지우는 권한을 주지 않는다(V1 마이그레이션 주석).
 * detail 에 비밀값(토큰·비밀번호)을 넣지 않는다. "바뀜" 여부만 남긴다.
 */
@Service
public class AuditService {
    private final AuditMapper mapper;
    private final ObjectMapper json;

    public AuditService(AuditMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    public void record(String actor, String action, String systemId, String target, Map<String, ?> detail) {
        try {
            mapper.insert(actor, action, systemId, target, json.writeValueAsString(detail == null ? Map.of() : detail), clientIp());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String clientIp() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a) {
            HttpServletRequest r = a.getRequest();
            String fwd = r.getHeader("X-Forwarded-For");
            return fwd != null ? fwd.split(",")[0].strip() : r.getRemoteAddr();
        }
        return null;
    }
}
