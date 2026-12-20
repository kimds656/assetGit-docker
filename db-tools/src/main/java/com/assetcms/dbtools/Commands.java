package com.assetcms.dbtools;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 명령 구현. 공통 규칙:
 * - 올라가는 것은 항상 저장소 파일이다(작업 스키마에서 복사하지 않는다).
 * - 파일 하나 단위로 성공·실패를 정하고, 이력(DB_CHANGE_HISTORY)에 남긴다.
 * - 적용 뒤 INVALID 가 늘었으면 실패다.
 */
public final class Commands {
    private final Options o;
    private final Config cfg;
    private final Git git;
    private final Report report;

    public Commands(Options o, Report report) {
        this.o = o;
        this.cfg = new Config(o.config());
        this.git = new Git(o.repo());
        this.report = report;
    }

    /** 명령줄 값. */
    public record Options(Path repo, Path config, Path reportFile, String target, String compare, String base, String head,
                          String from, String to, boolean force, boolean dryRun, boolean all, String objectKey) {}

    // =============================================================== apply

    /**
     * db apply: 내 브랜치(작업 폴더 포함)의 db/ 변경을 공용 작업 스키마에 넣는다.
     * 선점 확인 → 적용 전 비교 → 오브젝트 → V 스크립트 → 재컴파일 → INVALID 비교 → 이력.
     */
    public void apply() throws SQLException {
        String base = o.base() != null ? o.base() : "origin/dev";
        String mb = git.mergeBase(base, "HEAD");
        List<Item> items = itemsWorking(mb);
        if (!rules(items, false)) return;
        if (items.isEmpty()) { report.info(null, "기준(" + base + ") 대비 db/ 변경이 없습니다."); return; }

        String who = whoAmI();
        LockClient.Locks locks = locks();
        if (locks != null) checkLocks(items, locks);
        if (report.errors() > 0 && !o.force()) return;

        Config.Target t = cfg.target(o.target() != null ? o.target() : "DB_WORK");
        try (Connection c = Jdbc.connect(t, cfg.get("DB_DRIVER_DIR"))) {
            Applier ap = new Applier(c, t.schemas());
            History h = new History(c);
            // 적용 전 비교: 작업 스키마의 지금 원문이 기준 원문이거나 내가 마지막에 넣은 것이어야 한다(DB 3단계 4.1)
            for (Item it : objects(items)) {
                if (it.deleted()) continue;
                String now = ap.dbSource(it.f());
                if (now == null) continue; // 아직 없는 새 오브젝트이거나 원문 대조를 하지 않는 종류(VIEW 등)
                Set<String> okHashes = new HashSet<>();
                byte[] baseFile = git.show(mb, it.f().path());
                if (baseFile != null) okHashes.add(Source.hash(Source.normalize(str(baseFile))));
                okHashes.add(Source.hash(Source.normalize(it.text())));
                History.Row mine = h.lastObjectBy(it.f().path(), ap.targetOf(it.f()), who);
                if (mine != null) okHashes.add(mine.checksum());
                if (!okHashes.contains(Source.hash(now))) {
                    String holder = locks == null ? null : holderOf(locks, it.f());
                    (o.force() ? (Rep) report::warn : (Rep) report::error).put(it.f().path(),
                            "작업 스키마의 지금 원문이 기준과도, 내가 마지막에 넣은 것과도 다릅니다(다른 사람의 변경"
                                    + (holder != null ? ", 선점자 " + holder : "") + "). 확인 뒤 --force 로 덮어쓸 수 있습니다.");
                }
            }
            if (report.errors() > 0) return;
            if (o.dryRun()) { report.info(null, "--dry-run: 확인만 하고 적용하지 않았습니다."); return; }

            Set<Catalog.ObjRef> before = ap.catalog().invalid(t.schemas().targets());
            String branch = git.branch();
            String commit = git.head() + (git.run("status", "--porcelain", "--", "db/").isEmpty() ? "" : "+");
            forward(ap, h, items, who, branch, commit, "apply");
            invalidCheck(ap, t, before, locks);
        }
    }

