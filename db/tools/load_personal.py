r"""개인 스키마 적재 도구 — "내 스키마에 이 화면 관련 데이터를 넣어 줘"를 한 명령으로.

  python db/tools/load_personal.py tables --screen w_code31              # 대상 표만 보기(DB 접속 없음)
  python db/tools/load_personal.py plan   --id <ID> --screen w_code31 --filter CORP_GR=01
  python db/tools/load_personal.py apply  --id <ID> --screen w_code31 --filter CORP_GR=01 [--replace]

대상 표
  --screen w_xxx    : 그 화면의 웹 매퍼(web/backend/.../mapper/**/<xxx>*/*.xml)가 쓰는 표(analysis/db/schema/columns.tsv 와 대조)
  --table OWNER.T   : 직접 지정(여러 번). 프로시저 안에서만 쓰는 표는 --screen 으로 찾지 못하므로 이것으로 더한다
  --exclude T       : 뺄 표
조건
  --filter COL=V1,V2 : 그 열이 있는 표에만 COL = V1 (여러 값이면 IN) 을 붙인다. 열이 없는 표는 조건 없이 본다
  --where T=조건식    : 그 표에만 붙일 조건(SELECT 의 WHERE 에 들어가는 식)
  --cap N (기본 100000) : 표당 행 수 상한. 넘으면 거절, --sample 이면 앞에서 N행만
  --replace          : 넣기 전에 내 스키마의 그 표를 비운다
가짜 데이터
  --fake file.sql    : INSERT/UPDATE/DELETE 만, 표는 ${ICAM}.T / ${KSD}.T / ${ICOM}.T / ${ICAM_FA}.T 로 쓴다(내 스키마로 바꿔 넣음)

ICAM_FA: ICAM 이 동의어로 쓰는 표 7개(WGRPCODE·SAT0FA·SAX0FA·HISTORY·HISTORY_BLOB·MEMO·WEEKLY)의 소유자.
  매퍼의 `FROM wgrpcode`·`ICAM.wgrpcode` 처럼 ICAM 이름으로 써도 ICAM 에 없고 ICAM_FA 에만 있으면 ICAM_FA 로 본다(동의어와 같게).

실행은 db/tools/LoadPersonal.java(JDBC)가 한다. 접속정보는 환경변수로만 받는다.
  ICAM_PERSONAL_JDBC_URL, ICAM_PERSONAL_USER(= ICAM_<ID>), ICAM_PERSONAL_PWD, Tibero 면 TIBERO_JDBC_JAR
  없으면 온보딩 접속정보의 TB_JDBC_URL / TB_UID / TB_PWD 를 쓴다(docs/ICAM_개발자_온보딩.md 2장)
안전장치와 한계는 LoadPersonal.java 머리말과 docs/ICAM_DB_형상관리방안.md 2.2.2절.
"""
from __future__ import annotations

import argparse
import csv
import os
import re
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
COLUMNS = ROOT / "analysis" / "db" / "schema" / "columns.tsv"
MAPPER = ROOT / "web" / "backend" / "src" / "main" / "resources" / "mapper"
MEMBERS = Path(os.environ.get("ICAM_MEMBERS_FILE", ROOT / "db" / "personal" / "members.csv"))
MASKS = ROOT / "db" / "tools" / "mask-columns.tsv"
ENGINE = ROOT / "db" / "tools" / "LoadPersonal.java"
SOURCES = ("ICAM", "KSD", "ICOM", "ICAM_FA")
SYNONYM_OWNERS = ("ICAM", "ICOM")   # 이 스키마 이름으로 써도 ICAM_FA 표를 가리킬 수 있다(동의어)
REF = re.compile(r"(?:\bFROM|\bJOIN|\bINTO|\bUPDATE|\bUSING|,)\s+(?:(ICAM_FA|ICAM|KSD|ICOM)\s*\.\s*)?([A-Za-z_][A-Za-z0-9_$#]*)", re.I)


def known_tables() -> dict[str, list[str]]:
    by_name: dict[str, list[str]] = {}
    with COLUMNS.open(encoding="utf-8") as f:
        for r in csv.DictReader(f, delimiter="\t"):
            if r["OWNER"] in SOURCES:
                lst = by_name.setdefault(r["TABLE_NAME"], [])
                if r["OWNER"] not in lst:
                    lst.append(r["OWNER"])
    return by_name


