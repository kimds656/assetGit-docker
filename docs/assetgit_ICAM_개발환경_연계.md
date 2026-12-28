# assetGit ↔ ICAM 개발환경 연계 정리 + 작업 스키마(공용·개인) 결정 + 재적재 프로세스

- 작성일: 2026-12-22
- 대상: ICAM 개발 리더·DBA·형상관리 담당
- 기준: `main` 의 assetGit 소스(로컬 Docker로 화면·Gitea 연동까지 확인)
- 표기: **[권고]** 검토 결과 제안 · **[결정 필요]** 정할 것 · **[확인 필요]** 실제 Tibero·서버에서 시험할 것 · **[미구현]** 아직 만들지 않은 것
- 서버 주소·계정·비밀번호는 이 문서에 적지 않는다.

---

## 1부. ICAM 개발환경에 연계하기

### 1.1 지금 상태

| 구분 | 된 것 | 안 된 것 |
|---|---|---|
| 서버 | assetGit 화면·서버, 플랫폼 DB(PostgreSQL), Gitea 28.4, 백업을 한 벌의 compose(`deploy/assetgit`)로 | 사내 서버 배치, HTTPS, 실행기 VM |
| 화면 | 저장소·코드·커밋·브랜치·PR·리뷰·병합, 이슈·위키·릴리스·프로젝트 보드, 조직·팀·협업자, 사용자(이메일)·알림 메일, Gitea 사이트 관리, DB 접속 정보·DB 환경·스키마 만들기 요청, 작업 선점 | 배포 승인·환경 화면 |
| Gitea 설정 | `ops/00~04`(관리 토큰, 조직·팀, 사용자, 저장소, 브랜치 보호), 템플릿 저장소(CODEOWNERS·워크플로) | 실제 Gitea에 적용, 시험 T1~T10 |
| DB 도구 | `db` 명령(apply·diff·restore·verify·deploy·admin), 스키마 이름 바꿔 넣기(`CURRENT_SCHEMA`) | 실제 Tibero에서 시험 |
| 워크플로 | `db-pr`, `db-deploy-dev`, `db-admin`(+ 다시 채우기 `@work-op rebuild`), `db-work-compare`, `db-prod-snapshot`, `db-drift`, `db-overlay-report`, `db-deploy-prod`, `hello` | 웹 `build`, `deploy-dev`, `deploy-prod` |
| DB | – | `ICAM_WORK`·`ICAM_CI` 생성, 기준선 커밋 |

### 1.2 연계 구성

```mermaid
flowchart LR
  subgraph PC["개발 PC"]
    GIT["git · 편집기"]
    DBT["db 도구"]
    WEB["로컬 웹 (Docker)"]
  end
  subgraph SRV["assetGit 서버 (내부망)"]
    CMS["assetGit 화면·서버"]
    GT["Gitea"]
    RUN["실행기<br/>build · icam-db"]
  end
  subgraph TB["개발 Tibero (1대)"]
    WORK[("ICAM_WORK 등<br/>공용 작업 스키마")]
    CI[("ICAM_CI 등<br/>CI 스키마")]
    BASE[("ICAM·KSD·ICOM·ICAM_FA<br/>기준 스키마")]
  end
  DEV["개발서버"]

  GIT -- "clone·push (개인 토큰)" --> GT
  DBT -- "선점 확인" --> CMS
  DBT -- "db apply" --> WORK
  WEB -- "시험" --> WORK
  CMS -- "Sudo" --> GT
  GT -- "웹훅" --> CMS
  GT --> RUN
  RUN -- "PR 검증" --> CI
  RUN -- "dev 병합 적용" --> BASE
  RUN -. "[미구현] 배포" .-> DEV
```

### 1.3 연계 절차

순서대로 한다. 각 단계의 "끝 기준"을 확인한 뒤 다음으로 넘어간다.

#### 0단계. 서버 배치

| 할 일 | 방법 | 끝 기준 |
|---|---|---|
| compose 배치 | `deploy/assetgit/README.md` 순서대로 `.env`·비밀값 파일 준비 후 `docker compose up -d` | 5개 컨테이너 healthy |
| HTTPS | `nginx/`에 사내 인증서 | 브라우저에서 경고 없이 열림 |
| AD 로그인 | `.env`의 `ASSETGIT_AUTH_MODE=ad` + AD 주소 | 사내 계정으로 로그인 → "가입 대기" |
| 메일 | `SPRING_MAIL_HOST`(·PORT·USERNAME·PASSWORD), Gitea `[mailer]` | 저장소 설정 → 알림 메일 → "시험 메일" 성공 |

