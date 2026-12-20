r"""DB(Tibero) 변경 대상 찾기 — 전체 스캔, 값은 해시만.

공존(병행) 기간에 현행 DB의 프로시저·함수·패키지·테이블 구조가 바뀌었는지 찾는다.
서버에서 오브젝트마다 해시를 계산하므로 소스·데이터 본문은 가져오지 않는다(읽기 전용 SELECT 3개).

  scan     : 조회 → 기준 목록(analysis/db/_db_manifest.csv)과 비교 → 바뀐 대상 보고서
             --save 를 주면 비교 뒤 기준 목록을 새 값으로 바꾼다(현행화 PR에 함께 커밋)
  compare  : 이미 받은 응답 파일(resp.json)로 비교만 한다(접속 없음)

판정
  SRC  ALL_SOURCE  : 오브젝트별 SUM(ORA_HASH(LINE||':'||TEXT)), 줄 수
  TAB  ALL_TAB_COLUMNS : 테이블별 열 번호·이름·자료형·길이·정밀도·NULL 여부 해시, 열 수
  OBJ  ALL_OBJECTS : 상태(VALID/INVALID), LAST_DDL_TIME — 보조 정보(새로 생김·없어짐·상태 바뀜)
  LAST_DDL_TIME 은 재컴파일만 해도 바뀌므로 판정에 쓰지 않고 표시만 한다. 해시가 다를 때만 '변경'이다.

접속정보는 환경변수(TB_SERVER/TB_PORT/TB_DB/TB_UID/TB_PWD)로만 받는다 — tools/parity_sql/tibero_select.ps1 이 읽는다.
  python tools/db_change_scan.py scan [--owners ICAM,KSD,ICOM] [--save] [--runner <ps1>]
"""
from __future__ import annotations

import argparse
import csv
import datetime as dt
import json
import os
import subprocess
import sys
import tempfile
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MANIFEST = ROOT / "analysis" / "db" / "_db_manifest.csv"
REPORT_DIR = ROOT / "analysis" / "db" / "변경스캔"
RUNNER = ROOT / "tools" / "parity_sql" / "tibero_select.ps1"
PS32 = r"C:\Windows\SysWOW64\WindowsPowerShell\v1.0\powershell.exe"
COLS = ["kind", "owner", "name", "type", "n", "hash", "status", "last_ddl"]


def build_request(owners: list[str]) -> dict:
    inn = ",".join(f"'{o}'" for o in owners)
    return {"queries": [
        {"id": "src", "max_rows": 20000, "sql":
            "SELECT OWNER, NAME, TYPE, COUNT(*) AS N, SUM(ORA_HASH(LINE || ':' || TEXT)) AS H "
            f"FROM ALL_SOURCE WHERE OWNER IN ({inn}) GROUP BY OWNER, NAME, TYPE"},
        {"id": "tab", "max_rows": 20000, "sql":
            "SELECT OWNER, TABLE_NAME, COUNT(*) AS N, SUM(ORA_HASH(COLUMN_ID || ':' || COLUMN_NAME || ':' || DATA_TYPE"
            " || ':' || DATA_LENGTH || ':' || DATA_PRECISION || ':' || DATA_SCALE || ':' || NULLABLE)) AS H "
            f"FROM ALL_TAB_COLUMNS WHERE OWNER IN ({inn}) GROUP BY OWNER, TABLE_NAME"},
        {"id": "obj", "max_rows": 50000, "sql":
            "SELECT OWNER, OBJECT_NAME, OBJECT_TYPE, STATUS, TO_CHAR(LAST_DDL_TIME,'YYYY-MM-DD HH24:MI:SS') AS LDT "
            f"FROM ALL_OBJECTS WHERE OWNER IN ({inn}) AND OBJECT_TYPE IN "
            "('PROCEDURE','FUNCTION','PACKAGE','PACKAGE BODY','TYPE','TYPE BODY','TRIGGER','TABLE','VIEW','SEQUENCE')"},
    ]}


def run_query(req: dict, runner: Path) -> dict:
    for k in ("TB_SERVER", "TB_DB", "TB_UID", "TB_PWD"):
        if not os.environ.get(k) and runner == RUNNER:
            sys.exit(f"환경변수 {k} 가 없습니다. 접속정보는 환경변수로만 넘깁니다.")
    with tempfile.TemporaryDirectory() as td:
        rq, rs = Path(td) / "req.json", Path(td) / "resp.json"
        rq.write_text(json.dumps(req, ensure_ascii=False), encoding="utf-8")
        p = subprocess.run([PS32, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(runner),
                            "-Req", str(rq), "-Out", str(rs)], capture_output=True, text=True)
        if not rs.exists():
            sys.exit(f"조회 실패(코드 {p.returncode}): {p.stderr.strip()[:500]}")
        return json.loads(rs.read_text(encoding="utf-8-sig"))


def to_rows(resp: dict) -> dict[tuple, dict]:
    res = {q["id"]: q for q in resp["results"]}
    for q in res.values():
        if q.get("error"):
            sys.exit(f"조회 오류({q['id']}): {q['error']}")
    obj = {(r[0], r[1], r[2]): (r[3], r[4]) for r in res["obj"]["rows"]}
    if len(res["obj"]["rows"]) >= 50000:
        sys.exit("오브젝트 목록이 상한(50000)에 닿았습니다 — max_rows 를 늘리세요.")
    out: dict[tuple, dict] = {}
    for o, n, t, cnt, h in res["src"]["rows"]:
        st, ldt = obj.get((o, n, t), ("", ""))
        out[("SRC", o, n, t)] = dict(kind="SRC", owner=o, name=n, type=t, n=cnt, hash=h, status=st, last_ddl=ldt)
    for o, n, cnt, h in res["tab"]["rows"]:
        st, ldt = obj.get((o, n, "TABLE"), obj.get((o, n, "VIEW"), ("", "")))
        out[("TAB", o, n, "TABLE")] = dict(kind="TAB", owner=o, name=n, type="TABLE", n=cnt, hash=h, status=st, last_ddl=ldt)
    for (o, n, t), (st, ldt) in obj.items():   # 시퀀스 등 본문 없는 오브젝트는 있음·없음만
        if t == "SEQUENCE":
            out[("OBJ", o, n, t)] = dict(kind="OBJ", owner=o, name=n, type=t, n="", hash="", status=st, last_ddl=ldt)
    return out


