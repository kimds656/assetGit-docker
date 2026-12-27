# asset-cms 업무 절차 — 최초 설치부터 배포까지

> 작성 2026-12-24 · 대상: asset-cms 관리자(관리자·DBA·승인자·릴리스 담당), 대상 시스템 개발자
>
> asset-cms 는 **범용 형상관리 시스템**이다. 여러 대상 시스템(프로젝트)을 함께 받고, 대상 DB 종류도 시스템마다 다를 수 있다.
> 이 문서의 `ICAM` 은 **예시**일 뿐이다(첫 대상 시스템). 자리표시: `<시스템>` 시스템 아이디, `<조직>` Gitea 조직, `<기준>` 기준 스키마, `<아이디>` 사용자 아이디.
>
> 접속 주소·계정·비밀번호는 이 문서와 저장소에 적지 않는다.
> 순서대로 따라 하는 점검표: [초기 설정 → 배포 따라 하기](asset-cms_초기설정_배포_따라하기.md) · 업무 하나를 처음부터 운영까지 따라가는 예시: [프로세스 실제 예시](asset-cms_프로세스_실예시.md)
> 설계 상세·문제 해결 사례: [최종 아키텍처 및 업무절차](asset-cms_최종_아키텍처_및_업무절차.md)(ICAM 기준으로 쓴 설계 문서) · 기능 전체: [기능 목록](asset-cms_기능목록.md)

## 0. 용어와 한눈에 보기

| 용어 | 뜻 | 예 |
|---|---|---|
| asset-cms | 형상관리 시스템(이 문서의 주인공) | — |
| asset-cms 서버 | asset-cms 가 docker 로 도는 Linux 서버 1대 | — |
| 대상 시스템 | asset-cms 에 등록되어 관리받는 시스템. **시스템 1개 = Gitea 조직 1개** | `icam` |
| 대상 저장소 | 대상 시스템의 Gitea 저장소(소스·DB 원문) | `icam/icam-web` |
| 견본 저장소 | 새 저장소에 넣을 규칙·워크플로 묶음(`<조직>-template`) | `icam/icam-template` |
| 대상 개발 DB / 운영 DB | 대상 시스템의 DB 서버 | ICAM: 개발 Tibero 1대, 운영 Tibero |
| 서버 배치 | 스키마마다 어느 DB 서버에 두는지. 관리 → DB 접속 정보의 용도별 JDBC 주소로 정해진다. **개인·공용 스키마와 관리 계정은 같은 서버**, 개발(기준)·CI·운영은 다른 서버여도 된다 | ICAM: 운영만 다른 서버 |
| 기준 스키마 `<기준>` | 대상 개발 DB 의 원본 스키마(`dev` 에 병합된 것) | `ICAM` |
| 공용 작업 스키마 `<기준>_WORK` | 표·데이터·안정된 코드 1벌. 모든 개발자가 함께 씀 | `ICAM_WORK` |
| CI 스키마 `<기준>_CI` | PR 자동 검사 전용 | `ICAM_CI` |
| 개인 스키마 `<기준>_<아이디>` | 내가 고친 코드만. 나머지는 공용을 가리키는 동의어 | `ICAM_DEV01` |
| 사용자 PC | 대상 시스템 개발자의 PC. **git 만 있으면 된다** | — |

| 단계 | 관리자 | 개발자 |
|---|---|---|
| **1. 최초 설치** | asset-cms 서버 설치(한 번) → 대상 시스템 등록 → 사용자 등록 → 저장소 → DB 연결 → 공용·CI 스키마 → 기준선 → 개인 스키마 | 계정 받기 → 로그인·추가 정보 → 저장소 받기(clone) → 첫 push 로 개인 스키마 확인 |
| **2. 개발 → 배포** | 검토·승인 → 병합 확인 → 릴리스 태그(운영 반영) | 선점 → 수정 → push(개인 스키마 자동 반영) → 시험 → PR |

---

## 1. 최초 설치

### 1.1 관리자

#### ① asset-cms 서버 설치 (asset-cms 전체에서 한 번)