#### 1단계. Gitea 기본 설정

```bash
cd deploy/assetgit/ops
./00-admin-token.sh          # 관리 토큰 (작업 끝나면 99 로 회수)
./01-org-teams.sh            # 조직 icam, 팀 developers·db-approvers·dba·release·admins
cp users.txt.example users.txt   # 실제 명단 작성 (저장소에 올리지 않음)
./02-users.sh                # 사용자 + 팀
./03-repos.sh                # 저장소 설정
./04-branch-protection.sh    # dev·main 보호 규칙
./99-revoke-admin-token.sh
```

이어서 assetGit 화면에서:

| 화면 | 할 일 |
|---|---|
| 관리 → Gitea 서버 | 서비스 계정 토큰·주소 저장 → 연결 시험 OK |
| 관리 → 조직 → assetGit 웹훅 | `icam` 조직 연결(PR 병합 시 선점 해제, 알림 메일) |
| 관리 → 사용자 | 가입 대기 승인: **Gitea 아이디·이메일** 지정, 역할 |
| 관리 → 사용자 → 팀 | 사람별 팀 배정(= 저장소 권한) |

끝 기준: 개발자 1명이 assetGit에 로그인해 `icam` 저장소 목록이 보인다.

#### 2단계. ICAM 저장소 연결

| 할 일 | 방법 |
|---|---|
| 저장소 만들기 | 프로젝트 → 새 저장소(템플릿 `icam-template` 사용) 또는 GitHub 저장소 이전 |
| 최초 원본 | 빈 저장소 첫 화면의 git 명령으로 push, 또는 "파일 올리기"(zip) |
| 초기 설정 마무리 | 저장소 → 설정 → 브랜치 → 초기 설정: `dev` 만들기, 기본 브랜치 `dev`, `dev`·`main` 보호 규칙 |
| 보호 파일 넣기 | 템플릿을 쓰지 않은 기존 저장소는 `template-repo/.gitea/CODEOWNERS`·`workflows/*.yml`을 PR로 추가(admins 병합) |
| 관리자 지정 | 저장소 → 설정 → 협업자·팀: 프로젝트 관리자에게 "관리자" |
| 알림 메일 | 저장소 → 설정 → 알림 메일: 팀 그룹 메일, 이벤트 |

끝 기준: 기능 브랜치에서 PR 1건을 만들고 `db-pr / verify` 검사가 "DB 변경 없음"으로 통과한 뒤 병합된다.

#### 3단계. 실행기

| 할 일 | 방법 |
|---|---|
| 등록 토큰 | 관리 → Gitea 사이트 관리 → 실행기 → 등록 토큰 만들기(화면에 한 번만 보임) |
| 실행기 기동 | `runner/` 설정으로 `build`·`icam-db` 두 종류. DB 실행기는 동시 1건 |
| 확인 | `hello` 워크플로 수동 실행(저장소 → 파이프라인 → 워크플로 → 실행) |

[결정 필요] 실행기를 assetGit 서버에 둘지 별도 VM에 둘지(권고: 별도 VM).

#### 4단계. DB 연결

| 순서 | 화면 | 내용 |
|---|---|---|
| 1 | (DBA, 최초 1회) | 관리 계정·배포 계정 생성. 내용을 `db/admin/A000…__bootstrap.sql`로 기록 |
| 2 | 관리 → DB 접속 정보 | `DEV`(기준, 배포 계정), `ADMIN`(관리 계정) 등록 → 연결 시험 → Actions 비밀값 동기화 |
| 3 | 관리 → DB 환경 → 스키마 만들기 요청 | `ICAM_WORK`, `ICAM_CI` 요청 → `db/admin/A…__create_*.sql` PR 자동 생성 |
| 4 | PR 화면 | `dba` 승인 → `admins` 병합(보호 파일) → `db-admin` 워크플로가 실행 |
| 5 | 관리 → DB 환경 | `WORK`·`CI` 카드 연결 시험 OK, 비밀값 동기화 |
| 6 | 관리 → DB 환경 → **공용 다시 채우기 요청**(·CI 다시 채우기) | 작업 스키마에 구조·원문·데이터 채우기(`-- @work-op rebuild WORK`, `db-admin` 이 실행). 기본정보 `db/seed` 는 아직 V/U |
| 7 | 기준선 커밋 | 원문 약 2,932개를 `db/objects`에 한 번에 커밋(흐름 시작 전) |

[확인 필요] Tibero에서 `CREATE USER … IDENTIFIED BY`(따옴표 없는 비밀번호), `ALTER SESSION SET CURRENT_SCHEMA`.