def load_manifest() -> dict[tuple, dict]:
    if not MANIFEST.exists():
        return {}
    with MANIFEST.open(encoding="utf-8", newline="") as f:
        return {(r["kind"], r["owner"], r["name"], r["type"]): r for r in csv.DictReader(f)}


def save_manifest(cur: dict[tuple, dict]) -> None:
    MANIFEST.parent.mkdir(parents=True, exist_ok=True)
    with MANIFEST.open("w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=COLS, lineterminator="\n")
        w.writeheader()
        for k in sorted(cur):
            w.writerow({c: cur[k][c] for c in COLS})


def compare(old: dict, cur: dict) -> list[tuple[str, dict, dict | None]]:
    out = []
    for k, r in cur.items():
        o = old.get(k)
        if o is None:
            out.append(("추가", r, None))
        elif str(o["hash"]) != str(r["hash"]) or str(o["n"]) != str(r["n"]):
            out.append(("변경", r, o))
        elif o["status"] != r["status"]:
            out.append(("상태", r, o))
    for k, o in old.items():
        if k not in cur:
            out.append(("삭제", o, None))
    return sorted(out, key=lambda x: (x[0], x[1]["kind"], x[1]["owner"], x[1]["name"]))


def write_report(diff, cur, old, secs: float | None) -> Path:
    REPORT_DIR.mkdir(parents=True, exist_ok=True)
    stamp = dt.datetime.now().strftime("%Y%m%d_%H%M")
    p = REPORT_DIR / f"{stamp}.md"
    cnt = {}
    for d, r, _ in diff:
        cnt[(d, r["kind"])] = cnt.get((d, r["kind"]), 0) + 1
    L = [f"# DB 변경 스캔 {stamp}", "",
         f"- 비교 기준: `{MANIFEST.relative_to(ROOT).as_posix()}` ({len(old)}건) → 이번 스캔 {len(cur)}건"
         + (f", 조회 {secs:.0f}초" if secs else ""),
         "- 판정: 서버 해시(SRC=ALL_SOURCE 본문, TAB=열 구성). LAST_DDL_TIME 은 참고 표시만", ""]
    if not old:
        L += ["기준 목록이 없어 이번 스캔을 기준으로 삼습니다(비교 없음).", ""]
    elif not diff:
        L += ["**바뀐 대상 없음.**", ""]
    else:
        L += ["| 구분 | SRC(프로시저 등) | TAB(테이블) | OBJ(시퀀스) |", "|---|---|---|---|"]
        for d in ("추가", "변경", "상태", "삭제"):
            L.append(f"| {d} | {cnt.get((d,'SRC'),0)} | {cnt.get((d,'TAB'),0)} | {cnt.get((d,'OBJ'),0)} |")
        L += ["", "| 구분 | 종류 | 오브젝트 | 유형 | 줄·열 수 (이전→지금) | 상태 (이전→지금) | 마지막 DDL |",
              "|---|---|---|---|---|---|---|"]
        for d, r, o in diff:
            n = f"{o['n']}→{r['n']}" if o else str(r["n"])
            st = f"{o['status']}→{r['status']}" if o and o["status"] != r["status"] else r["status"]
            L.append(f"| {d} | {r['kind']} | {r['owner']}.{r['name']} | {r['type']} | {n} | {st} | {r['last_ddl']} |")
        L += ["", "다음 할 일: SRC 변경 → 대응 Java·매퍼(`// DB CALL`·`// FROM`) 확인, TAB 변경 → `db/baseline`·H2 조각 갱신.", ""]
    p.write_text("\n".join(L), encoding="utf-8")
    return p


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    s = sub.add_parser("scan")
    s.add_argument("--owners", default="ICAM,KSD,ICOM")
    s.add_argument("--save", action="store_true", help="비교 뒤 기준 목록을 이번 값으로 바꾼다")
    s.add_argument("--runner", type=Path, default=RUNNER)
    c = sub.add_parser("compare")
    c.add_argument("resp", type=Path)
    c.add_argument("--save", action="store_true")
    a = ap.parse_args()

    secs = None
    if a.cmd == "scan":
        owners = [o.strip().upper() for o in a.owners.split(",") if o.strip()]
        if not all(o.replace("_", "").isalnum() for o in owners):
            sys.exit("스키마 이름이 올바르지 않습니다.")
        t0 = time.time()
        resp = run_query(build_request(owners), a.runner)
        secs = time.time() - t0
    else:
        resp = json.loads(a.resp.read_text(encoding="utf-8-sig"))
    cur, old = to_rows(resp), load_manifest()
    diff = compare(old, cur) if old else []
    rep = write_report(diff, cur, old, secs)
    print(f"스캔 {len(cur)}건, 기준 {len(old)}건, 바뀐 대상 {len(diff)}건 → {rep.relative_to(ROOT)}")
    if a.save or not old:
        save_manifest(cur)
        print(f"기준 목록 저장 → {MANIFEST.relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