| 할 일 | 어디서 | 내용 |
|---|---|---|
| 서버 준비 | asset-cms 서버(Linux) | Docker·compose, `/data/asset-cms` 에 `deploy/asset-cms` 배치, `secrets/` 값, JDBC 드라이버 폴더 `/opt/jdbc`(대상 DB 종류별 jar) |
| 기동 | 서버 | `docker compose up -d` → proxy·web·backend·cms-db·gitea·gitea-db·백업 |
| 첫 관리자 | asset-cms 화면 | AD 로그인 → 첫 관리자 승인(최초 1회) |
| Gitea 연동 | **관리 → Gitea 서버** | API 주소·서비스 토큰·웹훅 비밀값 → 연결 시험 → 저장 |
| 실행기 | 서버 | 등록 토큰은 **Gitea 사이트 관리 → Actions → Runners**(전역). `runner-db`(라벨 `db-dev`, 모든 시스템 공용), `runner-build`. 운영 DB 반영용 `db-prod` 실행기는 운영망에 따로 [확인 필요: 위치] |
| db 도구 등록 | 관리자 PC → Gitea 패키지 | `db-tools.jar` 를 `platform/generic/db-tools/<버전>` 으로 올림(파이프라인이 받아 씀) |

자세한 명령: [deploy/asset-cms/README.md](../deploy/asset-cms/README.md)

#### ② 대상 시스템 등록 (시스템마다)

**관리 → 대상 시스템 → 새 시스템**

| 칸 | 예 | 결과 |
|---|---|---|
| 시스템 아이디 | `icam` | asset-cms 안의 이름(바꿀 수 없음) |
| 이름 | ICAM 사무수탁 | 화면 표시 |
| Gitea 조직 | `icam`(비우면 시스템 아이디) | **없으면 만든다** |
| 견본 저장소 | 비우면 `icam-template` | 새 저장소를 만들 때 복사할 견본 |
| 대상 DB 종류 | Tibero / Oracle / PostgreSQL[준비 중] / 비움 | 비우면 DB 형상 기능을 쓰지 않음 |

**[자동]** 조직이 없으면 만들고, 기본 팀 5개를 만든다.

| 팀 | 권한 | 하는 일 |
|---|---|---|
| `developers` | 쓰기 | 개발 |
| `db-approvers` | 쓰기 | DB 변경 PR 승인(2명 이상 권장) |
| `admins` | 관리 | 보호 파일(워크플로·CODEOWNERS·규칙 파일·`db/admin`) 병합 |
| `dba` | 쓰기 | `db/admin`·`db/config`·`risk_` 변경 승인 |
| `release` | 쓰기 | 운영 반영 요청·승인(태그 `v*` 는 asset-cms 서비스 계정만 만든다) |

견본 저장소가 아직 없으면 서버에서 한 번 만든다: `ORG=icam ops/03-repos.sh create <대상 저장소> "설명"` (대상 저장소 + 견본 저장소, 견본에는 cms-docker 의 저장소 견본 파일이 들어감).

#### ③ 개발 사용자 등록

**관리 → 사용자**

1. 사용자 추가: AD 계정(사내) 또는 LOCAL(외부 인력). 아이디는 **개인 스키마 이름에 쓰이므로 바꾸지 않는다**(예: `dev01` → `ICAM_DEV01`).
2. 대상 시스템 조직의 팀에 넣는다(개발자 `developers`, 승인자 `db-approvers`, …). 조직 화면 → 팀·구성원에서도 할 수 있다.
3. 처음 비밀번호(LOCAL)는 본인에게만 직접 전달.

#### ④ 대상 저장소 만들기

