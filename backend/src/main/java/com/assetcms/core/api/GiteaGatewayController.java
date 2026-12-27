package com.assetcms.core.api;

import com.assetcms.common.ApiException;
import com.assetcms.core.audit.AuditService;
import com.assetcms.core.auth.CurrentUser;
import com.assetcms.core.auth.CurrentUserService;
import com.assetcms.core.gitea.GiteaClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Gitea 통로: /api/gitea/{Gitea API v1 경로} 를 로그인한 사람으로서(Sudo) Gitea 에 넘긴다.
 * 이슈·마일스톤·라벨·릴리스·태그·위키·프로젝트 보드·협업자·팀·웹훅·배포 키·Actions·패키지·알림 등
 * Gitea 기능 전체를 asset-cms 화면에서 쓰게 하는 길이다.
 * <ul>
 *   <li>넘겨도 되는 호출은 {@link GatewayPolicy} 가 정한다(전용 API 가 있는 것·위험한 것은 막음).</li>
 *   <li>?_as=admin 은 포털 관리자만 쓸 수 있고, 서비스 계정(사이트 관리자)으로 부른다.</li>
 *   <li>바꾸는 호출(POST·PUT·PATCH·DELETE)은 모두 감사 기록에 남긴다. 본문 값은 남기지 않고 항목 이름만 남긴다(비밀값 대비).</li>
 * </ul>
 */
@RestController
public class GiteaGatewayController {
    static final String PREFIX = "/api/gitea";
    private static final long MAX_BODY = 50L * 1024 * 1024;

    private final GiteaClient gitea;
    private final CurrentUserService current;
    private final AuditService audit;
    private final ObjectMapper json;

    public GiteaGatewayController(GiteaClient gitea, CurrentUserService current, AuditService audit, ObjectMapper json) {
        this.gitea = gitea;
        this.current = current;
        this.audit = audit;
        this.json = json;
    }

    @RequestMapping(PREFIX + "/**")
    public void pass(HttpServletRequest req, HttpServletResponse res) throws IOException {
        CurrentUser user = current.get();
        String method = req.getMethod().toUpperCase();
        List<String> segments = segments(req.getRequestURI().substring(req.getContextPath().length() + PREFIX.length()));
        String path = "/" + String.join("/", segments);

        GatewayPolicy.Decision d = GatewayPolicy.decide(method, path);
        boolean portalAdmin = user.roles().contains("PORTAL_ADMIN");
        if (d.mode() == GatewayPolicy.Mode.DENY) throw new ApiException(HttpStatus.FORBIDDEN, "E_GATEWAY_DENY", d.reason());
        if (d.mode() == GatewayPolicy.Mode.ADMIN && !portalAdmin) throw new ApiException(HttpStatus.FORBIDDEN, "E_FORBIDDEN", "Only portal admins can do this.");

        Map<String, List<String>> query = new LinkedHashMap<>();
        req.getParameterMap().forEach((k, v) -> {
            if (!k.equals("_as") && !(req instanceof MultipartHttpServletRequest && isFormField(req, k))) query.put(k, List.of(v));
        });
        boolean asAdmin = "admin".equals(req.getParameter("_as")) || path.startsWith("/admin");
        if (asAdmin && !portalAdmin) throw new ApiException(HttpStatus.FORBIDDEN, "E_FORBIDDEN", "Only portal admins can do this.");

        Object body = null;
        MediaType contentType = null;
        Set<String> fields = new TreeSet<>();
        if (!method.equals("GET") && !method.equals("HEAD")) {
            if (req instanceof MultipartHttpServletRequest mp) {
                // 릴리스 첨부·이슈 첨부: 파일 칸 이름은 Gitea 가 받는 이름(attachment) 그대로.
                MultipartBodyBuilder b = new MultipartBodyBuilder();
                for (Map.Entry<String, List<MultipartFile>> e : mp.getMultiFileMap().entrySet()) {
                    for (MultipartFile f : e.getValue()) {
                        String name = f.getOriginalFilename() == null ? "file" : f.getOriginalFilename();
                        b.part(e.getKey(), new ByteArrayResource(f.getBytes()) {
                            @Override public String getFilename() { return name; }
                        });
                        fields.add(e.getKey());
                    }
                }
                body = b.build();
                contentType = MediaType.MULTIPART_FORM_DATA;
            } else {
                byte[] raw = req.getInputStream().readNBytes((int) MAX_BODY + 1);
                if (raw.length > MAX_BODY) throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "E_TOO_LARGE", "Request body is too large.");
                if (raw.length > 0) {
                    body = raw;
                    contentType = req.getContentType() == null ? MediaType.APPLICATION_JSON : MediaType.parseMediaType(req.getContentType());
                    fields.addAll(jsonFields(raw));
                }
            }
        }

        GiteaClient.Calls calls = asAdmin ? gitea.admin() : gitea.asUser(user.giteaUsername());
        if (!method.equals("GET") && !method.equals("HEAD")) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("method", method);
            detail.put("fields", List.copyOf(fields));
            if (asAdmin) detail.put("asAdmin", true);
            audit.record(user.loginName(), "GITEA_API", null, truncate(method + " " + path, 200), detail);
        }
        calls.forward(HttpMethod.valueOf(method), segments, query, body, contentType, res);
    }

    private static boolean isFormField(HttpServletRequest req, String name) {
        // 여러 부분 요청의 글자 칸(폼 값)은 쿼리로 다시 넘기지 않는다. 쿼리 문자열에 있는 것만 넘긴다.
        String qs = req.getQueryString();
        if (qs == null) return true;
        for (String p : qs.split("&")) {
            if (URLDecoder.decode(p.split("=", 2)[0], StandardCharsets.UTF_8).equals(name)) return false;
        }
        return true;
    }

    /** 경로를 조각으로 풀고 검사한다. 빈 조각·.·..·제어 문자는 받지 않는다. */
    static List<String> segments(String rawPath) {
        List<String> out = new ArrayList<>();
        for (String s : rawPath.split("/")) {
            if (s.isEmpty()) continue;
            String d = URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8);
            if (d.equals(".") || d.equals("..") || d.contains("/") || d.contains("\\") || d.chars().anyMatch(c -> c < 0x20 || c == 0x7f)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "E_BAD_PATH", "Invalid path.");
            }
            out.add(d);
        }
        if (out.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "E_BAD_PATH", "Path is missing.");
        return out;
    }

    private List<String> jsonFields(byte[] raw) {
        try {
            JsonNode n = json.readTree(raw);
            List<String> names = new ArrayList<>();
            if (n != null && n.isObject()) n.fieldNames().forEachRemaining(names::add);
            return names;
        } catch (IOException e) {
            return List.of();
        }
    }

    private static String truncate(String s, int n) {
        return s.length() > n ? s.substring(0, n) : s;
    }
}