#### 5단계. 개발자 PC

| 할 일 | 방법 |
|---|---|
| git | 내 설정 → Access tokens 에서 토큰 발급, 안내대로 사용자 이름·이메일·토큰 |
| SSH(선택) | 내 설정 → SSH 키 |
| 복제 | 저장소 화면의 복제 주소 |
| db 도구 | `db-tools/db.cmd`. 접속은 환경변수 `DB_WORK_JDBC_URL`·`DB_WORK_USER`·`DB_WORK_PASSWORD`, `DB_WORK_SCHEMA_MAP=ICAM=ICAM_WORK,…` |
| 로컬 웹 | 접속 대상을 작업 스키마로(`CURRENT_SCHEMA`). **선행 조건**: 웹 매퍼의 `ICAM.` 접두어 제거(140개 파일, 3,295곳) [확인 필요: icam-docker 진행 상태] |

#### 6단계. 매일 흐름

```
1. 브랜치      저장소 → 브랜치 → 새 브랜치 (feature/SR-1234-설명, dev 에서)
2. 선점        DB 형상 → 작업 선점 (고칠 프로시저·표)
3. 수정        db/objects/ICAM/procedure/이름.sql, db/changes/V<시각>__설명.sql + U…
4. 적용        db apply           → 작업 스키마에 내 변경
5. 시험        로컬 웹 → 작업 스키마
6. PR          PR 만들기          → db-pr: CI 스키마 적용·되돌리기·재적용, 작업 스키마 대조
7. 승인·병합   db-approvers 승인 → 병합 → db-deploy-dev 가 기준 스키마에 적용, 선점 자동 해제
```

### 1.4 점검표

| # | 확인 | 결과 |
|---|---|---|
| 1 | AD 로그인 → 가입 대기 → 승인 → Gitea 계정 생성(이메일 포함) | |
| 2 | 팀 배정 뒤 저장소가 보임, 협업자 "관리자" 지정 뒤 설정 탭이 보임 | |
| 3 | `dev` 직접 push 거절, PR 승인 없이 병합 거절 | |
| 4 | `db/admin` PR: `dba` 승인 요청, `admins`만 병합 (T5: CODEOWNERS 합치기) | |
| 5 | `db-pr`가 DB 변경 없는 PR에서 바로 통과 | |
| 6 | 스키마 만들기 요청 → 병합 → `ICAM_WORK` 생성 → 연결 시험 OK | |
| 7 | `db apply` → 작업 스키마 반영, 남이 선점한 오브젝트는 거절 | |
| 8 | PR 병합 → 기준 스키마 반영, 선점 해제, 알림 메일 | |

### 1.5 남은 일

| 우선 | 항목 | 막히는 것 |
|---|---|---|
| 1 | ~~2부의 스키마 방식 결정~~ → ③ 확정(2026-12-22). 2.10 재적재 결정 R1~R5 | 운용 → 개발 재적재 |
| 2 | 실제 Tibero 시험(스키마 생성, `db apply`·`verify`) | 4단계 |
| 3 | ~~`db-work-rebuild`, `db-drift` 워크플로~~ → 다시 채우기 요청·`db-drift`·`db-overlay-report` 구현(2026-12-23), 실제 시험 남음 | 작업 스키마 운영 |
| 4 | `build`, `deploy-dev` 워크플로 | 개발서버 자동 배포 |
| 5 | ~~git 토큰 발급 화면~~ → 구현(2026-12-28), 배포 승인·환경 화면 | 개발자가 Gitea 화면 없이 작업 |
| 6 | 자체 계정(협력사) 2단계 인증 | 운영에서 LOCAL 계정 사용 |
| 7 | `deploy-prod`, 운영 전용 실행기 | 운영 반영 |

---

## 2부. 작업 스키마: 공용인가 개인인가 → ③ 공용 + 개인 덧씌움 (확정 2026-12-22)

### 2.1 질문

> A 개발자가 **컬럼을 추가**하고 **프로시저를 고쳐서** 시험하려 한다. 그동안 B 개발자는 영향을 받지 않아야 하는가? B의 접근을 막아야 하는가?

### 2.2 먼저 짚을 것: "B의 접근 제한"으로는 풀 수 없다

