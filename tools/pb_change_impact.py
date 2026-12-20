r"""PB 원본 변경분 → 웹 전환 영향 분석. DB에 접속하지 않는다. 원본(ICAM2021/)과 반입 폴더는 읽기만 한다.

하위 명령
  sync    반입 폴더(pb-drop/ICAM2021_<YYYYMMDD>/ — C:\ICAM2021 을 img·kernel 째로 복사한 것)의 kernel/*.pbl 을 임시 폴더로 추출한 뒤 src-export/<PBL>/ 를 그 내용으로 맞추고(없어진 소스 삭제)
          analysis/inventory/objects.csv·references.csv 를 다시 만든다.
            python -I tools/pb_change_impact.py sync                              # pb-drop/ICAM2021_* 중 가장 최근 날짜
            python -I tools/pb_change_impact.py sync pb-drop/ICAM2021_20261220
            python -I tools/pb_change_impact.py sync --dry-run                    # 바뀔 파일 수만 출력
          증분: src-export/_pbl_manifest.csv(PBL 해시, 오브젝트 수정 시각·해시)와 비교해 ① 바뀐 PBL ② 수정 시각이 바뀐
          오브젝트 ③ 내용이 바뀐 것만 쓴다. --full 은 전체 비교.
  manifest  기준 목록을 만든다(추출 없음, PBL 은 읽기만).  python -I tools/pb_change_impact.py manifest ICAM2021/kernel
  report  git 의 src-export 변경분(기준 커밋 ↔ 작업 트리 또는 대상 커밋)을 읽어 영향 표를 만든다.
            python -I tools/pb_change_impact.py report                       # HEAD ↔ 작업 트리(sync 직후)
            python -I tools/pb_change_impact.py report --base <커밋> --head <커밋>
          출력: analysis/change/<라벨>.md, analysis/change/<라벨>.csv (라벨 기본 = 오늘날짜_기준커밋)

판정(반영 방식)
  DW-SQL     .srd 의 retrieve·table·column·update 정의 변경 → Mapper SQL·DTO 재대조(대부분 기계 반영)
  DW-표시    .srd 의 그 밖 속성만 변경(위치·서식·문구) → 화면 표시 확인
  로직       .srw/.sru/.srf/.srm 의 event·function 본문 변경 → 해당 화면 재전환(변경분만)
  배치·문구  위 파일의 컨트롤 속성만 변경 → UI 확인
  추가/삭제  오브젝트가 새로 생기거나 없어짐 → 전환 범위 판단 필요
영향 화면 = 바뀐 오브젝트를 (상속·dataobject·dddw·create·call 참조로) 쓰는 윈도우. 윈도우를 만나면 더 올라가지 않는다
(윈도우가 다른 윈도우를 open 하는 것은 그 윈도우의 변경으로 보지 않음). 한 오브젝트가 COMMON_LIMIT 개를 넘는 윈도우에 닿으면 "공통"으로 표시한다.
웹 파일 = web/backend/src, web/frontend/src 에서 그 윈도우 이름이나 바뀐 오브젝트 이름이 나오는 파일.
근거 줄 = analysis/, web/ 에서 "<바뀐 파일>:<줄>" 형태로 인용한 곳(줄 번호가 밀렸을 수 있어 갱신 대상).
"""
import argparse
import csv
import datetime as dt
import re
import shutil
import subprocess
import sys
import tempfile
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = "src-export"
INV = ROOT / "analysis" / "inventory"
SRC_EXT = {".sra", ".srw", ".srd", ".sru", ".srf", ".srs", ".srm", ".srj", ".srq", ".srp", ".srx"}
WEB_DIRS = ["web/backend/src", "web/frontend/src"]
CITE_DIRS = ["analysis", "web/backend/src", "web/frontend/src"]
TEXT_EXT = {".java", ".xml", ".ts", ".tsx", ".js", ".jsx", ".sql", ".md", ".yml", ".yaml", ".properties", ".json", ".csv", ".jrxml"}
COMMON_LIMIT = 30
LIST_LIMIT = 15
DW_SQL_RE = re.compile(r'(retrieve\s*=|PBSELECT|^\s*table\s*\(|column\s*=\s*\(\s*type\s*=|update\s*=|updatewhere\s*=|procedure\s*=|arguments\s*=)', re.I)
BLOCK_START = re.compile(r'^\s*(event\s+\w|on\s+\w|(public|private|protected|global)?\s*(function|subroutine)\s+\w)', re.I)
BLOCK_END = re.compile(r'^\s*(end\s+event|end\s+on|end\s+function|end\s+subroutine)\b', re.I)
TOKEN = re.compile(r'[A-Za-z_][A-Za-z0-9_]*')