    // =============================================================== verify (db-pr)

    /**
     * db verify: PR 검증(구성방안 5.1). CI 스키마에 이 PR 의 변경만 넣어 보고, 되돌리기(U)·재적용 왕복을 한 뒤
     * CI 스키마를 원래대로 돌려 놓는다. --compare 가 있으면 작업 스키마 원문과 파일을 대조한다(시험한 것 = 올린 것).
     */
    public void verify() throws SQLException {
        String base = need(o.base(), "--base");
        String head = o.head() != null ? o.head() : "HEAD";
        List<Item> items = itemsRange(base, head);
        if (!rules(items, true)) return;
        if (items.isEmpty()) { report.info(null, "db/ 변경이 없습니다."); return; }

        if (o.compare() != null && cfg.has(o.compare())) compareWith(cfg.target(o.compare()), items);
        else if (o.compare() != null) report.warn(null, o.compare() + " 접속 정보가 없어 작업 스키마 대조를 건너뜁니다.");

        Config.Target t = cfg.target(o.target() != null ? o.target() : "DB_CI");
        try (Connection c = Jdbc.connect(t, cfg.get("DB_DRIVER_DIR"))) {
            Applier ap = new Applier(c, t.schemas());
            History h = new History(c);
            Set<Catalog.ObjRef> before = ap.recompile(t.schemas().targets(), 3);
            String who = "ci:" + whoAmI();
            String commit = git.run("rev-parse", head);
            try {
                // 1) 적용
                boolean ok = forward(ap, h, items, who, null, commit, "verify");
                if (ok) ok = invalidCheck(ap, t, before, null);
                // 2) 되돌리기 → 다시 적용(U 스크립트가 실제로 되돌리는지)
                List<Item> vs = changesV(items);
                if (ok && !vs.isEmpty()) {
                    ok = undo(ap, h, vs, who, commit, "verify-undo");
                    if (ok) ok = forwardChanges(ap, h, vs, who, null, commit, "verify-redo");
                    if (ok) report.ok(null, "되돌리기(U) → 재적용 왕복 통과");
                }
            } finally {
                // 3) 정리: CI 스키마를 기준 상태로(U 실행, 오브젝트는 기준 원문으로 복원·새 것은 삭제)
                cleanup(ap, h, items, base, who, commit);
                Set<Catalog.ObjRef> after = ap.recompile(t.schemas().targets(), 3);
                Set<Catalog.ObjRef> left = new HashSet<>(after);
                left.removeAll(before);
                if (!left.isEmpty()) report.warn(null, "CI 스키마 정리 뒤에도 INVALID 가 남았습니다: " + left);
            }
        }
    }

    // =============================================================== deploy (db-deploy-dev / prod)

    /**
     * db deploy: --from..--to 사이에 병합된 변경을 기준 스키마(또는 운영)에 넣는다. 파이프라인만 쓴다.
     * 적용 전 대조: 대상의 지금 원문이 --from 시점 파일과 같아야 한다(다르면 저장소 밖 변경 → 멈춤).
     */
    public void deploy() throws SQLException {
        String from = need(o.from(), "--from");
        String to = o.to() != null ? o.to() : "HEAD";
        List<Item> items = itemsRange(from, to);
        if (!rules(items, true)) return;
        if (items.isEmpty()) { report.info(null, "db/ 변경이 없습니다."); return; }
        Config.Target t = cfg.target(need(o.target(), "--target"));
        try (Connection c = Jdbc.connect(t, cfg.get("DB_DRIVER_DIR"))) {
            Applier ap = new Applier(c, t.schemas());
            History h = new History(c);
            for (Item it : objects(items)) {
                if (it.deleted()) continue;
                String now = ap.dbSource(it.f());
                if (now == null) continue;
                byte[] prev = git.show(from, it.f().path());
                String expect = prev == null ? null : Source.hash(Source.normalize(str(prev)));
                if (!Source.hash(now).equals(expect) && !Source.hash(now).equals(Source.hash(Source.normalize(it.text())))) {
                    (o.force() ? (Rep) report::warn : (Rep) report::error).put(it.f().path(),
                            "대상의 지금 원문이 직전 저장소 원문과 다릅니다(저장소 밖 변경). 흡수 PR 로 맞춘 뒤 다시 실행하세요.");
                }
            }
            if (report.errors() > 0) return;
            if (o.dryRun()) { report.info(null, "--dry-run: 확인만 했습니다."); return; }
            Set<Catalog.ObjRef> before = ap.catalog().invalid(t.schemas().targets());
            forward(ap, h, items, "pipeline:" + whoAmI(), git.branch(), git.run("rev-parse", to), "deploy");
            invalidCheck(ap, t, before, null);
        }
    }