- Tibero(Oracle 계열)에서 오브젝트는 **스키마마다 한 벌**이다. `ICAM_WORK.SP_X`를 A가 고치면 그 순간 `ICAM_WORK.SP_X`는 A의 것 하나뿐이다.
- 권한은 "계정이 오브젝트를 쓸 수 있는가"만 정한다. 같은 스키마 안에서 "A에게는 새 버전, B에게는 옛 버전"을 보여 주는 기능은 없다.
- 공용 계정 하나로 접속하면 B만 골라 막을 수도 없다. 개인 계정이라 `REVOKE EXECUTE`로 B를 막으면, B의 화면은 옛 버전이 아니라 **오류**가 된다.
- **필요한 것은 접근 제한이 아니라 "버전 분리"다.** A의 시험 중인 버전과 B가 쓰는 버전이 서로 다른 곳에 있어야 한다.

### 2.3 세 가지 방식

| | ① 공용만 (현재 설계) | ② 개인 전체 (이전 안) | ③ 공용 + 개인 덧씌움 [권고] |
|---|---|---|---|
| 구성 | `ICAM_WORK` 등 1벌 | 사람마다 `ICAM_A`·`KSD_A`·… 전체 | 공용 `ICAM_WORK` 1벌 + 사람마다 `ICAM_A`(**고친 코드만**) |
| A의 프로시저 수정 | `ICAM_WORK`에 바로 들어감 → **B도 즉시 A의 버전을 씀** | `ICAM_A`에만 | `ICAM_A`에만 |
| A의 컬럼 추가 | `ICAM_WORK`에 (B 영향 거의 없음) | `ICAM_A`에만 | `ICAM_WORK`에 (호환 변경만) |
| B가 받는 영향 | A가 시험 중인 버그까지 받음. 선점은 "같은 오브젝트 동시 수정"만 막음 | 없음 | 없음(코드). 표는 호환 변경만 받음 |
| 데이터 | 공용 1벌 | **사람 수만큼**(용량 문제로 이전 안 포기) | 공용 1벌(덧씌움에는 데이터 없음) |
| 계정·스키마 수 | 4 + CI 4 | 사람 × 4 + CI 4 | 4 + CI 4 + 사람 × 1 |
| 동의어 | 1번 | 사람마다 524개 + 서로 참조 | 사람마다 "공용을 가리키는 동의어" 자동 생성(용량 없음) |
| 만들고 고칠 일 | 가장 적음 | 가장 많음 | 중간(도구에 덧씌움 기능 추가) |

### 2.4 A·B 시나리오로 비교

A: `TB_SETTLE`에 `REMARK` 열 추가 + `SP_SETTLE_SAVE`에서 그 열에 저장. B: 같은 시간에 정산 화면을 시험.

**① 공용만**

```
A: 작업 선점 SP_SETTLE_SAVE → 선점
A: db apply                 → ICAM_WORK.TB_SETTLE 에 REMARK 추가
                              ICAM_WORK.SP_SETTLE_SAVE 가 A 버전으로 바뀜
B: 정산 저장 시험           → A 버전 SP_SETTLE_SAVE 가 실행됨
                              A 버전에 버그가 있으면 B 의 시험이 깨짐
                              B 는 원인이 A 라는 것을 알기 어렵다 (도구가 "A 선점 중" 안내만 가능)
```

**② 개인 전체**

```
A: ICAM_A 에 열 추가·프로시저 교체 → A 만 영향
B: ICAM_B 그대로                    → 영향 없음
대가: 사람마다 전체 구조 + 시험 데이터를 따로 채워야 함(용량·적재·동의어)
```

**③ 공용 + 개인 덧씌움**

```
A: db apply --target DB_ME
   ├ 열 추가(호환)       → ICAM_WORK.TB_SETTLE 에 REMARK   (공용, B 의 기존 코드는 그대로 동작)
   └ 프로시저            → ICAM_A.SP_SETTLE_SAVE           (A 전용)
A 의 로컬 웹: CURRENT_SCHEMA = ICAM_A
   SP_SETTLE_SAVE → ICAM_A 의 A 버전
   TB_SETTLE·나머지 → ICAM_A 의 동의어 → ICAM_WORK (공용 데이터 그대로)
B 의 로컬 웹: CURRENT_SCHEMA = ICAM_WORK
   SP_SETTLE_SAVE → 공용(옛) 버전 → 영향 없음
병합 뒤: 파이프라인이 기준 스키마·ICAM_WORK 에 A 버전 적용, ICAM_A 의 덧씌움은 지움
```

### 2.5 ③의 규칙