def screen_mappers(screen: str) -> list[Path]:
    key = screen.lower().removeprefix("w_")
    hits = [p for p in MAPPER.rglob("*.xml") if key in p.parent.name.lower() or p.stem.lower().startswith(key)]
    if not hits:
        hits = [p for p in MAPPER.rglob("*.xml") if screen.lower() in p.read_text(encoding="utf-8", errors="replace").lower()]
    return sorted(set(hits))


def resolve_owner(owner: str, owners: list[str]) -> str | None:
    """스키마 이름 없음 → ICAM 우선, 없으면 유일한 소유자. ICAM·ICOM 이름인데 그 스키마에 없고 ICAM_FA 에 있으면 ICAM_FA(동의어)."""
    if not owner:
        return "ICAM" if "ICAM" in owners else (owners[0] if len(owners) == 1 or "ICAM_FA" not in owners else "ICAM_FA")
    if owner in owners:
        return owner
    if owner in SYNONYM_OWNERS and "ICAM_FA" in owners:
        return "ICAM_FA"
    return None


def tables_of(files: list[Path], names: dict[str, list[str]]) -> dict[tuple[str, str], list[str]]:
    found: dict[tuple[str, str], list[str]] = {}
    for p in files:
        text = re.sub(r"<!--.*?-->", " ", p.read_text(encoding="utf-8", errors="replace"), flags=re.S)
        for m in REF.finditer(text):
            owner, name = (m[1] or "").upper(), m[2].upper()
            owners = names.get(name)
            if not owners:
                continue
            owner = resolve_owner(owner, owners)
            if not owner:
                continue
            found.setdefault((owner, name), [])
            rel = p.relative_to(ROOT).as_posix()
            if rel not in found[(owner, name)]:
                found[(owner, name)].append(rel)
    return found


def members() -> set[str]:
    if not MEMBERS.exists():
        return set()
    with MEMBERS.open(encoding="utf-8") as f:
        return {r["id"].strip().upper() for r in csv.DictReader(f) if r.get("id")}


def masks() -> list[list[str]]:
    if not MASKS.exists():
        return []
    with MASKS.open(encoding="utf-8") as f:
        return [r for r in csv.reader(f, delimiter="\t") if r and not r[0].startswith("#") and r[0] != "owner"]


def jar_for(url: str, given: str | None) -> str:
    if given:
        return given
    if url.startswith("jdbc:tibero:"):
        j = os.environ.get("TIBERO_JDBC_JAR")
        if not j:
            sys.exit("Tibero 는 환경변수 TIBERO_JDBC_JAR(드라이버 jar 경로)가 필요합니다.")
        return j
    if url.startswith("jdbc:h2:"):
        hs = sorted((Path.home() / ".m2" / "repository" / "com" / "h2database" / "h2").glob("*/h2-*.jar"))
        if hs:
            return str(hs[-1])
    sys.exit("JDBC 드라이버 jar 를 --jar 로 지정하십시오.")