    // =============================================================== admin (db-admin)

    /** db admin: 병합된 db/admin/A… 를 관리 계정으로 실행. ${이름} 자리는 환경변수에서 채운다(값은 남기지 않음). */
    public void admin() throws SQLException {
        String from = need(o.from(), "--from");
        String to = o.to() != null ? o.to() : "HEAD";
        List<Item> items = itemsRange(from, to).stream().filter(i -> i.f().kind() == DbFile.Kind.ADMIN).toList();
        for (Item it : items) {
            if (!it.added()) report.error(it.f().path(), "이미 올라간 관리 스크립트는 고치지 않습니다. 새 A 스크립트로 올리세요.");
        }
        if (report.errors() > 0) return;
        if (items.isEmpty()) { report.info(null, "관리 스크립트 변경이 없습니다."); return; }
        Config.Target t = cfg.target(need(o.target(), "--target"));
        try (Connection c = Jdbc.connect(t, cfg.get("DB_DRIVER_DIR"))) {
            Applier ap = new Applier(c, t.schemas());
            History h = new History(c);
            String target = t.schemas().target(t.schemas().primarySource());
            String commit = git.run("rev-parse", to);
            for (Item it : sortedByVersion(items)) {
                History.Row last = h.lastChange(it.f().version(), target);
                if (last != null && "A".equals(last.kind())) {
                    if (last.checksum().equals(it.sum())) { report.info(it.f().path(), "이미 실행함"); continue; }
                    report.error(it.f().path(), "이미 실행한 관리 스크립트의 내용이 바뀌었습니다.");
                    return;
                }
                if (o.dryRun()) { report.info(it.f().path(), "실행 예정"); continue; }
                Applier.Outcome r = ap.applyScript(it.text(), name -> System.getenv(name));
                h.record(it.f().version(), 'A', it.f().path(), it.sum(), target, "pipeline:" + whoAmI(), git.branch(), commit, "admin", r.ok(), r.elapsedMs(), r.message());
                if (!r.ok()) { report.error(it.f().path(), r.message()); return; }
                report.ok(it.f().path(), "실행 " + r.message());
            }
        }
    }

    // =============================================================== diff

    /** db diff: 파일 ↔ 대상 스키마 원문. 기본은 기준 대비 바뀐 파일, --all 이면 db/objects 전체. */
    public void diff() throws SQLException {
        Config.Target t = cfg.target(o.target() != null ? o.target() : "DB_WORK");
        List<Item> items;
        if (o.all()) {
            items = new ArrayList<>();
            for (String p : git.run("ls-files", "-z", "--", "db/objects/").split("\0")) {
                DbFile f = DbFile.of(p);
                if (f != null && f.kind() == DbFile.Kind.OBJECT) items.add(Item.of(f, 'M', Files.readAllBytesUnchecked(o.repo().resolve(p))));
            }
        } else {
            items = itemsWorking(git.mergeBase(o.base() != null ? o.base() : "origin/dev", "HEAD"));
        }
        compareWith(t, items);
    }

    // =============================================================== restore

