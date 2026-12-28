# assetGit 형상관리 시스템 — 최종 아키텍처와 업무 절차 (역할별 · 시나리오별)

- 작성일: 2026-12-22 (기준 소스: `feat/schema-overlay` 커밋 `852965d`)
- 대상: ICAM 개발자, 형상관리 관리자(assetGit 관리자·DBA·DB 승인자·릴리스 담당)
- 표기: **[개발자]** 개발자가 할 일 · **[관리자]** 관리자가 할 일 · **[자동]** 시스템(assetGit·Gitea·파이프라인)이 하는 일 · **[미구현]** 아직 없는 것 · **[확인 필요]** 실제 Tibero·서버에서 시험할 것
- 서버 주소·계정·비밀번호는 적지 않는다. 예시의 이름(`dev01`, `TB_SETTLE` 등)은 설명용이다.
- **최신 업무 절차(범용, 2026-12-24)는 [assetgit_업무절차.md](assetgit_업무절차.md) 가 기준이다.** 이 문서는 첫 대상 시스템 ICAM 으로 쓴 설계·시나리오 상세다.
  달라진 점: ① assetGit 는 범용(대상 시스템·DB 종류가 여럿, ICAM 은 예시) ② 사용자 PC 에는 git 만 — 아래 시나리오의 개발자 PC `db apply`·`db test`·`db overlay` 는 **브랜치 push 때 서버의 `db-me` 워크플로가 대신한다**(수동은 파이프라인 → db-me → action) ③ 실행기 라벨 `icam-db`·`icam-prod` → `db-dev`·`db-prod`, 드라이버 폴더 `/opt/jdbc`.
- 원칙 한 줄: **모든 변경은 assetGit 로 — 파일 → PR → 승인 → 파이프라인.** DB 에 직접 들어가 고치는 길은 없다(관리 작업 포함).

---

## 목차

1. 전체 아키텍처
2. 역할과 할 일 한눈에 보기
3. 시나리오별 절차 (예시 포함)
   - A. 처음 구축 (관리자)
   - B. 사용자 정의 — 계정·팀·권한·알림
   - C. 개별 PC 준비 (개발자)
   - D. 일상 개발 — 프로시저 수정
   - E. DB 정의 변경 — 열 추가(호환)
   - F. DB 정의 변경 — 열 삭제·형식 변경(호환 안 됨)
   - G. DB 정의 변경 — 새 표·인덱스·시퀀스
   - H. 패키지·호출 연쇄 시험
   - I. 두 사람이 같은 오브젝트를 고칠 때
   - J. 관리 작업 — 스키마·계정·권한
   - K. 공용 작업 스키마 운영 — 비교·동기화·재적재
   - L. 운용 데이터 재적재 (운용 → 개발 → 공용)
   - M. 릴리스·운영 반영, 긴급 수정
   - N. 문제가 생겼을 때
   - O. 매일·매주 점검 — 저장소 밖 변경, 남은 덧씌움
4. 명령·화면 요약
5. 남은 일

---

## 1. 전체 아키텍처

### 1.1 구성도

```mermaid
flowchart TB
  subgraph PC["개발 PC (개발자마다)"]
    IDE["IDE · git"]
    TOOL["db 도구<br/>db apply · diff · overlay"]
    WEB["로컬 ICAM 웹<br/>CURRENT_SCHEMA = ICAM_아이디"]
  end

  subgraph SVR["assetGit 서버 (docker compose 한 벌)"]
    NGX["nginx (HTTPS)"]
    FE["assetGit 화면 (React)"]
    BE["assetGit 서버 (Spring Boot)<br/>Gitea 통로 · 요청 → PR · 공지"]
    CDB[("assetGit DB<br/>PostgreSQL")]
    GT["Gitea<br/>저장소 · PR · Actions"]
    GDB[("Gitea DB")]
  end

  subgraph RUN["실행기 (Gitea Actions)"]
    R1["icam-db<br/>개발 DB 작업"]
    R2["icam-prod<br/>운영 전용 [확인 필요]"]
  end

  subgraph DEVDB["개발 Tibero (1대)"]
    BASE[("ICAM<br/>기준 스키마")]
    WORK[("ICAM_WORK<br/>공용 작업")]
    CI[("ICAM_CI<br/>PR 검증")]
    ME[("ICAM_아이디<br/>개인 덧씌움")]
    SNAP[("ICAM_SNAP<br/>운용 적재용")]
  end
  PROD[("운용 DB")]
  AD["AD (로그인)"]
  MAIL["메일"]
  TALK["assetTalk"]

  IDE -- "git push (토큰)" --> GT
  TOOL -- "코드 오브젝트" --> ME
  TOOL -- "표 변경(V)·트리거" --> WORK
  TOOL -- "선점 조회" --> BE
  WEB --> ME
  ME -. "개인 동의어" .-> WORK
  NGX --> FE --> BE
  BE -- "API (Sudo)" --> GT
  BE --- CDB
  GT --- GDB
  GT -- "웹훅" --> BE
  GT --> R1 & R2
  R1 --> CI & BASE & WORK & SNAP
  R2 --> PROD
  BE --> AD & MAIL & TALK
```

### 1.2 구성 요소

| 구성 요소 | 하는 일 | 누가 쓰나 |
|---|---|---|
| assetGit 화면 | 저장소·PR·이슈·위키·릴리스·파이프라인, DB 형상(작업 선점·열 변경 요청), 관리(사용자·조직·Gitea·DB 접속·DB 환경), 알림 | 전원 |
| assetGit 서버 | 로그인(AD, 협력사는 자체 계정), Gitea 를 **로그인한 사람으로서** 호출(Sudo), 요청을 **파일 + PR** 로 바꿈, 감사 기록, 공지(화면 + assetTalk), 프로젝트 알림 메일 | — |
| Gitea | Git 저장소, PR·리뷰·보호 규칙, CODEOWNERS, Actions(파이프라인) | 개발자는 git 으로만, 화면은 assetGit |
| 실행기 `icam-db` | 개발 DB 작업: PR 검증, 기준·공용 반영, 관리 스크립트, 비교, 적재 | 파이프라인 |
| 실행기 `icam-prod` | 운용 DB 반출(운영 전용) | 파이프라인 |
| db 도구 | 저장소 `db/` 파일을 DB 에 넣고 검사(선점·원문 대조·INVALID·이력). 개발 PC·실행기 공통 | 개발자·파이프라인 |

### 1.3 DB 스키마 층 (③ 공용 + 개인 덧씌움, 확정 2026-12-22)

```mermaid
flowchart LR
  P[(운용 DB)] -- "데이터만, 가림<br/>db-prod-snapshot" --> S[(ICAM_SNAP)]
  S -- "같은 이름 열만" --> B[(ICAM 기준)]
  B -- "병합분 반영<br/>db-deploy-dev" --> B
  B -- "동기화·재적재" --> W[(ICAM_WORK 공용)]
  W -. "동의어" .-> M1[(ICAM_DEV01)]
  W -. "동의어" .-> M2[(ICAM_DEV02)]
  B -. "구조 기준" .-> C[(ICAM_CI)]
```

| 스키마 | 무엇이 있나 | 누가·무엇으로 바꾸나 | 직접 접속 |
|---|---|---|---|
| 운용 DB | 운영 데이터 | `db-deploy-prod`(릴리스 태그) | 운영 담당만 |
| `ICAM` 기준 | `dev` 에 병합된 것 = 개발 서버 웹이 쓰는 것 | `db-deploy-dev`(병합 뒤), 운용 재적재 | 배포 계정(파이프라인) |
| `ICAM_WORK` 공용 | 표·데이터·안정된 코드 1벌. 병합 전 **표 변경(V)·트리거** 는 여기 | 개발자 `db apply`(표 변경), `db-deploy-dev`(코드), 동기화·재적재 | 공용 작업 계정(개발자 PC 설정) |
| `ICAM_<아이디>` 개인 | **내가 고친 코드 오브젝트만**(프로시저·함수·패키지·뷰·타입). 나머지 이름은 `ICAM_WORK` 를 가리키는 개인 동의어. 데이터 없음 | 개발자 `db apply` / `db overlay` | 본인 |
| `ICAM_CI` | PR 검증용(적용 → 되돌리기 → 재적용 → 원상복구) | `db-pr`, CI 다시 채우기 요청 | 없음 |
| `ICAM_SNAP` | 운용 반출 파일을 넣는 곳 | `db-prod-snapshot` 만 | 없음 |

