# asset-cms 따라 하기 — 초기 설정부터 운영 배포까지

> 작성 2026-12-24 · 대상 독자: asset-cms 를 처음 세우는 관리자·DBA, 그 위에서 개발하는 대상 시스템 개발자·승인자·릴리스 담당
>
> 순서대로 한 줄씩 하면 서버 설치 → 대상 시스템 등록 → 개발자 준비 → 개발 → 운영 배포까지 끝나도록 정리했다.
> 각 단계의 이유·상세는 [업무 절차](asset-cms_업무절차.md), 서버 명령은 [deploy/asset-cms/README.md](../deploy/asset-cms/README.md).
>
> `ICAM` 은 **예시**다(첫 대상 시스템, Tibero). 자리표시: `<시스템>` 시스템 아이디(예 `icam`), `<기준>` 기준 스키마(예 `ICAM`), `<아이디>` 사용자 아이디(예 `dev01`).
> 접속 주소·계정·비밀번호는 이 문서·저장소·채팅에 적지 않는다. 모두 서버의 `secrets/` 와 asset-cms 화면(암호화 저장)에만 둔다.
>
> 표시: **[자동]** asset-cms·파이프라인이 함 · **[미구현]** 아직 없음 · **[확인 필요]** 실제 환경에서 시험 전

---

## 한눈에 보기

| 단계 | 몇 번 | 누가 | 끝났다는 표시 |
|---|---|---|---|
| **A. 서버 설치** | asset-cms 전체에서 한 번 | 관리자 | asset-cms 로그인, Gitea 연결 시험 성공, 실행기 2개 Idle |
| **B. 대상 시스템 준비** | 시스템마다 한 번 | 관리자·DBA | 조직·팀 5개, 저장소, DB 접속 시험·딕셔너리 점검 통과, 공용·CI 스키마, 기준선 병합 |
| **C. 개발자 준비** | 사람마다 한 번 | 관리자 → 개발자 | `db-me` sync 성공, SQL 도구로 개인 스키마 접속 |
| **D. 개발 → 개발 DB 배포** | 작업마다 | 개발자 → 승인자 | PR 병합, `db-deploy-dev` 성공, 선점 해제 |
| **E. 운영 배포** | 릴리스마다 | 릴리스 담당 → 다른 승인자 | 운영 반영 요청·승인 → 태그 `v…`, `db-deploy-prod` 성공 공지 |

```mermaid
flowchart LR
  A[A. 서버 설치<br/>한 번] --> B[B. 대상 시스템 준비<br/>시스템마다]
  B --> C[C. 개발자 준비<br/>사람마다]
  C --> D[D. 개발 → 개발 DB<br/>작업마다]
  D --> E[E. 운영 배포<br/>릴리스마다]
  D -. 반복 .-> D
```

---

## A. 서버 설치 (관리자, 한 번)

| # | 할 일 | 어디서 | 확인 |
|---|---|---|---|
| A1 | Docker·compose 설치, `deploy/asset-cms` 를 `/data/asset-cms` 로 복사 | asset-cms 서버(Linux) | `docker compose version` |
| A2 | `.env` 작성, `secrets/` 비밀값 생성(DB 비밀번호·웹훅·**마스터 키**), 사내 인증서 | 서버 | 마스터 키는 백업과 **다른 곳**에 따로 보관 |
| A3 | 대상 DB 종류별 JDBC 드라이버 jar 를 `/opt/jdbc` 에 둠(예: Tibero jar) | 서버 | 상용 드라이버는 이미지에 넣지 않는다 |
| A4 | `docker compose up -d gitea-db gitea` → 서비스 계정·토큰 → `secrets/gitea_service_token` | 서버 | `docker compose ps gitea` healthy |
| A5 | `docker compose up -d` (proxy·web·backend·cms-db·백업) | 서버 | 로그에 `Started AssetCmsApplication` |
| A6 | 첫 로그인(AD) → 첫 관리자 승인 | asset-cms 화면 | 머리글에 "관리" 메뉴 |
| A7 | **관리 → Gitea 서버**: API 주소·복제 주소·웹훅 비밀값 → 연결 시험 → 저장 | 화면 | 연결 시험 성공 |
| A8 | 실행기 등록 토큰(Gitea 사이트 관리 → Actions → Runners, **전역**) → `secrets/runner_token`·`runner_db_token` → `docker compose --profile runner up -d runner-build runner-db` | Gitea 화면 → 서버 | Runners 화면에 `db-dev` 라벨 실행기 Idle |
| A9 | `db-tools.jar` 를 Gitea 패키지 `platform/generic/db-tools/<버전>` 으로 올림 | 관리자 → Gitea | 패키지 화면에 버전 |
| A10 | 운영 DB 반영용 실행기(라벨 `db-prod`)를 운영망에 설치 | 운영망 | **[확인 필요: 위치]** 운영 쪽 협의 |