| 경우 | 어디서 | 내용 |
|---|---|---|
| 새로 시작 | **프로젝트 → 새 저장소** (시스템 고르고 "견본 사용") | 견본의 규칙 파일·워크플로·CODEOWNERS·브랜치 보호가 함께 들어온다. CODEOWNERS 의 `$REPO_OWNER` 는 조직 이름으로 바뀐다 [확인 필요: T8] |
| 기존 이력이 있음 | 서버 `ops/03-repos.sh create` → 기존 이력 push → `after-push` | 그다음 견본 파일(`AGENTS.md`·`.gitea/` 등)을 PR 로 넣는다(`$REPO_OWNER` 를 조직 이름으로) |
| 공통 | 저장소 → 설정 → 브랜치(또는 `ops/04-branch-protection.sh`) | `dev`·`main` 보호, 필수 검사 `db-pr`, 태그 보호 `v*`(release 팀) |

#### ⑤ DB 연결 (대상 DB 종류를 고른 시스템만)

**관리 → DB 접속 정보** — 시스템을 고르고 용도별로 넣는다 → 연결 시험 → **딕셔너리 점검**(스키마에 `<기준>`: db 도구가 쓰는 딕셔너리 뷰·열, DDL 추출, 오브젝트 수. 읽기 전용) → **Actions 비밀값 반영**(저장소 비밀값으로 들어감, 화면·파일에 남지 않음)

| 용도 | 계정(대상 DB 에 DBA 가 만들어 둠) | 쓰는 곳 |
|---|---|---|
| `DEV` | 기준 스키마 배포 계정 | `db-deploy-dev`, `db-drift` |
| `ADMIN` | 관리 계정(계정·권한·개인 스키마 반영) | `db-admin`, `db-me`, 비교·재적재 |
| `READONLY` | asset-cms 조회용 | 이력·드리프트 화면 |
| `PROD` | 운영 배포 계정 | `db-deploy-prod`(운영 실행기만) |
| `WORK`·`CI` | ⑥에서 스키마를 만든 뒤 | `db-me`·`db-pr` |

저장소 → 설정 → **Actions 비밀값·변수** 에 스키마 대응 변수를 넣는다(ICAM 예):

```
DB_DEV_SCHEMA_MAP=ICAM=ICAM        DB_WORK_SCHEMA_MAP=ICAM=ICAM_WORK    DB_CI_SCHEMA_MAP=ICAM=ICAM_CI
DB_ADMIN_SCHEMA_MAP=ICAM=ICAM      DB_PROD_SCHEMA_MAP=ICAM=ICAM         DB_ME_SCHEMA_MAP=ICAM=ICAM_{ID}
DB_SNAP_SCHEMA=ICAM_SNAP           DB_TOOLS_VERSION=0.1.0
```

`{ID}` 자리에는 push 한 사람의 아이디가 대문자로 들어간다(`dev01` → `ICAM_DEV01`).

#### ⑥ 공용·CI 스키마 만들기

**관리 → DB 환경 → 스키마 만들기 요청** — 용도 `WORK`(`<기준>_WORK`), `CI`(`<기준>_CI`), (운용 데이터를 받을 때) `SNAP`

```
요청(관리자) → PR: db/admin/A…__create_<스키마>.sql → dba 승인 → admins 병합
  → [자동] db-admin(실행기 db-dev, ADMIN 계정): CREATE USER … / GRANT …
  → 관리 → DB 접속 정보에서 WORK·CI 연결 시험 → 비밀값 반영
```

그다음 **구조·데이터 채우기**:

| 방법 | 상태 |
|---|---|
| **처음 복제**(공용·CI 처음 복제 요청) | 있음 [확인 필요: 실제 Tibero]. 빈 스키마에 시퀀스 → 표(제약) → 데이터 → 인덱스 → 외래키 → 뷰 → 코드 → 동의어 → 다시 컴파일. 데이터는 `db/config/data-rules.txt`(ALL·NONE·WHERE·SKIP)대로 — 233GB 같은 큰 DB 는 큰 LOB 표 NONE, 로그 WHERE, 백업 표 SKIP. DB 링크·라이브러리·권한은 손으로 |
| 공용 / CI 다시 채우기 요청 | 있음. 단 빈 스키마에 쓰면 PK·인덱스·시퀀스·뷰가 빠지므로 처음 복제 뒤 "맞추기" 용도 |

#### ⑦ 기준선 — 지금 DB 원문을 저장소에 한 번 올리기

