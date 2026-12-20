# PB 소스 변경분 현행화 절차

웹 전환을 하는 동안 현행 PowerBuilder(PB) 소스가 바뀌면, 그 변경을 웹 소스에 반영하는 절차입니다.

**한눈에 보기:** 수정된 `C:\ICAM2021` 폴더를 통째로 `pb-drop/ICAM2021_<YYYYMMDD>/`에 복사합니다 → 추출해서 `src-export/`를 맞춥니다 → 영향 표를 만듭니다 → 영향받는 화면만 반영 차수로 고칩니다.

형상관리 포털이 생기면 같은 일을 포털의 "소스 반입" 확장(ICAM `pb` 프로필)이 자동으로 합니다([설계서 8.5](ICAM_형상관리포털_설계서.md)). 이 문서는 그 전까지의 수작업 방법이자, 포털 워크플로가 하는 일의 설명입니다.

도구는 `tools/pb_change_impact.py` 하나입니다. 이 도구는 DB에 접속하지 않고, 원본(`ICAM2021/`)과 반입 폴더를 읽기만 합니다.

---

## 1. 받을 것

| 항목 | 내용 |
|---|---|
| **PBL** | 최종본 `kernel/*.pbl`. **전체 세트를 받는 것을 권장**합니다. 일부만 받으면 그 PBL만 갱신하고 나머지는 그대로 둡니다. |
| **PBT** | `kernel/ICAM2021.pbt`, `kernel/wininet2021.pbt`. 라이브러리 순서(LibList)가 바뀌었는지 확인하는 데 씁니다. |
| **버전** | PowerBuilder 12.6 유니코드 PBL. 추출기는 PB10 이상의 유니코드 PBL만 읽습니다. |

**넣지 않는 것**
- 고객 자료 폴더: `PDF/`, `TEMP/`, `Excel/`, `KOFIA/`, `SAFE_UPLOAD/`, `BLOBFILE`
- 접속정보 파일: `*.ini`, `*.bat`
- 실행 파일: `*.exe`, `*.pbd`

이 파일들은 반입 폴더에 들어 있어도 도구가 읽지 않습니다. 그래도 복사하지 마십시오.

## 2. 올려놓을 곳

수정본은 **현행 `C:\ICAM2021` 폴더와 같은 구조(`img`, `kernel`) 그대로** 올립니다. 폴더 이름만 `ICAM2021_<받은날짜>`로 바꿉니다.

```
C:\PROJECT\source\icam-docker\
└─ pb-drop\
   ├─ ICAM2021_20261220\        ← 받은 날짜(YYYYMMDD). 반입할 때마다 새 폴더
   │  ├─ img\                   ← 그대로 복사(도구는 읽지 않음)
   │  └─ kernel\
   │     ├─ ICAM2021.pbt
   │     ├─ wininet2021.pbt
   │     ├─ CODE.pbl
   │     └─ … (*.pbl)
   └─ ICAM2021_20270115\        ← 다음 반입
```