A 단계는 대상 시스템이 몇 개든 한 번만 한다.

---

## B. 대상 시스템 준비 (관리자·DBA, 시스템마다)

### B1. 대상 시스템 등록

**관리 → 대상 시스템 → 새 시스템**: 시스템 아이디(`icam`, 바꿀 수 없음) · 이름 · Gitea 조직(비우면 아이디) · 견본 저장소(비우면 `icam-template`) · 대상 DB 종류(Tibero / Oracle / PostgreSQL[준비 중] / 비움)

**[자동]** 조직이 없으면 만들고 팀 5개(`developers`·`db-approvers`·`admins`·`dba`·`release`)를 만든다.
확인: 조직 화면에 팀 5개.

### B2. 사용자 등록

**관리 → 사용자**: AD 또는 LOCAL 계정 추가 → 조직의 팀에 넣기(개발자 `developers`, 승인자 `db-approvers` …).
아이디는 개인 스키마 이름이 되므로 **바꾸지 않는다**(`dev01` → `ICAM_DEV01`). LOCAL 첫 비밀번호는 본인에게만 직접.

### B3. 대상 저장소

| 경우 | 하는 법 |
|---|---|
| 새로 시작 | **프로젝트 → 새 저장소**(시스템 선택, "견본 사용") — 규칙 파일·워크플로·CODEOWNERS 가 함께 들어온다 **[확인 필요: T8 `$REPO_OWNER` 바뀜]** |
| 기존 이력 있음 | 서버 `ORG=icam ops/03-repos.sh create icam-web "설명"` → 기존 이력 push → `ops/03-repos.sh after-push icam-web` → 견본 파일을 PR 로 넣기 |
| 공통 | `ops/04-branch-protection.sh icam-web` 또는 저장소 설정: `dev`·`main` 보호, 필수 검사 `db-pr`, 태그 `v*` 는 **asset-cms 서비스 계정만**(스크립트가 토큰 주인을 넣는다. 이미 `release` 팀 규칙이 있으면 바꾼다) |

### B4. DB 접속 등록 → 연결 시험 → 딕셔너리 점검

DBA 가 대상 DB 에 계정을 미리 만들어 둔다(배포용 `DEV`, 관리용 `ADMIN`, 조회용 `READONLY`, 운영 `PROD`).

**관리 → DB 접속 정보 → 추가**: 시스템·용도·DB 종류·JDBC 주소·계정·비밀번호 → 저장

| 순서 | 버튼 | 보는 것 |
|---|---|---|
| 1 | **시험** | 연결 성공: 제품·버전·계정 |
| 2 | **딕셔너리 점검** (스키마에 `<기준>` 입력) | db 도구가 쓰는 딕셔너리 뷰 11개의 열이 모두 OK, DDL 추출(TABLE·INDEX·SEQUENCE·VIEW) OK, 오브젝트 수. 읽기 전용 조회만 하고 행 내용은 가져오지 않음 |
| 3 | **반영** | 저장소(또는 조직) Actions 비밀값 `<접두어>_JDBC_URL·_USER·_PASSWORD` 로 들어감 |