    /** db restore &lt;스키마/종류/이름&gt;: 기준 브랜치 원문으로 작업 스키마의 오브젝트를 되돌린다(없으면 지운다). */
    public void restore() throws SQLException {
        String[] p = need(o.objectKey(), "오브젝트").split("/");
        if (p.length != 3) throw new ToolException("오브젝트는 스키마/종류/이름 입니다(예: ICAM/procedure/SR_XXX).");
        DbFile f = DbFile.of("db/objects/" + p[0].toUpperCase() + "/" + p[1].toLowerCase() + "/" + p[2].toUpperCase() + ".sql");
        if (f == null || f.kind() != DbFile.Kind.OBJECT) throw new ToolException("알 수 없는 종류입니다: " + p[1]);
        String ref = o.base() != null ? o.base() : "origin/dev";
        LockClient.Locks locks = locks();
        if (locks != null) {
            LockClient.Lock l = locks.byKey().get(f.key());
            if (l != null && !l.holder().equals(locks.me())) throw new ToolException(l.holder() + " 님이 선점 중입니다(" + l.branch() + ").");
        }
        Config.Target t = cfg.target(o.target() != null ? o.target() : "DB_WORK");
        byte[] raw = git.show(ref, f.path());
        try (Connection c = Jdbc.connect(t, cfg.get("DB_DRIVER_DIR"))) {
            Applier ap = new Applier(c, t.schemas());
            History h = new History(c);
            Applier.Outcome r = raw == null ? ap.dropObject(f) : ap.applyObject(f, str(raw));
            h.record(null, raw == null ? 'X' : 'R', f.path(), raw == null ? "-" : Source.fileHash(raw), ap.targetOf(f),
                    whoAmI(), git.branch(), git.run("rev-parse", ref), "restore", r.ok(), r.elapsedMs(), r.message());
            if (r.ok()) report.ok(f.path(), raw == null ? ref + " 에 없어 지웠습니다." : ref + " 원문으로 되돌렸습니다.");
            else report.error(f.path(), r.message());
        }
    }

    // =============================================================== 공통

    /** 파일 한 개와 그 내용(지운 파일은 내용 없음). */
    record Item(DbFile f, char status, byte[] raw) {
        static Item of(DbFile f, char status, byte[] raw) { return new Item(f, status, raw); }
        boolean deleted() { return status == 'D'; }
        boolean added() { return status == 'A'; }
        String text() { return raw == null ? null : str(raw); }
        String sum() { return raw == null ? "-" : Source.fileHash(raw); }
    }

    @FunctionalInterface
    private interface Rep { void put(String file, String message); }

    /** 기준 이후 + 작업 폴더(커밋 안 한 것, 새 파일 포함). */
    private List<Item> itemsWorking(String mb) {
        Map<String, Character> st = new LinkedHashMap<>();
        for (Git.Change ch : git.changes(mb, null)) st.put(ch.path(), ch.status());
        String untracked = git.run("ls-files", "-z", "--others", "--exclude-standard", "--", "db/");
        for (String p : untracked.split("\0")) if (!p.isBlank()) st.put(p, 'A');
        List<Item> out = new ArrayList<>();
        st.forEach((p, s) -> {
            DbFile f = DbFile.of(p);
            if (f == null) return;
            byte[] raw = s == 'D' ? null : Files.readAllBytesUnchecked(o.repo().resolve(p));
            out.add(Item.of(f, s, raw));
        });
        return out;
    }

    private List<Item> itemsRange(String from, String to) {
        List<Item> out = new ArrayList<>();
        for (Git.Change ch : git.changes(from, to)) {
            DbFile f = DbFile.of(ch.path());
            if (f == null) continue;
            out.add(Item.of(f, ch.status(), ch.status() == 'D' ? null : git.show(to, ch.path())));
        }
        return out;
    }