어디로 가나 (개발자가 `db apply` 할 때):

| 파일 | 개인 설정(`DB_ME`)이 있을 때 | 이유 |
|---|---|---|
| `db/objects/ICAM/procedure·function·package·package_body·view·type·type_body/*.sql` | **개인** `ICAM_<아이디>` | 남에게 새지 않음 |
| `db/objects/ICAM/trigger·synonym/*.sql` | **공용** `ICAM_WORK` (선점 필수) | 트리거는 공용 표에 붙음 |
| `db/changes/V…sql` | **공용** `ICAM_WORK` (선점 필수) | 데이터가 공용이라 표는 1벌 |

### 1.4 저장소 구조 (ICAM 저장소)

```
db/
  objects/ICAM/procedure/SP_SETTLE_SAVE.sql     ← 오브젝트 원문(파일 이름 = 오브젝트 이름)
  objects/ICAM/package/PK_SETTLE.sql
  objects/ICAM/package_body/PK_SETTLE.sql
  changes/V20261222090000__add_tb_settle_remark.sql   ← 표 변경(14자리 시각)
  changes/U20261222090000__add_tb_settle_remark.sql   ← 되돌리기 짝(필수)
  changes/V20261222093000__risk_drop_tb_settle_old.sql ← 파괴적 변경(DROP·TRUNCATE)은 risk 이름만 — dba 승인
  admin/A20261222100000__create_ICAM_DEV01.sql        ← 관리 작업(계정·스키마·권한) — dba 승인
  config/masking.txt                                  ← 가림 규칙 — dba 승인
  config/reload-exclude.txt                           ← 재적재 제외 표 — dba 승인
  seed/R__menu_codes.sql                              ← 기준 데이터(MERGE, 바뀔 때마다 다시 실행)
  tests/ICAM/SP_SETTLE_SAVE.sql                       ← 스모크 시험(그 오브젝트가 바뀌면 db-pr 이 실행·되돌림)
  meta/                                               ← 자동 생성(손대지 않음)
AGENTS.md · CLAUDE.md                                 ← AI 코딩 도구·사람 공통 규칙 — admins 승인
.gitattributes · .editorconfig                        ← UTF-8·LF 고정(원문 해시 대조가 틀어지지 않게)
.gitea/
  CODEOWNERS                                          ← 경로별 승인 팀
  workflows/db-pr.yml · db-deploy-dev.yml · db-admin.yml · db-work-compare.yml · db-prod-snapshot.yml
            db-drift.yml · db-overlay-report.yml · db-deploy-prod.yml
```

### 1.5 브랜치와 보호 규칙

```mermaid
gitGraph
  commit id: "main"
  branch dev
  commit id: "dev"
  branch feature/123-settle-remark
  commit id: "V/U + SP 수정"
  checkout dev
  merge feature/123-settle-remark id: "PR 병합 → 기준·공용 반영"
  checkout main
  merge dev id: "릴리스 v1.4.0"
```

| 브랜치 | 만드는 곳 | 병합 조건 |
|---|---|---|
| `feature/<이슈>-<설명>`, `fix/…` | `dev` 에서 | → `dev`: 승인 1, `db-pr / verify` 통과, 코드 소유자 승인 |
| `release/…` | `dev` 에서 | → `main`: `release`·`admins`·`db-approvers`·`dba` 중 승인 1, 최신 상태 |
| `hotfix/…` | `main` 에서 | → `main`, 이어서 `dev` 에도 |
| `dev`, `main` | 저장소 만들 때만 | 직접 푸시·강제 푸시 금지 |

보호 파일(`admins` 만 병합): `.gitea/workflows/**`, `.gitea/CODEOWNERS`, `db/tools/**`, `db/admin/**`, `db/config/**`

CODEOWNERS(승인 팀): `db/admin/**`·`db/config/**` → `dba`, `db/**` → `db-approvers`, `.gitea/**` → `admins`

### 1.6 팀과 권한

| 팀 | 권한 | 하는 일 |
|---|---|---|
| `developers` | 쓰기 | 브랜치·PR·이슈 |
| `db-approvers` | 쓰기 | `db/` 변경 PR 승인 |
| `dba` | 쓰기 | `db/admin`·`db/config` 승인, 운영 DB 반영 승인 |
| `admins` | 관리 | 보호 파일 병합, 저장소 설정 |
| `release` | 쓰기 | `main` 병합 승인, 릴리스 태그 |
| assetGit 관리자(PORTAL_ADMIN) | 화면 "관리" 메뉴 | 사용자·조직·Gitea 서버·DB 접속·DB 환경·요청 |

### 1.7 파이프라인(워크플로)

| 워크플로 | 언제 | 실행기 | 하는 일 |
|---|---|---|---|
| `db-pr` | PR 마다 | icam-db | `db/` 변경 없으면 통과. 있으면 `db verify`: CI 스키마 적용 → INVALID 검사 → 되돌리기(U) → 재적용 → 원상복구. 트리거·동의어는 공용 원문과 대조 |
| `db-deploy-dev` | `dev` 에 `db/objects`·`db/changes` 병합 | icam-db | 기준 `ICAM` 적용(저장소 밖 변경이면 멈춤) → 공용 `ICAM_WORK` 반영 → 개인 계정 권한 맞춤 |
| `db-admin` | `dev` 에 `db/admin` 병합 | icam-db | 관리 계정으로 A 스크립트 실행. `@work-op sync·reload` 지시가 있으면 공용 동기화·재적재 |
| `db-work-compare` | 화면 "원본과 비교" | icam-db | 기준 ↔ 공용 표·열·코드 차이 보고(읽기만) |
| `db-prod-snapshot` | `dev` 에 `…__prod_snapshot.sql` 병합 | icam-prod → icam-db | 운용 반출(가림) → 적재용 → 기준 → 공용 동기화 → 공용 재적재 |
| `db-drift` | 매일 06:00 (+ 수동) | icam-db (운영 대조는 icam-prod) | 기준 스키마 ↔ `dev` 원문 대조. 다르면 **흡수 PR**(`drift/dev` → `dev`)을 만들고 실패 → 공지. 공용 ↔ `dev` 는 경고만. 운영 ↔ `main` 은 변수 `DB_PROD_DRIFT=true` 일 때 보고만 |
| `db-overlay-report` | 매주 월 09:00 (+ 수동) | icam-db | 개인 스키마 덧씌움 현황. 14일(`DB_OVERLAY_DAYS`) 넘게 공용과 다른 덧씌움이 있으면 실패 → 공지 |
| `db-deploy-prod` | 릴리스 태그 `v*` 푸시 | icam-prod | 직전 `v*` 태그 → 이번 태그 사이 DB 변경을 운영에 넣음. 운영 원문이 직전 태그와 다르면 멈춤. 성공·실패 공지 |
| (`db-work-rebuild`) | 화면 "공용/CI 다시 채우기 요청" | icam-db (`db-admin`) | 따로 두지 않고 요청 PR 의 `-- @work-op rebuild WORK` / `rebuild CI` 지시로 `db-admin` 이 실행(동기화 + 전체 재적재, CI 는 동기화만) |
| `build`·`deploy-dev`·`deploy-prod` (웹 빌드·배포) | — | — | [미구현] ICAM 웹 빌드 방식 확정 뒤 |