| 4 | 화면 위쪽 **서버 배치** | 용도마다 서버 A·B… 표시. 관리 계정과 공용(WORK)이 다른 서버면 **오류** — 주소를 고친다. 개발(DEV)·CI 가 다른 서버면 안내만(복제·다시 채우기가 느려짐) |

서버를 나눌 때: 개인·공용 스키마와 관리 계정은 한 서버(작업 서버)에 둔다. 개발(기준)·CI·운영은 다른 서버여도 된다.
같은 서버는 JDBC 주소를 똑같이 적는다(IP·호스트명 섞지 않기). 개발·CI 가 다른 서버면 그 접속도 **반영**해야 `db-admin` 이 읽는다.

딕셔너리 점검에서 **부족·실패**가 나오면 그 줄(뷰·없는 열·오류)을 asset-cms 담당에게 넘긴다. 그 DB 종류에서 db 도구가 실패할 곳이다.
(Tibero 의 `ALL_SYNONYMS` 대상 소유자 열 이름 차이는 이미 자동 선택하도록 고쳤다.)

저장소 → 설정 → **Actions 변수**(ICAM 예):

```
DB_DEV_SCHEMA_MAP=ICAM=ICAM        DB_WORK_SCHEMA_MAP=ICAM=ICAM_WORK    DB_CI_SCHEMA_MAP=ICAM=ICAM_CI
DB_ADMIN_SCHEMA_MAP=ICAM=ICAM      DB_PROD_SCHEMA_MAP=ICAM=ICAM         DB_ME_SCHEMA_MAP=ICAM=ICAM_{ID}
DB_SNAP_SCHEMA=ICAM_SNAP           DB_TOOLS_VERSION=0.1.0
```

### B5. 공용·CI 스키마 만들기

**관리 → DB 환경 → 스키마 만들기 요청**: `WORK`(`<기준>_WORK`), `CI`(`<기준>_CI`), (운용 데이터를 받을 때) `SNAP`

```
요청 → PR(db/admin/A…__create_<스키마>.sql) → dba 승인 → admins 병합
  → [자동] db-admin: CREATE USER / GRANT
  → B4 처럼 WORK·CI 접속 등록 → 시험 → 반영
```

구조·데이터 채우기 — **처음 복제** (스키마마다 한 번) [확인 필요: 실제 Tibero]

1. `db/config/data-rules.txt` 를 정한다(견본에 예시). 표마다 `ALL`(전체)·`NONE`(구조만)·`WHERE 조건`·`SKIP`(만들지 않음). 아무 줄에도 맞지 않는 표는 구조만.
   예: `* ALL` + 큰 LOB 표 `NONE` + 로그 표 `WHERE LOG_DT >= SYSDATE - 30` + 날짜 붙은 백업 표 `SKIP`. 이 파일 PR 은 dba 승인.
2. **관리 → DB 환경 → 공용 처음 복제 요청**(CI 는 **CI 처음 복제 요청**, 데이터 없음) → PR → dba 승인 → admins 병합
3. **[자동]** `db-admin`: 시퀀스 → 표(제약) → 데이터 → 인덱스 → 외래키 → 뷰 → 코드 → 동의어 → 다시 컴파일. 실행 기록 첫머리에 데이터 크기 추정, 끝에 실패 목록.
4. 실행 기록의 "복제하지 않았습니다" 목록(DB 링크·라이브러리 등)은 DBA 가 db/admin 요청으로 만든다.

대상 스키마에 표가 하나라도 있으면 처음 복제는 돌지 않는다. 이후 맞추기는 "공용 / CI 다시 채우기".

### B6. 기준선 — 지금 DB 원문을 저장소에 한 번

```bash
# 대상 개발 DB 에 닿는 곳(예: asset-cms 서버)에서. Java 21, db-tools.jar, DB_DEV_* 환경변수
git switch dev && git switch -c baseline/<날짜>
java -jar db-tools.jar drift --target DB_DEV --absorb    # → db/objects/<기준>/<종류>/<이름>.sql
git add db/objects && git commit -m "DB 기준선" && git push   # → PR → dba 판단으로 병합
```