    /** 파일 규칙(서버 DbPrAnalyzer 와 같은 기준). 통과하면 true. */
    private boolean rules(List<Item> items, boolean pipeline) {
        Set<String> addedU = new HashSet<>();
        items.stream().filter(i -> i.f().kind() == DbFile.Kind.CHANGE_U && i.added()).forEach(i -> addedU.add(i.f().version()));
        for (Item it : items) {
            DbFile f = it.f();
            switch (f.kind()) {
                case OTHER -> report.error(f.path(), "정해진 형식이 아닙니다(objects/<스키마>/<종류>/<이름>.sql, changes/V|U<14자리>__설명.sql, admin/A<14자리>__설명.sql).");
                case CHANGE_V, CHANGE_U -> {
                    if (!it.added()) report.error(f.path(), "이미 올라간 변경 스크립트는 고치거나 지우지 않습니다. 새 V 스크립트로 올리세요.");
                    else if (f.kind() == DbFile.Kind.CHANGE_V && !addedU.contains(f.version())) report.error(f.path(), "되돌리기 짝 U" + f.version() + "__….sql 이 없습니다.");
                }
                case ADMIN -> { if (!pipeline) report.info(f.path(), "관리 작업은 병합 뒤 db-admin 워크플로가 실행합니다(여기서는 건너뜀)."); }
                case SEED -> report.info(f.path(), "기본정보 적재는 아직 도구가 하지 않습니다.");
                case OBJECT -> { if (it.deleted()) report.warn(f.path(), "오브젝트 파일을 지웠습니다. DB 에서 없애는 V 스크립트가 따로 있어야 합니다."); }
            }
        }
        return report.errors() == 0 || o.force();
    }

    private void checkLocks(List<Item> items, LockClient.Locks locks) {
        String branch = git.branch();
        for (Item it : objects(items)) {
            LockClient.Lock l = locks.byKey().get(it.f().key());
            if (l == null) report.error(it.f().path(), "선점하지 않았습니다. asset-cms → DB 형상 → 작업 선점에서 " + it.f().key() + " 를 선점하세요.");
            else if (!l.holder().equals(locks.me())) report.error(it.f().path(), l.holder() + " 님이 선점 중입니다(" + l.branch() + ").");
            else if (!l.branch().equals(branch)) report.warn(it.f().path(), "선점한 브랜치(" + l.branch() + ")와 지금 브랜치(" + branch + ")가 다릅니다.");
        }
    }

    /** 오브젝트 → V 스크립트 순서로 적용하고 이력을 남긴다. 하나라도 실패하면 false. */
    private boolean forward(Applier ap, History h, List<Item> items, String who, String branch, String commit, String cmd) {
        boolean ok = true;
        // 표 변경이 먼저 들어가야 오브젝트가 컴파일되는 경우가 많다: V 먼저, 오브젝트 나중
        ok &= forwardChanges(ap, h, changesV(items), who, branch, commit, cmd);
        for (Item it : objects(items)) {
            if (it.deleted()) continue;
            Applier.Outcome r = ap.applyObject(it.f(), it.text());
            rec(h, null, 'R', it, ap.targetOf(it.f()), who, branch, commit, cmd, r);
            if (r.ok()) report.ok(it.f().path(), "적용 (" + r.elapsedMs() + "ms)");
            else { report.error(it.f().path(), r.message()); ok = false; }
        }
        return ok;
    }

    private boolean forwardChanges(Applier ap, History h, List<Item> vs, String who, String branch, String commit, String cmd) {
        String target = ap.primaryTarget();
        for (Item it : vs) {
            try {
                History.Row last = h.lastChange(it.f().version(), target);
                if (last != null && "V".equals(last.kind())) {
                    if (last.checksum().equals(it.sum())) { report.info(it.f().path(), "이미 적용됨"); continue; }
                    report.error(it.f().path(), "이미 적용된 V 스크립트의 내용이 바뀌었습니다. 먼저 U 로 되돌리세요.");
                    return false;
                }
            } catch (SQLException e) {
                report.error(it.f().path(), e.getMessage());
                return false;
            }
            Applier.Outcome r = ap.applyScript(it.text(), null);
            rec(h, it.f().version(), 'V', it, target, who, branch, commit, cmd, r);
            if (!r.ok()) {
                report.error(it.f().path(), r.message() + " → 짝 U 스크립트로 되돌린 뒤 고치세요.");
                return false;
            }
            report.ok(it.f().path(), "적용 " + r.message());
        }
        return true;
    }

