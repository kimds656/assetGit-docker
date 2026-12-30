package com.assetgit.ext.dbconfig;

import com.assetgit.common.ApiException;
import com.assetgit.core.auth.CurrentUser;
import com.assetgit.core.auth.CurrentUserService;
import com.assetgit.core.dbconn.DbConnectionMapper;
import com.assetgit.core.dbconn.DbConnectionRow;
import com.assetgit.core.dbconn.DbConnectionService;
import com.assetgit.core.system.SystemAccess;
import com.assetgit.core.system.SystemMapper;
import com.assetgit.core.system.SystemRow;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 내 개인 스키마 접속 정보(개발자 PC 설치 파일용). 비밀번호는 돌려주지 않는다: 화면에서 본인이 입력한 값으로 브라우저가 파일을 만든다.
 * 스키마 = &lt;조직&gt;_&lt;내 Gitea 아이디&gt;(서버가 로그인 정보로 정한다, 다른 사람 것은 받을 수 없다).
 * 주소는 공용 작업 스키마(WORK) 접속의 JDBC 주소다(개인 스키마는 공용과 같은 서버). 운영·관리 계정 정보는 내보내지 않는다.
 */
@RestController
@RequestMapping("/api/ext/dbconfig/{systemId}/my-schema")
public class MySchemaController {
    private final SystemAccess access;
    private final CurrentUserService current;
    private final SystemMapper systems;
    private final DbConnectionMapper connections;
    private final DbConnectionService connectionService;

    public MySchemaController(SystemAccess access, CurrentUserService current, SystemMapper systems,
                              DbConnectionMapper connections, DbConnectionService connectionService) {
        this.access = access;
        this.current = current;
        this.systems = systems;
        this.connections = connections;
        this.connectionService = connectionService;
    }

    @GetMapping
    public Map<String, Object> get(@PathVariable String systemId) {
        access.requireExt(systemId, "dbconfig");
        SystemRow sys = systems.find(systemId);
        if (sys == null) throw new ApiException(HttpStatus.NOT_FOUND, "E_SYSTEM", "Not a registered target system.");
        CurrentUser me = current.get();
        if (me.giteaUsername() == null || me.giteaUsername().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "E_NO_GITEA", "Your account has no Gitea username. Ask an administrator.");
        }
        String prefix = sys.giteaOrg().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_]", "_");
        String schema = prefix + "_" + PersonalSchemas.suffixOf(me.giteaUsername());
        List<DbConnectionRow> conns = connections.list(sys.systemId());
        DbConnectionRow work = conns.stream().filter(c -> "WORK".equals(c.envCode()) && c.enabled()).findFirst().orElse(null);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("system", sys.giteaOrg());
        out.put("schema", schema);
        out.put("sourceSchema", prefix);
        out.put("sharedSchema", work == null ? null : work.username().toUpperCase(Locale.ROOT));
        out.put("dbType", work == null ? null : work.dbType());
        out.put("jdbcUrl", work == null ? null : work.jdbcUrl());
        out.put("driverClass", work == null ? null : driverClass(work.dbType()));
        // 계정이 있는지(관리 계정으로 확인). 모르면 null
        Boolean exists = null;
        if (PersonalSchemas.NAME.matcher(schema).matches()) {
            Map<String, Object> q = connectionService.queryWith(sys.systemId(), "ADMIN",
                    List.of("SELECT COUNT(*) FROM ALL_USERS WHERE USERNAME = '" + schema + "'"));
            if (q != null && ((List<?>) q.get("results")).get(0) instanceof List<?> rows && !rows.isEmpty()) {
                exists = PersonalSchemas.num(((List<?>) rows.get(0)).get(0)) > 0;
            }
        }
        out.put("exists", exists);
        return out;
    }

    static String driverClass(String dbType) {
        return switch (dbType == null ? "" : dbType) {
            case "TIBERO" -> "com.tmax.tibero.jdbc.TbDriver";
            case "ORACLE" -> "oracle.jdbc.OracleDriver";
            case "POSTGRESQL" -> "org.postgresql.Driver";
            case "MYSQL" -> "com.mysql.cj.jdbc.Driver";
            case "MSSQL" -> "com.microsoft.sqlserver.jdbc.SQLServerDriver";
            default -> null;
        };
    }
}
