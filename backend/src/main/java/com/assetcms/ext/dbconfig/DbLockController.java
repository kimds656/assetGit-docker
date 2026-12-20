package com.assetcms.ext.dbconfig;

import com.assetcms.core.auth.CurrentUserService;
import com.assetcms.core.system.SystemAccess;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 확장 DB 형상: 작업 선점 현황·선점·해제. */
@RestController
@RequestMapping("/api/ext/dbconfig/{systemId}/locks")
public class DbLockController {
    private final DbLockService service;
    private final SystemAccess access;
    private final CurrentUserService current;

    public DbLockController(DbLockService service, SystemAccess access, CurrentUserService current) {
        this.service = service;
        this.access = access;
        this.current = current;
    }

    public record LockRequest(String objectKey, String branch) {}

    @GetMapping
    public List<DbLockRow> list(@PathVariable String systemId) {
        access.requireExt(systemId, "dbconfig");
        return service.list(systemId);
    }

    @PostMapping
    public DbLockRow acquire(@PathVariable String systemId, @RequestBody LockRequest req) {
        access.requireExt(systemId, "dbconfig");
        return service.acquire(systemId, current.get(), req.objectKey(), req.branch());
    }

    /** 키에 '/' 가 있어 경로 대신 쿼리로 받는다. */
    @DeleteMapping
    public ResponseEntity<Void> release(@PathVariable String systemId, @RequestParam String objectKey) {
        access.requireExt(systemId, "dbconfig");
        service.release(systemId, current.get(), objectKey);
        return ResponseEntity.noContent().build();
    }
}