**[미구현]** 화면 요청(기준선 요청)으로 바꿀 예정.

### B7. 시스템 준비 점검

| 확인 | 방법 | 기대 |
|---|---|---|
| 웹훅 | 아무 PR 열고 닫기 | asset-cms 알림에 표시 |
| 필수 검사 | DB 변경 없는 PR | `db-pr` 바로 통과 |
| 매일 대조 | 파이프라인 → `db-drift` 수동 실행 | 기준선 직후 "다름 0" |

---

## C. 개발자 준비 (사람마다)

### C1. 관리자: 개인 스키마 만들기

**관리 → DB 환경 → 개인 스키마 요청**: 용도 `ME`, 이름 `<기준>_<아이디>`(`ICAM_DEV01`), 공용 `ICAM_WORK`, 첫 비밀번호(저장소 비밀값으로만 저장)

```
요청 → PR(db/admin/…create_ICAM_DEV01.sql) → dba 승인 → admins 병합
  → [자동] db-admin: CREATE USER ICAM_DEV01, 공용 표 DML·코드 EXECUTE 권한
  → 첫 비밀번호를 본인에게 직접 전달(SQL 도구용)
```

개인 스키마에는 **데이터가 없다**. 표·데이터는 공용을 동의어로 함께 쓰고, 개인 스키마에는 내가 고친 코드만 들어간다.

### C2. 개발자: 받는 것

asset-cms 계정 · 저장소 복제 주소 · 개인 스키마 이름과 첫 비밀번호

### C3. 개발자: 개인 추가 정보 (asset-cms → 머리글 → 내 설정)

| 정보 | 필수 | 비고 |
|---|---|---|
| 이메일 | 예 | 알림·커밋 작성자 |
| git 토큰 | 예 | clone·push 때 비밀번호 대신. 지금은 Gitea 화면에서 발급 **[미구현: asset-cms 안에서 발급]** |
| SSH 키 · GPG 키 · 알림 | 선택 | |

### C4. 개발자: 사용자 PC (git 만)

```bash
git clone <저장소 복제 주소>                  # 비밀번호 자리에 git 토큰
cd <저장소>
git config user.name "<이름>"; git config user.email "<내 이메일>"
git switch dev
cp CLAUDE.local.md.example CLAUDE.local.md   # (AI 도구를 쓰면) 내 스키마 이름·맡은 일. 저장소에 올라가지 않음
```

SQL 도구에 개인 스키마 접속을 만들고 첫 비밀번호를 바로 바꾼다(Tibero·Oracle: `ALTER USER ICAM_DEV01 IDENTIFIED BY <새 비밀번호>`).
**DB 에 넣는 도구·접속 파일은 PC 에 두지 않는다.** DB 반영은 asset-cms 서버가 한다.

### C5. 개발자: 첫 연결 확인

asset-cms → 저장소 → 파이프라인 → `db-me` → 실행 `action=sync` → 성공 → `action=status` 결과 "덧씌운 오브젝트가 없습니다".
**[자동]** 개인 스키마에 공용 이름마다 동의어가 생긴다. SQL 도구에서 공용 표가 조회되면 끝.

---

## D. 개발 → 개발 DB 배포 (작업마다)

```mermaid
sequenceDiagram
  participant U as 개발자
  participant C as asset-cms·Gitea
  participant R as 실행기 db-dev
  participant W as 개인·공용 스키마
  participant P as 승인자·dba
  participant B as 기준 스키마
  U->>C: 1 작업 선점
  U->>C: 2~3 수정·커밋·push
  C->>R: db-me
  R->>W: 검사 → 코드는 개인, 표 변경은 공용 → 스모크 시험(되돌림)
  U->>W: 4 SQL 도구·로컬 웹으로 시험
  U->>C: 5 PR(→ dev)
  C->>R: db-pr(CI 스키마)
  P->>C: 6 검토·승인
  U->>C: 7 병합
  C->>R: db-deploy-dev
  R->>B: 기준 반영 → 공용에도 반영, 선점 해제
```

