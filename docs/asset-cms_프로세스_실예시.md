# asset-cms 프로세스 실제 예시 — 개발 PC 구성부터 운영 반영까지

> 대상 독자: 대상 시스템 개발자, 개발 리더·DB 승인자, 릴리스 담당, asset-cms 관리자. Git 기본 명령(clone·commit·push)을 안다고 가정한다.
> 예시는 대상 시스템 `ICAM`(기준 스키마 `ICAM`, 저장소 `icam/icam-web`)으로 썼다. 다른 시스템은 이름만 바꿔 읽는다.
> 사람·업무·값은 설명용 가상 예시다. 서버 주소·비밀번호는 적지 않는다.
> 관련 문서: [업무 절차](asset-cms_업무절차.md) · [초기 설정 → 배포 따라 하기](asset-cms_초기설정_배포_따라하기.md) · [기능 목록](asset-cms_기능목록.md)

---

## 1. 등장인물과 예시 업무

| 사람 | 아이디 | Gitea 팀 | 이 예시에서 하는 일 |
|---|---|---|---|
| 개발자 A | `dev01` | `developers` | 업무 #2481 담당 |
| 개발자 B | `dev02` | `developers` | 다른 업무(#2475)를 먼저 병합 |
| DB 승인자 | `lead01` | `db-approvers` | `db/` 변경 PR 승인 |
| DBA | `dba01` | `dba` | 위험 변경·관리 요청 승인 |
| 릴리스 담당 | `rel01` | `release` | `dev` → `main`, 운영 반영 요청 |
| 운영 승인자 | `lead01` | `release` 또는 `admins` | 운영 반영 승인(요청자와 다른 사람) |
| 관리자 | `adm01` | `admins` | 보호 파일 병합, 공용 스키마 운영 |

**업무 #2481 "수수료 계산 개선"**

1. 정산 표 `TB_SETTLE` 에 열 `FEE_RATE` 를 더한다(표 변경).
2. 프로시저 `SP_SETTLE_CALC` 가 그 열로 수수료를 계산하게 고친다(코드 변경).
3. 화면에 수수료율을 보여 준다(웹 소스).

---

## 2. 전체 아키텍처

```mermaid
flowchart LR
  subgraph PC["개발자 PC (dev01)"]
    ED["편집기 · Claude Code<br/>(AGENTS.md 규칙)"]
    GIT["git (저장소 1개)"]
    SQLT["SQL 도구 · 로컬 웹"]
  end
  subgraph CMS["asset-cms 서버 (docker 한 벌)"]
    WEB["asset-cms 화면<br/>선점 · 요청 · PR · 공지"]
    GT["Gitea<br/>조직 icam / 저장소"]
    RUN["실행기 db-dev<br/>db 도구 · JDBC 드라이버"]
  end
  subgraph DEVDB["작업 서버 (개발 DB)"]
    ME[("ICAM_DEV01<br/>개인: 고친 코드만")]
    WK[("ICAM_WORK<br/>공용: 표 · 데이터 · 코드")]
    CI[("ICAM_CI<br/>PR 검사용")]
    BASE[("ICAM<br/>기준 = dev 브랜치")]
  end
  subgraph PRD["운영망"]
    RUNP["실행기 db-prod"]
    PROD[("운영 ICAM")]
  end
  ED --> GIT
  GIT -- "push / fetch (내 계정)" --> GT
  WEB <--> GT
  GT -- "push · PR · 병합 · 태그" --> RUN
  RUN -- "db-me" --> ME
  RUN -- "db-me (표 변경)" --> WK
  RUN -- "db-pr" --> CI
  RUN -- "db-deploy-dev" --> BASE
  RUN -- "db-deploy-dev" --> WK
  GT -- "태그 v*" --> RUNP --> PROD
  SQLT -- "개인 스키마 계정" --> ME
  ME -. "동의어" .-> WK
```

| 구성 | 원칙 |
|---|---|
| 개발자 PC | **git·편집기·SQL 도구만**. db 도구·DB 접속 파일·공용/운영 접속 정보를 두지 않는다 |
| DB 에 넣는 주체 | **실행기만**(push·PR·병합·태그가 신호). 사람이 SQL 도구로 `CREATE OR REPLACE` 하지 않는다 |
| 개인 스키마 | 내가 고친 코드만. 나머지는 공용(`ICAM_WORK`)을 가리키는 동의어라 표·데이터는 공용 한 벌 |
| 서버 배치 | 개인·공용·관리 계정은 같은 서버. 개발(기준)·CI·운영은 다른 서버여도 됨(관리 → DB 접속 정보 → 서버 배치) |

---

## 3. 브랜치 관리

### 3.1 브랜치와 보호 규칙

| 브랜치·태그 | 만드는 사람 | 용도 | 보호 |
|---|---|---|---|
| `feature/<이슈>-<설명>` | 개발자 | 업무 1개 = 브랜치 1개 | 본인 push. push 하면 `db-me` |
| `dev` | (처음 한 번) 관리자 | 통합 개발 = **기준 스키마 `ICAM` 의 원본** | 직접 push·강제 push 금지. PR + 승인 1 + 코드 소유자 승인 + 필수 검사 `db-pr` |
| `release/<날짜>` (선택) | 릴리스 담당 | 운영 후보 동결 | `main` 으로 PR |
| `main` | (처음 한 번) 관리자 | 운영에 나갈 소스 | 직접 push 금지. `release`·`admins`·`db-approvers`·`dba` 승인만 인정, 뒤처진 브랜치 병합 금지 |
| `hotfix/<이슈>-<설명>` | 개발자 | 운영 긴급 수정 | `main` 으로 PR, 이어서 `dev` 로도 |
| 태그 `v<버전>` | **asset-cms 서비스 계정만**(승인된 운영 반영 요청) | **운영 DB 반영 시작** | 태그 보호 `v*` |

공통 규칙:
- 새 커밋을 push 하면 받은 승인이 풀린다(다시 승인).
- 보호 파일(`.gitea/**`·`db/admin/**`·`db/config/**`·CODEOWNERS)은 `admins`(`db/admin`·`db/config` 는 `dba` 도) 승인이 필요하다.
- 병합 방식은 **스쿼시**를 권한다(업무 1개 = `dev` 커밋 1개).

### 3.2 코드 소유자(누가 승인하나)

| 바뀐 경로 | 승인 팀 |
|---|---|
| `db/**` (오브젝트·변경·기준 데이터·시험) | `db-approvers` |
| `db/changes/V…__risk_…` (DROP·TRUNCATE 등) | `dba` (+ `db-approvers`) |
| `db/admin/**`, `db/config/**` | `dba` |
| `.gitea/**`, `AGENTS.md`, `CLAUDE.md`, `.gitattributes`, `.gitignore` | `admins` |
| 그 밖(웹 소스) | 아무 `developers` 1명 |

### 3.3 한눈에 보기

```mermaid
gitGraph
  commit id: "기준선"
  branch dev
  checkout dev
  commit id: "기준선 반영"
  branch feature/2475-report
  checkout feature/2475-report
  commit id: "B: 보고서 SP"
  checkout dev
  merge feature/2475-report id: "#2475 병합"
  branch feature/2481-fee-rate
  checkout feature/2481-fee-rate
  commit id: "A: 열 추가 V/U"
  commit id: "A: SP 수정 + 시험"
  merge dev id: "dev 받아오기"
  commit id: "A: 리뷰 반영"
  checkout dev
  merge feature/2481-fee-rate id: "#2481 병합(스쿼시)"
  checkout main
  merge dev id: "운영 후보"
  commit id: "v2026.12.31" tag: "v2026.12.31"
```

---

## 4. 개발 PC 준비 (처음 한 번)

asset-cms 관리자가 계정·팀·개인 스키마를 준비해 두면 개발자는 아래만 한다.

| 순서 | 할 일 | 어디서 |
|---|---|---|
| 1 | 로그인 → 추가 정보 입력 → 승인 대기 | asset-cms |
| 2 | SSH 키 등록(또는 git 토큰) | asset-cms → 내 설정 |
| 3 | 개인 스키마 이름·첫 비밀번호 받기(관리자에게서 직접) | `ICAM_DEV01` |
| 4 | 저장소 받기 | PC |
| 5 | SQL 도구에 개인 스키마 접속 추가, 비밀번호 바로 바꾸기 | PC |

```bash
git config --global user.name  "개발자A"
git config --global user.email "<회사 메일>"
git clone <Gitea 주소>/icam/icam-web.git
cd icam-web
git switch dev
```

```sql
-- SQL 도구(개인 스키마 계정)에서, 처음 한 번
ALTER USER ICAM_DEV01 IDENTIFIED BY "<새 비밀번호>";
```

저장소 모양(견본에서 온 것):

```text
icam-web/
├── AGENTS.md · CLAUDE.md          # AI·사람 공통 규칙 (admins 승인)
├── .gitattributes · .editorconfig # UTF-8 · LF
├── .gitea/                        # 워크플로 · CODEOWNERS (보호 파일)
├── src/ ...                       # 웹 소스
└── db/
    ├── objects/ICAM/procedure/SP_SETTLE_CALC.sql   # 1파일 1오브젝트 (현재 원문)
    ├── changes/V20261228093000__add_fee_rate.sql   # 표·데이터 변경 (+ U 짝)
    ├── seed/R__code_fee.sql                        # 기준 데이터 (멱등)
    ├── tests/ICAM/SP_SETTLE_CALC.sql               # 스모크 시험
    ├── admin/  config/                             # 화면 요청으로만 생김
```

로컬 웹을 띄울 때 DB 접속은 **개인 스키마 계정**만 쓴다(접속 값은 PC 환경변수나 IDE 실행 설정에 두고 커밋하지 않는다).

---

## 5. 실제 예시: 업무 #2481 따라가기

### 5.1 1일차 오전 — 업무 시작

**① 이슈와 선점 (asset-cms)**

- 저장소 → 이슈 #2481 "수수료 계산 개선", 담당 `dev01`.
- DB 형상 → **작업 선점**: `TABLE ICAM.TB_SETTLE`(필수), `PROCEDURE ICAM.SP_SETTLE_CALC`(권장).
  - 다른 사람이 이미 잡았으면 선점자·브랜치가 보인다 → 그 사람과 조율한다.
- DB 형상 → 선점 행의 **열 추가 요청**: `FEE_RATE NUMBER(5,4) NULL` → asset-cms 가 V/U 짝을 만들어 준다(직접 써도 된다).

**② 브랜치 (PC)**

```bash
git switch dev
git pull
git switch -c feature/2481-fee-rate
```

### 5.2 1일차 — 고치고 push

**③ 변경 파일**

```sql
-- db/changes/V20261228093000__add_fee_rate.sql
ALTER TABLE ICAM.TB_SETTLE ADD (FEE_RATE NUMBER(5,4) NULL);

-- db/changes/U20261228093000__add_fee_rate.sql   (되돌리기 짝)
ALTER TABLE ICAM.TB_SETTLE DROP COLUMN FEE_RATE;
```

```sql
-- db/objects/ICAM/procedure/SP_SETTLE_CALC.sql  (스키마 이름은 기준 이름 ICAM. 으로)
CREATE OR REPLACE PROCEDURE ICAM.SP_SETTLE_CALC (p_settle_id IN NUMBER, o_fee OUT NUMBER) AS
  v_amt  NUMBER;
  v_rate NUMBER;
BEGIN
  SELECT AMT, NVL(FEE_RATE, 0.01) INTO v_amt, v_rate FROM ICAM.TB_SETTLE WHERE SETTLE_ID = p_settle_id;
  o_fee := ROUND(v_amt * v_rate);
END;
/
```

```sql
-- db/tests/ICAM/SP_SETTLE_CALC.sql   (끝나면 도구가 되돌린다)
INSERT INTO ICAM.TB_SETTLE (SETTLE_ID, AMT, FEE_RATE) VALUES (-1, 1000, 0.02);
DECLARE v_fee NUMBER;
BEGIN
  ICAM.SP_SETTLE_CALC(-1, v_fee);
  IF NVL(v_fee, -1) <> 20 THEN RAISE_APPLICATION_ERROR(-20001, '수수료 기대 20, 실제 ' || v_fee); END IF;
END;
/
```

**④ 커밋·push**

```bash
git add db/ src/
git diff --cached
git commit -m "#2481 수수료율 열 추가, 수수료 계산 SP 수정"
git push -u origin feature/2481-fee-rate
```

**⑤ [자동] `db-me` (push 한 사람 = dev01 기준)**

| 단계 | 하는 일 | 결과 |
|---|---|---|
| 검사 | 위험 구문(SP 안 COMMIT·동적 DDL, WHERE 없는 UPDATE/DELETE 등), V/U 짝, 선점 | 통과 |
| 표 변경 | `V…__add_fee_rate` → **공용 `ICAM_WORK`** (`ICAM.` → `ICAM_WORK.` 로 바꿔 넣음) | 모두에게 열이 보임(호환 변경이라 안전) |
| 코드 | `SP_SETTLE_CALC` → **개인 `ICAM_DEV01`** (동의어를 내 오브젝트로 덧씌움) | 나만 새 로직 |
| 시험 | `db/tests/ICAM/SP_SETTLE_CALC.sql` 을 개인 스키마에서 실행 후 되돌림 | 통과 |

결과 보기: asset-cms → 저장소 → 파이프라인 → `db-me`.

**⑥ 내 스키마로 시험 (PC)**

```sql
-- SQL 도구, ICAM_DEV01 로 접속
DECLARE v NUMBER; BEGIN SP_SETTLE_CALC(1001, v); DBMS_OUTPUT.PUT_LINE(v); ROLLBACK; END;
/
```

- 로컬 웹도 `ICAM_DEV01` 로 접속해 화면을 확인한다.
- 다른 개발자는 계속 공용 코드(옛 `SP_SETTLE_CALC`)를 쓰므로 영향이 없다.
- 단 **데이터는 공용 한 벌**이다. 시험 데이터는 되돌리기(ROLLBACK)를 기본으로 한다. 커밋한 데이터는 모두에게 보인다.

### 5.3 실패하는 경우 (예)

| 상황 | `db-me`·`db-pr` 메시지(요지) | 고치는 법 |
|---|---|---|
| SP 에 `COMMIT` 을 새로 넣음 | 위험 구문: commit | 지운다. 꼭 필요하면 `-- @lint-allow commit: 사유` (검토자가 봄) |
| `TB_SETTLE` 선점 없이 V push | 선점 필요 | asset-cms 에서 선점 후 다시 push |
| 열을 `NOT NULL`(기본값 없음)로 추가, `MODIFY`, 이름 바꾸기, `__risk_` 파일 | 경고: 공용 작업 스키마에 넣지 않았습니다(병합 때 넣음) | 개인 시험은 못 함 → PR 에서 `db-pr`(CI 스키마) 결과로 확인, 병합 전 팀에 알림. 가능하면 NULL 허용·기본값으로 바꿔 호환 변경으로 |
| SP 에 열 목록 없는 `INSERT INTO 표 VALUES (…)` 를 새로 씀 | 경고 `insert-columns` | 열 목록을 적는다 |
| 브랜치를 버렸는데 push 한 V 가 공용에 남음 | 14일 뒤 `db-drift` 가 작업자·브랜치와 함께 경고 | PR 을 마무리하거나 U 로 되돌린다 |
| U 짝 없음 | 되돌리기 짝 없음 | `U<같은 시각>__…` 추가 |
| 시험 실패 | `-20001 수수료 기대 20, 실제 10` | 로직 수정 → push |
| SQL 도구로 SP 를 직접 `CREATE OR REPLACE` 함 | 다음 날 `db-drift` 가 "저장소 밖 변경" 흡수 PR·공지 | 하지 않는다. 저장소 파일 → push |

### 5.4 2일차 — 다른 사람 변경 받아오기

개발자 B 의 #2475 가 `dev` 에 병합됐다(기준·공용에 반영됨).

```bash
git fetch origin
git merge origin/dev          # 충돌이 나면 고친 뒤 커밋
git push                      # → db-me 가 개인 스키마를 다시 맞춤
```

- 내가 덧씌운 오브젝트 중 공용과 같아진 것은 `db-me` 가 자동으로 정리한다(동의어로 되돌림).
- 내 덧씌움을 모두 풀고 싶으면: 파이프라인 → `db-me` → 실행(`action=clean`).

### 5.5 PR — `feature/2481-fee-rate` → `dev`

**⑦ PR 만들기 (asset-cms → 저장소 → PR 만들기)**

본문에 쓸 것: 이슈 번호, 바꾼 것(표·코드·화면), 시험 방법·결과, 호환성(새 열 NULL 허용), 배포 순서 영향.

**⑧ [자동] `db-pr` — CI 스키마 `ICAM_CI` 에서**

```text
V 적용 → 오브젝트 적용 → INVALID 확인 → 스모크 시험(되돌림)
 → U 로 되돌리기 → V 다시 적용(되돌리기 짝 검증) → CI 원상복구
 + 공용 원문 대조, 호출 계약 변경 경고
```

PR 화면 **DB 변경 분석** 탭에 V/U 짝·필요한 승인 팀(`db-approvers`)·선점 상태가 나온다.
필수 검사 `db-pr / verify` 가 통과해야 병합 버튼이 켜진다.

**⑨ 리뷰·승인**

- `lead01`(db-approvers) 가 SQL·시험을 보고 승인 또는 변경 요청.
- 변경 요청을 반영해 push 하면 승인이 풀리고 `db-me`·`db-pr` 가 다시 돈다 → 다시 승인.

**⑩ 병합(스쿼시) → [자동] `db-deploy-dev`**

| 순서 | 하는 일 |
|---|---|
| 1 | 기준 스키마 `ICAM` 의 원문이 직전 `dev` 와 같은지 확인(저장소 밖 변경이면 멈춤) |
| 2 | `ICAM` 에 V·오브젝트·기준 데이터 적용, 이력 `DB_CHANGE_HISTORY` 기록 |
| 3 | 공용 `ICAM_WORK` 에도 반영(이미 들어간 V 는 건너뜀) → 개인 계정 권한 |
| 4 | 선점 자동 해제, 형상관리 공지 |

이제 모든 개발자의 개인 스키마가 동의어로 새 `SP_SETTLE_CALC` 를 쓴다. `dev01` 의 덧씌움은 다음 `db-me` 때 공용과 같아져 정리된다.

### 5.6 운영 반영 — 릴리스

**⑪ 운영 후보 (`rel01`)**

```text
asset-cms → 저장소 → PR 만들기: dev → main        (동결이 필요하면 release/2026.12.31 를 dev 에서 만들어 → main)
승인: release (DB 변경이 있으면 코드 소유자 db-approvers 도)
병합
```

**⑫ 운영 반영 요청 (`rel01`) → 승인 (`lead01`) = 운영 반영 시작**

```text
rel01:  asset-cms → 저장소 → 운영 반영 → 운영 반영 요청
        태그 v2026.12.31, 반영 내용 "#2481 수수료율 열 추가·SP_SETTLE_CALC 수정"
        → 지금 main 커밋(예: 9f3c2a1e7b)이 고정된다. 이후 main 이 움직여도 이 커밋만 나간다
lead01: asset-cms → 저장소 → 운영 반영 → 승인 (rel01 본인은 승인 버튼이 없다. 반려는 사유 필수)
        → asset-cms 가 9f3c2a1e7b 에 태그 v2026.12.31 을 만든다(주석에 요청자·승인자)
```

태그를 저장소 → 릴리스·태그 화면이나 git 으로 직접 만들면 거부된다(태그 보호: asset-cms 서비스 계정만). 그래서 태그가 있으면 곧 승인 기록이 있다(감사 기록 `RELEASE_REQUEST`·`RELEASE_APPROVE`, 형상관리 공지).

**⑬ [자동] `db-deploy-prod` (운영망 실행기 `db-prod`)**

| 순서 | 하는 일 |
|---|---|
| 1 | 직전 태그(예: `v2026.12.15`) → 이번 태그 사이의 DB 변경만 고른다 |
| 2 | 운영 원문이 직전 태그와 같은지 확인. 다르면(운영에서 직접 고친 흔적) **멈춤** |
| 3 | V → 오브젝트 → 기준 데이터 순으로 운영 `ICAM` 에 적용, 이력 기록 |
| 4 | 성공·실패 공지 |

웹(화면) 배포 워크플로는 아직 없다(웹 빌드 방식 확정 후).

### 5.7 긴급 수정 — hotfix

운영에서 수수료가 틀리게 나온다(#2490).

```bash
git fetch origin
git switch -c hotfix/2490-fee-round origin/main
# 고치고
git commit -am "#2490 수수료 반올림 수정"
git push -u origin hotfix/2490-fee-round     # → db-me (개인 스키마에서 확인)
```

```text
PR hotfix/2490-fee-round → main → 승인(release·db-approvers) → 병합
→ 운영 반영 요청 v2026.12.31.1 → 다른 사람 승인 → 태그 → db-deploy-prod
→ 같은 수정을 dev 로도 PR (빠뜨리면 다음 릴리스에서 되살아남)
```

---

## 6. 관리 작업 예시 (DB 를 사람이 직접 만지지 않는다)

모두 **asset-cms 요청 → `db/admin` PR → 승인 → 병합 → `db-admin` 실행** 이다.

| 상황 | 화면 | 승인 | 실행 |
|---|---|---|---|
| 신규 개발자 `dev03` | 관리 → DB 환경 → 개인 스키마 요청 | dba | `ICAM_DEV03` 생성, 동의어·권한 |
| 공용 스키마 처음 만들기 | 스키마 만들기 요청 → **공용 처음 복제 요청** | dba | 기준 → 공용 통째로(데이터는 `db/config/data-rules.txt`) |
| 공용 데이터가 망가짐 | 데이터 재적재 요청(표 지정 가능) | dba | 기준 → 공용 데이터 다시 넣기 |
| 공용이 기준과 어긋남 | 원본과 비교 → 원본 동기화 요청 / 공용 다시 채우기 | dba | 표·열 추가, 코드 맞춤 (+ 데이터) |
| 운영 데이터로 개발 갱신 | 운용 데이터 재적재 요청 | dba | 운영 반출(가림) → 기준 → 공용 |
| 퇴사 | 개인 스키마 삭제 요청, 사용자 중지 | dba·admins | 스키마·권한 회수 |

---

## 7. 하루 루틴 요약 (개발자)

| 때 | 할 일 |
|---|---|
| 업무 시작 | 이슈 확인 → **선점** → `dev` 에서 `feature/<이슈>-<설명>` |
| 고칠 때 | 저장소 파일만 고친다(`db/objects`·`db/changes`·`db/tests`). 스키마 이름은 기준 이름(`ICAM.`) |
| 확인 | **push** → `db-me` 결과 → 개인 스키마로 SQL 도구·로컬 웹 시험 |
| 매일 | `git fetch` → `git merge origin/dev` → push |
| 끝 | PR → `db-pr` 통과 → 승인 → 스쿼시 병합 → 선점 자동 해제 |
| 하지 않는 것 | SQL 도구로 오브젝트 직접 고치기, 공용·기준·운영 접속, 접속 정보 커밋, 이미 병합된 V/U 고치기, 강제 push |

---

## 8. 아직 없는 것 (이 흐름에서 알아 둘 점)

| 항목 | 지금 | 영향 |
|---|---|---|
| 개인 데이터 분리 | 표·데이터는 공용 한 벌 | 커밋한 시험 데이터·내 SP 의 데이터 변경이 다른 사람에게 보임 → 되돌리기 기본 |
| 운영 승인 기록 | 구현: 운영 반영 요청 → 요청자 아닌 `release`·`admins` 팀원 승인 → asset-cms 가 태그 | [확인 필요] API 로 만든 태그가 `db-deploy-prod` 를 시작하는지 |
| 실행 중 끊김 처리 | 구현: V·U·관리 스크립트는 실행 전 "실행 중"을 기록, 끝 기록이 없으면 결과 불명으로 멈춤 | DBA 가 대상 DB 를 확인 → 관리 → DB 환경 → 실행 결과 확인 처리 → PR(운영은 `main` + 운영 반영 요청·승인) |
| 덧씌움 충돌 감지 | 공용과 같아진 것만 자동 정리 | 내가 덧씌운 뒤 공용이 바뀌면 `dev` 받아오기(5.4)로 맞춘다 |
| 웹 빌드·배포 워크플로, git 토큰 발급 화면, 첫 비밀번호 전달 방법 | 미구현 | 웹은 기존 방식으로 배포 |