---

## 2. 역할과 할 일 한눈에 보기

### 2.1 개발자

| 언제 | 할 일 | 어디서 |
|---|---|---|
| 처음 1번 | git 설치·저장소 받기, git 토큰 발급(내 설정), db 도구·설정 파일, 개인 스키마 요청(관리자에게), `db overlay sync`, 로컬 웹 `CURRENT_SCHEMA` | PC, assetGit 내 설정 |
| 매일 | 이슈 → 브랜치 → (표·트리거는 선점) → 수정 → `db apply` → 로컬 시험 → 푸시 → PR | PC, assetGit |
| PR 뒤 | `db-pr` 결과 확인·수정, 리뷰 반영 | assetGit PR 화면 |
| 표 변경 | 열 추가·삭제는 "열 추가·삭제 요청" 화면 또는 V/U 직접 작성. 호환 안 되는 변경은 미리 공지 | assetGit DB 형상 |
| 공지 받으면 | 재적재·동기화 중에는 공용 스키마 시험 멈춤. 끝나면 `db apply` 또는 `db overlay sync` | 알림 → 형상관리 공지, assetTalk |

### 2.2 관리자

| 역할 | 언제 | 할 일 | 어디서 |
|---|---|---|---|
| assetGit 관리자 | 처음 | 서버 배치, Gitea 설정 스크립트, 웹훅 연결, 실행기 등록, DB 접속 정보 | 서버, 관리 메뉴 |
| assetGit 관리자 | 사람이 바뀔 때 | 사용자 등록·승인·비활성, 팀 지정, 프로젝트 관리자·알림 메일 | 관리 → 사용자, 저장소 설정 |
| assetGit 관리자 | 수시 | 스키마 만들기 요청(공용·CI·개인·적재용), 공용 비교·동기화·재적재·**다시 채우기** 요청, 운용 재적재 요청 | 관리 → DB 환경 |
| assetGit 관리자·`dba` | 공지 "저장소 밖 DB 변경 발견" | 흡수 PR(`drift/dev`) 검토: 맞으면 병합, 아니면 닫고 되돌림. 원인(누가 직접 바꿨나) 확인 | PR 화면, 시나리오 O |
| `dba` | PR 올 때 | `db/admin`·`db/config` PR 검토·승인 (권한·용량·가림 규칙·실행 시각) | PR 화면 |
| `db-approvers` | PR 올 때 | `db/` PR 검토·승인 (V/U 짝, 호환성, 성능) | PR 화면 |
| `admins` | 보호 파일 PR | 승인 끝난 보호 파일 PR 병합 | PR 화면 |
| `release` | 릴리스 | `dev → main`, 태그 `v*`(= 운영 DB 반영 시작, 태그 보호로 release 팀만) | 저장소·릴리스 |

---

## 3. 시나리오별 절차

각 시나리오는 **상황 → [개발자] → [관리자] → [자동] → 확인** 순서다.

### A. 처음 구축 (관리자)

**상황**: 개발 서버에 assetGit 를 올리고 ICAM 저장소·DB 를 연결한다.

**[관리자]**

1. 서버 배치 — `deploy/assetgit/README.md` 대로 docker compose 한 벌(nginx·화면·서버·assetGit DB·Gitea·Gitea DB). HTTPS 인증서, AD 연결값, 메일(`SPRING_MAIL_HOST`), assetTalk(`ASSETTALK_WEBHOOK_URL`·`ASSETTALK_TOKEN`), 외부 주소(`ASSETGIT_PUBLIC_URL`).
2. Gitea 기본 설정 — 운영 스크립트를 순서대로:
   ```bash
   cd deploy/assetgit/ops
   ./00-admin-token.sh          # 임시 관리 토큰
   ./01-org-teams.sh            # 조직 icam, 팀 developers·db-approvers·admins·dba·release
   ./02-users.sh users.txt      # 사용자 일괄 등록(파일은 users.txt.example 참고)
   ./03-repos.sh                # 저장소(템플릿 포함)
   ./04-branch-protection.sh    # dev·main 보호 규칙(보호 파일·필수 검사·승인 팀)
   ./99-revoke-admin-token.sh   # 임시 토큰 회수
   ```
3. assetGit 화면 **관리 → Gitea 서버**: 주소·서비스 토큰 저장, 연결 시험.
4. **관리 → 조직**: `icam` 조직 웹훅 연결(서버가 비밀값을 넣음, 기본 `http://backend:8080/api/hooks/gitea`).
5. **관리 → Gitea 사이트 관리 → 실행기**: 등록 토큰 받아 `icam-db`(개발 DB 에 닿는 곳), `icam-prod`(운영 전용) 실행기 등록.
6. **관리 → DB 접속**: 시스템 `icam` 에 용도별 접속 정보 — `DEV`(기준 배포 계정), `ADMIN`(관리 계정), `READONLY`. 연결 시험 → **Actions 비밀값으로 반영**(`DB_DEV_*`, `DB_ADMIN_*`).
7. **관리 → DB 환경 → 스키마 만들기 요청**: `WORK`(ICAM_WORK), `CI`(ICAM_CI), `SNAP`(ICAM_SNAP) 를 하나씩 요청 → 각각 PR 생성.
8. 저장소 변수: `DB_DEV_SCHEMA_MAP=ICAM=ICAM`, `DB_WORK_SCHEMA_MAP=ICAM=ICAM_WORK`, `DB_CI_SCHEMA_MAP=ICAM=ICAM_CI`, `DB_ADMIN_SCHEMA_MAP=ICAM=ICAM`, `DB_PROD_SCHEMA_MAP=ICAM=ICAM`, `DB_SNAP_SCHEMA=ICAM_SNAP`, `DB_TOOLS_VERSION`.

**[관리자 — dba·admins]** 7의 PR 들: `dba` 승인 → `admins` 병합.

**[자동]** `db-admin` 이 관리 계정으로 `CREATE USER …` 실행 → 스키마 생김. assetGit 에서 `WORK`·`CI` 연결 시험 → 비밀값 반영(`DB_WORK_*`, `DB_CI_*`).

**확인**: 1.4 점검표(연계 문서) — 로그인, PR 에서 `db-pr` 통과, `db apply` 로 공용 반영, 병합 → 기준 반영·선점 해제·알림 메일.

---

### B. 사용자 정의 — 계정·팀·권한·알림

#### B-1. 새 개발자 입사 (사내 AD 계정)

**예시**: `dev05`(홍길동)가 ICAM 개발에 합류.

**[관리자]** 관리 → 사용자 → **사용자 추가**

| 항목 | 값 |
|---|---|
| 로그인 | `dev05` (AD 아이디) |
| 방식 | AD |
| 이메일 | 사내 메일 |
| 역할 | 일반(관리자 아님) |
| 팀 | `developers` (DB PR 승인자면 `db-approvers` 도) |

**[자동]** assetGit 사용자 + Gitea 계정 생성(Gitea 비밀번호는 임의값 — 개발자는 Gitea 비밀번호를 쓰지 않음), 이메일 양쪽 동기화.

**[개발자]** assetGit 로그인(AD 비밀번호) → C(개별 PC 준비)로.

#### B-2. 협력사 직원 (자체 계정)

**[관리자]** 관리 → 사용자 → 사용자 추가, 방식 **자체(LOCAL)**, 첫 비밀번호 지정 → 전달.
**[본인]** 로그인 → 내 설정 → Password 에서 바로 바꾼다. 잊으면 관리자가 같은 화면(Edit)에서 새 비밀번호를 정해 준다. 15분에 5번 틀리면 15분 잠긴다.
자체 계정이 로그인되는 곳: 사내 AD 가 없는 서버(`ASSETGIT_AUTH_MODE=accounts`, 모든 사용자가 자체 계정), 개발 환경(`local-accounts: true`). 2단계 인증은 [미구현: TOTP].

#### B-3. 퇴사·이동