    /** 이번 V 들의 짝 U 를 거꾸로 실행. */
    private boolean undo(Applier ap, History h, List<Item> vs, String who, String commit, String cmd) {
        String target = ap.primaryTarget();
        List<Item> rev = new ArrayList<>(vs);
        rev.sort(Comparator.comparing((Item i) -> i.f().version()).reversed());
        for (Item v : rev) {
            String up = v.f().pairPath();
            byte[] raw = uFile(up);
            if (raw == null) { report.error(up, "되돌리기 파일이 없습니다."); return false; }
            Item u = Item.of(DbFile.of(up), 'A', raw);
            Applier.Outcome r = ap.applyScript(u.text(), null);
            rec(h, v.f().version(), 'U', u, target, who, null, commit, cmd, r);
            if (!r.ok()) { report.error(up, "되돌리기 실패: " + r.message()); return false; }
        }
        return true;
    }

    /** verify 정리: U 실행(적용된 것만), 오브젝트는 기준 원문으로 되돌리거나 지운다. */
    private void cleanup(Applier ap, History h, List<Item> items, String base, String who, String commit) {
        String target = ap.primaryTarget();
        List<Item> applied = new ArrayList<>();
        for (Item v : changesV(items)) {
            try {
                History.Row last = h.lastChange(v.f().version(), target);
                if (last != null && "V".equals(last.kind())) applied.add(v);
            } catch (SQLException e) {
                report.warn(v.f().path(), "정리 중 이력 조회 실패: " + e.getMessage());
            }
        }
        if (!applied.isEmpty() && !undo(ap, h, applied, who, commit, "verify-clean")) report.warn(null, "CI 스키마 정리(U)가 실패했습니다. db-work-rebuild 로 CI 스키마를 다시 만드세요.");
        for (Item it : objects(items)) {
            if (it.deleted()) continue;
            byte[] prev = git.show(base, it.f().path());
            Applier.Outcome r = prev == null ? ap.dropObject(it.f()) : ap.applyObject(it.f(), str(prev));
            if (!r.ok()) report.warn(it.f().path(), "CI 스키마 복원 실패: " + r.message());
        }
        report.info(null, "CI 스키마를 기준 상태로 되돌렸습니다.");
    }

    /** 파일 ↔ 대상 원문 대조. */
    private void compareWith(Config.Target t, List<Item> items) throws SQLException {
        try (Connection c = Jdbc.connect(t, cfg.get("DB_DRIVER_DIR"))) {
            Applier ap = new Applier(c, t.schemas());
            for (Item it : objects(items)) {
                if (it.deleted()) continue;
                if (!Catalog.SOURCE_TYPES.contains(it.f().objectType())) { report.info(it.f().path(), "원문 대조를 하지 않는 종류(" + it.f().objectType() + ")"); continue; }
                String db = ap.dbSource(it.f());
                if (db == null) { report.error(it.f().path(), t.prefix() + " 에 없습니다(작업 스키마에 db apply 하지 않음)."); continue; }
                if (db.equals(Source.normalize(it.text()))) report.ok(it.f().path(), t.prefix() + " 원문과 같습니다.");
                else report.error(it.f().path(), t.prefix() + " 원문과 다릅니다(시험한 것과 올린 것이 다름). " + firstDiff(Source.normalize(it.text()), db));
            }
        }
    }

    private boolean invalidCheck(Applier ap, Config.Target t, Set<Catalog.ObjRef> before, LockClient.Locks locks) throws SQLException {
        Set<Catalog.ObjRef> after = ap.recompile(t.schemas().targets(), 5);
        Set<Catalog.ObjRef> added = new HashSet<>(after);
        added.removeAll(before);
        if (added.isEmpty()) {
            report.ok(null, "INVALID 증가 없음 (지금 " + after.size() + "개)");
            return true;
        }
        for (Catalog.ObjRef r : added) {
            String hint = "";
            if (locks != null) {
                for (Map.Entry<String, LockClient.Lock> e : locks.byKey().entrySet()) {
                    if (e.getKey().endsWith("/" + r.name()) && !e.getValue().holder().equals(locks.me())) {
                        hint = " — " + e.getValue().holder() + " 님의 변경(" + e.getValue().branch() + ") 때문일 수 있음";
                    }
                }
            }
            List<String> errs = ap.catalog().errors(r.owner(), r.type(), r.name());
            report.error(null, "INVALID 가 늘었습니다: " + r + (errs.isEmpty() ? "" : " " + errs.get(0)) + hint);
        }
        return false;
    }