```bash
# 대상 개발 DB 에 닿는 곳(예: asset-cms 서버)에서 한 번. Java 21 과 db-tools.jar, DB_DEV_* 환경변수 필요
git switch dev && git switch -c baseline/<날짜>
java -jar db-tools.jar drift --target DB_DEV --absorb   # 기준 스키마 원문 → db/objects/<기준>/<종류>/<이름>.sql
git add db/objects && git commit -m "DB 기준선" && git push   # → PR → dba·승인자 → 병합
```

저장소가 비어 있으므로 결과는 실패(1)로 끝나는 것이 정상이다. 기준선 PR 은 원문을 옮긴 것이라 위험 구문 검사가 걸릴 수 있어 dba 판단으로 병합한다. [미구현: 이 과정을 화면 요청(기준선 요청)으로 만들기]

#### ⑧ 개인 스키마 만들기 (개발자마다) — 어떻게 생성되나

**관리 → DB 환경 → 개인 스키마 요청**

| 칸 | 예 |
|---|---|
| 용도 | `ME` 개인 덧씌움 |
| 이름 | `<기준>_<아이디>` = `ICAM_DEV01` |
| 공용 | `ICAM_WORK` |
| 테이블스페이스 | (코드만 두므로 작아도 됨) |
| 첫 비밀번호 | 만들기 버튼 → 저장소 비밀값으로만 저장 |

생성 순서:

```mermaid
sequenceDiagram
  participant A as 관리자
  participant C as asset-cms
  participant G as Gitea(대상 저장소)
  participant D as dba
  participant R as 실행기 db-dev
  participant DB as 대상 개발 DB
  participant U as 개발자
  A->>C: 개인 스키마 요청(ICAM_DEV01)
  C->>G: 브랜치 + db/admin/A…__create_ICAM_DEV01.sql + PR
  D->>G: 검토·승인
  A->>G: 병합(admins)
  G->>R: db-admin 실행
  R->>DB: CREATE USER ICAM_DEV01 / GRANT 접속·코드 생성 권한<br/>공용(ICAM_WORK) 표 DML·코드 EXECUTE 권한을 계정에 직접
  A->>U: 첫 비밀번호 직접 전달(SQL 도구·로컬 웹용)
  U->>G: 첫 push (또는 파이프라인 → db-me → action=sync)
  G->>R: db-me 실행(ADMIN 계정, {ID}=dev01)
  R->>DB: ICAM_DEV01 에 공용 이름마다 동의어 생성
```

개인 스키마에는 **데이터가 없다**. 표·데이터는 공용 하나를 동의어로 함께 쓰고, 개인 스키마에는 내가 고친 코드 오브젝트만 들어간다.

(선택) 조회 전용 계정: 같은 화면에서 용도 `RO` → 기준·공용 표·뷰 SELECT 만.

#### ⑨ 관리자 점검표

| 확인 | 방법 | 기대 |
|---|---|---|
| 대상 시스템·팀 | 관리 → 대상 시스템, 조직 화면 | 팀 5개 |
| 웹훅 | 저장소에 아무 PR → 닫기 | 알림 화면에 표시 |
| 필수 검사 | DB 변경 없는 PR | `db-pr` 바로 통과 |
| 개인 반영 | 시험 사용자로 작업 브랜치 push | 파이프라인 `db-me` 성공 |
| 매일 대조 | 파이프라인 → `db-drift` 수동 실행 | 기준선 직후 "다름 0" |

### 1.2 개발자

#### ① 받는 것 (관리자에게서)

| 무엇 | 쓰는 곳 |
|---|---|
| asset-cms 로그인 계정(AD 이면 사내 계정 그대로) | asset-cms 화면, git |
| 대상 저장소 주소(저장소 화면의 복제 주소) | git clone |
| 개인 스키마 이름·첫 비밀번호(`ICAM_DEV01`) | SQL 도구·로컬 웹 접속 |

#### ② asset-cms 로그인과 개인 추가 정보

**내 설정**(머리글 → 내 설정)에서 등록하는 것:

| 추가 정보 | 무엇 | 어디에 등록 | 필수 |
|---|---|---|---|
| 이메일 | 알림·커밋 작성자 주소 | 내 설정 → 이메일 | 예 |
| **git 토큰** | git clone·push 때 비밀번호 대신 쓰는 개인 액세스 토큰 | 내 설정 → git 토큰 안내 → Gitea 화면에서 발급 [미구현: asset-cms 안에서 발급] | 예 |
| SSH 키 | 토큰 대신 SSH 로 git 을 쓸 때 | 내 설정 → SSH 키 | 선택 |
| GPG 키 | 커밋 서명 | 내 설정 → GPG 키 | 선택 |
| 프로필·알림 | 이름, 지켜보는 저장소 | 내 설정 | 선택 |

사용자 PC 에 두는 개인 값(저장소에 올라가지 않음):

| 개인 값 | 무엇 | 어디 |
|---|---|---|
| git 이름·이메일 | 커밋 작성자 | `git config user.name / user.email` (저장소 폴더) |
| git 토큰 | push 인증 | Git Credential Manager 가 보관(첫 push 때 입력) |
| 개인 스키마 비밀번호 | **SQL 도구·로컬 웹 접속에만** | SQL 도구 접속 설정. 처음 받은 값을 바로 바꾼다: `ALTER USER ICAM_DEV01 IDENTIFIED BY <새 비밀번호>` |
| `CLAUDE.local.md` | AI 도구용 내 메모(내 스키마 이름, 맡은 일) | 저장소 루트(견본 `CLAUDE.local.md.example` 복사, `.gitignore` 로 제외) |

**DB 에 넣는 도구·접속 파일은 PC 에 없다.** DB 반영은 asset-cms 서버가 한다.

#### ③ 저장소 받기 (최초 pull)

```bash
git clone <저장소 복제 주소>          # 비밀번호 자리에 git 토큰
cd <저장소>
git config user.name "홍길동"; git config user.email "<내 이메일>"
git switch dev
```

받으면 저장소에 이미 있는 것: `AGENTS.md`·`CLAUDE.md`(작업 규칙, AI 도구도 읽음), `.gitattributes`·`.editorconfig`(UTF-8·LF), `.gitignore`, `db/README.md`, `.gitea/`(워크플로·CODEOWNERS — 손대지 않음).

#### ④ 첫 push 로 확인

```bash
git switch -c feature/0-hello
git commit --allow-empty -m "개인 스키마 확인" && git push -u origin feature/0-hello
```

DB 파일을 바꾸지 않은 push 는 `db-me` 가 돌지 않는다 → **파이프라인 → db-me → 실행(action=sync)** 으로 개인 동의어를 만든다 → `action=status` 결과 "덧씌운 오브젝트가 없습니다".
(대상 시스템 웹을 로컬에서 띄우면) 접속 스키마를 개인 스키마로 둔다(예: Tibero·Oracle `ALTER SESSION SET CURRENT_SCHEMA = ICAM_DEV01`).

---

## 2. 개발 → 배포

### 2.1 흐름

```mermaid
sequenceDiagram
  participant U as 개발자(PC: git)
  participant C as asset-cms
  participant R as 실행기 db-dev
  participant W as 개인·공용 스키마
  participant P as 승인자·dba
  participant B as 기준 스키마
  participant L as 릴리스 담당
  participant O as 운영 DB
  U->>C: 작업 선점(표·트리거 필수)
  U->>U: feature 브랜치에서 원문 수정·커밋
  U->>C: git push
  C->>R: db-me
  R->>W: 검사 → 코드는 개인 스키마, 표 변경은 공용 → 스모크 시험(되돌림)
  U->>W: SQL 도구·로컬 웹으로 시험
  U->>C: PR(→ dev)
  C->>R: db-pr(CI 스키마 검증)
  P->>C: 검토·승인
  U->>C: 병합
  C->>R: db-deploy-dev
  R->>B: 기준 스키마 반영 → 공용에도 반영, 선점 해제
  L->>C: dev→main PR 병합 → 운영 반영 요청(main 커밋 고정)
  P->>C: 요청자 아닌 사람이 승인 → asset-cms 가 태그 v… 생성
  C->>O: db-deploy-prod(운영 실행기)
```