**[관리자]** 관리 → 사용자 → 해당 사람 → 상태 **비활성**.
**[자동]** assetGit 로그인 거절, Gitea `prohibit_login`. 기록·커밋은 그대로 남는다. 개인 스키마 `ICAM_<아이디>` 는 J 절차로 지우기 요청(관리 스크립트 `DROP USER … CASCADE`).

#### B-4. 프로젝트 관리자 지정, 알림 메일

**예시**: `icam/icam-web` 저장소의 관리자를 `lead01` 로, 대표 메일로 PR·릴리스 알림.

**[관리자 또는 저장소 관리자]** 저장소 → 설정 →
- **접근**: 사용자 `lead01` 권한 **관리** (팀 단위면 팀 추가)
- **알림**: 받을 메일 `icam-dev@사내도메인`, 이벤트 `pull_request, release, workflow_run(실패만), push(dev·main)` → 저장 → **시험 보내기**

**[자동]** Gitea 웹훅이 오면 대표 메일 발송. 형상관리 공지(DB 재적재 등)는 별도로 화면 + assetTalk.

---

### C. 개별 PC 준비 (개발자)

**예시**: `dev01` 이 처음 개발 PC 를 준비한다.

**[관리자]** 관리 → DB 환경 → **개인 스키마 요청**: 용도 `ME`, 이름 `ICAM_DEV01`, 공용 `ICAM_WORK`, 첫 비밀번호(만들기 버튼) → PR. `dba` 승인 → `admins` 병합 → 첫 비밀번호를 `dev01` 에게 전달.

**[자동]** `db-admin` 이 실행:
```sql
CREATE USER ICAM_DEV01 IDENTIFIED BY ********;
GRANT CONNECT, RESOURCE TO ICAM_DEV01;
GRANT CREATE VIEW, CREATE SYNONYM, CREATE PROCEDURE, CREATE TYPE TO ICAM_DEV01;
-- ICAM_WORK 의 표·뷰·시퀀스·코드 권한을 계정에 직접(역할 아님)
```

**[개발자]**

1. 저장소 받기
   ```bash
   git clone https://<Gitea 주소>/icam/icam-web.git     # assetGit 저장소 화면의 복제 주소
   cd icam-web
   git config user.name "홍길동"; git config user.email "dev01@사내도메인"
   ```
   푸시 비밀번호 자리에는 **개인 git 토큰**(내 설정 → Access tokens 에서 발급)을 쓴다.
2. 첫 비밀번호 바꾸기 (본인 계정이라 직접 가능)
   ```sql
   ALTER USER ICAM_DEV01 IDENTIFIED BY <새 비밀번호>;
   ```
3. db 도구 설정 `~/.assetgit/db.properties` (저장소에 넣지 않는다)
   ```properties
   DB_DRIVER_DIR=C:/tibero/jdbc
   # 개인 덧씌움(코드 오브젝트)
   DB_ME_JDBC_URL=jdbc:tibero:thin:@<개발 DB>
   DB_ME_USER=ICAM_DEV01
   DB_ME_PASSWORD=<본인 비밀번호>
   DB_ME_SCHEMA_MAP=ICAM=ICAM_DEV01
   # 공용 작업(표 변경)
   DB_WORK_JDBC_URL=jdbc:tibero:thin:@<개발 DB>
   DB_WORK_USER=<공용 작업 계정>
   DB_WORK_PASSWORD=<…>
   DB_WORK_SCHEMA_MAP=ICAM=ICAM_WORK
   # 선점 확인
   ASSETGIT_URL=https://<assetgit 주소>
   ASSETGIT_SYSTEM=icam
   ASSETGIT_TOKEN=<Gitea 개인 토큰>
   ```
   `ASSETGIT_*` 가 없으면 도구가 선점 확인을 건너뛰고 경고만 한다 — 표 변경 선점이 지켜지지 않으므로 꼭 넣는다.
4. 개인 동의어 만들기
   ```bash
   db overlay sync
   # [OK] 동의어 새로 3,412개, 지움 0개
   ```
5. 로컬 ICAM 웹: 접속 계정 `ICAM_DEV01`, 접속 직후 `ALTER SESSION SET CURRENT_SCHEMA = ICAM_DEV01` (ICAM 소스 설정, 매퍼의 `ICAM.` 접두어 제거가 전제) [ICAM 쪽 작업].

**확인**: `db overlay status` → "덧씌운 오브젝트가 없습니다(모두 공용을 씁니다)". 로컬 웹 화면이 공용 데이터로 뜬다.

---

### D. 일상 개발 — 프로시저 수정 (가장 흔한 경우)

**예시**: 이슈 #123 "정산 저장 시 수수료 반올림 오류" — `SP_SETTLE_SAVE` 수정.

**[개발자]**

```bash
# 1) 브랜치 (dev 에서)
git switch dev && git pull
git switch -c feature/123-settle-round

# 2) (권고) 작업 선점: assetGit → DB 형상 → 작업 선점
#    ICAM / procedure / SP_SETTLE_SAVE / feature/123-settle-round
#    코드 오브젝트는 선점이 "권고" — 안 해도 되지만 하면 같이 고치는 사람이 보인다

# 3) 수정
code db/objects/ICAM/procedure/SP_SETTLE_SAVE.sql

# 4) 개인 스키마에 넣기
db apply
#  [INFO] 개인 스키마 동의어 맞춤: 새로 0개, 지움 0개
#  [OK]   db/objects/ICAM/procedure/SP_SETTLE_SAVE.sql  개인 스키마 ICAM_DEV01 에 적용 (84ms)
#  [WARN] 공용 스키마에서 이것을 부르는 SP_SETTLE_BATCH (PROCEDURE) 를 거쳐 시험하면 공용(바뀌기 전) 것이 불립니다 …
#  [OK]   INVALID 증가 없음

# 5) 로컬 웹에서 정산 저장 시험 → ICAM_DEV01.SP_SETTLE_SAVE(내 버전)가 불린다
#    같은 시간 dev02 의 로컬 웹은 ICAM_WORK.SP_SETTLE_SAVE(옛 버전) — 영향 없음
#    스모크 시험 파일 db/tests/ICAM/SP_SETTLE_SAVE.sql 이 있으면(없으면 만들기 권장, AGENTS.md 3장)
db test
#  [OK]   db/tests/ICAM/SP_SETTLE_SAVE.sql  스모크 시험 통과(2문장, 되돌림)

# 6) 커밋·푸시
git add db/objects/ICAM/procedure/SP_SETTLE_SAVE.sql
git commit -m "#123 정산 수수료 반올림 수정"
git push -u origin feature/123-settle-round

# 7) PR: assetGit → 저장소 → PR → 새 PR (feature/123-settle-round → dev)
```

**[자동]** `db-pr`: 위험 구문·계약 검사 → CI 스키마에 적용 → INVALID 검사 → 스모크 시험(되돌림) → 원상복구. 서버가 PR 에 DB 변경 분석(선점자·종류)을 붙인다.

> `db apply`·`db-pr` 이 막는 것(AGENTS.md 2장): SP 에 **새로 늘어난** `COMMIT`·`ROLLBACK`·`PRAGMA AUTONOMOUS_TRANSACTION`·동적 `DROP/TRUNCATE`(원래 있던 것은 통과, 꼭 필요하면 `-- @lint-allow commit: 사유`).
> 파라미터·반환형·패키지 명세가 바뀌면 **경고**("호출 계약 변경") — 화면·배치 호출부를 같은 PR 에서 고쳤는지 검토자가 본다.

**[관리자 — db-approvers]** PR 검토 → 승인. **[개발자]** 병합.