def git(*args, check=True) -> str:
    r = subprocess.run(["git", "-C", str(ROOT), "-c", "core.quotepath=off", *args], capture_output=True)
    if check and r.returncode != 0:
        sys.exit(f"git {' '.join(args)} 실패: {r.stderr.decode('utf-8', 'replace')}")
    return r.stdout.decode("utf-8", "replace")


# ------------------------------------------------------------------ sync

DROP_RE = re.compile(r'^ICAM2021_(\d{8})$')


def latest_drop() -> Path:
    base = ROOT / "pb-drop"
    cands = sorted(d for d in base.iterdir() if d.is_dir() and DROP_RE.match(d.name)) if base.is_dir() else []
    if not cands:
        sys.exit("pb-drop/ICAM2021_<YYYYMMDD>/ 폴더가 없습니다 - C:\\ICAM2021 을 img·kernel 째로 복사해 주십시오.")
    return cands[-1]


MANIFEST = ROOT / SRC / "_pbl_manifest.csv"
MANIFEST_COLS = ["kind", "pbl", "name", "ts", "size", "sha256"]


def _pbl_mod():
    sys.path.insert(0, str(ROOT / "tools"))
    import pbl_extract  # 같은 tools 폴더의 추출기(PBL 구조 해석)
    return pbl_extract


def _norm(t: str) -> bytes:
    """비교용: 줄바꿈 차이(CRLF/LF, git autocrlf)는 무시한다."""
    return t.replace("\r\n", "\n").encode("utf-8")


def _same_file(path: Path, text: str) -> bool:
    return path.exists() and _norm(path.read_bytes().decode("utf-8", "replace")) == _norm(text)


def _sha(b: bytes) -> str:
    import hashlib
    return hashlib.sha256(b).hexdigest()


def load_manifest() -> dict:
    """{pbl: {"_pbl": (size, sha), name: (ts, sha)}}"""
    m = defaultdict(dict)
    if MANIFEST.exists():
        with open(MANIFEST, encoding="utf-8", newline="") as f:
            for r in csv.DictReader(f):
                if r["kind"] == "PBL":
                    m[r["pbl"]]["_pbl"] = (r["size"], r["sha256"])
                else:
                    m[r["pbl"]][r["name"]] = (r["ts"], r["sha256"])
    return m


def save_manifest(m: dict):
    with open(MANIFEST, "w", encoding="utf-8", newline="") as f:
        w = csv.writer(f)
        w.writerow(MANIFEST_COLS)
        for pbl in sorted(m):
            size, sha = m[pbl].get("_pbl", ("", ""))
            w.writerow(["PBL", pbl, "", "", size, sha])
            for name in sorted(k for k in m[pbl] if k != "_pbl"):
                ts, esha = m[pbl][name]
                w.writerow(["ENT", pbl, name, ts, "", esha])


def read_entries(pe, path: Path):
    """PBL 의 소스 엔트리 → {이름: (ts, 내보내기 텍스트 또는 None, 상태)}. pbl_extract.process 와 같은 변환."""
    pbl = pe.Pbl(path)
    out = {}
    for e in pbl.entries():
        if Path(e["name"]).suffix.lower() not in SRC_EXT:
            continue
        status, text = "ok", None
        try:
            raw = pbl.read(e["offset"], e["size"])
            try:
                text = raw.decode("utf-16le")
            except UnicodeDecodeError as ex:
                text, status = raw.decode("utf-16le", "replace"), f"lossy:pos{ex.start}"
            text = pe.export_text(e["name"], text.rstrip("\x00"), "")
        except ValueError as ex:
            status = f"error:{ex}"
        out[e["name"]] = (str(e["ts"]), text, status)
    return out