### 2.2 개발자

| # | 할 일 | 어디서 | 결과 |
|---|---|---|---|
| 1 | 작업 선점(표·트리거·동의어 필수, 코드 권장) | asset-cms → DB 형상 → 작업 선점 | 다른 사람에게 보임 |
| 2 | 브랜치 `feature/<이슈>-<설명>`(`dev` 에서), 원문 수정 | PC | — |
| 3 | 커밋 → **push** | PC | `db-me` 자동 실행 |
| 4 | 결과 확인. 실패면 고쳐서 다시 push | asset-cms → 저장소 → 파이프라인 → `db-me` | 코드는 `ICAM_DEV01`, 표 변경은 `ICAM_WORK` |
| 5 | 시험: 조회·시험 데이터는 되돌리기(ROLLBACK) 기본 | SQL 도구(개인 스키마 계정), 로컬 웹 | 남에게 영향 없음(코드). 표 변경·커밋한 데이터는 모두에게 보임 |
| 6 | PR(→ `dev`) | asset-cms → 저장소 → PR | `db-pr` 결과가 PR 댓글로 |
| 7 | 승인 뒤 병합 | PR 화면 | `db-deploy-dev` 자동 |
| 8 | 표 열 추가·삭제가 필요하면 | DB 형상 → 작업 선점 → 열 추가·삭제 요청 | V/U 파일 PR 이 만들어짐(삭제는 `risk_`, dba 승인) |
| 9 | 내 개인 덧씌움 모두 풀기 | 파이프라인 → `db-me` → 실행(action=clean) | 공용 것을 씀 |

지켜야 할 규칙은 저장소의 `AGENTS.md`(SP 안 COMMIT 금지, WHERE 없는 UPDATE·DELETE 금지, 호출 계약 변경 주의, 기준 데이터는 MERGE, 스모크 시험 쓰는 법).

### 2.3 관리자 (승인자·dba·관리자·릴리스 담당)

| 역할 | 할 일 | 어디서 |
|---|---|---|
| 승인자(`db-approvers`) | DB 변경 PR 검토: `db-pr` 결과(위험 구문·호출 계약 경고·INVALID·스모크 시험), 선점자 | PR 화면 |
| dba | `db/admin`·`db/config`·`risk_` PR 승인, 용량·권한·가림 규칙 판단 | PR 화면 |
| 관리자(`admins`) | 보호 파일 PR 병합, 공용·CI 다시 채우기·동기화·재적재 요청, 개인 스키마 요청·삭제(퇴사) | 관리 → DB 환경 |
| 관리자 | 흡수 PR 판단(매일 대조가 찾은 "저장소 밖 변경") | 알림 → PR |
| 릴리스 담당(`release`) | `dev` → `main` 병합 → **운영 반영 요청**(태그 이름·반영 내용, main 커밋이 고정됨) | 저장소 → 운영 반영 |
| 운영 반영 승인(`release`·`admins`, **요청자 아닌 사람**) | 요청 내용·대상 커밋 확인 → 승인(asset-cms 가 태그 `v<버전>` 을 만들고 `db-deploy-prod` 시작) 또는 반려(사유 필수) | 저장소 → 운영 반영 |

### 2.4 자동 (asset-cms 서버 docker 안 실행기)