**[자동]** 병합 뒤
1. `db-deploy-dev`: 기준 `ICAM` 에 적용 → 공용 `ICAM_WORK` 에도 적용.
2. 선점 해제(웹훅), 대표 메일(설정 시).
3. `dev01` 의 다음 `db apply` 때 `ICAM_DEV01.SP_SETTLE_SAVE` 가 공용과 같아졌으므로 자동으로 풀린다:
   `[INFO] ICAM_DEV01.SP_SETTLE_SAVE 은 공용과 같아(반영 끝) 덧씌움을 풀었습니다.`

---

### E. DB 정의 변경 — 열 추가 (호환)

**예시**: `TB_SETTLE` 에 `REMARK VARCHAR2(200 CHAR)` 추가 + `SP_SETTLE_SAVE` 에서 저장.

**방법 1 — 화면 요청 (권장)**

**[개발자]** assetGit → DB 형상 → 작업 선점 → **열 추가·삭제 요청**

| 항목 | 값 |
|---|---|
| 저장소 | `icam-web` |
| 표 | `TB_SETTLE` |
| 변경 | 열 추가 |
| 열 / 형식 | `REMARK` / `VARCHAR2(200 CHAR)` |
| 기본값 / NOT NULL | 비움 / 끔 → **호환** |
| 설명 | 정산 비고 |
| 사유 | #124 정산 비고 입력 |

**[자동]** 브랜치 `feature/db-col-add-tb-settle-remark` 에 V/U 짝 커밋 + PR:
```sql
-- V20261222124325__add_tb_settle_remark.sql
ALTER TABLE ICAM.TB_SETTLE ADD (REMARK VARCHAR2(200 CHAR));
COMMENT ON COLUMN ICAM.TB_SETTLE.REMARK IS '정산 비고';

-- U20261222124325__add_tb_settle_remark.sql
ALTER TABLE ICAM.TB_SETTLE DROP COLUMN REMARK;
```

**[개발자]** 그 브랜치를 받아 프로시저도 함께 고친다:
```bash
git fetch && git switch feature/db-col-add-tb-settle-remark
# (필수) 작업 선점: ICAM / table / TB_SETTLE — 표 변경은 선점 필수
code db/objects/ICAM/procedure/SP_SETTLE_SAVE.sql
db apply
#  [OK] db/changes/V20261222124325__add_tb_settle_remark.sql  적용 1문장   → 공용 ICAM_WORK
#  [INFO] 개인 스키마 계정들에 ICAM_WORK 권한 0건 …(새 표가 아니면 0)
#  [OK] db/objects/ICAM/procedure/SP_SETTLE_SAVE.sql  개인 스키마 ICAM_DEV01 에 적용
git commit -am "#124 정산 비고 저장" && git push
```

**방법 2 — 직접 작성**: 같은 내용의 `V…`·`U…` 파일을 손으로 만든다. 번호는 14자리 시각(`yyyyMMddHHmmss`), 설명은 영문·숫자·`_`.

**[자동]** `db-pr`: CI 에서 V → INVALID → **U → V 재적용**(되돌리기가 실제로 되는지) → 원상복구.
**[관리자 — db-approvers]** 검토 포인트: U 가 V 를 정확히 되돌리는지, `INSERT … VALUES`(열 목록 없음)·`SELECT *` 를 쓰는 코드가 없는지 [확인 필요 T-D].
**[자동]** 병합 → 기준 적용, 공용은 이력 보고 건너뜀(이미 넣음).

> 공용에 바로 들어가도 안전한 이유: NULL 허용 열 추가는 기존 SQL 을 깨지 않는다. 그래서 다른 개발자는 영향을 받지 않는다.

---

### F. DB 정의 변경 — 열 삭제·형식 변경 (호환 안 됨)

**예시**: `TB_SETTLE.OLD_FEE` 삭제, `FEE_AMT` 를 `NUMBER(15,2)` → `NUMBER(18,4)`.

한 번에 하지 않고 **나눠서** 한다:

| 단계 | PR | 내용 | 공용에 미치는 영향 |
|---|---|---|---|
| 1 | 열 추가 | `FEE_AMT_NEW NUMBER(18,4)` 추가(E 와 같음) | 없음 |
| 2 | 코드 전환 | 프로시저·매퍼가 새 열을 읽고 쓰게 + 데이터 옮기는 V(`UPDATE … SET FEE_AMT_NEW = FEE_AMT`, 모든 행이므로 파일에 `-- @lint-allow no-where: 새 열로 옮기기`) | 없음(코드는 개인에서 시험) |
| 3 | 옛 열 삭제 | 화면 요청 "열 삭제" `FEE_AMT` (되돌리기용 형식 `NUMBER(15,2)` 입력) → `V…__risk_drop_tb_settle_fee_amt.sql` **"호환 안 됨" PR**, dba 승인 | **있음** — 공지 |

**[개발자]** 3단계 전에:
- 작업 선점 `ICAM/table/TB_SETTLE`(필수)
- PR 체크리스트: 공용 사용자에게 일시·영향 공지, 이 열을 쓰는 코드가 모두 바뀌었는지, 지운 데이터는 U 로 돌아오지 않음 확인

**[관리자 — db-approvers]** 호환 안 됨 PR 은 공지·코드 전환 PR 병합 여부를 보고 승인. **병합 시각을 정해** 병합.

> 기본값 없는 `NOT NULL` 열 추가도 호환 안 됨으로 표시된다(열을 적지 않는 INSERT 가 깨짐). 기본값을 주거나, NULL 허용으로 추가 → 데이터 채움 → 다음 PR 에서 NOT NULL.

---

### G. DB 정의 변경 — 새 표·인덱스·시퀀스

**예시**: 새 표 `TB_SETTLE_LOG` + 시퀀스 `SQ_SETTLE_LOG` + 인덱스.

**[개발자]**
```sql
-- db/changes/V20261223100000__create_tb_settle_log.sql
CREATE TABLE ICAM.TB_SETTLE_LOG (
  LOG_ID     NUMBER(18)  NOT NULL,
  SETTLE_ID  NUMBER(18)  NOT NULL,
  MSG        VARCHAR2(400 CHAR),
  REG_DT     DATE DEFAULT SYSDATE,
  CONSTRAINT PK_TB_SETTLE_LOG PRIMARY KEY (LOG_ID)
);
CREATE SEQUENCE ICAM.SQ_SETTLE_LOG;
CREATE INDEX ICAM.IX_TB_SETTLE_LOG_01 ON ICAM.TB_SETTLE_LOG (SETTLE_ID);

-- db/changes/U20261223100000__create_tb_settle_log.sql
DROP TABLE ICAM.TB_SETTLE_LOG PURGE;
DROP SEQUENCE ICAM.SQ_SETTLE_LOG;
```
```bash
db apply
#  [OK]   V20261223100000__create_tb_settle_log.sql  적용 3문장        → 공용
#  [INFO] 개인 스키마 계정들에 ICAM_WORK 권한 12건을 주었습니다.         → 모든 개인 계정에 직접 권한
#  [INFO] 개인 스키마 동의어 맞춤: 새로 2개                              → 내 ICAM_DEV01 에 TB_SETTLE_LOG·SQ_SETTLE_LOG 동의어
```

**[자동]** 다른 개발자는 다음 `db apply`(또는 `db overlay sync`) 때 동의어가 생긴다. 병합 뒤 `db-deploy-dev` 가 기준에 만들고, 공용 반영 뒤 권한을 다시 맞춘다.

> 기본정보(코드·메뉴 행)는 `db/seed/R__설명.sql` 에 `MERGE` 로 둔다. 파일이 바뀔 때마다 `db apply`(공용)·`db-deploy-dev`(기준·공용)·`db-deploy-prod` 가 다시 실행하고, `db-pr` 은 **두 번 실행**해 멱등한지 본다. 행을 지울 때는 seed 에서 빼는 것으로 안 지워지므로 V/U(`DELETE … WHERE …`)로.

---

### H. 패키지·호출 연쇄 시험

