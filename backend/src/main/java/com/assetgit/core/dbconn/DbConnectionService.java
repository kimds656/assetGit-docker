package com.assetgit.core.dbconn;

import com.assetgit.common.ApiException;
import com.assetgit.core.audit.AuditService;
import com.assetgit.core.crypto.SecretCipher;
import com.assetgit.core.gitea.GiteaClient;
import com.assetgit.core.system.SystemMapper;
import com.assetgit.core.system.SystemRow;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 시스템별 DB 접속 정보(SCM-970).
 * - 비밀번호는 암호화해 저장하고 돌려주지 않는다.
 * - 파이프라인이 쓰는 값은 "Actions 비밀값으로 반영"으로 Gitea 에 넣는다. 워크플로는 Gitea 비밀값만 읽는다.
 * - 운영·관리 계정은 조직 전체 비밀값으로 넣지 않는다(전용 저장소 비밀값만). DB 3단계 4A.4.
 */
@Service
public class DbConnectionService {
    public static final Set<String> ENVS = Set.of("WORK", "CI", "DEV", "PROD", "ADMIN", "READONLY");
    public static final Set<String> DB_TYPES = Set.of("TIBERO", "ORACLE", "POSTGRESQL", "MYSQL", "MSSQL", "OTHER");
    private static final Set<String> RESTRICTED_ENVS = Set.of("PROD", "ADMIN");
    private static final Pattern PREFIX = Pattern.compile("^[A-Z][A-Z0-9_]{1,40}$");
    private static final Pattern REPO = Pattern.compile("^REPO:[A-Za-z0-9._-]{1,100}$");

    private final DbConnectionMapper mapper;
    private final SystemMapper systems;
    private final SecretCipher cipher;
    private final JdbcProbe probe;
    private final GiteaClient gitea;
    private final AuditService audit;

    public DbConnectionService(DbConnectionMapper mapper, SystemMapper systems, SecretCipher cipher,
                               JdbcProbe probe, GiteaClient gitea, AuditService audit) {
        this.mapper = mapper;
        this.systems = systems;
        this.cipher = cipher;
        this.probe = probe;
        this.gitea = gitea;
        this.audit = audit;
    }

    /** 화면용. 비밀번호는 "설정됨" 여부만. */
    public record View(Long connId, String systemId, String envCode, String dbType, String jdbcUrl, String username,
                       boolean passwordSet, String description, String secretPrefix, String syncTarget, boolean enabled,
                       String lastTestResult, java.time.OffsetDateTime lastTestAt, java.time.OffsetDateTime lastSyncAt,
                       String updatedBy, java.time.OffsetDateTime updatedAt) {
        static View of(DbConnectionRow r) {
            return new View(r.connId(), r.systemId(), r.envCode(), r.dbType(), r.jdbcUrl(), r.username(),
                    r.passwordEnc() != null, r.description(), r.secretPrefix(), r.syncTarget(), r.enabled(),
                    r.lastTestResult(), r.lastTestAt(), r.lastSyncAt(), r.updatedBy(), r.updatedAt());
        }
    }

    /** 입력. password 가 비어 있으면 수정 때 기존 값 유지. */
    public record Input(String systemId, String envCode, String dbType, String jdbcUrl, String username,
                        String password, String description, String secretPrefix, String syncTarget, Boolean enabled) {}

    public List<View> list(String systemId) {
        return mapper.list(systemId).stream().map(View::of).toList();
    }

    @Transactional
    public View create(Input in, String actor) {
        validate(in);
        if (blank(in.password())) throw bad("E_PASSWORD_REQUIRED", "Enter a password.");
        long id = mapper.insert(toRow(null, in, cipher.encrypt(in.password()), actor));
        audit.record(actor, "DB_CONN_CREATE", in.systemId(), "db-connection:" + id, describe(in, true));
        return View.of(mapper.find(id));
    }

    @Transactional
    public View update(long id, Input in, String actor) {
        DbConnectionRow before = require(id);
        if (!before.systemId().equals(in.systemId())) throw bad("E_SYSTEM_FIXED", "The target system can't be changed. Create a new connection instead.");
        validate(in);
        String enc = blank(in.password()) ? null : cipher.encrypt(in.password());
        mapper.update(toRow(id, in, enc, actor));
        audit.record(actor, "DB_CONN_UPDATE", in.systemId(), "db-connection:" + id, describe(in, enc != null));
        return View.of(mapper.find(id));
    }

