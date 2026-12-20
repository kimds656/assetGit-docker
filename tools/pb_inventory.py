"""src-export/ 의 UTF-8 PB 소스에서 오브젝트 목록과 참조 관계를 기계적으로 추출한다.

사용법: python -I tools/pb_inventory.py <src_export_dir> <out_dir>
출력: objects.csv, references.csv
"""
import csv
import re
import sys
from pathlib import Path

TYPE_BY_EXT = {
    ".srw": "window", ".srd": "datawindow", ".sru": "userobject", ".srf": "function",
    ".srs": "structure", ".srm": "menu", ".sra": "application", ".srj": "project",
    ".srq": "query", ".srp": "pipeline",
}
# 전역 함수 호출: 접두어(f_/fw_f_/pf_f_/iif 등)와 무관하게 .srf 파일명 집합으로 판정한다
RE_CALL = re.compile(r"\b([A-Za-z_]\w*)\s*\(")
RE_GLOBAL = re.compile(r"^global type (\w+) from (\w+)", re.I | re.M)
REF_PATTERNS = [
    ("dataobject", re.compile(r"dataobject\s*=\s*\"(\w+)\"", re.I)),
    ("dddw", re.compile(r"dddw\.name\s*=\s*(\w+)", re.I)),
    ("open", re.compile(r"\bOpen(?:WithParm|Sheet|SheetWithParm)?\s*\(\s*((?:fw_|pf_)?w_\w+)", re.I)),
    ("create", re.compile(r"\bcreate\s+(?:using\s+)?((?:n|u|uo)_\w+)", re.I)),
]


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__)
        return 1
    src, out = Path(sys.argv[1]), Path(sys.argv[2])
    out.mkdir(parents=True, exist_ok=True)
    objects, refs = [], []
    funcs = {f.stem.lower() for f in src.rglob("*.srf") if f.parts[-2] != "_EXP"}
    for f in sorted(src.rglob("*")):
        typ = TYPE_BY_EXT.get(f.suffix.lower())
        if not f.is_file() or typ is None:
            continue
        text = f.read_text(encoding="utf-8", errors="replace")
        lines = text.splitlines()
        rel = f.relative_to(src).as_posix()
        pbl = f.relative_to(src).parts[0] if len(f.relative_to(src).parts) > 1 else ""
        m = RE_GLOBAL.search(text)
        parent = m.group(2) if m else ""
        objects.append([pbl, f.stem, typ, parent, rel, len(lines)])
        seen = set()
        for no, line in enumerate(lines, 1):
            for kind, pat in REF_PATTERNS:
                for target in pat.findall(line):
                    if target.lower() == f.stem.lower():
                        continue
                    key = (kind, target.lower(), no)
                    if key not in seen:
                        seen.add(key)
                        refs.append([f.stem, target, kind, f"{rel}:{no}"])
            for target in RE_CALL.findall(line):
                t = target.lower()
                if t in funcs and t != f.stem.lower() and ("call", t, no) not in seen:
                    seen.add(("call", t, no))
                    refs.append([f.stem, target, "call", f"{rel}:{no}"])
    with open(out / "objects.csv", "w", newline="", encoding="utf-8-sig") as fh:
        w = csv.writer(fh)
        w.writerow(["pbl", "name", "type", "parent", "file", "lines"])
        w.writerows(objects)
    with open(out / "references.csv", "w", newline="", encoding="utf-8-sig") as fh:
        w = csv.writer(fh)
        w.writerow(["from", "to", "kind", "location"])
        w.writerows(refs)
    print(f"objects={len(objects)} references={len(refs)} -> {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