**예시 1 — 패키지 본문만 수정**: `PK_SETTLE` 본문(`package_body/PK_SETTLE.sql`)만 바꿈.
**[개발자]** `db apply` → 도구가 명세(`package/PK_SETTLE.sql`)도 개인 스키마에 함께 넣는다:
`[INFO] 본문을 덧씌우려고 명세도 개인 스키마에 넣었습니다.`

**예시 2 — 호출하는 쪽까지 시험**: 화면이 `SP_SETTLE_BATCH`(공용) → `SP_SETTLE_SAVE`(내가 고침) 순으로 부른다. `SP_SETTLE_BATCH` 는 공용에 있으므로 **공용(옛) `SP_SETTLE_SAVE`** 를 부른다(D 의 경고).
**[개발자]** 호출자도 덧씌운다(파일을 고치지 않아도 됨):
```bash
db overlay add ICAM/procedure/SP_SETTLE_BATCH
#  [OK] 개인 스키마 ICAM_DEV01 에 적용
```
이제 `ICAM_DEV01.SP_SETTLE_BATCH` → 이름 찾기 → `ICAM_DEV01.SP_SETTLE_SAVE`(내 버전).
시험이 끝나면 `db overlay clean --all` 로 정리하거나, 공용과 같으면 다음 `db apply` 때 자동으로 풀린다.

---

### I. 두 사람이 같은 오브젝트를 고칠 때

**예시**: `dev01`(feature/123)과 `dev02`(feature/130)가 둘 다 `SP_SETTLE_SAVE` 수정.

| 시각 | dev01 | dev02 | 결과 |
|---|---|---|---|
| 09:00 | 선점 `SP_SETTLE_SAVE` | | |
| 09:30 | `db apply` → `ICAM_DEV01` | | dev01 만 영향 |
| 10:00 | | `db apply` | `[WARN] dev01 님도 고치는 중입니다(feature/123). 병합 때 겹치지 않게 미리 이야기하세요.` → **ICAM_DEV02 에 적용은 된다** |
| 14:00 | PR 병합 | | 기준·공용 = dev01 버전 |
| 15:00 | | PR | Git 충돌 → dev02 가 `dev` 를 받아 합친 뒤 다시 `db apply`·푸시 |

> 코드 오브젝트는 개인 스키마로 분리돼서 **서로 시험을 깨지 않는다.** 선점은 "누가 고치는지 보이게" 하는 용도(권고).
> **표·트리거**는 공용이라 선점이 필수다. 남이 선점한 표의 V 를 `db apply` 하면 거절된다.

---

### J. 관리 작업 — 스키마·계정·권한

**예시**: 적재용 스키마 `ICAM_SNAP` 만들기 / 퇴사자 개인 스키마 지우기.

**[관리자]**
- 만들기: 관리 → DB 환경 → 스키마 만들기 요청 → 용도(`WORK`·`CI`·`ME`·`SNAP`), 이름, 테이블스페이스, 비밀번호(→ 저장소 비밀값으로만) → **PR 만들기**
- 그 밖의 관리 작업(지우기·권한 변경): 저장소에 `db/admin/A<14자리>__설명.sql` 을 PR 로
  ```sql
  -- db/admin/A20261223090000__drop_ICAM_DEV05.sql
  DROP USER ICAM_DEV05 CASCADE;
  ```

**[관리자 — dba]** 검토: 권한이 충분하고 과하지 않은지, 테이블스페이스. 승인.
**[관리자 — admins]** 병합(`db/admin` 은 보호 파일).
**[자동]** `db-admin` 이 관리 계정으로 실행, 이력(`DB_CHANGE_HISTORY`, 종류 A). 같은 A 파일은 두 번 실행하지 않는다. 비밀번호 자리(`${ME_SCHEMA_PW}` 등)는 실행할 때 비밀값으로 채우고 기록에 남기지 않는다.

> 같은 용도 요청 PR 이 열려 있으면 새 요청을 거절한다(비밀값 자리가 용도마다 하나라 덮이지 않게).

---

### K. 공용 작업 스키마 운영 — 비교·동기화·재적재

**예시**: 공용 `ICAM_WORK` 가 기준 `ICAM` 과 어긋났고, 시험 데이터도 지저분해졌다.

**[관리자]** 관리 → DB 환경 → 공용 작업 스키마 운영 → 저장소 `icam-web` 선택

1. **원본과 비교** (읽기만, 즉시 실행)
   ```
   [WARN] 표 TB_CODE_NEW 가 원본(ICAM)에만 있습니다.
   [WARN] TB_SETTLE.FEE_RATE 열이 원본에만 있습니다(NUMBER(5,2)).
   [INFO] TB_SETTLE.REMARK 열은 공용에만 있습니다(병합 전 V 변경일 수 있음, 지우지 않음).
   [WARN] PROCEDURE SP_CODE_GET 원문이 원본과 다릅니다.
   ```
2. **원본 동기화 요청** → 사유 입력 → PR(`db/admin/A…__work_sync.sql`, 내용은 `-- @work-op sync` 지시뿐)
3. **데이터 재적재 요청** → 대상 표(비우면 `db/config/reload-exclude.txt` 를 뺀 전체), 사유 → PR(`-- @work-op reload ALL`)
4. **공용 다시 채우기 요청** → 동기화 + 전체 재적재를 한 번에(PR `…__work_rebuild.sql`, `-- @work-op rebuild WORK`). 공용 스키마를 새로 만든 직후(시나리오 J 다음)나 크게 어긋났을 때
5. **CI 다시 채우기 요청** → `ICAM_CI` 구조·코드만 원본에 맞춤(`-- @work-op rebuild CI`, 변수 `DB_CI_SCHEMA_MAP` 필요). `db-pr` 이 "CI 스키마 정리 실패"로 계속 깨질 때

**[자동 — 공지]** 요청하는 순간 **형상관리 공지**(알림 화면·머리글 배지) + **assetTalk**: "요청: 공용 작업 스키마 데이터 재적재 …".

**[관리자 — dba]** 실행 시각·영향 확인 → 승인. **[admins]** 병합 → **공지** "병합됨, 곧 실행 — 사용을 멈추세요".

**[자동]** `db-admin`:
- 동기화: 원본에만 있는 표는 구조만 만들고(제약·인덱스 없음), 열은 NULL 허용으로 추가, 원문이 다른 코드는 원본 것으로. 공용에만 있는 것은 지우지 않음.
- 재적재: 표마다 외래키·트리거 끔 → `DELETE` → 같은 이름 열만 `INSERT … SELECT` → 커밋. 실패한 표는 되돌리고 계속. 끝나면 **시퀀스를 원본 값 이상으로** 올림.
- 끝나면 **공지** "db-admin 실행 끝(또는 실패)".

**[개발자]** 공지를 받으면 재적재 중 시험을 멈추고, 끝난 뒤 `db apply`(또는 `db overlay sync`). 공용에만 있던 시험 데이터는 사라진다.

---

### L. 운용 데이터 재적재 (운용 → 개발 → 공용)

**예시**: 분기 초, 운용 데이터로 개발 환경을 새로 채운다.

**[관리자 — 사전 준비, 한 번]**
- `db/config/masking.txt` — 개인정보 열 가림 규칙 (**개인정보 담당 확인**)
  ```
  TB_CUST.CUST_NM    PARTIAL                 # 홍길동 → 홍*동
  TB_CUST.RRN        FIXED    000000-0000000
  TB_CUST.TEL_NO     PHONE                   # 끝 4자리만
  TB_CUST.EMAIL      EMAIL                   # user123@test.invalid
  TB_CUST.MEMO       NULL
  ```
- `db/config/reload-exclude.txt` — 항상 빼는 큰 표
  ```
  TB_LOGIN_LOG       # 접속 로그
  TB_BATCH_HIST      # 배치 이력
  ```
  (둘 다 PR → `dba` 승인 → `admins` 병합)
- `ICAM_SNAP` 스키마(J), 운영 전용 실행기 `icam-prod` 와 `DB_PROD_*` 비밀값 [확인 필요: 둘 곳]

