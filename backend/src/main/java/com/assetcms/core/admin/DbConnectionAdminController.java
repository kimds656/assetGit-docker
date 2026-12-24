package com.assetcms.core.admin;

import com.assetcms.core.dbconn.DbConnectionService;
import com.assetcms.core.dbconn.JdbcProbe;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** SCM-970 관리 → DB 접속 정보. */
@RestController
@RequestMapping("/api/admin/db-connections")
public class DbConnectionAdminController {
    private final DbConnectionService service;
    private final AdminActor admin;

    public DbConnectionAdminController(DbConnectionService service, AdminActor admin) {
        this.service = service;
        this.admin = admin;
    }

    @GetMapping
    public List<DbConnectionService.View> list(@RequestParam(required = false) String systemId) {
        admin.require();
        return service.list(systemId);
    }

    @GetMapping("/options")
    public Map<String, Object> options() {
        admin.require();
        return Map.of("envCodes", List.of("WORK", "CI", "DEV", "PROD", "ADMIN", "READONLY"),
                "dbTypes", DbConnectionService.DB_TYPES.stream().sorted().toList());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DbConnectionService.View create(@RequestBody DbConnectionService.Input in) {
        return service.create(in, admin.require());
    }

    @PutMapping("/{id}")
    public DbConnectionService.View update(@PathVariable long id, @RequestBody DbConnectionService.Input in) {
        return service.update(id, in, admin.require());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        service.delete(id, admin.require());
    }

    @PostMapping("/{id}/test")
    public JdbcProbe.Result test(@PathVariable long id) {
        return service.test(id, admin.require());
    }

    /** 딕셔너리 점검(읽기 전용): db 도구가 쓰는 뷰·열, DDL 추출, 스키마 오브젝트 수. */
    @PostMapping("/{id}/inspect")
    public Object inspect(@PathVariable long id, @RequestParam(required = false) String owner) {
        return service.inspect(id, owner, admin.require());
    }

    /** 저장 전 값으로 시험. 수정 중이면 id 를 같이 보내 저장된 비밀번호를 쓸 수 있다. */
    @PostMapping("/test")
    public JdbcProbe.Result testUnsaved(@RequestParam(required = false) Long id, @RequestBody DbConnectionService.Input in) {
        return service.testUnsaved(id, in, admin.require());
    }

    @PostMapping("/{id}/sync")
    public Map<String, Object> sync(@PathVariable long id) {
        return service.syncToGitea(id, admin.require());
    }
}
