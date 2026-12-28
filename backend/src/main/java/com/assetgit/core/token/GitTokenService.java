package com.assetgit.core.token;

import com.assetgit.common.ApiException;
import com.assetgit.core.gitea.GiteaClient;
import com.assetgit.core.gitea.GiteaException;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 개인 git 토큰(Gitea personal access token)을 assetGit 화면에서 발급·폐기한다.
 *
 * <p>Gitea 의 토큰 API 는 사용자 본인의 Basic 인증만 받는다(서비스 토큰·Sudo 는 401). 사용자의 Gitea 비밀번호는
 * 승인 때 무작위로 만들어 아무도 모르므로, 부를 때마다 관리 API 로 새 무작위 비밀번호를 정하고 그 값으로 본인 자격 호출을 한 뒤
 * 버린다. 비밀번호·토큰 값은 저장·기록하지 않는다. 로그인 금지(INACTIVE)인 사용자는 Basic 이 거부되어 발급할 수 없다.
 */
@Service
public class GitTokenService {
    public static final int MAX_TOKENS = 10;
    /** 고를 수 있는 권한. git clone·push 에는 write:repository 면 된다. */
    public static final Map<String, String> SCOPES = scopes();
    private static final Pattern NAME = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9 ._-]{0,49}$");

    private final GiteaClient gitea;
    private final SecureRandom random = new SecureRandom();
    /** 같은 사용자의 비밀번호 재설정과 그 비밀번호 사용이 엇갈리지 않게. */
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    public GitTokenService(GiteaClient gitea) {
        this.gitea = gitea;
    }

    public record Token(long id, String name, List<String> scopes, String lastEight) {}

    public record Created(Token token, String value) {}

    public List<Token> list(String giteaUser) {
        return asUser(giteaUser, g -> fetch(g, giteaUser));
    }

    public Created create(String giteaUser, String name, String scope) {
        String n = checkName(name);
        String s = checkScope(scope);
        return asUser(giteaUser, g -> {
            List<Token> now = fetch(g, giteaUser);
            if (now.size() >= MAX_TOKENS) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "E_TOKEN_LIMIT", "You can have up to " + MAX_TOKENS + " tokens. Delete one you no longer use.");
            }
            if (now.stream().anyMatch(t -> t.name().equalsIgnoreCase(n))) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "E_TOKEN_NAME_TAKEN", "You already have a token with this name.");
            }
            JsonNode r = g.post("/users/{u}/tokens", Map.of("name", n, "scopes", List.of(s)), giteaUser);
            return new Created(token(r), r.path("sha1").asText());
        });
    }

    /** 지운 토큰의 이름(기록 정리용). 없으면 404. */
    public String delete(String giteaUser, long id) {
        return asUser(giteaUser, g -> {
            Token t = fetch(g, giteaUser).stream().filter(x -> x.id() == id).findFirst()
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "E_NOT_FOUND", "Token not found."));
            g.delete("/users/{u}/tokens/{id}", giteaUser, id);
            return t.name();
        });
    }

    // ------------------------------------------------------------------

    private <T> T asUser(String giteaUser, Function<GiteaClient.Calls, T> call) {
        if (giteaUser == null || giteaUser.isBlank()) throw new ApiException(HttpStatus.FORBIDDEN, "E_NO_GITEA", "Your account has no Gitea user.");
        synchronized (locks.computeIfAbsent(giteaUser, k -> new Object())) {
            String pw = randomPassword();
            Map<String, Object> patch = new LinkedHashMap<>();
            patch.put("login_name", giteaUser);
            patch.put("source_id", 0);
            patch.put("password", pw);
            patch.put("must_change_password", false);
            gitea.admin().patch("/admin/users/{u}", patch, giteaUser);
            try {
                return call.apply(gitea.withPassword(giteaUser, pw));
            } catch (GiteaException e) {
                if (e.status() == 401) {
                    throw new ApiException(HttpStatus.FORBIDDEN, "E_GITEA_LOGIN", "Your Gitea account can't sign in (it may be deactivated). Ask an administrator.");
                }
                throw e;
            }
        }
    }

    private static List<Token> fetch(GiteaClient.Calls g, String giteaUser) {
        List<Token> out = new ArrayList<>();
        for (JsonNode n : g.page("/users/" + giteaUser + "/tokens", Map.of("limit", 50)).items()) out.add(token(n));
        return out;
    }

    private static Token token(JsonNode n) {
        List<String> scopes = new ArrayList<>();
        n.path("scopes").forEach(s -> scopes.add(s.asText()));
        return new Token(n.path("id").asLong(), n.path("name").asText(), scopes, n.path("token_last_eight").asText(""));
    }

    private String randomPassword() {
        byte[] b = new byte[24];
        random.nextBytes(b);
        return "Ac1!" + HexFormat.of().formatHex(b);
    }

    static String checkName(String name) {
        String n = name == null ? "" : name.strip();
        if (!NAME.matcher(n).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "E_TOKEN_NAME", "Token name must be 1-50 characters of letters, digits, space, '.', '_', '-' and start with a letter or digit.");
        }
        return n;
    }

    static String checkScope(String scope) {
        String s = scope == null || scope.isBlank() ? "write:repository" : scope.strip();
        if (!SCOPES.containsKey(s)) throw new ApiException(HttpStatus.BAD_REQUEST, "E_TOKEN_SCOPE", "Unknown scope: " + s);
        return s;
    }

    private static Map<String, String> scopes() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("write:repository", "Clone and push");
        m.put("read:repository", "Clone only");
        return java.util.Collections.unmodifiableMap(m);
    }
}