**[관리자]** 관리 → DB 환경 → **운용 데이터 재적재 요청** → 사유 → PR(`…__prod_snapshot.sql`)
**[자동 — 공지]** 요청 공지(화면 + assetTalk): "기준 스키마(개발 서버 웹)와 공용 작업 스키마 데이터가 운용 데이터로 바뀝니다. 업무 외 시간에 실행".
**[관리자 — dba·개인정보 담당]** 가림 규칙이 지금 운용 DB 의 개인정보 열을 모두 담는지, 실행 시각 → 승인. **[admins]** 업무 외 시간에 병합.

**[자동]** `db-prod-snapshot`

| 단계 | 실행기 | 하는 일 | 멈추는 조건 |
|---|---|---|---|
| 1 반출 | icam-prod | 운용 DB 에서 **데이터만**, 가림을 SELECT 안에서 적용 → `<표>.snap.gz` + `manifest.txt`(행 수·시퀀스 값). 제외 표 빼기 | 가림 규칙 파일 없음, 규칙의 표·열이 운용에 없음 |
| 2 전달 | — | 실행 산출물(1일 보관) | |
| 3 적재 | icam-db | `ICAM_SNAP` 에 표 다시 만들고 넣기 | 파일 손상 |
| 4 기준 | icam-db | `ICAM_SNAP` → `ICAM` 같은 이름 열만, 시퀀스는 운용 값 이상 | 표 실패 |
| 5 공용 | icam-db | `ICAM` → `ICAM_WORK` 동기화 → 재적재(제외 목록 적용) | 동기화 실패 |
| 6 정리 | icam-db | 반출 파일 지움 | |

**[자동 — 공지]** 병합 때·끝날 때 공지.
**[개발자]** 끝난 뒤 `db apply` 또는 `db overlay sync`. 개인 스키마에는 데이터가 없어 따로 할 일 없음.

> **구조는 옮기지 않는다.** 개발 DB 구조의 원본은 저장소(`dev`)다. 운용 구조로 덮으면 병합됐지만 아직 배포 안 된 변경이 사라진다.

---

### M. 릴리스·운영 반영, 긴급 수정

**릴리스 (예: v1.4.0)**

**[관리자 — release]**
1. `dev → main` PR(또는 `release/1.4.0`) → `release`·`admins`·`db-approvers`·`dba` 중 승인 → 병합
2. 저장소 → 릴리스 → 새 릴리스 `v1.4.0`(태그), 변경 요약
3. **[자동]** 태그 `v1.4.0` 이 만들어지면 `db-deploy-prod`(운영 전용 실행기): 직전 태그(예: `v1.3.2`) → `v1.4.0` 사이 DB 변경을 `db deploy --target DB_PROD` 로 넣는다.
   - 운영 원문이 `v1.3.2` 원문과 다르면(저장소 밖 변경) 아무것도 넣지 않고 멈춤 → 공지 "운영 DB 반영 실패".
   - 승인은 앞 단계에서 끝난다: DB 변경 PR 은 코드 소유자(`db-approvers`·`dba`) 승인, 태그는 assetGit 서비스 계정만 만들 수 있고(태그 보호 `v*`), assetGit 운영 반영 요청을 요청자 아닌 `release`·`admins` 팀원이 승인해야 만들어진다.
   - 끝나면 공지 "운영 DB 반영 끝". 첫 운영 반영 전에는 기준 태그(운영과 같은 상태)를 하나 만들어 둔다.

**긴급 수정 (예: 운영 정산 오류)**

**[개발자]** `main` 에서 `hotfix/140-settle-null` → 수정 → `db apply`(개인 스키마) 시험 → PR(→ `main`).
**[관리자 — release·dba]** 승인 → 병합 → 운영 반영.
**[개발자]** 같은 수정을 `dev` 에도 PR(체리픽) — 안 하면 다음 릴리스에서 되돌아간다.

---

### N. 문제가 생겼을 때

| 증상 (db 도구 메시지) | 원인 | [개발자] 할 일 | [관리자] 할 일 |
|---|---|---|---|
| `표 변경은 선점이 필요합니다 … ICAM/table/TB_SETTLE 를 선점하세요` | V 스크립트가 바꾸는 표(ALTER·CREATE·DROP·TRUNCATE TABLE, CREATE INDEX … ON, COMMENT ON)는 선점 필수 | 작업 선점 화면에서 `ICAM / table / TB_SETTLE` 선점 | — |
| `선점하지 않았습니다 … ICAM/trigger/TR_X 를 선점하세요` | 트리거·동의어는 공용이라 선점 필수 | 선점 | — |
| `dev02 님이 선점 중입니다(feature/130)` (표) | 남이 같은 표 변경 중 | dev02 와 조율, 순서 정하기 | 필요하면 선점 정리 |
| `작업 스키마의 지금 원문이 기준과도, 내가 마지막에 넣은 것과도 다릅니다` | 공용 트리거·동의어를 남이 바꿈 | 확인 뒤 `--force` 또는 조율 | — |
| `INVALID 가 늘었습니다: ICAM_DEV01.SP_X …` | 내 변경이 다른 오브젝트를 깨뜨림 | 오류 줄 보고 수정 → 다시 `db apply` | — |
| `컴파일 오류: 12:5 PLS-…` | 문법·권한 | 수정. 공용 표 권한이면 `db overlay sync` 뒤 관리자에게 | 개인 계정 직접 권한 확인 |
| 개인 스키마가 꼬였다 | 시험하다 남은 덧씌움 | `db overlay status` → `db overlay clean --all` → `db overlay sync` | — |
| 공용 코드를 실수로 바꿨다 | — | `db restore ICAM/procedure/SP_X --target DB_WORK`(기준 원문으로) | — |
| `db-pr` 실패: `되돌리기 짝 U… 이 없습니다` | U 파일 빠짐 | U 추가 커밋 | — |
| `db-pr` 실패: `이미 올라간 변경 스크립트는 고치지 않습니다` | 병합된 V 를 고침 | 되돌리고 새 V 로 | — |
| `[commit] COMMIT 문이 1곳 늘었습니다` | SP 안에 커밋을 넣음 | 빼고 부르는 쪽에서 커밋. 배치처럼 꼭 필요하면 `-- @lint-allow commit: 사유` | 사유 검토 |
| `[destructive] DROP COLUMN 문은 V…__risk_설명.sql …` | 데이터가 사라지는 변경 | 파일 이름을 `V…__risk_…`(U 도 같은 이름)로 | `dba` 승인 |
| `[no-where] WHERE 없는 UPDATE` | 모든 행 변경 | WHERE 추가, 모든 행이 맞으면 `-- @lint-allow no-where: 사유` | 사유 검토 |
| `[contract] 파라미터·반환형이 바뀌었습니다` (경고) | 호출 계약 변경 | 화면·배치 호출부를 같은 PR 에서 고침 | 호환성 검토 |
| `스모크 시험 실패: 문장 2: ORA-20001 …` | 시험 기대값과 다름 | SP 또는 시험 고치기 | — |
| `두 번째 실행 실패(멱등하지 않음)` | seed 에 그냥 INSERT | `MERGE … WHEN NOT MATCHED THEN INSERT` 로 | — |
| `db-deploy-dev` 멈춤: `대상의 지금 원문이 직전 저장소 원문과 다릅니다(저장소 밖 변경)` | 누군가 기준 스키마를 직접 바꿈 | — | 흡수 PR(지금 DB 원문을 파일로) 만들어 맞춘 뒤 다시 실행, 원인 확인 |
| 공지 "저장소 밖 DB 변경 발견" | 누군가 기준 스키마(또는 운영)를 직접 바꿈 | — | 시나리오 O |
| 공지 "오래된 개인 스키마 덧씌움" | 병합 안 한 채 남은 시험 | 실행 기록에서 내 스키마 이름 확인 → 병합하거나 `db overlay clean --all` | — |
| 재적재 공지 "실행 실패" | 표 하나 실패(NOT NULL 열 등) | — | 실행 기록 확인, 실패한 표는 그대로 있음. 고친 뒤 표 지정 재적재 |