| 대상 | 어디에 넣나 | 이유 |
|---|---|---|
| 프로시저·함수·패키지·뷰·타입 | **개인 덧씌움** | 다시 만들 수 있고 데이터가 없어 몇 KB. 다른 사람에게 새지 않음 |
| 트리거·동의어 | 공용(선점 필수) | 트리거는 공용 표에 붙어 덧씌울 수 없음 |
| 새 표, 열 추가(NULL 허용·기본값), 인덱스 추가 | **공용** | 데이터가 공용이라 표는 한 벌이어야 함. 기존 코드를 깨지 않음 |
| 열 삭제·이름 변경·자료형 변경, 표 분리 | 공용, **사전 공지 + 예약** | 깨는 변경. 새 열 추가 → 옮김 → 옛 열 삭제를 나눠서 함 |
| 기본정보(코드·메뉴) 추가 | 공용 | 행 추가는 남을 깨지 않음 |

덧씌움이 동작하려면:

| 필요한 것 | 내용 |
|---|---|
| 동의어 자동 생성 | `ICAM_A` 안에 `ICAM_WORK`의 모든 표·코드를 가리키는 개인 동의어. A가 덧씌운 오브젝트만 동의어 대신 실제 오브젝트 |
| 권한 | `ICAM_A`가 `ICAM_WORK` 표를 읽고 쓰는 권한을 **계정에 직접** 부여(롤로 준 권한은 프로시저 컴파일에 안 쓰일 수 있음) [확인 필요: Tibero] |
| 호출 연쇄 | 공용의 다른 프로시저가 `SP_SETTLE_SAVE`를 부르면 **공용 버전**이 불린다. 그 경로를 시험하려면 호출하는 쪽도 덧씌움에 넣는다. 도구가 `db/meta` 의존 관계로 "같이 넣을 호출자"를 알려 줌 |
| 정리 | 병합 뒤 덧씌운 오브젝트 삭제(`db overlay clean`), 브랜치 바꿀 때 초기화 |
| 이름 바꿔 넣기 | 원문의 `ICAM.`은 덧씌움에서 `ICAM_A.`로 바뀐다(`DB_ME_SCHEMA_MAP=ICAM=ICAM_A`). `ICAM_A.TB_X`는 개인 동의어로 공용 표에 닿는다 |

### 2.6 ③에서도 남는 것

| 남는 문제 | 대책 |
|---|---|
| 공용 표 데이터는 함께 씀(A가 시험 행을 지우면 B도 못 봄) | 시험 데이터는 사람별 표시 열·범위로 나누는 규칙. 지금도 같은 문제 |
| 열 추가 뒤 `INSERT INTO T VALUES(…)`(열 목록 없음)·`SELECT *`를 쓰는 기존 코드는 깨질 수 있음 | 원문에서 해당 패턴 조사 [확인 필요]. 있으면 그 표의 열 추가는 "깨는 변경"으로 취급 |
| 공용 표의 트리거를 고치는 경우 | 트리거는 표에 붙어 있어 덧씌움 불가 → 공용, 사전 공지 |
| 패키지 일부만 고친 경우 | 패키지 단위로 덧씌움(본문·명세 함께) |

### 2.7 반영한 것 (2026-12-22, 브랜치 `feat/schema-overlay`)

| 위치 | 반영 내용 | 상태 |
|---|---|---|
| `db apply` | `DB_ME_*` 설정이 있으면 코드 오브젝트(프로시저·함수·패키지·뷰·타입) → 개인 스키마, 표 변경(V)·트리거·동의어 → 공용(`DB_WORK`). 본문만 고치면 명세도 함께 덧씌움. 공용에서 그 오브젝트를 부르는 쪽을 경고로 안내 | 구현 |
| `db overlay sync·status·clean [--all]·add <키>` | 공용 이름마다 개인 동의어, 덧씌운 것 보기, 공용과 같아진 것 정리, 바꾸지 않은 호출자도 덧씌우기 | 구현 |
| 정리 시점 | `db apply` 때마다 공용과 원문이 같아진 덧씌움을 자동으로 풂(병합 → 공용 반영 뒤) | 구현 |
| 개인 스키마 권한 | 만들 때: 관리 스크립트가 공용 오브젝트 권한을 **계정에 직접** 부여. 그 뒤 새 표: `db apply`·`db deploy --target DB_WORK` 가 개인 계정(공용을 가리키는 동의어가 있는 계정)에 빠진 권한을 줌 | 구현 [확인 필요: Tibero `USER_TAB_PRIVS_MADE`] |
| 관리 → DB 환경 | "개인 스키마 요청"(용도 ME, `ICAM_<아이디>`), 비밀값 `ME_SCHEMA_PW`(첫 비밀번호, 받은 사람이 바로 변경). 같은 용도 요청 PR 이 열려 있으면 거절 | 구현 |
| `db-deploy-dev` | 기준 스키마 다음에 공용 작업 스키마에도 병합분 반영(V 는 이력 보고 건너뜀) | 구현 |
| `db verify --compare DB_WORK` | 코드 오브젝트는 개인 스키마에서 시험하므로 공용 대조에서 뺌(트리거·동의어만 대조) | 구현 |
| 작업 선점 | 코드 오브젝트: 선점 없거나 남이 선점해도 경고만. 트리거·동의어: 필수. 표: V 스크립트가 바꾸는 표(ALTER·CREATE·DROP·TRUNCATE TABLE, CREATE INDEX … ON, COMMENT ON)마다 `ICAM/table/<표>` 선점 필수 | 구현 |
| 로컬 웹 `CURRENT_SCHEMA` | ICAM 소스에서 접속 직후 `ALTER SESSION SET CURRENT_SCHEMA = ${DB_ME_USER}` (ICAM 쪽 작업) | ICAM 소스 |