    @Transactional
    public void delete(long id, String actor) {
        DbConnectionRow r = require(id);
        mapper.delete(id);
        audit.record(actor, "DB_CONN_DELETE", r.systemId(), "db-connection:" + id,
                Map.of("envCode", r.envCode(), "note", "Gitea 비밀값은 지우지 않음"));
    }

    /** 저장된 값으로 시험. */
    public JdbcProbe.Result test(long id, String actor) {
        DbConnectionRow r = require(id);
        JdbcProbe.Result res = probe.test(r.jdbcUrl(), r.username(), cipher.decrypt(r.passwordEnc()));
        mapper.recordTest(id, (res.ok() ? "OK " : "FAIL ") + res.message());
        audit.record(actor, "DB_CONN_TEST", r.systemId(), "db-connection:" + id, Map.of("ok", res.ok()));
        return res;
    }

    /** 딕셔너리 점검(읽기 전용). 결과에는 접속 정보·행 내용이 없다(열 이름·개수·DDL 첫 줄). */
    public Object inspect(long id, String owner, String actor) {
        DbConnectionRow r = require(id);
        Object res = probe.inspect(r.jdbcUrl(), r.username(), cipher.decrypt(r.passwordEnc()), owner == null || owner.isBlank() ? null : owner.strip());
        audit.record(actor, "DB_CONN_INSPECT", r.systemId(), "db-connection:" + id, Map.of("owner", owner == null ? "-" : owner));
        return res;
    }

    /** 저장 전 값으로 시험. 수정 화면에서 비밀번호를 비워 두면 저장된 비밀번호를 쓴다. */
    public JdbcProbe.Result testUnsaved(Long id, Input in, String actor) {
        String pw = in.password();
        if (blank(pw) && id != null) pw = cipher.decrypt(require(id).passwordEnc());
        if (blank(in.jdbcUrl()) || blank(in.username())) throw bad("E_INPUT", "Enter the URL and username.");
        JdbcProbe.Result res = probe.test(in.jdbcUrl(), in.username(), pw);
        audit.record(actor, "DB_CONN_TEST", in.systemId(), id == null ? "db-connection:new" : "db-connection:" + id,
                Map.of("ok", res.ok()));
        return res;
    }

    /** Gitea Actions 비밀값으로 반영: <접두어>_JDBC_URL, <접두어>_USER, <접두어>_PASSWORD. */
    @Transactional
    public Map<String, Object> syncToGitea(long id, String actor) {
        DbConnectionRow r = require(id);
        if (r.syncTarget() == null || "NONE".equals(r.syncTarget())) {
            throw bad("E_NO_SYNC_TARGET", "Sync target is NONE.");
        }
        SystemRow sys = systems.find(r.systemId());
        String base = "REPO".equals(kind(r.syncTarget()))
                ? "/repos/" + sys.giteaOrg() + "/" + r.syncTarget().substring(5) + "/actions/secrets/"
                : "/orgs/" + sys.giteaOrg() + "/actions/secrets/";
        Map<String, String> values = new LinkedHashMap<>();
        values.put(r.secretPrefix() + "_JDBC_URL", r.jdbcUrl());
        values.put(r.secretPrefix() + "_USER", r.username());
        values.put(r.secretPrefix() + "_PASSWORD", cipher.decrypt(r.passwordEnc()));
        GiteaClient.Calls admin = gitea.admin();
        values.forEach((name, v) -> admin.put(base + name, Map.of("data", v)));
        mapper.recordSync(id);
        audit.record(actor, "DB_CONN_SYNC", r.systemId(), "db-connection:" + id,
                Map.of("target", r.syncTarget(), "names", List.copyOf(values.keySet())));
        return Map.of("target", r.syncTarget(), "names", List.copyOf(values.keySet()));
    }