| 워크플로 | 언제 | 대상 | 결과 |
|---|---|---|---|
| `db-me` | 작업 브랜치 push(db/ 변경), 수동 | 개인·공용 스키마 | 파이프라인 화면 |
| `db-pr` | PR | CI 스키마(적용→되돌리기→재적용→원상복구) | PR 댓글, 필수 검사 |
| `db-deploy-dev` | `dev` 병합 | 기준 → 공용 | 선점 해제 |
| `db-admin` | `db/admin` 병합 | 계정·권한·공용 운영 | 공지 |
| `db-drift` | 매일 06:00 | 기준·공용(운영은 설정 시) | 다르면 흡수 PR + 공지 |
| `db-overlay-report` | 매주 월 09:00 | 개인 스키마 | 오래된 덧씌움 공지 |
| `db-prod-snapshot` | 운용 데이터 재적재 요청 병합 | 운영 → 적재용 → 기준 → 공용(데이터만, 가림) | 공지 |
| `db-deploy-prod` | 태그 `v*` | 운영 DB(운영 실행기 `db-prod`) | 성공·실패 공지 |

### 2.5 운영과의 동기화

| 방향 | 무엇 | 방법 |
|---|---|---|
| 개발 → 운영 | 코드·표 변경·기준 데이터 | 운영 반영 요청 → 다른 사람 승인 → 태그 → `db-deploy-prod`(운영 원문이 직전 태그와 다르면 멈춤) |
| 운영 → 개발 | **데이터만**(가림) | 관리 → DB 환경 → 운용 데이터 재적재 요청 |
| 운영 → 개발 | 구조·코드 | 하지 않음(원본은 저장소). 운영에서 바뀐 것은 대조로 찾아 hotfix 로 저장소에 옮김 |
| 긴급 | hotfix | `main` 에서 `hotfix/…` → PR(→ `main`) → 태그 → 같은 수정을 `dev` 로 PR |

---

## 3. 전체 구성도

```mermaid
flowchart TB
  subgraph PC["사용자 PC (git 만)"]
    DEV1[개발자: git clone·push<br/>SQL 도구·로컬 웹(개인 스키마로 접속)]
    ADM1[관리자·승인자: 브라우저]
  end

  subgraph SRV["asset-cms 서버 (Linux · docker compose 한 벌)"]
    PX[proxy nginx HTTPS]
    WEB[web 화면]
    BE[backend API<br/>대상 시스템·사용자·DB 접속·선점·알림]
    CDB[(cms-db<br/>PostgreSQL)]
    GT[Gitea<br/>조직 = 대상 시스템<br/>저장소·PR·Actions·패키지]
    GDB[(gitea-db)]
    RB[runner-build]
    RD["runner-db (라벨 db-dev)<br/>작업마다 Java 21 컨테이너 + db-tools<br/>/opt/jdbc 드라이버"]
  end

  subgraph TDEV["대상 개발 DB (시스템마다, 예: ICAM 개발 Tibero)"]
    S0[("기준 &lt;기준&gt;")]
    SW[("공용 &lt;기준&gt;_WORK")]
    SC[("CI &lt;기준&gt;_CI")]
    SM[("개인 &lt;기준&gt;_&lt;아이디&gt;<br/>코드만 + 동의어")]
    SS[("적재용 &lt;기준&gt;_SNAP")]
  end

  subgraph TPRD["대상 운영망"]
    RP["운영 실행기 (라벨 db-prod)"]
    PDB[(대상 운영 DB)]
  end

  DEV1 -- git push/clone --> PX
  ADM1 -- 화면 --> PX
  PX --> WEB & BE & GT
  BE --> CDB
  BE -- API·Sudo --> GT
  GT --> GDB
  GT -- 웹훅 --> BE
  GT -- 작업 --> RD & RB & RP
  RD -- db-me --> SM & SW
  RD -- db-pr --> SC
  RD -- db-deploy-dev --> S0 & SW
  RD -- db-admin·drift --> S0 & SW & SM
  SM -. 동의어 .-> SW
  RP -- db-deploy-prod --> PDB
  RP -- 가린 데이터 반출 --> RD
  RD -- 적재 --> SS --> S0
  DEV1 -. SQL 도구 .-> SM
```

