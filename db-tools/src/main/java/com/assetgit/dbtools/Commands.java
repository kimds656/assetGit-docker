package com.assetgit.dbtools;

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
                          String from, String to, boolean force, boolean dryRun, boolean all, String objectKey, String dir,
                          boolean absorb, String days) {}

    // =============================================================== apply

    /**
     * db apply: 내 브랜치(작업 폴더 포함)의 db/ 변경을 넣는다.
     * DB_ME(개인 덧씌움 스키마) 설정이 있으면 코드 오브젝트는 개인 스키마로, 표 변경(V)·트리거·동의어는 공용 작업 스키마로 나눠 넣는다.
     * 없으면 전부 공용 작업 스키마(DB_WORK)로. --target 으로 고를 수 있다.
     * 선점 확인 → 적용 전 비교 → V 스크립트 → 오브젝트 → 재컴파일 → INVALID 비교 → 이력.
     */
    public void apply() throws SQLException {
        String base = o.base() != null ? o.base() : "origin/dev";
        String mb = git.mergeBase(base, "HEAD");
        List<Item> items = itemsWorking(mb);
        if (!rules(items, false)) return;
        if (!lint(items, mb)) return;
        if (items.isEmpty()) { report.info(null, "기준(" + base + ") 대비 db/ 변경이 없습니다."); return; }

        String prefix = o.target() != null ? o.target() : (cfg.has(ME) ? ME : "DB_WORK");
        if (prefix.equals(ME)) { applyOverlay(items, mb); return; }

        String who = whoAmI();
        LockClient.Locks locks = locks();
        if (locks != null) checkLocks(items, locks);
        if (report.errors() > 0 && !o.force()) return;

        Config.Target t = cfg.target(prefix);
        try (Connection c = Jdbc.connect(t, cfg.get("DB_DRIVER_DIR"))) {
            Applier ap = new Applier(c, t.schemas());
            History h = new History(c);
            precheck(ap, h, items, mb, who, locks);
            if (report.errors() > 0) return;
            if (o.dryRun()) { report.info(null, "--dry-run: 확인만 하고 적용하지 않았습니다."); return; }

            Set<Catalog.ObjRef> before = ap.catalog().invalid(t.schemas().targets());
            forward(ap, h, items, who, git.branch(), commitMark(), "apply");
            invalidCheck(ap, t, before, locks);
        }
    }

    /** 개인 덧씌움 스키마 접속 접두어. */
    static final String ME = "DB_ME";

    /** 적용 전 비교: 대상의 지금 원문이 기준 원문이거나 내가 마지막에 넣은 것이어야 한다(DB 3단계 4.1). */
    private void precheck(Applier ap, History h, List<Item> items, String mb, String who, LockClient.Locks locks) throws SQLException {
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
    }

    private String commitMark() {
        return git.head() + (git.run("status", "--porcelain", "--", "db/").isEmpty() ? "" : "+");
    }

    // =============================================================== apply (개인 덧씌움)

    /**
     * ③ 공용 + 개인 덧씌움(연계 문서 2.5).
     * 1) 표 변경(V)·트리거·동의어 → 공용 작업 스키마(DB_WORK). 선점 필수.
     * 2) 개인 스키마 동의어 맞추기(새 표 등) + 공용과 같아진 덧씌움 정리(병합·반영 끝난 것).
     * 3) 코드 오브젝트(프로시저·함수·패키지·뷰·타입) → 개인 스키마(DB_ME). 선점은 권고.
     */
    private void applyOverlay(List<Item> items, String mb) throws SQLException {
        List<Item> code = items.stream().filter(i -> Overlay.isCode(i.f())).toList();
        List<Item> shared = holdShared(items.stream().filter(i -> !Overlay.isCode(i.f())).toList());
        boolean needShared = shared.stream().anyMatch(i -> i.f().kind() == DbFile.Kind.OBJECT || i.f().kind() == DbFile.Kind.CHANGE_V || i.f().kind() == DbFile.Kind.SEED);

        String who = whoAmI();
        LockClient.Locks locks = locks();
        if (locks != null) {
            checkLocks(shared, locks);
            adviseLocks(code, locks);
        }
        if (report.errors() > 0 && !o.force()) return;

        Config.Target me = cfg.target(ME);
        Config.Target work = needShared ? cfg.target("DB_WORK") : null;
        SchemaMap workMap = cfg.schemaMap("DB_WORK");
        String branch = git.branch();
        String commit = commitMark();
        try (Connection cw = needShared ? Jdbc.connect(work, cfg.get("DB_DRIVER_DIR")) : null;
             Connection cm = Jdbc.connect(me, cfg.get("DB_DRIVER_DIR"))) {
            Applier apW = needShared ? new Applier(cw, work.schemas()) : null;
            History hW = needShared ? new History(cw) : null;
            if (needShared) precheck(apW, hW, shared, mb, who, locks);
            if (report.errors() > 0) return;
            if (o.dryRun()) {
                for (Item it : shared) if (it.f().kind() == DbFile.Kind.OBJECT || it.f().kind() == DbFile.Kind.CHANGE_V || it.f().kind() == DbFile.Kind.SEED) report.info(it.f().path(), "공용 DB_WORK 에 넣을 예정");
                for (Item it : code) report.info(it.f().path(), "개인 " + me.prefix() + " 에 넣을 예정" + (it.deleted() ? "(덧씌움 해제)" : ""));
                report.info(null, "--dry-run: 확인만 하고 적용하지 않았습니다.");
                return;
            }
            if (needShared) {
                Set<Catalog.ObjRef> before = apW.catalog().invalid(work.schemas().targets());
                boolean ok = forward(apW, hW, shared, who, branch, commit, "apply");
                invalidCheck(apW, work, before, locks);
                if (!ok) { report.error(null, "공용 작업 스키마 적용이 실패해 개인 스키마 적용을 하지 않았습니다."); return; }
                grantOverlays(cw, work.schemas());
            }
            for (String mine : me.schemas().targets()) {
                if (!Overlay.userExists(cm, mine)) {
                    report.warn(null, "개인 스키마 " + mine + " 가 없어 코드 오브젝트는 넣지 않았습니다(표 변경은 공용에 넣음). 관리자에게 개인 스키마 요청을 부탁하세요(assetGit 관리 → DB 환경).");
                    return;
                }
            }

            Overlay ov = new Overlay(cm, me.schemas(), workMap);
            Applier apM = new Applier(cm, me.schemas());
            History hM = new History(cm);
            Set<String> keep = new HashSet<>();
            code.forEach(i -> keep.add(apM.targetOf(i.f()) + "." + i.f().name()));
            cleanOverlay(ov, apM, me.schemas(), workMap, keep, false);
            Overlay.Sync s = ov.sync();
            report.info(null, "개인 스키마 동의어 맞춤: 새로 " + s.created() + "개, 지움 " + s.dropped() + "개");

            Set<Catalog.ObjRef> before = apM.catalog().invalid(me.schemas().targets());
            for (Item it : objects(code)) overlayOne(ov, apM, hM, it, mb, who, branch, commit, "apply");
            invalidCheck(apM, me, before, null);
        }
    }

    /**
     * 공용 작업 스키마는 모두가 함께 쓰므로, 개인 push 로는 risk 파일·호환 안 되는 표 변경(V)을 넣지 않는다(SqlLint.holdReasons).
     * 버전 순서가 꼬이지 않게 처음 걸린 V 와 그 뒤의 V 를 모두 미루고, 병합 때 db-deploy-dev 가 순서대로 넣는다.
     * PR 의 db-pr 이 CI 스키마에서 적용·되돌리기를 시험하므로 미룬 V 도 병합 전에 검증된다.
     */
    private List<Item> holdShared(List<Item> shared) {
        String first = null;
        for (Item it : sortedByVersion(shared.stream().filter(i -> i.f().kind() == DbFile.Kind.CHANGE_V && !i.deleted()).toList())) {
            List<String> why = SqlLint.holdReasons(it.f().path(), it.text());
            if (!why.isEmpty()) {
                first = it.f().version();
                report.warn(it.f().path(), "공용 작업 스키마에 넣지 않았습니다: " + String.join(", ", why)
                        + ". 다른 개발자에게 바로 영향을 주므로 PR(db-pr 이 CI 스키마에서 시험) → 승인 → 병합 때 넣습니다. 병합 전에 알려 주세요.");
                break;
            }
        }
        if (first == null) return shared;
        List<Item> out = new ArrayList<>();
        for (Item it : shared) {
            if (it.f().kind() == DbFile.Kind.CHANGE_V && !it.deleted() && it.f().version().compareTo(first) > 0) {
                report.info(it.f().path(), "앞의 V 를 미뤘으므로 순서를 지키려고 이 V 도 병합 때 넣습니다.");
                continue;
            }
            if (it.f().kind() == DbFile.Kind.CHANGE_V && !it.deleted() && it.f().version().equals(first)) continue;
            out.add(it);
        }
        return out;
    }

    /** 코드 오브젝트 하나를 개인 스키마에 넣는다(지운 파일이면 덧씌움을 풀어 공용 것을 쓰게 한다). */
    private void overlayOne(Overlay ov, Applier apM, History hM, Item it, String mb, String who, String branch, String commit, String cmd) throws SQLException {
        String mine = apM.targetOf(it.f());
        String name = it.f().name();
        if (it.deleted()) {
            Set<String> types = ov.realObjects(mine).get(name);
            if (types != null) ov.release(mine, name, types);
            report.info(it.f().path(), "파일을 지웠으므로 개인 덧씌움을 풀었습니다(공용 것을 씁니다).");
            return;
        }
        // 본문만 고쳤으면 명세도 개인 스키마에 있어야 한다
        String specType = switch (it.f().type()) { case "package_body" -> "package"; case "type_body" -> "type"; default -> null; };
        if (specType != null) {
            DbFile spec = DbFile.of(it.f().path().replace("/" + it.f().type() + "/", "/" + specType + "/"));
            if (spec != null && !apM.dbExists(spec)) {
                Path p = o.repo().resolve(spec.path());
                byte[] raw = Files.isRegularFile(p) ? Files.readAllBytesUnchecked(p) : git.show(mb, spec.path());
                if (raw == null) { report.error(it.f().path(), "명세 파일 " + spec.path() + " 이 없어 개인 스키마에 넣을 수 없습니다."); return; }
                ov.prepare(mine, name);
                Item si = Item.of(spec, 'M', raw);
                Applier.Outcome r = apM.applyObject(spec, si.text());
                rec(hM, null, 'R', si, mine, who, branch, commit, cmd, r);
                if (!r.ok()) { report.error(spec.path(), "명세를 개인 스키마에 넣지 못했습니다: " + r.message()); return; }
                report.info(spec.path(), "본문을 덧씌우려고 명세도 개인 스키마에 넣었습니다.");
            }
        }
        ov.prepare(mine, name);
        Applier.Outcome r = apM.applyObject(it.f(), it.text());
        rec(hM, null, 'R', it, mine, who, branch, commit, cmd, r);
        if (!r.ok()) { report.error(it.f().path(), r.message()); return; }
        report.ok(it.f().path(), "개인 스키마 " + mine + " 에 적용 (" + r.elapsedMs() + "ms)");
        List<String> callers = ov.callers(mine, name);
        if (!callers.isEmpty()) {
            report.warn(it.f().path(), "공용 스키마에서 이것을 부르는 " + String.join(", ", callers.subList(0, Math.min(8, callers.size())))
                    + (callers.size() > 8 ? " 외 " + (callers.size() - 8) + "개" : "")
                    + " 를 거쳐 시험하면 공용(바뀌기 전) 것이 불립니다. 함께 시험하려면 db overlay add " + it.f().schema() + "/<종류>/<이름> 으로 덧씌우세요.");
        }
    }

    /** 공용과 원문이 같아진 덧씌움(병합·반영 끝)을 지우고 동의어로 되돌린다. all 이면 keep 밖의 코드 덧씌움을 모두. 지운 수. */
    private int cleanOverlay(Overlay ov, Applier apM, SchemaMap meMap, SchemaMap workMap, Set<String> keep, boolean all) throws SQLException {
        int n = 0;
        for (Map.Entry<String, String> p : ov.pairs().entrySet()) {
            String mine = p.getKey(), common = p.getValue();
            for (Map.Entry<String, Set<String>> e : ov.realObjects(mine).entrySet()) {
                String name = e.getKey();
                if (keep.contains(mine + "." + name)) continue;
                Set<String> types = e.getValue();
                if (!OVERLAY_DB_TYPES.containsAll(types)) {
                    report.warn(null, "개인 스키마에 코드 오브젝트가 아닌 " + mine + "." + name + " " + types + " 이 있습니다. 표는 공용 스키마에 두세요.");
                    continue;
                }
                boolean same = !all && sameAsShared(apM.catalog(), mine, common, name, types, meMap, workMap);
                if (all || same) {
                    ov.release(mine, name, types);
                    report.info(null, mine + "." + name + (same ? " 은 공용과 같아(반영 끝) 덧씌움을 풀었습니다." : " 덧씌움을 풀었습니다."));
                    n++;
                }
            }
        }
        return n;
    }

    static final Set<String> OVERLAY_DB_TYPES = Set.of("PROCEDURE", "FUNCTION", "PACKAGE", "PACKAGE BODY", "VIEW", "TYPE", "TYPE BODY");

    private static boolean sameAsShared(Catalog cat, String mine, String common, String name, Set<String> types, SchemaMap meMap, SchemaMap workMap) throws SQLException {
        for (String t : types) {
            if (!Catalog.SOURCE_TYPES.contains(t)) return false; // 뷰는 원문 대조를 하지 않는다(--all 로만 정리)
            String a = cat.source(mine, t, name);
            String b = cat.source(common, t, name);
            if (a == null || b == null) return false;
            if (!Source.normalize(meMap.reverse(a)).equals(Source.normalize(workMap.reverse(b)))) return false;
        }
        return true;
    }

    /** 공용 작업 스키마의 새 오브젝트 권한을 개인 스키마 계정들에 준다(DB_WORK 계정 = 공용 스키마 소유자일 때). */
    private void grantOverlays(Connection cw, SchemaMap work) {
        for (String common : work.targets()) {
            try {
                int n = Overlay.grantMissing(cw, common, m -> report.warn(null, m));
                if (n > 0) report.info(null, "개인 스키마 계정들에 " + common + " 권한 " + n + "건을 주었습니다.");
            } catch (SQLException e) {
                report.warn(null, "개인 스키마 권한 맞추기 실패(" + common + "): " + e.getMessage());
            }
        }
    }

    private void adviseLocks(List<Item> code, LockClient.Locks locks) {
        String branch = git.branch();
        for (Item it : objects(code)) {
            LockClient.Lock l = locks.byKey().get(it.f().key());
            if (l == null) report.info(it.f().path(), "선점 없이 개인 스키마에 넣습니다(코드는 선점 권고). 같이 고치는 사람이 있으면 병합 때 겹칩니다.");
            else if (!l.holder().equals(locks.me())) report.warn(it.f().path(), l.holder() + " 님도 고치는 중입니다(" + l.branch() + "). 병합 때 겹치지 않게 미리 이야기하세요.");
            else if (!l.branch().equals(branch)) report.warn(it.f().path(), "선점한 브랜치(" + l.branch() + ")와 지금 브랜치(" + branch + ")가 다릅니다.");
        }
    }

    // =============================================================== overlay

    /**
     * db overlay &lt;sync|status|clean|add 키&gt;: 개인 덧씌움 스키마(DB_ME) 관리.
     * sync: 공용 이름마다 동의어 맞추기. status: 덧씌운 것과 공용과 같은지. clean: 공용과 같아진 것 정리(--all 이면 전부).
     * add 스키마/종류/이름: 지금 작업 폴더의 파일을 바꾸지 않았어도 개인 스키마에 넣는다(부르는 쪽까지 함께 시험할 때).
     */
    public void overlay() throws SQLException {
        String[] args = need(o.objectKey(), "sync|status|clean|add").trim().split("\\s+");
        Config.Target me = cfg.target(ME);
        SchemaMap workMap = cfg.schemaMap("DB_WORK");
        try (Connection cm = Jdbc.connect(me, cfg.get("DB_DRIVER_DIR"))) {
            Overlay ov = new Overlay(cm, me.schemas(), workMap);
            Applier apM = new Applier(cm, me.schemas());
            switch (args[0]) {
                case "sync" -> {
                    Overlay.Sync s = ov.sync();
                    report.ok(null, "동의어 새로 " + s.created() + "개, 지움 " + s.dropped() + "개");
                }
                case "status" -> {
                    int n = 0;
                    for (Map.Entry<String, String> p : ov.pairs().entrySet()) {
                        for (Map.Entry<String, Set<String>> e : ov.realObjects(p.getKey()).entrySet()) {
                            n++;
                            boolean same = OVERLAY_DB_TYPES.containsAll(e.getValue())
                                    && sameAsShared(apM.catalog(), p.getKey(), p.getValue(), e.getKey(), e.getValue(), me.schemas(), workMap);
                            report.info(null, p.getKey() + "." + e.getKey() + " " + e.getValue() + (same ? " — 공용과 같음(clean 대상)" : " — 덧씌움 중"));
                        }
                    }
                    if (n == 0) report.ok(null, "덧씌운 오브젝트가 없습니다(모두 공용을 씁니다).");
                }
                case "clean" -> {
                    int n = cleanOverlay(ov, apM, me.schemas(), workMap, Set.of(), o.all());
                    Overlay.Sync s = ov.sync();
                    report.ok(null, "덧씌움 " + n + "개 정리, 동의어 새로 " + s.created() + "개");
                }
                case "add" -> {
                    if (args.length < 2) throw new ToolException("db overlay add 스키마/종류/이름 (예: ICAM/procedure/SP_SETTLE_CALL)");
                    String[] k = args[1].split("/");
                    if (k.length != 3) throw new ToolException("오브젝트는 스키마/종류/이름 입니다.");
                    DbFile f = DbFile.of("db/objects/" + k[0].toUpperCase() + "/" + k[1].toLowerCase() + "/" + k[2].toUpperCase() + ".sql");
                    if (f == null || !Overlay.isCode(f)) throw new ToolException("개인 스키마에 덧씌울 수 있는 종류가 아닙니다: " + k[1]);
                    Path p = o.repo().resolve(f.path());
                    if (!Files.isRegularFile(p)) throw new ToolException("파일이 없습니다: " + f.path());
                    History hM = new History(cm);
                    overlayOne(ov, apM, hM, Item.of(f, 'M', Files.readAllBytesUnchecked(p)), "HEAD", whoAmI(), git.branch(), commitMark(), "overlay-add");
                }
                default -> throw new ToolException("db overlay sync|status|clean [--all]|add <스키마/종류/이름>");
            }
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
        if (!lint(items, base)) return;
        if (items.isEmpty()) { report.info(null, "db/ 변경이 없습니다."); return; }

        if (o.compare() != null && cfg.has(o.compare())) {
            // ③ 개인 덧씌움: 코드 오브젝트는 각자 개인 스키마에서 시험하므로 공용 작업 스키마 대조는 트리거·동의어만
            compareWith(cfg.target(o.compare()), items.stream().filter(i -> !Overlay.isCode(i.f())).toList());
            if (items.stream().anyMatch(i -> Overlay.isCode(i.f()))) report.info(null, "코드 오브젝트는 개인 스키마에서 시험하므로 " + o.compare() + " 원문 대조를 하지 않습니다(CI 스키마 적용으로 확인).");
        }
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
                if (ok) ok = forwardSeeds(ap, h, items, who, null, commit, "verify-seed2", true); // 기준 데이터는 두 번 돌아도 같아야 한다
                if (ok) ok = smoke(ap, items, head); // 스모크 시험(되돌림 전제): 바뀐 오브젝트의 db/tests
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
            if (!ap.catalog().dialect().supports(Dialect.Feature.DRIFT))
                report.warn(null, ap.catalog().dialect().label() + " 에서는 반영 전 원문 대조(저장소 밖 변경 확인)를 아직 하지 않습니다.");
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
            // 이번 범위에 실린 관리 요청 파일의 결과 불명 확인(이 대상 것만) — 운영은 여기서만 처리된다
            for (Item it : items) {
                if (it.f().kind() != DbFile.Kind.ADMIN || it.deleted()) continue;
                for (History.Resolve rv : History.directives(it.text())) if (rv.prefix().equals(t.prefix())) resolveOn(rv, t.prefix(), c, it, git.run("rev-parse", to));
            }
            Set<Catalog.ObjRef> before = ap.catalog().invalid(t.schemas().targets());
            forward(ap, h, items, "pipeline:" + whoAmI(), git.branch(), git.run("rev-parse", to), "deploy");
            invalidCheck(ap, t, before, null);
            if (t.prefix().equals("DB_WORK")) grantOverlays(c, t.schemas()); // 병합분을 공용 작업 스키마에 반영한 뒤 새 표 권한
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
                if (!clear(h, it, it.f().version(), target)) return;
                History.Row last = h.lastChange(it.f().version(), target);
                if (last != null && "A".equals(last.kind())) {
                    if (last.checksum().equals(it.sum())) { report.info(it.f().path(), "이미 실행함"); continue; }
                    report.error(it.f().path(), "이미 실행한 관리 스크립트의 내용이 바뀌었습니다.");
                    return;
                }
                if (o.dryRun()) { report.info(it.f().path(), "실행 예정"); continue; }
                Applier.Outcome r = tracked(h, it.f().version(), 'A', it, target, "pipeline:" + whoAmI(), git.branch(), commit, "admin",
                        () -> ap.applyScript(it.text(), name -> System.getenv(name)));
                if (!r.ok()) { report.error(it.f().path(), r.message()); return; }
                report.ok(it.f().path(), "실행 " + r.message());
                for (History.Resolve rv : History.directives(it.text())) {
                    if (rv.prefix().equals("DB_PROD")) { report.info(it.f().path(), "운영(DB_PROD) 결과 불명 확인은 이 파일이 운영 반영(태그)에 실릴 때 처리합니다."); continue; }
                    resolveOn(rv, t.prefix(), c, it, commit);
                }
                WorkOps.Directive d = WorkOps.directive(it.text());
                if (d != null && !workOp(c, t.prefix(), d, it.text())) { report.error(it.f().path(), "공용 작업 스키마 " + d.op() + " 실패(위 내용 참고)"); return; }
            }
        }
    }

    // =============================================================== 공용 작업 스키마 운영

    /**
     * db schema-diff: 원본(기준 스키마) ↔ 공용 작업 스키마 표·열·코드 비교(읽기만). 관리 계정(DB_ADMIN)으로 공용을,
     * 개발 DB 가 다른 서버면 DB_DEV 접속으로 기준 스키마를 본다.
     */
    public void schemaDiff() throws SQLException {
        Config.Target t = cfg.target(o.target() != null ? o.target() : "DB_ADMIN");
        SchemaMap work = cfg.schemaMap("DB_WORK");
        SchemaMap base = baseMap(work);
        List<Connection> opened = new ArrayList<>();
        try (Connection c = Jdbc.connect(t, cfg.get("DB_DRIVER_DIR"))) {
            WorkOps w = new WorkOps(new Transfer(side("DB_DEV", t.prefix(), c, opened), c, report), report);
            for (String src : work.sources()) w.diff(base.target(src), work.target(src), base, work, false);
        } finally {
            closeAll(opened);
        }
    }

    /**
     * 관리 계정(admin 접속 묶음)과 같은 서버면 그 연결을, 다른 서버면 prefix 접속 묶음으로 따로 연결한다(따로 연 것은 opened 에 담아 부르는 쪽이 닫음).
     * 서버 배치는 assetGit DB 접속 정보의 JDBC 주소로 정해진다(Config.sameServer).
     */
    private Connection side(String prefix, String admin, Connection adminConn, List<Connection> opened) {
        if (cfg.sameServer(admin, prefix)) return adminConn;
        report.info(null, prefix + " 는 관리 계정(" + admin + ")과 다른 서버라 따로 접속합니다.");
        Connection c = Jdbc.connect(cfg.target(prefix), cfg.get("DB_DRIVER_DIR"));
        opened.add(c);
        return c;
    }

    private static void closeAll(List<Connection> cs) {
        for (Connection c : cs) {
            try { c.close(); } catch (SQLException ignored) { }
        }
    }

    // =============================================================== 저장소 밖 변경 대조 (db-drift)

    /**
     * db drift --target DB_DEV|DB_PROD|DB_WORK [--to &lt;커밋&gt;] [--absorb]: 저장소 db/objects 원문 ↔ 스키마 원문(DB 3단계 4A.5).
     * 기준 스키마·운영은 차이가 있으면 실패, 공용 작업 스키마는 병합 전 변경(트리거·동의어)이 있을 수 있어 경고만.
     * --absorb: 다르거나 스키마에만 있는 오브젝트의 DB 원문을 작업 폴더 파일에 쓴다(워크플로가 흡수 PR 을 만든다).
     * 저장소에만 있는 것은 파일을 지우지 않는다(밖에서 지운 것인지 반영이 안 된 것인지 사람이 정한다).
     */
    /**
     * 공용 작업 스키마: 개인 push 로 들어갔는데 dev(ref)에 없는 V 가 --days(기본 14)일 넘게 남아 있으면 알린다.
     * 고치지는 않는다(작업자가 PR 을 마무리하거나 U 로 되돌린다 — 파이프라인 → db-me 로 그 브랜치 실행).
     */
    private void orphanChanges(Connection c, Config.Target t, String ref) throws SQLException {
        int days;
        try { days = o.days() == null ? 14 : Integer.parseInt(o.days()); } catch (NumberFormatException e) { throw new ToolException("--days 는 숫자입니다."); }
        Set<String> versions = new HashSet<>();
        for (String p : git.run("ls-tree", "-r", "-z", "--name-only", ref, "--", "db/changes/").split("\0")) {
            DbFile f = DbFile.of(p);
            if (f != null && f.kind() == DbFile.Kind.CHANGE_V) versions.add(f.version());
        }
        History h = new History(c);
        int n = 0;
        for (String target : t.schemas().targets()) {
            for (Drift.Orphan x : Drift.orphans(h.changes(target), versions, java.time.Instant.now(), days)) {
                n++;
                report.warn(x.file(), target + " 에 " + x.days() + "일 전 들어갔는데 " + ref + " 에 없는 변경입니다(작업자 " + x.by() + ", 브랜치 " + x.branch()
                        + "). PR 을 마무리하거나, 버린 변경이면 U 로 되돌리세요. 그동안 모든 개발자에게 이 변경이 보입니다.");
            }
        }
        report.info(null, "병합되지 않은 채 " + days + "일 넘게 공용에 남은 변경: " + n + "개");
    }

    public void drift() throws SQLException {
        boolean strict = !need(o.target(), "--target").equalsIgnoreCase("DB_WORK");
        if (o.absorb() && !strict) throw new ToolException("공용 작업 스키마는 흡수하지 않습니다(병합 전 변경이 섞여 있음). 기준 스키마·운영만 --absorb.");
        Config.Target t = cfg.target(o.target());
        String ref = o.to() != null ? o.to() : "HEAD";
        Map<String, String> repo = new java.util.TreeMap<>();
        for (String p : git.run("ls-tree", "-r", "-z", "--name-only", ref, "--", "db/objects/").split("\0")) {
            DbFile f = DbFile.of(p);
            if (f == null || f.kind() != DbFile.Kind.OBJECT || !Catalog.SOURCE_TYPES.contains(f.objectType())) continue;
            if (t.schemas().target(f.schema()) == null) continue;
            byte[] raw = git.show(ref, p);
            if (raw != null) repo.put(p, Source.normalize(str(raw)));
        }
        Map<String, String> db;
        try (Connection c = Jdbc.connect(t, cfg.get("DB_DRIVER_DIR"))) {
            db = Drift.dbSources(c, t.schemas());
            if (!strict) orphanChanges(c, t, ref);
        }
        Rep bad = strict ? report::error : report::warn;
        int[] n = new int[Drift.State.values().length];
        int absorbed = 0;
        for (Drift.Entry e : Drift.compare(repo, db)) {
            n[e.state().ordinal()]++;
            switch (e.state()) {
                case SAME -> { }
                case DIFF -> bad.put(e.path(), t.prefix() + " 원문이 저장소(" + ref + ")와 다릅니다(저장소 밖 변경). " + firstDiff(repo.get(e.path()), e.dbText()));
                case MISSING -> bad.put(e.path(), "저장소에는 있는데 " + t.prefix() + " 에 없습니다(밖에서 지웠거나 아직 반영 안 됨).");
                case EXTRA -> bad.put(e.path(), t.prefix() + " 에만 있습니다(출처 없는 오브젝트).");
            }
            if (o.absorb() && (e.state() == Drift.State.DIFF || e.state() == Drift.State.EXTRA)) {
                try {
                    java.nio.file.Path file = o.repo().resolve(e.path());
                    java.nio.file.Files.createDirectories(file.getParent());
                    java.nio.file.Files.writeString(file, Drift.fileText(e.dbText()), java.nio.charset.StandardCharsets.UTF_8);
                    absorbed++;
                } catch (java.io.IOException x) {
                    report.error(e.path(), "흡수 파일을 쓰지 못했습니다: " + x.getMessage());
                }
            }
        }
        report.info(null, String.format("%s ↔ 저장소(%s): 같음 %d, 다름 %d, 저장소에만 %d, 스키마에만 %d (뷰·동의어는 대조 안 함)",
                t.prefix(), ref, n[0], n[1], n[2], n[3]) + (o.absorb() ? ", 흡수 파일 " + absorbed + "개" : ""));
    }

    /**
     * db overlay-report [--target DB_ADMIN] [--days 14]: 개인 스키마마다 덧씌운 코드 오브젝트(주간 알림).
     * 공용과 같아진 것 = 정리 대상(db overlay clean), days 일보다 오래 다른 것 = 잊힌 덧씌움 → 실패로 알린다.
     */
    public void overlayReport() throws SQLException {
        int days;
        try { days = o.days() == null ? 14 : Integer.parseInt(o.days()); } catch (NumberFormatException e) { throw new ToolException("--days 는 숫자입니다."); }
        if (days < 1) throw new ToolException("--days 는 1 이상입니다.");
        Config.Target t = cfg.target(o.target() != null ? o.target() : "DB_ADMIN");
        SchemaMap work = cfg.schemaMap("DB_WORK");
        try (Connection c = Jdbc.connect(t, cfg.get("DB_DRIVER_DIR"))) {
            Catalog cat = new Catalog(c);
            int schemas = 0;
            for (String src : work.sources()) {
                String common = work.target(src);
                for (String mine : Overlay.personalSchemas(c, common)) {
                    schemas++;
                    SchemaMap meMap = SchemaMap.parse(src + "=" + mine);
                    Map<String, Set<String>> types = new java.util.TreeMap<>();
                    Map<String, Long> age = new java.util.HashMap<>();
                    try (java.sql.PreparedStatement ps = c.prepareStatement(
                            "SELECT OBJECT_NAME, OBJECT_TYPE, TRUNC(SYSDATE - LAST_DDL_TIME) FROM ALL_OBJECTS WHERE OWNER = ? AND OBJECT_TYPE <> 'SYNONYM'")) {
                        ps.setString(1, mine);
                        try (java.sql.ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                String name = rs.getString(1), type = rs.getString(2);
                                if (!Overlay.validName(name) || !OVERLAY_DB_TYPES.contains(type)) continue;
                                types.computeIfAbsent(name, k -> new java.util.TreeSet<>()).add(type);
                                age.merge(name, rs.getLong(3), Math::min);
                            }
                        }
                    }
                    int clean = 0, stale = 0;
                    for (Map.Entry<String, Set<String>> e : types.entrySet()) {
                        boolean same = sameAsShared(cat, mine, common, e.getKey(), e.getValue(), meMap, work);
                        long d = age.getOrDefault(e.getKey(), 0L);
                        String what = mine + "." + e.getKey() + " " + e.getValue() + " " + d + "일 전";
                        switch (Overlay.verdict(same, d, days)) {
                            case "CLEAN" -> { clean++; report.info(null, what + ": 공용과 같음 → db overlay clean 으로 정리"); }
                            case "STALE" -> { stale++; report.error(null, what + ": " + days + "일 넘게 덧씌운 채입니다. 병합하거나 db overlay clean --all 로 푸세요."); }
                            default -> report.ok(null, what + ": 시험 중");
                        }
                    }
                    report.info(null, mine + ": 덧씌움 " + types.size() + "개(정리 대상 " + clean + ", 오래됨 " + stale + ")");
                }
            }
            if (schemas == 0) report.info(null, "개인 스키마가 없습니다(공용 스키마를 가리키는 개인 동의어가 없음).");
        }
    }

    /**
     * 병합된 db/admin 요청 파일의 "-- @work-op" 지시를 실행(sync·reload·rebuild·clone).
     * 원본(기준 스키마)은 개발 DB 가 관리 계정과 다른 서버면 DB_DEV 접속으로, 대상 CI 스키마도 다른 서버면 DB_CI 접속으로 다룬다.
     * 공용 작업 스키마는 개인 스키마와 같은 서버여야 하므로(개인이 공용 것을 동의어로 빌려 씀) 언제나 관리 계정 연결이다.
     */
    private boolean workOp(Connection c, String admin, WorkOps.Directive d, String text) throws SQLException {
        boolean ci = (d.op().equals("rebuild") || d.op().equals("clone")) && d.tables().contains("CI");
        if (!ci && !cfg.sameServer(admin, "DB_WORK")) {
            report.warn(null, "DB_WORK 주소가 관리 계정(" + admin + ")과 다릅니다. 공용 작업 스키마는 관리 계정과 같은 서버여야 하므로 관리 계정 연결로 진행합니다(assetGit DB 접속 정보 확인).");
        }
        List<Connection> opened = new ArrayList<>();
        try {
            Transfer x = new Transfer(side("DB_DEV", admin, c, opened), ci ? side("DB_CI", admin, c, opened) : c, report);
            return workOp(x, ci, d, text);
        } finally {
            closeAll(opened);
        }
    }

    private boolean workOp(Transfer x, boolean ci, WorkOps.Directive d, String text) throws SQLException {
        SchemaMap work = cfg.schemaMap(ci ? "DB_CI" : "DB_WORK");
        SchemaMap base = baseMap(work);
        if (d.op().equals("load")) return load(x, work, base, LoadRequest.parse(text));
        if (d.op().equals("clone")) {
            DataRules rules = ci ? DataRules.structureOnly() : dataRules();
            Clone cl = new Clone(x, report);
            boolean ok = true;
            for (String src : work.sources()) {
                String from = base.target(src), to = work.target(src);
                if (from == null || from.equals(to)) throw new ToolException("원본·" + (ci ? "CI" : "공용") + " 스키마 대응이 올바르지 않습니다.");
                ok &= cl.run(from, to, base, work, rules, reloadExcludes());
            }
            return ok;
        }
        WorkOps w = new WorkOps(x, report);
        boolean ok = true;
        for (String src : work.sources()) {
            String from = base.target(src), to = work.target(src);
            if (from == null || from.equals(to)) throw new ToolException("원본·" + (ci ? "CI" : "공용") + " 스키마 대응이 올바르지 않습니다(DB_DEV_SCHEMA_MAP·" + (ci ? "DB_CI" : "DB_WORK") + "_SCHEMA_MAP).");
            if (d.op().equals("reload")) ok &= w.reload(from, to, d.tables(), reloadExcludes());
            else {
                w.diff(from, to, base, work, true);
                ok &= report.errors() == 0;
                // 다시 채우기: 공용은 구조·코드를 맞춘 뒤 데이터까지(제외 목록 적용), CI 는 시험 데이터를 두지 않는다
                if (ok && d.op().equals("rebuild") && !ci) ok &= w.reload(from, to, List.of(), reloadExcludes());
            }
        }
        return ok;
    }

    /**
     * 시험 데이터 적재(개발 DB 기준 스키마 → 공용, 조건에 맞는 행만). 표 이름에 스키마를 적었으면 원문 스키마여야 한다.
     * 한 표 최대 행 수는 DB_LOAD_MAX_ROWS(기본 10000).
     */
    private boolean load(Transfer x, SchemaMap work, SchemaMap base, List<LoadRequest.Item> items) throws SQLException {
        String src = work.primarySource();
        for (LoadRequest.Item it : items) {
            if (it.schema() != null && !it.schema().equals(src)) {
                throw new ToolException(it.table() + ": 스키마 " + it.schema() + " 는 이 저장소의 원문 스키마(" + src + ")가 아닙니다.");
            }
        }
        String from = base.target(src), to = work.target(src);
        if (from == null || to == null || from.equals(to)) throw new ToolException("원본·공용 스키마 대응이 올바르지 않습니다(DB_DEV_SCHEMA_MAP·DB_WORK_SCHEMA_MAP).");
        long max = 10_000;
        String v = cfg.get("DB_LOAD_MAX_ROWS");
        if (v != null && !v.isBlank()) {
            try { max = Long.parseLong(v.strip()); } catch (NumberFormatException e) { throw new ToolException("DB_LOAD_MAX_ROWS 는 숫자여야 합니다: " + v); }
        }
        return new WorkOps(x, report).load(from, to, base, items, max);
    }

    // =============================================================== 운용 → 개발 반출·적재 (결정 R1)

    /**
     * db snapshot-export --target DB_PROD --dir &lt;폴더&gt;: 운용 DB 표 데이터를 가림 규칙(db/config/masking.txt)을 적용해 파일로.
     * 가림 규칙 파일이 없으면 하지 않는다(실수로 가리지 않은 데이터가 나가지 않게). 제외 목록(db/config/reload-exclude.txt)은 뺀다.
     */
    public void snapshotExport() throws SQLException, java.io.IOException {
        Path dir = Path.of(need(o.dir(), "--dir"));
        Path maskFile = o.repo().resolve("db/config/masking.txt");
        if (!Files.isRegularFile(maskFile)) throw new ToolException("가림 규칙 파일 db/config/masking.txt 가 없어 반출하지 않습니다. 가릴 열이 없으면 주석만 있는 파일을 두세요.");
        Masking masking = Masking.parse(str(Files.readAllBytesUnchecked(maskFile)));
        Config.Target t = cfg.target(need(o.target(), "--target"));
        try (Connection c = Jdbc.connect(t, cfg.get("DB_DRIVER_DIR"))) {
            new Snapshot(report).export(c, t.schemas().target(t.schemas().primarySource()), dir, masking, reloadExcludes());
        }
    }

    /**
     * db snapshot-import --target DB_ADMIN --dir &lt;폴더&gt;: 반출 파일 → 적재용 스키마(DB_SNAP_SCHEMA, 기본 &lt;원문&gt;_SNAP)
     * → 기준 스키마(같은 이름 열만, 시퀀스는 운용 값 이상으로) → 공용 작업 스키마 동기화 → 공용 재적재. 한 단계라도 실패하면 거기서 멈춘다.
     */
    public void snapshotImport() throws SQLException, java.io.IOException {
        Path dir = Path.of(need(o.dir(), "--dir"));
        Config.Target t = cfg.target(o.target() != null ? o.target() : "DB_ADMIN");
        SchemaMap work = cfg.schemaMap("DB_WORK");
        SchemaMap base = baseMap(work);
        String src = work.primarySource();
        String snap = cfg.get("DB_SNAP_SCHEMA") != null ? cfg.get("DB_SNAP_SCHEMA").toUpperCase() : src + "_SNAP";
        String baseSchema = base.target(src), workSchema = work.target(src);
        if (snap.equals(baseSchema) || snap.equals(workSchema)) throw new ToolException("적재용 스키마는 기준·공용 스키마와 달라야 합니다: " + snap);
        Set<String> exclude = reloadExcludes();
        if (!cfg.sameServer(t.prefix(), "DB_DEV")) {
            throw new ToolException("개발 DB 가 작업 서버(" + t.prefix() + ")와 다른 구성에서는 운용 데이터 적재를 아직 지원하지 않습니다(준비 중).");
        }
        try (Connection c = Jdbc.connect(t, cfg.get("DB_DRIVER_DIR"))) {
            WorkOps w = new WorkOps(c, report);
            report.info(null, "1/4 반출 파일 → 적재용 " + snap);
            List<String> loaded = new Snapshot(report).load(c, snap, dir);
            report.info(null, "2/4 적재용 " + snap + " → 기준 " + baseSchema + " (같은 이름 열만)");
            if (!w.reload(snap, baseSchema, loaded, Set.of(), Snapshot.sequences(dir))) { report.error(null, "기준 스키마 재적재가 실패해 멈춥니다."); return; }
            report.info(null, "3/4 기준 → 공용 " + workSchema + " 구조 동기화");
            w.diff(baseSchema, workSchema, base, work, true);
            if (report.errors() > 0) { report.error(null, "공용 작업 스키마 동기화가 실패해 멈춥니다."); return; }
            report.info(null, "4/4 기준 → 공용 데이터 재적재");
            w.reload(baseSchema, workSchema, List.of(), exclude);
        }
    }

    /** 처음 복제 데이터 규칙. 없으면 하지 않는다(큰 DB 를 통째로 복사하지 않게). */
    private DataRules dataRules() {
        Path p = o.repo().resolve("db/config/data-rules.txt");
        if (!Files.isRegularFile(p)) throw new ToolException("데이터 규칙 파일 db/config/data-rules.txt 가 없어 처음 복제를 하지 않습니다. 모두 구조만이면 \"* NONE\" 한 줄을 두세요.");
        return DataRules.parse(str(Files.readAllBytesUnchecked(p)));
    }

    private Set<String> reloadExcludes() {
        Path p = o.repo().resolve("db/config/reload-exclude.txt");
        return Files.isRegularFile(p) ? Masking.excludes(str(Files.readAllBytesUnchecked(p))) : Set.of();
    }

    /** 원본(기준 스키마) 대응: DB_DEV_SCHEMA_MAP, 없으면 원문 이름 그대로(ICAM=ICAM). */
    private SchemaMap baseMap(SchemaMap work) {
        if (cfg.get("DB_DEV_SCHEMA_MAP") != null) return cfg.schemaMap("DB_DEV");
        return SchemaMap.parse(String.join(",", work.sources().stream().map(x -> x + "=" + x).toList()));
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

    /**
     * 위험 구문·계약 변경 검사(SqlLint). 기준 원문(baseRef)과 비교해 새로 늘어난 것만 본다. 통과하면 true(--force 면 경고로).
     */
    private boolean lint(List<Item> items, String baseRef) {
        long before = report.errors();
        for (Item it : items) {
            if (it.deleted() || it.raw() == null) continue;
            DbFile f = it.f();
            List<SqlLint.Finding> fs = new ArrayList<>();
            switch (f.kind()) {
                case CHANGE_V -> fs.addAll(SqlLint.change(f.path(), it.text()));
                case CHANGE_U -> fs.addAll(SqlLint.undo(it.text()));
                case TEST -> fs.addAll(SqlLint.test(it.text()));
                case SEED -> fs.addAll(SqlLint.seed(it.text()));
                case OBJECT -> {
                    byte[] prev = it.added() ? null : git.show(baseRef, f.path());
                    String was = prev == null ? null : str(prev);
                    fs.addAll(SqlLint.object(f.type(), it.text(), was));
                    SqlLint.Finding c = SqlLint.contract(f.type(), it.text(), was);
                    if (c != null) fs.add(c);
                }
                default -> { }
            }
            for (SqlLint.Finding x : fs) {
                if (x.level() == SqlLint.Level.ERROR && !o.force()) report.error(f.path(), "[" + x.rule() + "] " + x.message());
                else report.warn(f.path(), "[" + x.rule() + "] " + x.message());
            }
        }
        return report.errors() == before;
    }

    /**
     * 스모크 시험: 이번에 바뀐 시험 파일 + 바뀐 오브젝트의 시험 파일(db/tests/스키마/이름.sql)을 실행한다.
     * ref 가 null 이면 작업 폴더 파일, 아니면 그 커밋의 파일. 실패가 없으면 true.
     */
    private boolean smoke(Applier ap, List<Item> items, String ref) {
        Map<String, String> tests = new java.util.TreeMap<>();
        int objects = 0;
        for (Item it : items) {
            if (it.deleted()) continue;
            if (it.f().kind() == DbFile.Kind.TEST) tests.put(it.f().path(), it.text());
            else if (it.f().kind() == DbFile.Kind.OBJECT) {
                objects++;
                String p = it.f().testPath();
                if (tests.containsKey(p)) continue;
                byte[] b = ref == null
                        ? (java.nio.file.Files.exists(o.repo().resolve(p)) ? Files.readAllBytesUnchecked(o.repo().resolve(p)) : null)
                        : git.show(ref, p);
                if (b != null) tests.put(p, str(b));
            }
        }
        if (tests.isEmpty()) {
            if (objects > 0) report.info(null, "바뀐 오브젝트에 스모크 시험(db/tests/<스키마>/<이름>.sql)이 없습니다.");
            return true;
        }
        boolean ok = true;
        for (Map.Entry<String, String> e : tests.entrySet()) {
            Applier.Outcome r = ap.runTest(e.getValue());
            if (r.ok()) report.ok(e.getKey(), "스모크 시험 통과(" + r.message() + ", 되돌림)");
            else { report.error(e.getKey(), "스모크 시험 실패: " + r.message()); ok = false; }
        }
        return ok;
    }

    /**
     * db test [--base origin/dev] [--target DB_ME|DB_WORK]: 내 변경의 스모크 시험을 개인(없으면 공용) 스키마에서 실행하고 되돌린다.
     * 먼저 db apply 로 넣어 둔 상태에서 쓴다. 시험하는 SP 가 안에서 COMMIT 하면 되돌릴 수 없다(그래서 lint 가 막는다).
     */
    public void test() throws SQLException {
        String base = o.base() != null ? o.base() : "origin/dev";
        List<Item> items = itemsWorking(git.mergeBase(base, "HEAD"));
        if (!lint(items.stream().filter(i -> i.f().kind() == DbFile.Kind.TEST).toList(), base)) return;
        String prefix = o.target() != null ? o.target() : (cfg.has(ME) ? ME : "DB_WORK");
        Config.Target t = cfg.target(prefix);
        try (Connection c = Jdbc.connect(t, cfg.get("DB_DRIVER_DIR"))) {
            if (smoke(new Applier(c, t.schemas()), items, null) && report.errors() == 0) report.info(null, prefix + " 에서 시험하고 모두 되돌렸습니다.");
        }
    }

    /** 파일 규칙(서버 DbPrAnalyzer 와 같은 기준). 통과하면 true. */
    private boolean rules(List<Item> items, boolean pipeline) {
        Set<String> addedU = new HashSet<>();
        items.stream().filter(i -> i.f().kind() == DbFile.Kind.CHANGE_U && i.added()).forEach(i -> addedU.add(i.f().version()));
        for (Item it : items) {
            DbFile f = it.f();
            switch (f.kind()) {
                case OTHER -> report.error(f.path(), "정해진 형식이 아닙니다(objects/<스키마>/<종류>/<이름>.sql, changes/V|U<14자리>__설명.sql, admin/A<14자리>__설명.sql, seed/R__설명.sql, tests/<스키마>/<이름>.sql).");
                case CHANGE_V, CHANGE_U -> {
                    if (!it.added()) report.error(f.path(), "이미 올라간 변경 스크립트는 고치거나 지우지 않습니다. 새 V 스크립트로 올리세요.");
                    else if (f.kind() == DbFile.Kind.CHANGE_V && !addedU.contains(f.version())) report.error(f.path(), "되돌리기 짝 U" + f.version() + "__….sql 이 없습니다.");
                }
                case ADMIN -> { if (!pipeline) report.info(f.path(), "관리 작업은 병합 뒤 db-admin 워크플로가 실행합니다(여기서는 건너뜀)."); }
                case SEED -> { if (it.deleted()) report.warn(f.path(), "기준 데이터 파일을 지워도 DB 의 행은 남습니다. 지울 행은 V/U 로 지우세요."); }
                case TEST -> { }
                case OBJECT -> { if (it.deleted()) report.warn(f.path(), "오브젝트 파일을 지웠습니다. DB 에서 없애는 V 스크립트가 따로 있어야 합니다."); }
            }
        }
        return report.errors() == 0 || o.force();
    }

    private static final java.util.regex.Pattern TABLE_DDL = java.util.regex.Pattern.compile(
            "(?i)\\b(?:(?:ALTER|CREATE(?:\\s+GLOBAL\\s+TEMPORARY)?|DROP|TRUNCATE)\\s+TABLE|COMMENT\\s+ON\\s+TABLE|INDEX\\s+[\\w$#\".]+\\s+ON)"
                    + "\\s+(?:\"?([A-Za-z][\\w$#]*)\"?\\s*\\.\\s*)?\"?([A-Za-z][\\w$#]*)\"?");
    private static final java.util.regex.Pattern COLUMN_COMMENT = java.util.regex.Pattern.compile(
            "(?i)\\bCOMMENT\\s+ON\\s+COLUMN\\s+(?:\"?([A-Za-z][\\w$#]*)\"?\\s*\\.\\s*)?\"?([A-Za-z][\\w$#]*)\"?\\s*\\.\\s*\"?[A-Za-z][\\w$#]*\"?");

    /**
     * V 스크립트가 바꾸는 표의 선점 키(스키마/table/이름): ALTER·CREATE·DROP·TRUNCATE TABLE, CREATE INDEX … ON, COMMENT ON TABLE·COLUMN.
     * 주석·문자열 안은 보지 않는다. 스키마를 적지 않았으면 dflt.
     */
    static Set<String> tablesOf(String sql, String dflt) {
        StringBuilder body = new StringBuilder();
        for (String st : SqlScript.split(sql)) {
            body.append(st.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("--[^\n]*", " ").replaceAll("'(?:[^']|'')*'", "''")).append('\n');
        }
        Set<String> out = new java.util.TreeSet<>();
        for (java.util.regex.Pattern p : List.of(TABLE_DDL, COLUMN_COMMENT)) {
            java.util.regex.Matcher m = p.matcher(body);
            while (m.find()) out.add((m.group(1) == null ? dflt : m.group(1).toUpperCase()) + "/table/" + m.group(2).toUpperCase());
        }
        return out;
    }

    private String defaultSchema() {
        try { return cfg.schemaMap("DB_WORK").primarySource(); }
        catch (IllegalArgumentException e) { throw new ToolException("DB_WORK_SCHEMA_MAP 이 필요합니다(예: ICAM=ICAM_WORK)."); }
    }

    private void checkLocks(List<Item> items, LockClient.Locks locks) {
        String branch = git.branch();
        // 표 변경(V)은 선점 필수(③ 규칙): 스크립트가 바꾸는 표마다 선점이 있어야 한다
        for (Item it : changesV(items)) {
            for (String key : tablesOf(it.text(), defaultSchema())) {
                LockClient.Lock l = locks.byKey().get(key);
                if (l == null) report.error(it.f().path(), "표 변경은 선점이 필요합니다. assetGit → DB 형상 → 작업 선점에서 " + key + " 를 선점하세요.");
                else if (!l.holder().equals(locks.me())) report.error(it.f().path(), key + " 는 " + l.holder() + " 님이 선점 중입니다(" + l.branch() + ").");
            }
        }
        for (Item it : objects(items)) {
            LockClient.Lock l = locks.byKey().get(it.f().key());
            if (l == null) report.error(it.f().path(), "선점하지 않았습니다. assetGit → DB 형상 → 작업 선점에서 " + it.f().key() + " 를 선점하세요.");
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
        // 기준 데이터: 표 변경·오브젝트 다음(새 열을 채우는 경우가 많다)
        if (ok) ok = forwardSeeds(ap, h, items, who, branch, commit, cmd, false);
        return ok;
    }

    /**
     * 기준 데이터(db/seed/R__*.sql, 경로 순). 마지막 성공 실행과 내용이 같으면 건너뛴다. again 이면 무조건 한 번 더(멱등 확인용).
     */
    private boolean forwardSeeds(Applier ap, History h, List<Item> items, String who, String branch, String commit, String cmd, boolean again) {
        String target = ap.primaryTarget();
        List<Item> seeds = items.stream().filter(i -> i.f().kind() == DbFile.Kind.SEED && !i.deleted())
                .sorted(Comparator.comparing(i -> i.f().path())).toList();
        for (Item it : seeds) {
            try {
                History.Row last = again ? null : h.lastSeed(it.f().path(), target);
                if (last != null && last.checksum().equals(it.sum())) { report.info(it.f().path(), "이미 실행함(내용 같음)"); continue; }
            } catch (SQLException e) {
                report.error(it.f().path(), e.getMessage());
                return false;
            }
            Applier.Outcome r = ap.applyScript(it.text(), null);
            rec(h, null, 'S', it, target, who, branch, commit, cmd, r);
            if (!r.ok()) {
                report.error(it.f().path(), (again ? "두 번째 실행 실패(멱등하지 않음 — MERGE 로 쓰세요): " : "") + r.message());
                return false;
            }
            report.ok(it.f().path(), (again ? "두 번째 실행도 통과(멱등) " : "기준 데이터 실행 ") + r.message());
        }
        return true;
    }

    private boolean forwardChanges(Applier ap, History h, List<Item> vs, String who, String branch, String commit, String cmd) {
        String target = ap.primaryTarget();
        for (Item it : vs) {
            try {
                if (!clear(h, it, it.f().version(), target)) return false;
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
            Applier.Outcome r = tracked(h, it.f().version(), 'V', it, target, who, branch, commit, cmd, () -> ap.applyScript(it.text(), null));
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
            try {
                if (!clear(h, u, v.f().version(), target)) return false;
            } catch (SQLException e) {
                report.error(up, e.getMessage());
                return false;
            }
            Applier.Outcome r = tracked(h, v.f().version(), 'U', u, target, who, null, commit, cmd, () -> ap.applyScript(u.text(), null));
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
            Dialect.of(c).require(Dialect.Feature.DRIFT);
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

    /** 결과 불명 확인 지시 하나를 처리. 지금 연결(current)과 다른 접속 묶음이면 따로 붙는다(이력은 그 계정 스키마에 있다). */
    private void resolveOn(History.Resolve rv, String current, Connection c, Item it, String commit) {
        Connection other = null;
        try {
            Config.Target tt = cfg.target(rv.prefix());
            Connection use = rv.prefix().equals(current) ? c : (other = Jdbc.connect(tt, cfg.get("DB_DRIVER_DIR")));
            String target = tt.schemas().target(tt.schemas().primarySource());
            boolean done = new History(use).resolve(rv.version(), target, rv.ok(), "pipeline:" + whoAmI(), git.branch(), commit, it.f().path());
            if (done) report.ok(it.f().path(), rv.prefix() + " " + rv.version() + " 결과 불명을 '" + (rv.ok() ? "적용됨" : "적용 안 됨 — 다음 실행에서 다시 적용") + "'으로 정했습니다.");
            else report.info(it.f().path(), rv.prefix() + " " + rv.version() + " 은 결과 불명 상태가 아니라 건너뜁니다.");
        } catch (SQLException | ToolException e) {
            report.error(it.f().path(), rv.prefix() + " 결과 불명 확인 처리 실패: " + e.getMessage());
        } finally {
            if (other != null) try { other.close(); } catch (SQLException ignored) { }
        }
    }

    /** 이 변경 번호가 결과 불명(지난 실행의 끝 기록이 없음)이면 멈춘다. 다시 실행해도 되면 true. */
    private boolean clear(History h, Item it, String version, String target) throws SQLException {
        History.Last u = h.unknown(version, target);
        if (u == null) return true;
        report.error(it.f().path(), target + " 에서 " + u.kind() + " " + version + " 의 지난 실행 결과를 알 수 없습니다(접속 끊김 등으로 끝 기록이 없음, 또는 다른 실행이 아직 도는 중)."
                + " 대상 DB 를 확인해 assetGit 관리 → DB 환경 → '실행 결과 확인 처리'(@history-resolve)로 적용됨·안 됨을 정하기 전에는 다시 실행하지 않습니다.");
        return false;
    }

    /**
     * 다시 실행하면 안 되는 스크립트(V·U·A): 시작 기록(RUN) → 실행 → 끝 기록. 시작 기록을 못 남기면 실행하지 않는다.
     * 끝 기록을 못 남기면 RUN 이 남아 다음 실행이 멈춘다(결과 불명).
     */
    private Applier.Outcome tracked(History h, String version, char kind, Item it, String target, String who, String branch, String commit, String cmd,
                                    java.util.function.Supplier<Applier.Outcome> run) {
        try {
            h.start(version, kind, it.f().path(), it.sum(), target, who, branch, commit, cmd);
        } catch (SQLException e) {
            return new Applier.Outcome(false, "실행 기록을 남길 수 없어 실행하지 않았습니다: " + e.getMessage(), 0);
        }
        Applier.Outcome r = run.get();
        try {
            if (h.finish(version, kind, it.f().path(), target, r.ok(), r.elapsedMs(), r.message()) == 0) {
                report.warn(it.f().path(), "실행 중 기록이 없어 끝 기록을 따로 남깁니다.");
                h.record(version, kind, it.f().path(), it.sum(), target, who, branch, commit, cmd, r.ok(), r.elapsedMs(), r.message());
            }
        } catch (SQLException e) {
            report.error(it.f().path(), "실행은 " + (r.ok() ? "성공" : "실패") + "했지만 끝 기록을 남기지 못해 결과 불명으로 남습니다: " + e.getMessage());
            return new Applier.Outcome(false, "끝 기록 실패(결과 불명) — 실행 " + (r.ok() ? "성공" : "실패") + ": " + r.message(), r.elapsedMs());
        }
        return r;
    }

    private void rec(History h, String version, char kind, Item it, String target, String who, String branch, String commit, String cmd, Applier.Outcome r) {
        try {
            h.record(version, kind, it.f().path(), it.sum(), target, who, branch, commit, cmd, r.ok(), r.elapsedMs(), r.message());
        } catch (SQLException e) {
            report.warn(it.f().path(), "이력 기록 실패: " + e.getMessage());
        }
    }

    private LockClient.Locks locks() {
        String url = cfg.get("ASSETGIT_URL");
        String token = cfg.get("ASSETGIT_TOKEN");
        String system = cfg.get("ASSETGIT_SYSTEM");
        if (url == null || token == null || system == null) {
            report.warn(null, "ASSETGIT_URL·ASSETGIT_TOKEN·ASSETGIT_SYSTEM 이 없어 선점 확인을 건너뜁니다.");
            return null;
        }
        LockClient.Locks l = LockClient.fetch(url, system, token);
        // 서버 실행기: 토큰은 서비스 계정이고 실제 작업자는 push 한 사람(DB_ME_ID)이다
        String actor = cfg.get("DB_ME_ID");
        if (actor != null) l = new LockClient.Locks(actor, l.byKey());
        meFromPortal = l.me();
        return l;
    }

    private String meFromPortal;

    private String whoAmI() {
        if (meFromPortal != null) return meFromPortal;
        String actor = cfg.get("DB_ME_ID");
        return actor != null ? actor : git.userName();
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