### O. 매일·매주 점검 — 저장소 밖 변경, 남은 덧씌움

**예시 1**: 누군가 DB 도구로 기준 스키마 `ICAM.SP_SETTLE_CALC` 를 직접 고쳤다.

**[자동]** 다음 날 06:00 `db-drift`:
```
[ERROR] db/objects/ICAM/procedure/SP_SETTLE_CALC.sql  DB_DEV 원문이 저장소(HEAD)와 다릅니다(저장소 밖 변경). 37줄: …
[ERROR] db/objects/ICAM/function/FN_TMP_X.sql         DB_DEV 에만 있습니다(출처 없는 오브젝트).
[INFO]  DB_DEV ↔ 저장소(HEAD): 같음 812, 다름 1, 저장소에만 0, 스키마에만 1 (뷰·동의어는 대조 안 함), 흡수 파일 2개
```
→ DB 원문을 파일로 쓴 **흡수 PR** `[DB 변경] 저장소 밖 변경 흡수 (db-drift)`(`drift/dev` → `dev`)를 만들고, 실패로 끝나 **공지 + assetTalk** "저장소 밖 DB 변경 발견". 열린 흡수 PR 이 있으면 브랜치만 갱신한다.

**[관리자 — dba·관리자]**
- 맞는 변경(급해서 직접 고침)이면: 고친 사람에게 확인 → 흡수 PR 에 커밋 하나 더해 `db-pr` 을 돌리고(워크플로 토큰으로 만든 PR 은 자동으로 안 돎) → 승인·병합.
- 잘못된 변경이면: 흡수 PR 을 닫고 `db-deploy-dev` 다시 실행(또는 `dev` 원문으로 되돌리는 PR) → 다음 날 대조로 확인.
- 저장소에만 있는 것(밖에서 지움)은 파일을 지우지 않았다. 지울지 다시 넣을지 정해 PR.
- 어느 쪽이든 직접 바꾼 계정의 권한을 확인한다(4A.5 권한 회수).

공용 `ICAM_WORK` 대조는 병합 전 트리거·V 가 섞여 있어 **경고만** 남긴다(흡수 안 함). 운영 대조는 변수 `DB_PROD_DRIFT=true` 일 때 운영 전용 실행기에서 보고만(운영 흡수는 hotfix 로).

**예시 2**: dev02 가 3주 전에 `SP_REPORT_X` 를 개인 스키마에서 시험하고 PR 을 안 올렸다.

**[자동]** 월요일 09:00 `db-overlay-report`:
```
[ERROR] ICAM_DEV02.SP_REPORT_X [PROCEDURE] 21일 전: 14일 넘게 덧씌운 채입니다. 병합하거나 db overlay clean --all 로 푸세요.
[INFO]  ICAM_DEV01.PK_SETTLE [PACKAGE, PACKAGE BODY] 2일 전: 공용과 같음 → db overlay clean 으로 정리
```
→ 공지 "오래된 개인 스키마 덧씌움". **[개발자 dev02]** PR 을 올리거나 `db overlay clean --all`. 지우는 것은 도구가 하지 않는다.

---

## 4. 명령·화면 요약

### 4.1 db 도구 (개발자)

| 명령 | 하는 일 |
|---|---|
| `db apply [--dry-run] [--force]` | 내 브랜치 변경 넣기(코드 → 개인, 표·트리거 → 공용), 같아진 덧씌움 자동 정리 |
| `db test [--target DB_ME]` | 바뀐 오브젝트의 스모크 시험(`db/tests`) 실행, 끝나면 되돌림 |
| `db diff [--all] [--target DB_ME]` | 파일 ↔ DB 원문 비교 |
| `db restore ICAM/procedure/SP_X [--target …]` | 기준 브랜치 원문으로 되돌리기 |
| `db overlay sync` | 개인 동의어 맞추기 |
| `db overlay status` | 덧씌운 것, 공용과 같은지 |
| `db overlay clean [--all]` | 공용과 같아진 것(또는 전부) 정리 |
| `db overlay add ICAM/<종류>/<이름>` | 바꾸지 않은 오브젝트도 덧씌우기(호출 연쇄 시험) |

파이프라인 전용: `verify`, `deploy`, `admin`, `schema-diff`, `snapshot-export`, `snapshot-import`, `drift [--absorb]`, `overlay-report [--days 14]`.

### 4.2 assetGit 화면

| 메뉴 | 누가 | 하는 일 |
|---|---|---|
| 프로젝트 → 저장소 | 전원 | 코드·커밋·브랜치·이슈·PR·파이프라인·프로젝트·위키·릴리스·활동·설정 |
| 조직 | 전원 | 저장소·구성원·팀·패키지 |
| 알림 → 저장소 알림 / **형상관리 공지** | 전원 | Gitea 알림 / DB 재적재·동기화 공지(assetTalk 와 같은 내용) |
| 내 설정 | 전원 | 프로필·이메일·SSH·GPG·토큰 안내 |
| DB 형상 → 작업 선점 | 개발자 | 선점, **열 추가·삭제 요청** |
| 관리 → 사용자 / 조직 / Gitea 사이트 관리 / Gitea 서버 | 관리자 | 계정·팀·실행기·크론·시스템 웹훅 |
| 관리 → DB 접속 | 관리자 | 용도별 접속 정보, 비밀값 반영 |
| 관리 → DB 환경 | 관리자 | 스키마 만들기·**개인 스키마** 요청, **원본 비교·동기화·재적재·다시 채우기(공용·CI)·운용 재적재** 요청 |

---

## 5. 남은 일

| 항목 | 상태 |
|---|---|
| 실제 Tibero 시험: 개인 동의어 컴파일(T-A), 직접 권한(T-B), 이름 찾기 순서(T-C), 재적재·반출 시간(T-F~H) | [확인 필요] |
| 위험 구문·계약 검사, 스모크 시험, `db/seed`, 조회 전용 계정(RO) | 구현(2026-12-24) — 기존 ICAM 원문 2,932개에 검사를 돌려 오탐 확인 [확인 필요] |
| assetTalk 실제 연동 방식(지금은 웹훅 JSON) | [확인 필요] |
| 가림 규칙 실제 열 목록(개인정보 담당) | [확인 필요] |
| 운영 전용 실행기 `icam-prod`·운용 DB 비밀값 위치 | [확인 필요] |
| ICAM 로컬 웹 `CURRENT_SCHEMA`·매퍼 `ICAM.` 접두어 제거 | ICAM 쪽 작업 |
| `db-drift`·`db-overlay-report`·`db-deploy-prod` 워크플로, 공용·CI 다시 채우기 | 구현 — 실제 Tibero·실행기에서 [확인 필요] (Gitea 태그 보호 API·흡수 PR 푸시 권한 포함) |
| 웹 `build`·`deploy-dev`·`deploy-prod` 워크플로 | [미구현] (ICAM 웹 빌드 방식 확정 뒤) |
| 협력사 자체 계정 2단계 인증 | [미구현] |

## 근거 문서

- [assetgit_ICAM_개발환경_연계.md](assetgit_ICAM_개발환경_연계.md) — 연계 절차, 공용·개인 결정(2부), 재적재 결정 R1~R5(2.10)
- [DB_형상관리방안_3단계.md](DB_형상관리방안_3단계.md) — 공용 작업 스키마 규칙, 4A 모든 DB 작업은 assetGit 로
- [assetgit_구성방안.md](assetgit_구성방안.md) — 팀·보호 규칙·구축 순서
- `deploy/assetgit/README.md`, `deploy/assetgit/ops/` — 서버 배치·Gitea 설정 스크립트