| 구성 | 어디 | 비고 |
|---|---|---|
| asset-cms(web·backend·cms-db) | asset-cms 서버 docker | 대상 시스템이 늘어도 한 벌 |
| Gitea | 같은 compose | 대상 시스템마다 조직 1개 |
| 실행기 `db-dev` | 같은 서버(또는 별도 VM 권고) | 모든 시스템 공용. 접속 정보는 저장소마다 비밀값 |
| 실행기 `db-prod` | 대상 운영망 | 운영 DB 반영·반출만 [확인 필요: 위치] |
| JDBC 드라이버 | 서버 `/opt/jdbc` | 대상 DB 종류별(상용은 이미지에 넣지 않음) |
| 대상 DB | 원래 있는 DB 서버 | docker 밖. 서버 배치는 아래 표 |
| 사용자 PC | 각자 | git·편집기·SQL 도구만 |

서버 배치(관리 → DB 접속 정보 위쪽 "서버 배치"에서 확인):

| 스키마 | 서버 | 다른 서버일 때 |
|---|---|---|
| 개인 `<기준>_<아이디>` · 공용 `<기준>_WORK` · 관리 계정 | **작업 서버 — 반드시 같은 서버** | 허용하지 않음(개인이 공용 것을 동의어로 빌려 쓰기 때문). 화면에 오류로 표시 |
| 개발 DB `<기준>` | 작업 서버와 같아도 달라도 됨 | 처음 복제·다시 채우기·맞추기·원본과 비교를 db 도구가 `DB_DEV` 접속으로 읽어 넣음(느림). 운용 데이터 적재는 [미구현] |
| CI `<기준>_CI` | 〃 | CI 처음 복제·다시 채우기를 `DB_CI` 접속으로 넣음 |
| 운영 | 보통 다른 서버 | 지금과 같음(저장소 파일만 반영) |

같은 서버인지는 JDBC 주소에서 매개변수(`?`·`;` 뒤)를 뺀 나머지가 같은지로 본다. 같은 서버를 IP·호스트명으로 다르게 적으면 다른 서버로 보아 느린 방식으로 복사하므로 주소를 똑같이 적는다.
PostgreSQL 은 데이터베이스가 다르면 서로 조회할 수 없어 다른 서버로 본다.

---

## 4. 아직 없는 것 · 확인할 것

| 항목 | 상태 |
|---|---|
| 처음 복제(공용·CI 스키마를 기준에서 통째로) | 구현, [확인 필요] 실제 Tibero 의 GET_DDL 변형 설정·큰 표 시간 |
| 실행 중 끊김(결과 불명) | 구현: V·U·관리 스크립트는 실행 전 "실행 중"을 이력에 남기고, 끝 기록이 없으면 다음 실행이 멈춤 → DBA 확인 → 관리 → DB 환경 → 실행 결과 확인 처리 [확인 필요: 실제 DB] |
| 개발·CI 가 작업 서버와 다른 서버 구성 | 구현(db 도구가 읽어 넣음), [확인 필요] 실제 DB 의 LOB·날짜 형식 복사. 이 구성의 운용 데이터 적재는 [미구현] |
| PostgreSQL 계열 대상 DB | 일부: db 도구의 DB 종류별 분리(Dialect) 완료 — 스크립트·오브젝트 적용·시험·이력 [확인 필요]. 원문 추출·개인 스키마(search_path)·계정 스크립트·검사 규칙은 [미구현] |
| Tibero 딕셔너리 열 이름 차이(`ALL_SYNONYMS` 등) | 동의어 대상 열은 자동 선택하도록 고침. 나머지는 관리 → DB 접속 정보 → 딕셔너리 점검으로 [확인 필요] |
| 견본으로 만든 저장소의 `$REPO_OWNER` 바뀜, 보호 규칙 복사 | [확인 필요] 시험 T8 |
| 기준선 화면 요청, git 토큰 발급 화면, 첫 비밀번호 전달 방법 | [미구현] |
| 운영 실행기 위치, 가림 열 목록 | [확인 필요] 운영 쪽 협의 |
| 운영 승인 게이트 | 구현: 태그 `v*` 는 asset-cms 서비스 계정만(ops/04), 요청자 ≠ 승인자. [확인 필요] Gitea API 로 만든 태그가 `db-deploy-prod` 를 시작하는지, 사이트 관리자가 태그 보호를 우회하는지 |