    private void validate(Input in) {
        if (blank(in.systemId()) || systems.find(in.systemId()) == null) throw bad("E_SYSTEM", "Not a registered target system.");
        if (!ENVS.contains(in.envCode())) throw bad("E_ENV", "Environment must be one of " + ENVS + ".");
        if (!DB_TYPES.contains(in.dbType())) throw bad("E_DB_TYPE", "DB type must be one of " + DB_TYPES + ".");
        if (blank(in.jdbcUrl()) || !in.jdbcUrl().startsWith("jdbc:")) throw bad("E_URL", "The JDBC URL must start with jdbc:.");
        if (in.jdbcUrl().toLowerCase().contains("password")) throw bad("E_URL_SECRET", "Don't put the password in the URL. Use the password field.");
        if (blank(in.username())) throw bad("E_USER", "Enter a username.");
        String target = blank(in.syncTarget()) ? "NONE" : in.syncTarget();
        if (!"NONE".equals(target)) {
            if (blank(in.secretPrefix()) || !PREFIX.matcher(in.secretPrefix()).matches()
                    || in.secretPrefix().startsWith("GITEA_") || in.secretPrefix().startsWith("GITHUB_")) {
                throw bad("E_PREFIX", "Secret prefix may only contain uppercase letters, digits and '_', and can't start with GITEA_ or GITHUB_.");
            }
            if (!"ORG".equals(target) && !REPO.matcher(target).matches()) {
                throw bad("E_SYNC_TARGET", "Sync target must be NONE, ORG or REPO:<repository>.");
            }
            if (RESTRICTED_ENVS.contains(in.envCode()) && "ORG".equals(target)) {
                throw bad("E_SYNC_RESTRICTED", "Production and admin accounts can't be organization-wide secrets. Choose a dedicated repository (REPO:...).");
            }
        }
    }

    private DbConnectionRow toRow(Long id, Input in, String passwordEnc, String actor) {
        return new DbConnectionRow(id, in.systemId(), in.envCode(), in.dbType(), in.jdbcUrl().strip(), in.username().strip(),
                passwordEnc, in.description(), blank(in.secretPrefix()) ? null : in.secretPrefix(),
                blank(in.syncTarget()) ? "NONE" : in.syncTarget(), in.enabled() == null || in.enabled(),
                null, null, null, actor, null);
    }

    /**
     * 개발 DB 에서 읽기 전용으로 건수 세기. 대상 시스템의 조회 계정(READONLY)을, 없으면 개발(DEV) 접속을 쓴다.
     * 쓸 접속이 없으면 null(미리보기 없이 진행). 결과: 접속 용도와 sqls 순서의 Long 또는 오류 문구.
     */
    public Map<String, Object> countOnDev(String systemId, List<String> sqls) {
        DbConnectionRow pick = null;
        for (String env : List.of("READONLY", "DEV")) {
            for (DbConnectionRow r : mapper.list(systemId)) {
                if (r.enabled() && env.equals(r.envCode())) { pick = r; break; }
            }
            if (pick != null) break;
        }
        if (pick == null) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("env", pick.envCode());
        out.put("results", probe.counts(pick.jdbcUrl(), pick.username(), cipher.decrypt(pick.passwordEnc()), sqls));
        return out;
    }

    /**
     * 그 용도의 접속으로 읽기 전용 조회. 접속이 없거나 꺼져 있으면 null. 결과: sqls 순서의 행 목록 또는 오류 문구({@link JdbcProbe#rows}).
     * 접속 정보·비밀번호는 내보내지 않는다.
     */
    public Map<String, Object> queryWith(String systemId, String envCode, List<String> sqls) {
        DbConnectionRow pick = null;
        for (DbConnectionRow r : mapper.list(systemId)) {
            if (r.enabled() && envCode.equals(r.envCode())) { pick = r; break; }
        }
        if (pick == null) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("account", pick.username());
        out.put("results", probe.rows(pick.jdbcUrl(), pick.username(), cipher.decrypt(pick.passwordEnc()), sqls));
        return out;
    }

    private DbConnectionRow require(long id) {
        DbConnectionRow r = mapper.find(id);
        if (r == null) throw new ApiException(HttpStatus.NOT_FOUND, "E_NOT_FOUND", "Connection not found.");
        return r;
    }

    private static Map<String, Object> describe(Input in, boolean passwordChanged) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("envCode", in.envCode());
        m.put("dbType", in.dbType());
        m.put("jdbcUrl", in.jdbcUrl());
        m.put("username", in.username());
        m.put("passwordChanged", passwordChanged);
        m.put("syncTarget", in.syncTarget());
        return m;
    }

    private static String kind(String target) { return target.startsWith("REPO:") ? "REPO" : target; }
    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static ApiException bad(String code, String msg) { return new ApiException(HttpStatus.BAD_REQUEST, code, msg); }
}