개발자 PC 설정(`~/.assetgit/db.properties`, 값은 예시 이름만):

```properties
DB_ME_JDBC_URL=jdbc:tibero:thin:@<개발 DB>
DB_ME_USER=ICAM_DEV01
DB_ME_PASSWORD=<본인 비밀번호>
DB_ME_SCHEMA_MAP=ICAM=ICAM_DEV01
DB_WORK_JDBC_URL=jdbc:tibero:thin:@<개발 DB>
DB_WORK_USER=<공용 작업 계정>
DB_WORK_PASSWORD=<…>
DB_WORK_SCHEMA_MAP=ICAM=ICAM_WORK
```

### 2.8 권고와 결정할 것

**권고: ③ 공용 + 개인 덧씌움.**

- 질문의 핵심인 "A가 프로시저를 시험하는 동안 B가 영향받지 않는다"를 해결한다. ①로는 해결되지 않는다(선점은 동시 수정만 막는다).
- ②의 용량 문제는 피한다. 덧씌움에는 데이터가 없다.
- ICAM의 주 모듈이 프로시저라, 자주 생기는 변경(프로시저 수정)은 분리되고 드문 변경(깨는 표 변경)만 조율하면 된다.

| # | 결정할 것 | 권고 |
|---|---|---|
| S1 | 방식 ①·②·③ | **③ 확정 (2026-12-22)** |
| S2 | 덧씌움 스키마 범위: `ICAM_<아이디>`만 / `KSD_<아이디>` 등도 | `ICAM_<아이디>`만으로 시작. KSD 프로시저를 고치는 일이 잦으면 추가 |
| S3 | 깨는 표 변경 절차: 공지만 / 예약(작업 선점 + 일정) | 예약. 작업 선점에 "표 변경 예정 시각" 추가 |
| S4 | 공용 시험 데이터 나누기 규칙 | 사람별 범위(예: 코드 접두어) 또는 표시 열 |
| S5 | 덧씌움 정리 시점 | 병합 뒤 공용 반영 → 다음 `db apply` 때 자동(구현). 매주 남은 것 알림은 [미구현] |

| # | 시험으로 확인할 것 |
|---|---|
| T-A | Tibero 6: 개인 동의어 → 다른 스키마 표, 그 동의어를 쓰는 프로시저 컴파일·실행 |
| T-B | Tibero 6: 롤로 준 권한과 직접 준 권한에서 프로시저 컴파일 차이 |
| T-C | `ALTER SESSION SET CURRENT_SCHEMA`에서 이름 찾는 순서(자기 오브젝트 → 개인 동의어 → PUBLIC 동의어) |
| T-D | 원문 중 열 목록 없는 `INSERT`·`SELECT *` 수 |
| T-E | 덧씌움 1벌(동의어 약 3천~4천 개)을 만드는 데 걸리는 시간 |

### 2.9 공용 작업 스키마 운영 기능

모두 assetGit 화면에서 요청하고, 고치는 것은 PR → 승인 → 파이프라인으로만 한다.