def build_manifest(folder: Path) -> int:
    """현재 src-export 가 어떤 PBL 에서 나왔는지 기준 목록을 만든다(추출·쓰기 없음, PBL 은 읽기만)."""
    folder = folder if folder.is_absolute() else ROOT / folder
    kernel = folder / "kernel" if (folder / "kernel").is_dir() else folder
    pe = _pbl_mod()
    m = defaultdict(dict)
    diff = 0
    for p in sorted(kernel.glob("*.pbl")):
        data = p.read_bytes()
        m[p.stem]["_pbl"] = (str(len(data)), _sha(data))
        for name, (ts, text, st) in read_entries(pe, p).items():
            m[p.stem][name] = (ts, _sha(_norm(text)) if text is not None else "")
            cur = ROOT / SRC / p.stem / name
            if text is None or not _same_file(cur, text):
                diff += 1
    save_manifest(m)
    print(f"기준 목록 작성: PBL {len(m)}개 → {MANIFEST.relative_to(ROOT)}")
    if diff:
        print(f"주의: src-export 와 내용이 다른 오브젝트 {diff}개 - 이 PBL 이 src-export 의 원천이 맞는지 확인")
    return 0


def compare_pbls(pe, pbls, man, full, dry_run):
    """①②③ 증분 비교·반영. 반환: (scanned, cand, add, upd, rm, problems)"""
    scanned = cand = add = upd = rm = same = 0
    problems = []
    for p in pbls:
        data = p.read_bytes()
        psha = _sha(data)
        old = man.get(p.stem, {})
        if not full and old.get("_pbl", ("", ""))[1] == psha:
            continue                                  # ① PBL 그대로
        scanned += 1
        ents = read_entries(pe, p)
        d_dir = ROOT / SRC / p.stem
        newman = {"_pbl": (str(len(data)), psha)}
        for name, (ts, text, st) in ents.items():
            if st != "ok":
                problems.append(f"{p.stem}/{name}: {st}")
            esha = _sha(_norm(text)) if text is not None else ""
            newman[name] = (ts, esha)
            prev = old.get(name)
            if not full and prev and prev[0] == ts:
                same += 1                              # ② 수정 시각 그대로
                continue
            cand += 1
            if text is None:
                continue
            cur = d_dir / name
            if _same_file(cur, text):
                same += 1                              # ③ 시각만 바뀌고 내용 같음
                continue
            add, upd = (add + 1, upd) if not cur.exists() else (add, upd + 1)
            if not dry_run:
                d_dir.mkdir(parents=True, exist_ok=True)
                cur.write_text(text, encoding="utf-8", newline="")
        gone = set(k for k in old if k != "_pbl") - set(ents)
        if full and d_dir.is_dir():
            gone |= {f.name for f in d_dir.iterdir() if f.suffix.lower() in SRC_EXT} - set(ents)
        for name in gone:
            if (d_dir / name).exists():
                rm += 1
                if not dry_run:
                    (d_dir / name).unlink()
        man[p.stem] = newman
    return scanned, cand, add, upd, rm, problems