    private List<Item> objects(List<Item> items) {
        return items.stream().filter(i -> i.f().kind() == DbFile.Kind.OBJECT)
                .sorted(Comparator.comparingInt((Item i) -> i.f().applyOrder()).thenComparing(i -> i.f().path())).toList();
    }

    private static List<Item> changesV(List<Item> items) {
        return sortedByVersion(items.stream().filter(i -> i.f().kind() == DbFile.Kind.CHANGE_V && !i.deleted()).toList());
    }

    private static List<Item> sortedByVersion(List<Item> items) {
        return items.stream().sorted(Comparator.comparing(i -> i.f().version())).toList();
    }

    private byte[] uFile(String path) {
        Path p = o.repo().resolve(path);
        if (o.head() == null && Files.isRegularFile(p)) return Files.readAllBytesUnchecked(p);
        return git.show(o.head() != null ? o.head() : "HEAD", path);
    }

    private void rec(History h, String version, char kind, Item it, String target, String who, String branch, String commit, String cmd, Applier.Outcome r) {
        try {
            h.record(version, kind, it.f().path(), it.sum(), target, who, branch, commit, cmd, r.ok(), r.elapsedMs(), r.message());
        } catch (SQLException e) {
            report.warn(it.f().path(), "이력 기록 실패: " + e.getMessage());
        }
    }

    private LockClient.Locks locks() {
        String url = cfg.get("ASSET_CMS_URL");
        String token = cfg.get("ASSET_CMS_TOKEN");
        String system = cfg.get("ASSET_CMS_SYSTEM");
        if (url == null || token == null || system == null) {
            report.warn(null, "ASSET_CMS_URL·ASSET_CMS_TOKEN·ASSET_CMS_SYSTEM 이 없어 선점 확인을 건너뜁니다.");
            return null;
        }
        LockClient.Locks l = LockClient.fetch(url, system, token);
        meFromPortal = l.me();
        return l;
    }

    private String meFromPortal;

    private String whoAmI() {
        return meFromPortal != null ? meFromPortal : git.userName();
    }

    private static String holderOf(LockClient.Locks locks, DbFile f) {
        LockClient.Lock l = locks.byKey().get(f.key());
        return l == null ? null : l.holder();
    }

    static String firstDiff(String a, String b) {
        String[] x = a.split("\n", -1);
        String[] y = b.split("\n", -1);
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            String p = i < x.length ? x[i] : "(없음)";
            String q = i < y.length ? y[i] : "(없음)";
            if (!p.equals(q)) return "첫 차이 " + (i + 1) + "줄: 파일 [" + cut(p) + "] / DB [" + cut(q) + "]";
        }
        return "";
    }

    private static String cut(String s) {
        return s.length() > 80 ? s.substring(0, 80) + "…" : s;
    }

    static String str(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }

    private static String need(String v, String name) {
        if (v == null || v.isBlank()) throw new ToolException(name + " 값이 필요합니다.");
        return v;
    }

    /** Files.readAllBytes 를 람다 안에서 쓰려고. */
    static final class Files {
        static byte[] readAllBytesUnchecked(Path p) {
            try {
                return java.nio.file.Files.readAllBytes(p);
            } catch (java.io.IOException e) {
                throw new ToolException("파일을 읽을 수 없습니다: " + p);
            }
        }

        static boolean isRegularFile(Path p) {
            return java.nio.file.Files.isRegularFile(p);
        }
    }
}
