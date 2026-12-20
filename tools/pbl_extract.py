"""PowerBuilder 12.x 유니코드 PBL에서 소스(.sr*)를 직접 추출해 UTF-8로 저장한다.

PB IDE/OrcaScript 없이 PBL 바이너리 구조(HDR*/NOD*/ENT*/DAT* 블록)를 읽는다.
원본 PBL은 읽기만 한다.

사용:
  python -I tools/pbl_extract.py ICAM2021/kernel src-export          # 폴더 내 모든 PBL
  python -I tools/pbl_extract.py ICAM2021/kernel/CODE.pbl src-export  # PBL 1개
  옵션 --list : 저장하지 않고 엔트리 목록만 출력

출력: <out>/<PBL명>/<오브젝트>.sr?  (IDE export와 같은 $PBExportHeader$ 머리말 포함)
      <out>/_pbl_extract_report.csv
"""
import csv
import struct
import sys
from pathlib import Path

SRC_EXT = {".sra", ".srw", ".srd", ".sru", ".srf", ".srs", ".srm", ".srj", ".srq", ".srp", ".srx"}
BLOCK = 512


class Pbl:
    def __init__(self, path: Path):
        self.path = path
        self.d = path.read_bytes()
        if self.d[:4] != b"HDR*":
            raise ValueError(f"PBL 헤더 아님: {path}")
        if self.d[4:28].decode("utf-16le", "ignore").rstrip("\x00") != "PowerBuilder":
            raise ValueError(f"유니코드(PB10+) PBL 아님: {path}")

    def entries(self):
        """NOD* 블록(3072바이트) 안의 ENT* 엔트리를 순회한다."""
        d = self.d
        seen = set()
        pos = 0
        while True:
            pos = d.find(b"NOD*", pos)
            if pos == -1:
                break
            if pos % BLOCK:
                pos += 4
                continue
            end = pos + 3072
            i = d.find(b"ENT*", pos, end)
            while i != -1:
                off, size, ts = struct.unpack_from("<III", d, i + 12)
                cl, nl = struct.unpack_from("<HH", d, i + 24)
                name = d[i + 28:i + 28 + nl].decode("utf-16le", "replace").rstrip("\x00")
                if 0 < off < len(d) and d[off:off + 4] == b"DAT*" and name not in seen:
                    seen.add(name)
                    yield {"name": name, "offset": off, "size": size, "comment_len": cl, "ts": ts}
                i = d.find(b"ENT*", i + 28 + nl, end)
            pos = end

    def read(self, off: int, size: int) -> bytes:
        d = self.d
        out = bytearray()
        guard = 0
        while off and len(out) < size:
            if d[off:off + 4] != b"DAT*":
                raise ValueError(f"DAT* 체인 손상 @ {off}")
            nxt, ln = struct.unpack_from("<IH", d, off + 4)
            out += d[off + 10:off + 10 + ln]
            off = nxt
            guard += 1
            if guard > 200000:
                raise ValueError("DAT* 체인 순환")
        return bytes(out[:size])


def export_text(name: str, body: str, comment: str) -> str:
    stem = name
    head = f"$PBExportHeader${stem}\r\n"
    if comment:
        head += f"$PBExportComments${comment}\r\n"
    return head + body


def process(pbl_path: Path, out_root: Path, list_only: bool, report: list):
    pbl = Pbl(pbl_path)
    ents = list(pbl.entries())
    # 오브젝트 주석은 소스 엔트리의 comment 영역에 있으나 위치가 버전마다 달라 생략한다(확인 필요).
    target = out_root / pbl_path.stem
    n = 0
    for e in sorted(ents, key=lambda x: x["name"].lower()):
        ext = Path(e["name"]).suffix.lower()
        if ext not in SRC_EXT:
            continue
        status = "ok"
        try:
            raw = pbl.read(e["offset"], e["size"])
            try:
                text = raw.decode("utf-16le")
            except UnicodeDecodeError as ex:
                # DAT* 체인 중간에 바이너리가 섞인 손상 엔트리. 읽을 수 있는 부분은 남기고 표기한다.
                text = raw.decode("utf-16le", "replace")
                status = f"lossy:pos{ex.start}"
        except ValueError as ex:
            status = f"error:{ex}"
            text = None
        if text is not None:
            # 일부 엔트리는 크기에 문자열 종료 NUL(U+0000)이 포함돼 있다. 소스 본문이 아니므로 제거한다.
            text = text.rstrip("\x00")
        report.append([pbl_path.stem, e["name"], e["size"], status])
        if list_only or text is None:
            continue
        target.mkdir(parents=True, exist_ok=True)
        (target / e["name"]).write_text(export_text(e["name"], text, ""), encoding="utf-8", newline="")
        n += 1
    return n, len(ents)


def main(argv):
    sys.stdout.reconfigure(encoding="utf-8")
    list_only = "--list" in argv
    args = [a for a in argv if not a.startswith("--")]
    if len(args) < 2 and not list_only:
        print(__doc__)
        return 2
    src = Path(args[0])
    out_root = Path(args[1]) if len(args) > 1 else Path("src-export")
    pbls = sorted(src.glob("*.pbl")) if src.is_dir() else [src]
    report = []
    total = 0
    for p in pbls:
        try:
            n, ne = process(p, out_root, list_only, report)
            total += n
            print(f"{p.name}: entries={ne} sources={n}")
        except ValueError as ex:
            report.append([p.stem, "", 0, f"skip:{ex}"])
            print(f"{p.name}: SKIP {ex}")
    if not list_only:
        out_root.mkdir(parents=True, exist_ok=True)
        with open(out_root / "_pbl_extract_report.csv", "w", newline="", encoding="utf-8") as f:
            w = csv.writer(f)
            w.writerow(["pbl", "object", "bytes_utf16", "status"])
            w.writerows(report)
    errs = sum(1 for r in report if r[3] != "ok")
    print(f"PBL {len(pbls)}개, 소스 {total}개 저장, 오류/스킵 {errs}건")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