| 기능 | 화면 | 경로 | 하는 일 |
|---|---|---|---|
| 원본과 비교 | 관리 → DB 환경 → 공용 작업 스키마 운영 | `db-work-compare` 워크플로(직접 실행, 읽기만) → `db schema-diff` | 원본(기준 `ICAM`) ↔ 공용(`ICAM_WORK`): 한쪽에만 있는 표·열, 열 정의 차이, 원문이 다른 코드 |
| 원본 동기화 | 〃 "원본 동기화 요청" | `db/admin/A…__work_sync.sql`(`-- @work-op sync`) PR → `dba` 승인 → `db-admin` | 원본에만 있는 표(구조만)·열 추가, 원문이 다른 코드를 원본 것으로. 공용에만 있는 것(병합 전 변경)은 **지우지 않음**, 열 정의 차이는 보고만 |
| 데이터 재적재 | 〃 "데이터 재적재 요청" | `db/admin/A…__work_reload.sql`(`-- @work-op reload ALL` 또는 `… reload 표,표`) PR → `dba` 승인 → `db-admin` | 표마다: 외래키·트리거 끔 → 지움 → 같은 이름 열만 원본에서 넣음 → 커밋. 실패한 표는 되돌리고 계속, 끝에 모아서 실패 처리 |
| 열 추가·삭제 | DB 형상 → 작업 선점 화면 "열 추가·삭제 요청" | `db/changes/V…`·`U…` 짝 PR → `db-pr` 검증 → 병합 → `db-deploy-dev`(기준·공용) | 추가: `ADD (열 형식 [DEFAULT] [NOT NULL])` + COMMENT, 되돌리기 DROP. 삭제·기본값 없는 NOT NULL 은 "호환 안 됨" PR(공지 체크리스트) |

### 2.10 재적재 프로세스 검토: 운용 DB → 개발 DB → 공용 → 개인

```mermaid
flowchart LR
  P[(운용 DB<br/>ICAM)] -- "① 반출: 데이터만, 가림 처리<br/>[미구현·결정 필요]" --> S[(개발 서버<br/>ICAM_SNAP 적재용)]
  S -- "② 같은 이름 열만 복사<br/>(reload 와 같은 방식)" --> D[(개발 DB 기준<br/>ICAM)]
  D -- "③ 데이터 재적재<br/>@work-op reload (구현)" --> W[(공용 작업<br/>ICAM_WORK)]
  W -. "④ 데이터 없음: 동의어만<br/>db overlay sync (구현)" .-> M[(개인<br/>ICAM_아이디)]
```

| 단계 | 무엇을 | 원칙 | 걸리는 점 | 상태 |
|---|---|---|---|---|
| ①②③ 한 번에 | assetGit "운용 데이터 재적재 요청" → `db/admin/A…__prod_snapshot.sql` PR → `dba` 승인 → `db-prod-snapshot` 워크플로 | 반출(운영 전용 실행기 `icam-prod`, `db snapshot-export`) → 실행 산출물(1일) → 적재(개발 실행기, `db snapshot-import`: 적재용 `ICAM_SNAP` → 기준 → 공용 동기화 → 공용 재적재) | 적재용 스키마는 "스키마 만들기 요청"의 SNAP 용도로 먼저 만든다 | **구현** [확인 필요: 운영 전용 실행기, 반출 시간] |
| ① 운용 → 개발 | 데이터만 | **구조는 가져오지 않는다.** 개발 DB 구조의 원본은 저장소(`dev`)다. 운용 구조(= `main` 배포분)를 덮으면 병합됐지만 아직 배포 안 된 변경이 사라진다 | 서버가 다름. 개인정보(가림 필수). DB 링크는 두지 않음(R1) | **구현** |
| ①-방법 | db 도구 자체 반출 파일(표마다 `<표>.snap.gz`, JDBC 로 읽고 씀, `manifest.txt` 에 행 수·시퀀스 값). Tibero `tbexport` 에 기대지 않아 가림을 SELECT 안에서 할 수 있다 | BLOB 등 지원하지 않는 형식 열은 비워서 옮김 | 큰 표의 반출·적재 시간 [확인 필요] — 느리면 제외 목록으로 빼거나 표 단위로 나눔 | **구현** |
| ② 적재용 → 기준 | `ICAM_SNAP` → `ICAM` 같은 이름 열만, 시퀀스는 운용 값 이상 | 기준 스키마에만 있는 열(배포 전 변경)은 NULL/기본값 | 기준 스키마는 개발 서버 웹이 쓰는 곳 → 업무 외 시간, 공지 | **구현** |
| ③ 기준 → 공용 | `ICAM` → `ICAM_WORK` 데이터 | 표 단위 트랜잭션, 같은 이름 열만, 외래키·트리거 잠시 끔, 끝나면 시퀀스를 원본 값 이상으로 | 공용 시험 데이터가 지워짐(공지). 큰 로그성 표는 빼는 것이 좋음 | **구현**(2.9) |
| ④ 공용 → 개인 | 없음 | 개인 스키마에는 데이터가 없다(③ 방식의 핵심). 공용에 새 표가 생기면 동의어만 `db overlay sync`(또는 `db apply` 가 자동) | 개인 데이터 분리가 필요하면 ② 개인 전체 방식으로 돌아가는 것이라 하지 않음 | **구현** |
| CI 스키마 | 구조만 | PR 검증은 컴파일·되돌리기 왕복만 보므로 데이터가 필요 없음 | 원본과 구조가 벌어지면 **CI 다시 채우기 요청**(`@work-op rebuild CI`) | — |