def clean(s: str) -> str:
    return re.sub(r"[\t\r\n]+", " ", s).strip()


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("cmd", choices=["tables", "plan", "apply"])
    ap.add_argument("--id")
    ap.add_argument("--screen", action="append", default=[])
    ap.add_argument("--table", action="append", default=[])
    ap.add_argument("--exclude", action="append", default=[])
    ap.add_argument("--filter", action="append", default=[])
    ap.add_argument("--where", action="append", default=[])
    ap.add_argument("--fake", action="append", default=[])
    ap.add_argument("--cap", type=int, default=100_000)
    ap.add_argument("--sample", action="store_true")
    ap.add_argument("--replace", action="store_true")
    ap.add_argument("--jar")
    a = ap.parse_args()

    names = known_tables()
    targets: dict[tuple[str, str], list[str]] = {}
    for s in a.screen:
        fs = screen_mappers(s)
        if not fs:
            print(f"경고: {s} 의 매퍼를 찾지 못했습니다 — --table 로 지정하십시오")
        for k, v in tables_of(fs, names).items():
            targets.setdefault(k, []).extend(x for x in v if x not in targets.get(k, []))
    for t in a.table:
        o, _, n = t.upper().rpartition(".")
        if o and o not in SOURCES:
            sys.exit(f"원천 스키마는 {', '.join(SOURCES)} 만 됩니다: {t}")
        o = resolve_owner(o, names.get(n, [])) or o or "ICAM"   # 목록에 없는 표는 지정한 대로(실행기가 판정)
        targets.setdefault((o, n), ["--table"])
    ex = {e.upper().rpartition(".")[2] for e in a.exclude}
    targets = {k: v for k, v in targets.items() if k[1] not in ex}

    if a.cmd == "tables" or not (targets or a.fake):
        print(f"대상 표 {len(targets)}개")
        for (o, n), src in sorted(targets.items()):
            print(f"  {o}.{n}\t{', '.join(src[:3])}{' …' if len(src) > 3 else ''}")
        if a.cmd != "tables":
            print("적재할 표도 가짜 데이터 파일도 없습니다.")
        return 0

    if not a.id:
        sys.exit("--id 가 필요합니다(개인 스키마 ICAM_<ID> 의 <ID>).")
    pid = a.id.upper()
    if pid != "CI" and pid not in members():
        sys.exit(f"--id {pid} 가 {MEMBERS.relative_to(ROOT) if MEMBERS.is_relative_to(ROOT) else MEMBERS} 에 없습니다. 대응표에 등록된 ID만 씁니다.")
    wheres = {}
    for w in a.where:
        t, sep, cond = w.partition("=")
        if not sep:
            sys.exit(f"--where 는 표=조건식 형태입니다: {w}")
        wheres[t.strip().upper().rpartition(".")[2]] = clean(cond)
    lines = [f"id\t{pid}", f"cap\t{a.cap}", f"replace\t{int(a.replace)}", f"sample\t{int(a.sample)}"]
    for f in a.filter:
        col, sep, vals = f.partition("=")
        if not sep or not re.fullmatch(r"[A-Za-z_][A-Za-z0-9_$#]*", col.strip()):
            sys.exit(f"--filter 는 열=값[,값] 형태입니다: {f}")
        lines.append(f"filter\t{col.strip().upper()}\t{clean(vals)}")
    for (o, n) in sorted(targets):
        lines.append(f"copy\t{o}\t{n}\t{wheres.get(n, '')}")
    for m in masks():
        lines.append("mask\t" + "\t".join(clean(x) for x in m[:4]))
    for f in a.fake:
        p = Path(f).resolve()
        if not p.exists():
            sys.exit(f"가짜 데이터 파일이 없습니다: {f}")
        lines.append(f"fake\t{p}")

    env = dict(os.environ)
    # 온보딩 접속정보(%USERPROFILE%\.icam\db.env 의 TB_*)를 그대로 써도 된다 — 개인 계정 하나로 공용 읽기 + 내 스키마 쓰기
    for k, alt in (("ICAM_PERSONAL_JDBC_URL", "TB_JDBC_URL"), ("ICAM_PERSONAL_USER", "TB_UID"), ("ICAM_PERSONAL_PWD", "TB_PWD")):
        if not env.get(k) and env.get(alt):
            env[k] = env[alt]
    url = env.get("ICAM_PERSONAL_JDBC_URL", "")
    if not url:
        sys.exit("환경변수 ICAM_PERSONAL_JDBC_URL/USER/PWD 가 필요합니다(값은 파일에 적지 않습니다).")
    with tempfile.TemporaryDirectory() as td:
        spec = Path(td) / "spec.tsv"
        spec.write_text("\n".join(lines) + "\n", encoding="utf-8")
        r = subprocess.run(["java", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-Dfile.encoding=UTF-8", "-cp", jar_for(url, a.jar), str(ENGINE), a.cmd, str(spec)],
                           capture_output=True, text=True, encoding="utf-8", errors="replace", env=env)
    for ln in r.stdout.splitlines():
        print("  ".join(ln.split("\t")))
    if r.returncode and r.stderr.strip():
        print(r.stderr.strip()[-2000:], file=sys.stderr)
    return r.returncode


if __name__ == "__main__":
    sys.exit(main())