def sync(drop, dry_run: bool, full: bool = False) -> int:
    """증분 동기화. ① PBL 해시가 기준 목록과 같으면 건너뜀 ② 바뀐 PBL 안에서 엔트리 수정 시각(ts)이
    기준과 다르거나 새로 생긴 것만 후보 ③ 후보 중 내용 해시가 다른 것만 src-export 에 씀. 기준에 있는데 PBL 에 없으면 삭제."""
    drop = latest_drop() if drop is None else (drop if drop.is_absolute() else (ROOT / drop))
    if not DROP_RE.match(drop.name):
        print(f"참고: 반입 폴더 이름이 ICAM2021_<YYYYMMDD> 형식이 아닙니다: {drop.name}")
    print(f"반입 폴더: {drop}")
    kernel = drop / "kernel" if (drop / "kernel").is_dir() else drop
    pbls = sorted(kernel.glob("*.pbl"))
    if not pbls:
        sys.exit(f"PBL 이 없습니다: {kernel}")
    try:
        kernel.resolve().relative_to((ROOT / "ICAM2021").resolve())
        sys.exit("반입 폴더로 ICAM2021/ 를 쓰지 마십시오(원본 보관용). pb-drop/ICAM2021_<YYYYMMDD>/ 에 복사해 주십시오.")
    except ValueError:
        pass
    pe = _pbl_mod()
    man = load_manifest()
    if not man and not full:
        print("기준 목록이 없어 전체 비교로 진행합니다(다음부터 증분). 기준 목록만 만들려면: manifest <폴더>")
        full = True
    scanned, cand, add, upd, rm, problems = compare_pbls(pe, pbls, man, full, dry_run)
    if not dry_run:
        save_manifest(man)
    known = {d.name for d in (ROOT / SRC).iterdir() if d.is_dir() and not d.name.startswith("_")}
    missing = sorted(known - {p.stem for p in pbls})
    print(f"PBL {len(pbls)}개 중 바뀐 PBL {scanned}개 · 수정 시각이 바뀐 오브젝트 {cand}개 · "
          f"실제 반영: 추가 {add} · 변경 {upd} · 삭제 {rm}" + (" (dry-run, 쓰지 않음)" if dry_run else ""))
    for x in problems[:20]:
        print(f"경고: 추출 문제 {x}")
    if missing:
        print(f"참고: 반입 폴더에 없는 PBL {len(missing)}개는 그대로 둠 - {', '.join(missing[:20])}{' …' if len(missing) > 20 else ''}")
    pbts = sorted(kernel.glob("*.pbt"))
    if pbts:
        cur = ROOT / "ICAM2021" / "kernel" / pbts[0].name
        if cur.exists() and cur.read_bytes() != pbts[0].read_bytes():
            print(f"주의: {pbts[0].name} 이 현재 원본과 다릅니다(LibList 변경 가능) - 상속 해석 순서 확인")
    if not dry_run and (add or upd or rm):
        r = subprocess.run([sys.executable, "-I", str(ROOT / "tools" / "pb_inventory.py"), str(ROOT / SRC), str(INV)])
        if r.returncode != 0:
            sys.exit("인벤토리 재생성 실패")
        m = DROP_RE.match(drop.name)
        print("다음: python -I tools/pb_change_impact.py report" + (f" --label {m[1]}" if m else ""))
    return 0


# ------------------------------------------------------------------ report — 입력

NESTED = re.compile(r'^type\s+\w+\s+from\s+(\w+)\s+within\s+\w+', re.I | re.M)


def load_inventory():
    objs, parent_of = {}, {}
    with open(INV / "objects.csv", encoding="utf-8-sig", newline="") as f:
        for r in csv.DictReader(f):
            n = r["name"].lower()
            objs.setdefault(n, r)
            if r.get("parent"):
                parent_of.setdefault(n, r["parent"].lower())
    children = defaultdict(set)   # 상속: 부모 → 자식
    for child, par in parent_of.items():
        children[par].add(child)
    users = defaultdict(set)      # 참조: 대상 → 쓰는 오브젝트
    with open(INV / "references.csv", encoding="utf-8-sig", newline="") as f:
        for r in csv.DictReader(f):
            if r["kind"] == "open":   # 다른 윈도우를 여는 것은 영향으로 보지 않는다
                continue
            users[r["to"].lower()].add(r["from"].lower())
    # 화면 안 컨트롤 선언 "type tabpage_1 from u_code31_t1 within w_code31" — 인벤토리에 없는 사용 관계
    for name, r in objs.items():
        if Path(r["file"]).suffix.lower() not in (".srw", ".sru"):
            continue
        p = ROOT / SRC / r["file"]
        if not p.exists():
            continue
        for m in NESTED.finditer(p.read_text(encoding="utf-8", errors="replace")):
            u = m.group(1).lower()
            if u in objs and u != name:
                users[u].add(name)
    return objs, (children, users)