공지(R3, 구현): 요청(PR 열림) → 병합(곧 실행, 사용 멈춤) → 실행 끝(성공·실패) 세 번, assetGit **알림 → 형상관리 공지** 탭(머리글 배지)과 **assetTalk** 로 함께 보낸다.
assetTalk 는 연동 방식이 정해지기 전이라 웹훅 JSON(`{"title","text","link"}`) POST 로 만들어 두었다. 설정: `ASSETTALK_WEBHOOK_URL`, `ASSETTALK_TOKEN`(있으면 Bearer), 링크 앞부분 `ASSETGIT_PUBLIC_URL`. 형식이 다르면 `AssetTalkSender.body()` 만 바꾼다. [확인 필요: assetTalk 연동 방식·망]

순서와 주기 [권고]:

1. 운용 → 개발(①②): 분기 1회 + 요청 시. 운영 승인 뒤 업무 외 시간.
2. 바로 이어서 원본 동기화(구조) → 데이터 재적재(③). 동기화를 먼저 해야 원본에만 있는 표·열이 공용에 생겨 데이터가 들어간다.
3. 개발자: 다음 `db apply`(또는 `db overlay sync`)로 개인 동의어가 맞춰진다.

| # | 결정할 것 | 권고 |
|---|---|---|
| R1 | 운용 → 개발 방법: 반출 파일 / DB 링크 | **확정(2026-12-22): 반출 파일.** 운영 쪽 실행기, 운영 승인 환경. DB 링크는 두지 않음 |
| R2 | 가림 규칙: 대상 열 목록·방법 | **확정·구현(2026-12-22):** `db/config/masking.txt`(표.열 방법 값, 방법 FIXED·PARTIAL·PHONE·EMAIL·NULL). 반출 SELECT 안에서 적용해 가리지 않은 값은 운영 서버를 떠나지 않음. 파일이 없거나 규칙의 표·열이 운용 DB 에 없으면 반출을 멈춤. 바꾸면 `dba` 승인. **열 목록은 개인정보 담당 확인 필요** |
| R3 | 기준 스키마(개발 서버 웹) 데이터 교체 허용 시간·공지 | **확정(2026-12-22): 공지는 assetGit 형상관리 알림 화면 + assetTalk 메시지.** 요청·병합·실행 끝 세 번 알림(구현). 허용 시간은 업무 외 시간 권고. [확인 필요: assetTalk 연동 방식 — 지금은 웹훅 JSON] |
| R4 | 재적재 범위: 전체 / 표 목록, 빼는 표(로그·대용량) | **확정·구현(2026-12-22):** `db/config/reload-exclude.txt`. "전체" 재적재·운용 반출은 이 표들을 뺀 전체, 표를 직접 고르면 고른 표만. 바꾸면 `dba` 승인 |
| R5 | 재적재 뒤 시퀀스 | **확정·구현(2026-12-22): 자동.** 재적재 뒤 공용 시퀀스를 같은 이름 원본 시퀀스 값 이상으로 올림(내리지 않음) |

시험으로 확인할 것(③ 구현분):

| # | 확인 |
|---|---|
| T-F | 관리 계정으로 `ICAM`·`ICAM_WORK` 둘 다 읽고 쓰기, `DISABLE ALL TRIGGERS`·외래키 끄고 켜기 |
| T-G | 큰 표 재적재 시간·리두(로그) 양. 필요하면 `INSERT /*+ APPEND */`·표 단위 나눠 실행 |
| T-H | `schema-diff` 의 열 형식 비교(`CHAR_USED` 등 Tibero 사전 열 차이) |

---

## 근거 문서

- [DB_형상관리방안_3단계.md](DB_형상관리방안_3단계.md): 공용 작업 스키마 안, 4.5 미병합 변경 문제
- [ICAM_DB_형상관리방안.md](ICAM_DB_형상관리방안.md): 개인별 스키마 안(이전)
- [assetgit_구성방안.md](assetgit_구성방안.md): 구성·팀·보호 규칙·구축 순서
- [ICAM_Gitea_적용절차.md](ICAM_Gitea_적용절차.md): Gitea 적용 A단계
- `deploy/assetgit/README.md`, `deploy/assetgit/ops/`: 서버 배치·Gitea 설정 스크립트