복사하는 방법은 둘 중 하나입니다.
- **탐색기:** `C:\ICAM2021`을 복사해서 `pb-drop\`에 붙여 넣고, 이름을 `ICAM2021_20261220`으로 바꿉니다.
- **명령:** 아래 PowerShell 명령은 고객 자료와 접속정보 파일을 빼고 복사합니다.

```powershell
$d = "C:\PROJECT\source\icam-docker\pb-drop\ICAM2021_$(Get-Date -Format yyyyMMdd)"
robocopy C:\ICAM2021 $d /E /XD PDF TEMP Excel KOFIA SAFE_UPLOAD /XF *.ini *.bat *.exe *.pbd BLOBFILE
```

주의할 점:
- 날짜 폴더 아래에 `ICAM2021` 폴더를 한 번 더 만들지 마십시오. `pb-drop\ICAM2021_20261220\kernel\*.pbl`이어야 합니다.
- `pb-drop/`은 `.gitignore`에 들어 있어 저장소에 올라가지 않습니다. PBL은 바이너리이고, 텍스트 소스는 `src-export/`로 관리합니다.
- **저장소의 `ICAM2021/`에 덮어쓰지 마십시오.** 그 폴더는 원본 기준본이고 수정 금지입니다. 도구도 `ICAM2021/` 아래를 반입 폴더로 주면 거부합니다. 기준본을 새 최종본으로 바꿀지는 반영이 끝난 뒤 담당자가 따로 정합니다.
- 반입 폴더를 지정하지 않으면 도구가 `pb-drop/ICAM2021_*` 중 날짜가 가장 늦은 폴더를 씁니다.
- 지난 반입 폴더는 남겨 두어도 되고 지워도 됩니다. 추출된 텍스트가 git에 남기 때문입니다.

## 3. 실행 순서

저장소 최상위(`C:\PROJECT\source\icam-docker`)에서 실행합니다.

### 3-1. 작업 브랜치 만들기

통합 브랜치(`feat/pbl-extract-ui-designer`)에서 시작합니다. `git status`가 깨끗해야 합니다.

```bash
git switch feat/pbl-extract-ui-designer
git pull
git switch -c pb-sync/20261220
```

### 3-2. 미리 보기 (파일을 쓰지 않음)

```bash
python -I tools/pb_change_impact.py sync --dry-run                      # 가장 최근 반입 폴더
python -I tools/pb_change_impact.py sync pb-drop/ICAM2021_20261220 --dry-run   # 폴더 지정
```

다음과 같은 결과가 나옵니다.

```
PBL 84개 중 바뀐 PBL 6개 · 수정 시각이 바뀐 오브젝트 52개 · 실제 반영: 추가 3 · 변경 41 · 삭제 1 (dry-run, 쓰지 않음)
```

**변경분만 보는 방법(증분, 2026-12-20).** 기준 목록 `src-export/_pbl_manifest.csv`와 비교해 세 단계로 거릅니다.

| 단계 | 비교 | 같으면 |
|---|---|---|
| ① PBL 파일 | 크기·SHA-256 | 그 PBL은 열지 않습니다 |
| ② 오브젝트 수정 시각 | PBL 안 항목별 시각(`ts`, PB가 저장할 때 기록) | 그 오브젝트는 건너뜁니다. 새 항목·없어진 항목은 후보입니다 |
| ③ 내용 | 추출한 텍스트(줄바꿈 정규화)의 해시 | 시각만 바뀌고 내용이 같으면 쓰지 않습니다 |

- 기준 목록은 sync가 끝날 때 갱신됩니다. 현행화 커밋에 함께 넣습니다(3-5).
- 기준 목록이 없으면 처음 한 번은 전체 비교를 합니다. 기준 목록만 만들려면 `manifest ICAM2021/kernel`을 실행합니다(읽기만, PBL 84개 약 10초).
- 기준 목록을 믿을 수 없을 때(손으로 `src-export`를 고쳤을 때 등)는 `--full`로 ①②를 건너뛰고 전체를 비교합니다.

다음 경우에는 멈추고 확인합니다.
- **"반입 폴더에 없는 PBL"이 나올 때:** 일부만 받은 것이 맞는지 확인합니다.
- **"주의: ICAM2021.pbt 이 현재 원본과 다릅니다"가 나올 때:** 라이브러리 순서가 바뀌어 상속 해석이 달라질 수 있습니다.
- **변경 수가 예상보다 훨씬 많을 때:** 다른 버전의 PBL이 섞였을 수 있습니다.

### 3-3. 추출과 인벤토리 갱신

```bash
python -I tools/pb_change_impact.py sync          # 또는 sync pb-drop/ICAM2021_20261220
```

이 명령은 다음을 합니다.
- 바뀐 PBL만 읽어, 3-2의 세 단계를 거친 오브젝트만 `src-export/<PBL>/`에 씁니다. PBL에서 없어진 소스는 지웁니다.
- 추출 문제(디코딩 실패 등)가 있으면 `경고: 추출 문제`로 알립니다.
- `src-export/_pbl_manifest.csv`를 갱신합니다.
- 반영한 것이 있을 때만 `analysis/inventory/objects.csv`와 `references.csv`를 다시 만듭니다.

### 3-4. 영향 표 만들기

```bash
python -I tools/pb_change_impact.py report --label 20261220
```

결과는 두 파일로 나옵니다.
- `analysis/change/20261220.md`: 사람이 보는 표
- `analysis/change/20261220.csv`: 반영 차수에 넘기는 목록

`.md`에는 다음이 들어 있습니다.

| 장 | 내용 |
|---|---|
| 1. 화면별 영향 | 화면 ID, 프로그램 번호·이름, 판정, 바뀐 원본, 전환 여부, 관련 웹 파일 |
| 2. 바뀐 원본 | 파일별 상태(A 추가 / M 변경 / D 삭제), 판정, 변경 줄 수, 영향 화면, 근거 인용 수 |
| 3. 공통 오브젝트 변경 | 윈도우 30개 넘게 영향을 주는 상속 조상이나 공통 오브젝트. 웹 공통 모듈부터 봅니다 |
| 4. 근거 줄 인용 | 바뀐 파일의 `파일:줄`을 인용한 문서와 코드. 줄 번호가 밀렸을 수 있습니다 |

### 3-5. 현행화 커밋

```bash
git add src-export analysis/inventory analysis/change   # src-export/_pbl_manifest.csv 포함
git commit -m "chore: PB 현행화 20261220 — src-export·인벤토리·영향 표"
```

이 커밋에는 원본 변경만 들어가야 합니다. 웹 소스 수정은 다음 단계에서 따로 커밋합니다.

### 3-6. 반영 차수

영향 표의 판정별로 이렇게 처리합니다.

| 판정 | 뜻 | 처리 |
|---|---|---|
| **로직** | 윈도우나 UserObject의 event·function 본문이 바뀜 | 그 화면을 **변경분만** 다시 전환합니다. 에이전트에게 `git diff <현행화 커밋>~1 <현행화 커밋> -- <파일>`과 해당 전환 문서를 줍니다 |
| **DW-SQL** | DataWindow의 retrieve·table·column·update 정의가 바뀜 | Mapper SQL과 DTO를 다시 대조합니다(`dw-to-mybatis`). 대부분 기계적으로 반영됩니다 |
| **DW-표시** | DataWindow의 위치·서식·문구만 바뀜 | 화면 표시를 확인합니다 |
| **배치·문구** | 컨트롤 속성만 바뀜 | UI를 확인합니다 |
| **추가** | 새 오브젝트가 생김 | 전환 범위에 넣을지 판단합니다. 새 윈도우면 신규 전환 대상입니다 |
| **삭제** | 오브젝트가 없어짐 | 웹에서 쓰는 곳을 정리할지 판단합니다 |

공통으로 할 일:
- **근거 줄 갱신:** 4장 목록의 문서와 코드에서 바뀐 파일의 `파일:줄` 인용을 새 줄 번호로 고칩니다.
- **확인:** 화면별 테스트, `parity-reviewer`(원본 대조), 해당되면 `parity_sql`(조회 결과 비교)을 돌립니다.
- **"미전환·확인" 화면:** 아직 전환하지 않은 화면은 고칠 것이 없습니다. 나중에 전환할 때 새 원본을 쓰면 됩니다.

반영이 끝나면 통합 브랜치에 병합합니다(`--no-ff`).

## 4. 판정 방법과 한계

**영향 화면을 정하는 방법**
- 바뀐 오브젝트에서 시작해, 그것을 쓰는 오브젝트를 거꾸로 따라 올라갑니다.
  - 따라가는 관계: 상속, `dataobject`, `dddw`, `create`, 함수 호출, 화면 안 컨트롤 선언(`type tabpage_1 from u_xxx within w_yyy`)
- 상속은 끝까지 내려가고, 참조는 윈도우를 만나면 멈춥니다.
- 다른 윈도우를 `open`하는 관계는 영향으로 보지 않습니다.

**웹 파일을 찾는 방법**
- `web/backend/src`와 `web/frontend/src`에서 윈도우 이름이나 바뀐 오브젝트 이름이 나오는 파일을 찾습니다.
- 화면 이름이 경로에 들어간 파일을 먼저 보여 줍니다.
- 이름만 언급한 공통 파일도 섞여 나올 수 있습니다.

**판정 규칙은 줄 단위 휴리스틱입니다**
- 바뀐 줄이 `event … end event`나 `function … end function` 안에 있으면 "로직"입니다.
- `.srd`에서는 retrieve·table·column·update 줄이 바뀌었으면 "DW-SQL"입니다.
- 최종 판단은 반영 차수에서 diff를 보고 합니다.

**도구가 다루지 않는 것**
- **DB 오브젝트(프로시저·함수·테이블):** PBL에 없습니다. `python tools/db_change_scan.py scan`으로 따로 찾습니다(읽기 전용 SELECT 3개, 실측 18~22초). 서버에서 오브젝트별 해시만 계산해 `analysis/db/_db_manifest.csv`와 비교하고, 바뀐 대상을 `analysis/db/변경스캔/<시각>.md`로 냅니다. 확인이 끝나면 `--save`로 기준 목록을 바꿔 현행화 커밋에 넣습니다.
  - 바뀐 프로시저가 있으면 `analysis/db/schema/proc_args.tsv`를 다시 뽑고 `python tools/proc_call_check.py --strict`로 매퍼 호출을 재대조합니다. 웹이 원본 프로시저를 그대로 호출하는 동안은 **본문 변경은 반영할 것이 없습니다.** Java로 옮긴 오브젝트(J1 결정 시)는 대응 Java를 고칩니다.
  - 바뀐 테이블이 있으면 H2 구조 조각(또는 `db/baseline`)을 고칩니다.
  - `LAST_DDL_TIME`은 재컴파일만 해도 바뀌므로 판정에 쓰지 않고 보고서에 참고로만 보여 줍니다.
- **RD 보고서(.mrd):** 별도로 대조합니다(`tools/rd_extract.py`).

## 5. 자주 묻는 것

**PB 수정이 계속 들어오면?**
반입할 때마다 새 `ICAM2021_<날짜>` 폴더를 만들고 3장을 되풀이합니다. 영향 표는 직전 현행화 커밋과 비교하므로 매번 그 사이의 변경분만 나옵니다.

다른 기준으로 비교하려면 `--base`와 `--head`로 두 커밋을 지정합니다.

```bash
python -I tools/pb_change_impact.py report --base <이전 현행화 커밋> --head <이번 현행화 커밋> --label 누적_20261220
```

**운영 전환이 가까워지면?**
PB 쪽 수정을 동결할 시점을 정해야 합니다. 동결 뒤의 수정은 웹에만 적용합니다. 공존 방식(아키텍처 12장)과 함께 결정할 사항입니다.
