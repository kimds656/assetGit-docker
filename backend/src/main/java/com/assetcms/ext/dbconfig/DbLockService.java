package com.assetcms.ext.dbconfig;

import com.assetcms.common.ApiException;
import com.assetcms.core.audit.AuditService;
import com.assetcms.core.auth.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 오브젝트 작업 선점(DB 3단계 4.1, 4.5 경우 1·4). 새로 만들 오브젝트도 이름 예약으로 선점한다.
 * 푸는 것: 본인, 포털 관리자, 그리고 PR 병합 때 자동(웹훅).
 */
@Service
public class DbLockService {
    /** 기준·운영 브랜치로는 선점하지 않는다(작업은 feature/fix/hotfix 브랜치에서). */
    private static final Set<String> PROTECTED = Set.of("dev", "main", "master");

    private final DbLockMapper locks;
    private final AuditService audit;

    public DbLockService(DbLockMapper locks, AuditService audit) {
        this.locks = locks;
        this.audit = audit;
    }

    public List<DbLockRow> list(String systemId) {
        return locks.list(systemId);
    }

    @Transactional
    public DbLockRow acquire(String systemId, CurrentUser me, String rawKey, String branch) {
        String key = DbPaths.normalizeKey(rawKey);
        if (key == null) throw new ApiException(HttpStatus.BAD_REQUEST, "E_LOCK_KEY", "Object must be in schema/type/name form (e.g. ICAM/procedure/SR_XXX).");
        String b = branch == null ? "" : branch.strip();
        if (b.isEmpty() || b.length() > 200 || PROTECTED.contains(b) || b.contains("..") || b.chars().anyMatch(c -> c < 0x21)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "E_LOCK_BRANCH", "Enter a working branch name (not dev or main).");
        }
        String who = me.giteaUsername();
        if (locks.tryInsert(systemId, key, who, b) == 0) {
            DbLockRow cur = locks.find(systemId, key);
            if (cur != null && !cur.holder().equals(who)) {
                throw new ApiException(HttpStatus.CONFLICT, "E_LOCKED", "Locked by " + cur.holder() + " (" + cur.branch() + ").");
            }
            if (cur != null && !cur.branch().equals(b)) {
                locks.changeBranch(systemId, key, who, b);
                audit.record(me.loginName(), "DB_LOCK_BRANCH", systemId, key, Map.of("from", cur.branch(), "to", b));
            }
        } else {
            audit.record(me.loginName(), "DB_LOCK", systemId, key, Map.of("branch", b));
        }
        return locks.find(systemId, key);
    }

    @Transactional
    public void release(String systemId, CurrentUser me, String rawKey) {
        String key = DbPaths.normalizeKey(rawKey);
        DbLockRow cur = key == null ? null : locks.find(systemId, key);
        if (cur == null) throw new ApiException(HttpStatus.NOT_FOUND, "E_NOT_FOUND", "Lock not found.");
        boolean admin = me.roles().contains("PORTAL_ADMIN");
        if (!cur.holder().equals(me.giteaUsername()) && !admin) {
            throw new ApiException(HttpStatus.FORBIDDEN, "E_FORBIDDEN", "You can only release your own lock.");
        }
        locks.delete(systemId, key);
        audit.record(me.loginName(), "DB_UNLOCK", systemId, key,
                Map.of("holder", cur.holder(), "branch", cur.branch(), "byAdmin", admin && !cur.holder().equals(me.giteaUsername())));
    }

    /** 웹훅: PR 이 병합되면 그 브랜치의 선점을 푼다. */
    @Transactional
    public List<String> releaseMerged(String systemId, String branch, String repo, long prNumber) {
        List<String> keys = locks.deleteByBranch(systemId, branch);
        if (!keys.isEmpty()) {
            audit.record("system:webhook", "DB_UNLOCK_MERGED", systemId, repo + "#" + prNumber, Map.of("branch", branch, "keys", keys));
        }
        return keys;
    }
}