def affected_windows(name: str, objs, rel) -> set:
    """name 이 바뀌면 영향받는 윈도우. 상속은 끝까지 내려가고, 참조는 윈도우에서 멈춘다."""
    children, users = rel
    seen, out, todo = {name}, set(), [name]
    while todo:
        cur = todo.pop()
        is_win = objs.get(cur, {}).get("type") == "window"
        if is_win:
            out.add(cur)
        for u in children.get(cur, set()) | (set() if is_win else users.get(cur, set())):
            if u not in seen:
                seen.add(u)
                todo.append(u)
    return out


def load_pgm():
    m = {}
    p = INV / "menu_pgm.csv"
    if p.exists():
        with open(p, encoding="utf-8-sig", newline="") as f:
            for r in csv.DictReader(f):
                if r.get("pgm_id"):
                    m.setdefault(r["pgm_id"].lower(), (r["pgm_no"], r["pgm_nm"]))
    return m


def web_index(names: set) -> dict:
    idx = defaultdict(set)
    files = git("ls-files", *WEB_DIRS).splitlines()
    for rel in files:
        if Path(rel).suffix.lower() not in TEXT_EXT:
            continue
        try:
            text = (ROOT / rel).read_text(encoding="utf-8", errors="replace")
        except OSError:
            continue
        for tok in set(t.lower() for t in TOKEN.findall(text)):
            if tok in names:
                idx[tok].add(rel)
    return idx


def citations(paths: set) -> dict:
    """'PBL/obj.ext:줄' 또는 'obj.ext:줄' 인용 위치 수."""
    out = defaultdict(set)
    if not paths:
        return out
    pats = {p: re.compile(re.escape(Path(p).name) + r':\d+') for p in paths}
    for rel in git("ls-files", *CITE_DIRS).splitlines():
        if Path(rel).suffix.lower() not in TEXT_EXT:
            continue
        try:
            text = (ROOT / rel).read_text(encoding="utf-8", errors="replace")
        except OSError:
            continue
        for p, rx in pats.items():
            if Path(p).name in text and rx.search(text):
                out[p].add(rel)
    return out


# ------------------------------------------------------------------ report — 판정

def block_mask(lines):
    """줄 번호(1부터) → event/function 본문 안이면 True."""
    mask, inside = [False], False
    for ln in lines:
        if BLOCK_START.match(ln) and not inside:
            inside = True
            mask.append(True)
            continue
        mask.append(inside)
        if inside and BLOCK_END.match(ln):
            inside = False
    return mask


def classify(ext: str, status: str, old_text: str, new_text: str, hunks) -> str:
    if status == "A":
        return "추가"
    if status == "D":
        return "삭제"
    old_l, new_l = old_text.splitlines(), new_text.splitlines()
    if ext == ".srd":
        changed = [old_l[i - 1] for i in hunks["old"] if 0 < i <= len(old_l)] + \
                  [new_l[i - 1] for i in hunks["new"] if 0 < i <= len(new_l)]
        return "DW-SQL" if any(DW_SQL_RE.search(c) for c in changed) else "DW-표시"
    om, nm = block_mask(old_l), block_mask(new_l)
    if any(i < len(om) and om[i] for i in hunks["old"]) or any(i < len(nm) and nm[i] for i in hunks["new"]):
        return "로직"
    return "배치·문구"


HUNK = re.compile(r'^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@')


def diff_hunks(base: str, head, path: str):
    args = ["diff", "-U0", base] + ([head] if head else []) + ["--", path]
    old, new = [], []
    for ln in git(*args).splitlines():
        m = HUNK.match(ln)
        if m:
            o, oc, n, nc = int(m[1]), int(m[2] or 1), int(m[3]), int(m[4] or 1)
            old += range(o, o + oc)
            new += range(n, n + nc)
    return {"old": old, "new": new}