| # | 누가 | 할 일 | 어디서 | 확인 |
|---|---|---|---|---|
| 1 | 개발자 | 작업 선점(표·트리거·동의어 필수, 코드 권장) | asset-cms → DB 형상 → 작업 선점 | 선점 목록에 내 이름 |
| 2 | 개발자 | `dev` 에서 `feature/<이슈>-<설명>` 브랜치, 원문 수정 | PC | 규칙은 저장소 `AGENTS.md` |
| 3 | 개발자 | 커밋 → **push** | PC | **[자동]** `db-me` 실행 |
| 4 | 개발자 | `db-me` 결과 확인(실패면 고쳐서 다시 push) → 개인 스키마로 시험 | 파이프라인 화면, SQL 도구·로컬 웹 | 코드는 `ICAM_DEV01`, 표 변경은 `ICAM_WORK` |
| 5 | 개발자 | PR(→ `dev`) | 저장소 → PR | **[자동]** `db-pr` 결과가 PR 댓글로 |
| 6 | 승인자 · dba | 검토: 위험 구문·호출 계약 경고·INVALID·스모크 시험·선점자. `db/admin`·`db/config`·`risk_` 는 dba | PR 화면 | 승인 |
| 7 | 개발자 | 병합 | PR 화면 | **[자동]** `db-deploy-dev` → 기준·공용 반영, 선점 해제 |

원문 종류별로 둘 곳(자세히는 저장소 `AGENTS.md`):

| 바꾸는 것 | 파일 |
|---|---|
| SP·함수·패키지·뷰·트리거 | `db/objects/<기준>/<종류>/<이름>.sql` (`CREATE OR REPLACE`, 1파일 1객체) |
| 표·열·인덱스·시퀀스·데이터 | `db/changes/V<14자리 시각>__설명.sql` + 되돌리기 `U<같은 시각>__설명.sql` |
| 데이터가 사라지는 변경 | `V…__risk_설명.sql` (dba 승인) — 열 삭제·형식 변경은 asset-cms "열 추가·삭제 요청" |
| 기준 데이터(코드·메뉴) | `db/seed/R__설명.sql` (`MERGE`, 두 번 돌아도 같게) |
| 스모크 시험 | `db/tests/<기준>/<오브젝트>.sql` |

하지 말 것: SQL 도구로 기준·공용 스키마에 직접 `CREATE OR REPLACE`(매일 대조가 찾아 흡수 PR 을 만든다), SP 안 `COMMIT`, `WHERE` 없는 `UPDATE`·`DELETE`, 접속 정보를 파일·커밋에 쓰기.

---

## E. 운영 배포 (릴리스마다)

| # | 누가 | 할 일 | 확인 |
|---|---|---|---|
| E1 | 릴리스 담당 | `dev` → `main` PR → 병합 | `db-pr` 통과 |
| E2 | 릴리스 담당 | 저장소 → **운영 반영** → 운영 반영 요청: 태그 `v<버전>`, 반영 내용 | 그 시점 main 커밋이 고정된다. 태그를 직접 만들면 거부된다(태그 보호) |
| E2a | 승인자(`release`·`admins`, 요청자 아닌 사람) | 저장소 → 운영 반영 → 승인(또는 반려·사유) | 승인하면 asset-cms 가 고정된 커밋에 태그를 만든다. "태그를 만들지 못했습니다"면 ops/04 를 다시 돌려 태그 보호에 서비스 계정이 있는지 확인 |
| E3 | **[자동]** | `db-deploy-prod`(운영 실행기 `db-prod`): 운영 원문이 직전 태그와 다르면 **멈춤**, 같으면 반영 | 성공·실패 공지 |
| E4 | 관리자 | 멈췄으면: 운영에서 저장소 밖 변경이 있었다는 뜻 → 그 변경을 hotfix 로 저장소에 옮긴 뒤 다시 운영 반영 요청 | |