def show(ref, path: str) -> str:
    if ref is None:
        p = ROOT / path
        return p.read_text(encoding="utf-8", errors="replace") if p.exists() else ""
    return git("show", f"{ref}:{path}", check=False)


ACTION = {
    "DW-SQL": "Mapper SQL·DTO 재대조(dw-to-mybatis)",
    "DW-표시": "화면 표시 확인",
    "로직": "화면 재전환(변경분만)",
    "배치·문구": "UI 확인",
    "추가": "전환 범위 판단",
    "삭제": "웹 사용처 정리 판단",
}


def report(base: str, head, label) -> int:
    rng = [base] + ([head] if head else [])
    rows = []
    for ln in git("diff", "--name-status", "--no-renames", *rng, "--", SRC).splitlines():
        st, path = ln.split("\t", 1)
        if Path(path).suffix.lower() in SRC_EXT:
            rows.append((st[0], path))
    if not rows:
        print("src-export 변경 없음")
        return 0
    objs, users = load_inventory()
    pgm = load_pgm()
    items, all_names = [], set()
    for st, path in rows:
        name, ext = Path(path).stem.lower(), Path(path).suffix.lower()
        old_t = "" if st == "A" else show(base, path)
        new_t = "" if st == "D" else show(head, path)
        hk = diff_hunks(base, head, path) if st == "M" else {"old": [], "new": []}
        kind = classify(ext, st, old_t, new_t, hk)
        wins = affected_windows(name, objs, users)
        items.append({"path": path, "name": name, "ext": ext, "status": st, "kind": kind, "wins": wins,
                      "added": len(set(hk["old"]) | set(hk["new"]))})
        all_names |= {name} | wins
    idx = web_index(all_names)
    cites = citations({i["path"] for i in items})

    # 화면 단위 집계
    screens = defaultdict(lambda: {"kinds": set(), "objs": []})
    for it in items:
        if len(it["wins"]) > COMMON_LIMIT:
            continue
        for w in it["wins"]:
            screens[w]["kinds"].add(it["kind"])
            screens[w]["objs"].append(it["name"])
    prio = ["로직", "DW-SQL", "삭제", "추가", "DW-표시", "배치·문구"]

    def web_files(w, extra=()):
        fs = set(idx.get(w, ())) | set().union(*[idx.get(e, set()) for e in extra]) if extra else set(idx.get(w, ()))
        short = w[2:] if w.startswith("w_") else w
        return sorted(fs, key=lambda f: (short.replace("_", "") not in f.lower().replace("_", ""), f))

    label = label or f"{dt.date.today():%Y%m%d}_{git('rev-parse', '--short', base).strip()}"
    outd = ROOT / "analysis" / "change"
    outd.mkdir(parents=True, exist_ok=True)
    md = [f"# PB 변경 영향 — {label}", "",
          f"- 비교: `{base}` ↔ `{head or '작업 트리'}` (`{SRC}/`)  · 생성: `tools/pb_change_impact.py report`",
          f"- 바뀐 원본 {len(items)}개 · 영향 화면 {len(screens)}개 · 공통(윈도우 {COMMON_LIMIT}개 초과) "
          f"{sum(1 for i in items if len(i['wins']) > COMMON_LIMIT)}개", "",
          "판정: " + " · ".join(f"**{k}** = {v}" for k, v in ACTION.items()), "",
          "## 1. 화면별 영향", "",
          "| 화면 | 프로그램 | 판정 | 바뀐 원본 | 전환 여부 | 웹 파일(앞 일부) |", "|---|---|---|---|---|---|"]
    for w in sorted(screens, key=lambda w: (min(prio.index(k) for k in screens[w]["kinds"]), w)):
        s = screens[w]
        fs = web_files(w, s["objs"])
        no, nm = pgm.get(w, ("", ""))
        kinds = ", ".join(k for k in prio if k in s["kinds"])
        conv = f"전환됨({len(fs)})" if idx.get(w) else "미전환·확인"
        md.append(f"| {w} | {no} {nm} | {kinds} | {', '.join(sorted(set(s['objs'])))} | {conv} | "
                  f"{'<br>'.join(f'`{f}`' for f in fs[:5])}{' …' if len(fs) > 5 else ''} |")
    md += ["", "## 2. 바뀐 원본", "", "| 원본 | 상태 | 판정 | 변경 줄 | 영향 화면 | 근거 인용(줄 갱신 대상) |", "|---|---|---|---|---|---|"]
    for it in sorted(items, key=lambda i: (prio.index(i["kind"]), i["path"])):
        ws = sorted(it["wins"])
        wtxt = (f"**공통** {len(ws)}개" if len(ws) > COMMON_LIMIT else ", ".join(ws[:LIST_LIMIT]) + (" …" if len(ws) > LIST_LIMIT else "")) or "-"
        md.append(f"| `{it['path']}` | {it['status']} | {it['kind']} | {it['added'] or '-'} | {wtxt} | {len(cites.get(it['path'], ()))} |")
    common = [i for i in items if len(i["wins"]) > COMMON_LIMIT]
    if common:
        md += ["", "## 3. 공통 오브젝트 변경", "", "여러 화면이 상속·참조하는 공통 오브젝트다. 웹의 공통 모듈(PowerFrame 대응) 쪽 영향을 먼저 본다.", ""]
        for it in common:
            md.append(f"- `{it['path']}` ({it['kind']}) — 윈도우 {len(it['wins'])}개. 웹에서 이름이 나오는 파일 {len(idx.get(it['name'], ()))}개")
    md += ["", "## 4. 근거 줄 인용", "", "아래 문서·코드가 바뀐 원본의 `파일:줄` 을 인용한다. 줄 번호가 밀렸을 수 있으니 반영 차수에서 함께 고친다.", ""]
    for p in sorted(cites):
        fs = sorted(cites[p])
        md.append(f"- `{p}` ← {len(fs)}개: " + ", ".join(f"`{f}`" for f in fs[:8]) + (" …" if len(fs) > 8 else ""))
    (outd / f"{label}.md").write_text("\n".join(md) + "\n", encoding="utf-8")
    with open(outd / f"{label}.csv", "w", encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f)
        w.writerow(["path", "status", "kind", "action", "window", "pgm_no", "web_converted", "web_files"])
        for it in items:
            for win in (sorted(it["wins"]) or [""]):
                fs = web_files(win, [it["name"]]) if win else sorted(idx.get(it["name"], ()))
                w.writerow([it["path"], it["status"], it["kind"], ACTION[it["kind"]], win, pgm.get(win, ("",))[0],
                            "Y" if win and idx.get(win) else "N", ";".join(fs)])
    print(f"바뀐 원본 {len(items)} · 영향 화면 {len(screens)} → analysis/change/{label}.md, .csv")
    return 0


def main(argv):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    s = sub.add_parser("sync")
    s.add_argument("drop", nargs="?", default=None, help="생략하면 pb-drop/ICAM2021_* 중 가장 최근")
    s.add_argument("--dry-run", action="store_true")
    s.add_argument("--full", action="store_true", help="기준 목록을 무시하고 전체 비교")
    mf = sub.add_parser("manifest", help="src-export 의 기준 목록(PBL·오브젝트 해시·수정 시각)을 만든다. PBL 은 읽기만")
    mf.add_argument("folder", help="예: ICAM2021/kernel (읽기만)")
    r = sub.add_parser("report")
    r.add_argument("--base", default="HEAD")
    r.add_argument("--head", default=None, help="생략하면 작업 트리")
    r.add_argument("--label", default=None)
    a = ap.parse_args(argv)
    if a.cmd == "sync":
        return sync(Path(a.drop) if a.drop else None, a.dry_run, a.full)
    if a.cmd == "manifest":
        return build_manifest(Path(a.folder))
    return report(a.base, a.head, a.label)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