긴급 수정: `main` 에서 `hotfix/…` → push(`db-me` 기준 브랜치는 `main`) → PR(→ `main`) → 운영 반영 요청·승인 → 같은 수정을 `dev` 로 PR.
운영 → 개발은 **데이터만**(가림 적용): 관리 → DB 환경 → 운용 데이터 재적재 요청. 구조·코드는 저장소가 원본이므로 운영에서 가져오지 않는다.

---

## 늘 돌아가는 자동 작업

| 워크플로 | 언제 | 하는 일 |
|---|---|---|
| `db-drift` | 매일 06:00 | 기준·공용 스키마와 저장소 비교 → 다르면 흡수 PR + 공지 |
| `db-overlay-report` | 매주 월 09:00 | 오래된 개인 덧씌움 공지 |
| 백업 | 매일 | cms-db·Gitea 백업(마스터 키는 따로) |

---

## 막힐 때

| 증상 | 볼 곳 | 흔한 원인 |
|---|---|---|
| 연결 시험 "드라이버가 없습니다" | 서버 `/opt/jdbc` | 그 DB 종류의 jar 없음 → 넣고 다시 시험(안 되면 backend 재시작) |
| 딕셔너리 점검 "부족" | 점검 표의 없는 열 | 그 DB 버전의 딕셔너리 차이 → asset-cms 담당에게 결과 전달 |
| push 했는데 `db-me` 가 안 돎 | 파이프라인 | `db/` 를 안 바꿈(정상) → 수동 실행 `action=sync`, 또는 `db-dev` 실행기가 꺼짐 |
| `db-me` "개인 스키마가 없습니다" | 관리 → DB 환경 | C1 개인 스키마 요청이 아직 병합·실행 안 됨. 공용 변경은 반영됨 |
| `db-me` 선점 충돌 | DB 형상 → 작업 선점 | 다른 사람이 같은 표를 선점 |
| `db-pr` 위험 구문 | PR 댓글 | `AGENTS.md` 2장 규칙. 꼭 필요하면 `-- @lint-allow <규칙>: 사유` |
| "지난 실행 결과를 알 수 없습니다"로 멈춤 | 실행 기록, 실행 이력 `DB_CHANGE_HISTORY`(결과 `RUN`) | V·U·관리 스크립트 실행 중 접속 끊김·실행기 중단. DBA 가 대상 DB 를 확인 → 관리 → DB 환경 → **실행 결과 확인 처리**(적용됨/적용 안 됨) → PR → 병합(운영은 `main` + 운영 반영 요청·승인) → 파이프라인 다시 실행 |
| `db-deploy-prod` 멈춤 | 공지 | 운영에 저장소 밖 변경 → E4 |

---

## 아직 없는 것 · 확인할 것

| 항목 | 상태 |
|---|---|
| 공용·CI 스키마 처음 복제 | 구현, [확인 필요] 실제 Tibero 에서 GET_DDL 변형 설정(테이블스페이스 절 빼기)·큰 표 시간 |
| 개발·CI 를 작업 서버와 다른 서버에 두기 | 구현(db 도구가 읽어 넣음), [확인 필요] 실제 DB 에서 LOB·날짜 복사. 이 구성의 운용 데이터 적재는 [미구현] |
| PostgreSQL 계열 대상 DB | 일부 — db 도구가 DB 종류를 스스로 판별. 변경·관리·기준 데이터 스크립트, 오브젝트 적용, 스모크 시험, 이력은 동작 [확인 필요: 실제 PostgreSQL]. 원문 대조·개인 덧씌움·공용 운영·운용 데이터 재적재는 [미구현](실행하면 "준비 중"으로 멈춤) |
| 기준선 화면 요청, git 토큰 발급 화면, 첫 비밀번호 전달 방법 | [미구현] |
| 견본 저장소의 `$REPO_OWNER` 바뀜(T8), Gitea 팀 자동 생성 | [확인 필요] |
| 실제 Tibero 에서 딕셔너리 점검·개인 동의어 | [확인 필요] — B4 점검으로 확인 |
| 운영 실행기 위치, 가림 열 목록 | [확인 필요] 운영 쪽 협의 |
