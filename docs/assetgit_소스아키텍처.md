# assetGit 소스 아키텍처 (Docker 환경)

- 작성 2026-12-20 · 대상: assetGit 개발자, 플랫폼 관리자
- 구성 방안은 [assetgit_구성방안.md](assetgit_구성방안.md), 화면·API 설계는 [ICAM_형상관리포털_설계서.md](ICAM_형상관리포털_설계서.md)를 따른다. 이 문서는 **소스가 어디에 무엇으로 있는지**만 적는다.

---

## 1. 저장소 구조

```
assetGit-docker/
  backend/                  assetGit 서버 (Spring Boot 3.4, Java 21, Maven, MyBatis, Flyway)
  frontend/                 assetGit 화면 (React 18, TypeScript, Vite, Ant Design 5, TanStack Query, Zustand)
  db-tools/                 db 도구 (Java 21 명령줄, 의존성 없음): apply·diff·restore(개발자), verify·deploy·admin(파이프라인)
  docker-compose.yml        개발 PC 통합 실행: 화면·서버·플랫폼 DB + Gitea·Gitea DB (+ 실행기, 시험)
  .env.example              포트·사내 미러 주소 (비밀값 없음)
  scripts/local-init.ps1    개발 PC 첫 준비: 비밀값 파일, Gitea 서비스 계정·토큰, 시험 조직·사용자
  secrets/                  비밀값 파일 (저장소에 넣지 않음, .gitignore)
  deploy/
    assetgit/              서버 배포(/data/assetgit) 한 벌: HTTPS 프록시, 화면, 서버, 플랫폼 DB, Gitea, Gitea DB, 백업,
                            실행기(profile), Gitea 운영 스크립트(ops/), 실행기 설정(runner/), 템플릿 저장소
  docs/ db/ tools/ analysis/  설계 문서, ICAM DB·PB 도구(참고 구현)
```

## 2. 실행 구성

```mermaid
flowchart LR
  B["브라우저"] --> FE["frontend<br/>Nginx: 정적 화면 + /api 넘김"]
  FE -- "/api" --> BE["backend<br/>Spring Boot :8080"]
  BE --> DB[("assetgit-db<br/>PostgreSQL 16")]
  BE -- "REST + Sudo" --> G["gitea 28.4"]
  G --> GDB[("gitea-db")]
  G -- "웹훅(HMAC)" --> BE
  G --> R["runner (선택)"]
  BE -. "접속 시험만" .-> T[("시스템 DB<br/>Tibero 등")]
  PC["개발 PC git"] -- "개인 토큰" --> G
```

| 환경 | 파일 | 차이 |
|---|---|---|
| 개발 PC | `docker-compose.yml` | Gitea까지 한 번에 띄움. `local` 프로필(가짜 계정 `dev-admin`·`dev01`), 포트는 127.0.0.1만. 소스 폴더를 컨테이너에 붙이지 않고, 비밀값·JDBC 드라이버는 볼륨 `asset-cms-secrets`·`asset-cms-jdbc`로 복사해 씀(exFAT·네트워크 드라이브는 Docker Desktop이 bind mount 못 함) |
| 서버 | `deploy/assetgit/docker-compose.yml` | **Gitea 포함** 한 벌(별도 Gitea compose 없음). HTTPS 프록시, AD 로그인, 매일 백업(플랫폼 DB·Gitea), 실행기는 profile `runner`. assetGit 이미지는 보관소에서 받음(서버에서 빌드 안 함) |

| 서비스 | 개발 PC 주소 |
|---|---|
| 화면 | http://127.0.0.1:18088 |
| 서버 API | http://127.0.0.1:18080 (`/actuator/health`) |
| Gitea | http://127.0.0.1:13000 (서버 관리자 비상용), SSH 13222 |

## 3. 서버 패키지 (`backend/src/main/java/com/assetgit`)

| 패키지 | 맡는 일 | 상태 |
|---|---|---|
| `config` | 보안(세션·CSRF·URL 권한), 로그인 수단(local / AD), 설정 값 | 구현 |
| `common` | 오류 형식 `{code, message}`, Gitea 오류 옮기기 | 구현 |
| `core/auth` | 로그인·로그아웃·내 정보, 가입 대기 등록, 세션 사용자(`CurrentUser` = Sudo 대상의 유일한 출처) | 구현 |
| `core/gitea` | Gitea 호출(`asUser` = Sudo, `admin`), **연동 값 결정(플랫폼 DB → 설정 파일)** | 구현 |
| `core/crypto` | 플랫폼 DB 안 비밀값 암호화(AES-256-GCM, 키는 DB 밖 파일) | 구현 |
| `core/admin` | **관리 → Gitea 서버(SCM-960), 관리 → DB 접속 정보(SCM-970)** | 구현 |
| `core/dbconn` | 시스템별 DB 접속 정보 저장·시험·Actions 비밀값 반영 | 구현 |
| `core/system` | 시스템 = Gitea 조직, 내가 속한 시스템, 켜진 확장 | 구현 |
| `core/api` | 저장소 목록, 코드·커밋·브랜치·파이프라인 실행 목록(SCM-100~130·400), PR 목록·상세·만들기·댓글·리뷰·병합(SCM-200~220) | 구현(파일 수정·로그 보기는 다음) |
| `core/hook` | 웹훅 서명 검증·중복 제거·기록, PR 병합 시 그 브랜치의 DB 선점 해제 | 구현(SSE는 다음) |
| `core/audit` | 감사 기록 | 구현 |
| `core/mirror` | git 읽기 사본(blame·검색·그래프) | 자리만(2차) |
| `core/deploy` | 환경·릴리스·운영 배포 승인·증적 | 자리만(4·5단계) |
| `ext/dbconfig` | DB 형상: **작업 선점**(선점·해제·병합 시 자동 해제, 도구용 조회 API), **PR의 DB 변경 미리 보기**(폴더 규칙, V/U 짝, 번호 중복, 이미 올라간 스크립트 수정 금지, 선점자 대조, 관리 작업 표시). 승격 현황·드리프트는 다음 | 일부 |
| `ext/intake` | 소스 반입(ICAM PB) | 자리만(2차) |

플랫폼 DB 표는 `backend/src/main/resources/db/migration/V1__platform_schema.sql`(Flyway)에 있다.

## 4. 관리자 연동 설정

형상관리 관리자(`PORTAL_ADMIN`)는 화면의 **관리** 메뉴에서 외부 연동 값을 등록한다. 비밀값은 입력만 받고, 화면과 API 응답에는 "설정됨"만 보인다. 바꾼 사람과 바뀐 항목은 감사 기록에 남지만, 값 자체는 남지 않는다.

### 4.1 Gitea 서버 (SCM-960, `/api/admin/gitea-server`)

| 항목 | 내용 |
|---|---|
| API 주소 | assetGit 서버가 Gitea API를 부르는 내부 주소. 같은 Docker 네트워크면 `http://gitea:3000` |
| 복제 주소 / SSH 복제 주소 | 개발 PC의 `git clone` 주소. 화면의 "복제 주소 복사"에 보임 |
| 서비스 계정 토큰 | Gitea **사이트 관리자** 계정의 토큰. 사이트 관리자가 아니면 Sudo가 안 되므로 저장을 거절 |
| 웹훅 서명 비밀값 | Gitea 웹훅에 넣은 값과 같아야 함 |
| 저장 규칙 | 저장 전에 자동으로 연결을 시험(`/version`, `/user`)하고, 실패하면 저장하지 않음. 비밀값 칸을 비워 두면 기존 값을 유지 |
| 우선순위 | 화면에서 저장한 값(플랫폼 DB) → 없으면 설정 파일(`secrets/gitea_service_token`, `GITEA_BASE_URL`). 저장하면 다음 호출부터 바로 적용(재기동 불필요) |

### 4.2 DB 접속 정보 (SCM-970, `/api/admin/db-connections`)

시스템마다 용도별로 하나씩 둔다. 용도는 [DB_형상관리방안_3단계.md](DB_형상관리방안_3단계.md) 4A.4의 계정 분리를 따른다.

| 용도 | 뜻 | 쓰는 곳 | Actions 비밀값 반영 |
|---|---|---|---|
| `WORK` | 공용 작업 스키마(`ICAM_WORK`) | 개발자 `db apply`, `db-work-rebuild` | 조직 또는 저장소 |
| `CI` | CI 스키마 | `db-pr` | 조직 또는 저장소 |
| `DEV` | 기준 스키마(개발 배포) | `db-deploy-dev` | 조직 또는 저장소 |
| `PROD` | 운영 배포 | `db-deploy-prod` (운영 전용 실행기) | **전용 저장소만**(`REPO:…`) |
| `ADMIN` | 관리 계정(계정·스키마·권한) | `db-admin` | **전용 저장소만** |
| `READONLY` | assetGit 조회용 | 변경 이력·드리프트 화면 | 반영 안 함 |

| 기능 | 내용 |
|---|---|
| 등록·수정·삭제 | JDBC 주소, 계정, 비밀번호, DB 종류(Tibero·Oracle·PostgreSQL 등), 설명, 사용 여부. 주소에 비밀번호를 넣으면 거절 |
| 연결 시험 | 저장 전·후 모두. 연결 → `isValid` → 제품·버전·계정명만 읽고 닫음. **SQL을 실행하지 않음.** 15초 제한. 오류 문구에서 비밀번호를 가림 |
| 드라이버 | PostgreSQL은 내장. Tibero·Oracle 같은 상용 드라이버는 이미지에 넣지 않고 `/opt/jdbc`(읽기 전용 볼륨)에서 불러옴 |
| Actions 비밀값 반영 | `<접두어>_JDBC_URL`, `<접두어>_USER`, `<접두어>_PASSWORD`를 Gitea 조직(`ORG`)이나 저장소(`REPO:<이름>`) 비밀값으로 넣음. 워크플로는 Gitea 비밀값만 읽음 |
| 금지 | 운영·관리 계정을 조직 전체 비밀값으로 넣는 것(화면·서버·DB 제약 세 곳에서 막음) |

## 5. 비밀값

| 값 | 어디에 | 누가 읽나 |
|---|---|---|
| 플랫폼 DB 비밀번호 | `secrets/assetgit_db_password` | backend, assetgit-db |
| 마스터 키 | `secrets/master_key` (base64 32바이트) | backend. **잃으면 화면에서 저장한 비밀값을 모두 다시 넣어야 함** |
| Gitea 서비스 토큰(첫 기동용) | `secrets/gitea_service_token` | backend |
| 웹훅 비밀값(첫 기동용) | `secrets/webhook_secret` | backend |
| Gitea DB 비밀번호 | `secrets/gitea_db_password` | gitea, gitea-db (개발 PC만) |
| 화면에서 넣은 Gitea 토큰·DB 비밀번호 | 플랫폼 DB(암호문) | backend만 복호화 |

## 6. 개발 PC에서 실행

```powershell
copy .env.example .env
powershell -ExecutionPolicy Bypass -File scripts/local-init.ps1   # 처음 한 번
docker compose up -d --build                                       # 그 뒤
docker compose build --build-arg SKIP_TESTS=false backend          # 서버 시험(이미지 빌드 안에서)
```

- `secrets/` 파일을 바꾸면 `local-init.ps1`을 다시 실행한다. 볼륨으로 다시 복사하고, 이미 만든 것은 건너뛴다.

- 로그인: `dev-admin` / `dev-admin-pw` (관리자), `dev01` / `dev01-pw` (개발자). 개발 PC 전용 가짜 계정이다.
- Tibero 접속 시험을 하려면 `JDBC_DRIVER_DIR_HOST` 환경변수에 Tibero JDBC jar가 있는 폴더를 넣고 `local-init.ps1`을 다시 실행한다.
- 화면만 고칠 때: `cd frontend; npm run dev` → http://127.0.0.1:5173 (`/api`는 18080으로 넘어감).

## 6A. 형상관리 화면 (1차)

| 화면 | 주소 | 서버 API (`/api` 아래) |
|---|---|---|
| 저장소 상세(코드·커밋·브랜치·PR·파이프라인 탭) | `/repos/{조직}/{저장소}` | `repos/{o}/{r}`, `…/contents?path&ref`, `…/commits?sha&path`, `…/branches`, `…/actions/runs` |
| 커밋 상세·diff | `/repos/{o}/{r}/commits/{sha}` | `…/commits/{sha}` |
| PR 만들기 | `/repos/{o}/{r}/pulls/new` | `POST …/pulls` |
| PR 상세(대화·변경 파일·커밋·검사·DB 변경, 리뷰, 병합) | `/repos/{o}/{r}/pulls/{n}` | `…/pulls/{n}`, `/files`, `/diff`, `/commits`, `/db`, `POST /comments`, `/reviews`, `/merge` |
| DB 형상 → 작업 선점 | `/ext/dbconfig/locks` | `ext/dbconfig/{시스템}/locks` (GET·POST, DELETE `?objectKey=`) |

- 모든 Gitea 호출은 로그인 사용자로서(Sudo) 한다. 볼 권한·승인 규칙(자기 PR 승인 금지, 승인 수, 코드 소유자, 필수 검사)은 Gitea가 판단하고, 거절 사유를 그대로 화면에 보인다.
- 경로로 받은 저장소·브랜치·파일 이름은 `RepoNames`로 확인한 뒤 Gitea 주소에 넣는다(`..`, 템플릿·쿼리 기호 거절).
- 선점 키는 `스키마/종류/이름`(예: `ICAM/procedure/SR_XXX`). 저장소 경로 `db/objects/<스키마>/<종류>/<이름>.sql`과 1:1이다. `dev`·`main`으로는 선점할 수 없다. 푸는 사람은 본인·포털 관리자이고, PR이 병합되면 그 브랜치의 선점이 웹훅으로 풀린다(닫기만 하면 그대로).
- PR의 "DB 변경" 탭은 파일 이름·선점만 보는 미리 보기다. 오류가 있으면 화면의 병합 단추가 막히지만, **강제는 `db-pr` 필수 검사**(브랜치 보호)로 한다. 작업 스키마(`ICAM_WORK`) 대조·INVALID·CI 스키마(`ICAM_CI`) 적용은 `db-pr` 워크플로가 하고 결과는 "검사" 탭에 보인다.
- 개발 PC에서 웹훅을 쓰려면 Gitea 조직에 `http://backend:8080/api/hooks/gitea`(비밀값 = 관리 → Gitea 서버의 웹훅 비밀값) 웹훅을 걸어 둔다.

## 6B. db 도구와 DB 워크플로 (3단계)

`db-tools/`는 DB 원문을 저장소 파일 기준으로 넣고 검증하는 명령줄 도구다(구현방안 5·6장 방법 A). 실행 의존성이 없고, Tibero·Oracle JDBC 드라이버는 넣지 않고 `DB_DRIVER_DIR` 폴더에서 읽는다.

| 명령 | 누가·어디서 | 하는 일 |
|---|---|---|
| `db apply` | 개발자 PC → 공용 작업 스키마(`ICAM_WORK`) | 기준(`origin/dev`) 대비 내 변경(커밋 안 한 것 포함)을 넣는다. 선점 확인(assetGit) → 적용 전 비교(지금 원문이 기준이거나 내가 마지막에 넣은 것인지) → V 스크립트 → 오브젝트 → 재컴파일 → INVALID 증가 확인 → 이력 |
| `db diff` | 개발자 | 파일 ↔ 스키마 원문 비교(`--all`이면 `db/objects` 전체) |
| `db restore 스키마/종류/이름` | 개발자 | 기준 브랜치 원문으로 되돌림(기준에 없으면 지움) |
| `db verify` | `db-pr` 워크플로 → CI 스키마(`ICAM_CI`) | 파일 규칙 → 작업 스키마 원문 대조(시험한 것 = 올린 것) → CI 스키마에 이 PR만 적용 → INVALID → U·V 왕복 → CI 스키마 원상 복구. 결과를 PR 댓글로 |
| `db deploy` | `db-deploy-dev` 워크플로 → 기준 스키마 | `dev` 병합분 적용. 적용 전 대조(저장소 밖 변경이면 멈춤) |
| `db admin` | `db-admin` 워크플로 → 관리 계정 | `db/admin/A…` 실행. `${이름}` 자리는 비밀값 환경변수로 채우고 값은 남기지 않음 |

| 항목 | 내용 |
|---|---|
| 접속 설정 | `<접두어>_JDBC_URL`·`_USER`·`_PASSWORD`·`_SCHEMA_MAP`. 접두어는 assetGit "DB 접속 정보"의 Actions 비밀값 이름과 같다(`DB_WORK`, `DB_CI`, `DB_DEV`, `DB_ADMIN`). 개발 PC는 환경변수 또는 `~/.assetgit/db.properties` |
| 스키마 대응 | `ICAM=ICAM_WORK,KSD=KSD_WORK`. 파일에는 원래 이름을 두고, 넣을 때만 문자열·주석 밖의 `ICAM.`을 바꾼다. 첫 항목이 변경 스크립트의 기본 스키마 |
| 선점 확인 | `ASSETGIT_URL`·`ASSETGIT_SYSTEM`·`ASSETGIT_TOKEN`(개인 Gitea 토큰, 권한 `read:user`·`read:organization`). 서버 `GET /api/tool/dbconfig/{시스템}/locks`가 그 토큰으로 Gitea에 누구인지 묻는다 |
| 이력 | 접속 계정 스키마의 `DB_CHANGE_HISTORY`(없으면 처음에 만든다). KIND: V·U·R(오브젝트)·A(관리)·X(삭제) |
| 문장 나누기 | PL/SQL은 혼자 있는 `/` 줄까지, 그 밖은 문자열·주석 밖 `;`까지. `setEscapeProcessing(false)` |
| 워크플로 | `deploy/assetgit/template-repo/.gitea/workflows/db-pr.yml`·`db-deploy-dev.yml`·`db-admin.yml`. 실행기 라벨 `icam-db`, 드라이버 `/opt/tibero-jdbc` |
| 도구 배포 | `db-tools/target/db-tools.jar`를 Gitea 패키지 저장소에 올리고(`PUT /api/packages/platform/generic/db-tools/<버전>/db-tools.jar`), 저장소 변수 `DB_TOOLS_VERSION`으로 고른다 |
| 필수 검사 | 브랜치 보호의 상태 검사에 `db-pr / verify (pull_request)`를 넣어야 화면의 "DB 변경" 미리 보기가 아니라 실제 검사로 병합이 막힌다 |

**검증 상태(2026-12-20)**

- 단위 시험 15건(문장 나누기, 스키마 이름 바꾸기, 원문 정규화, 파일 분류, 선점 응답, 자리표시자) 통과. git 변경 찾기·파일 규칙·설정 오류는 임시 저장소로 확인.
- **DB에 실제로 넣는 부분(apply·verify·deploy·admin)은 아직 DB에서 돌려 보지 않았다.** Oracle 호환 시험 DB를 띄우다 개발 PC의 Docker 디스크가 가득 차 중단했다. Tibero에서 `ALL_ERRORS`·`ALTER SESSION SET CURRENT_SCHEMA`·`ROWNUM` 동작 **[확인 필요]**.
- 워크플로 YAML은 실행기에서 돌려 보지 않았다.

**알려진 한계**

| 항목 | 내용 |
|---|---|
| CI 스키마 원상 복구 | 실행이 끝날 때 U와 기준 원문으로 되돌린다. 중간에 실행기가 죽으면 남으므로 `db-work-rebuild`(다음)로 다시 만든다 |
| VIEW·SYNONYM | 원문 대조를 하지 않는다(`ALL_SOURCE`에 없음) |
| 오브젝트 파일 삭제 | DB에서 지우지 않는다. 지우는 V 스크립트를 따로 올린다 |
| `db/seed` | 아직 적재하지 않는다 |
| 운영 반영 | `db deploy --target DB_PROD`로 같은 명령을 쓰지만, 운영 승인·운영 전용 실행기 워크플로는 5단계에서 만든다 |
| exFAT 폴더 | git이 소유자 확인으로 막는다. 도구는 이 확인을 우회하지 않으므로 저장소를 NTFS 드라이브에 두거나 `safe.directory`를 사용자가 직접 정한다 |

## 7. 다음 차수에서 채울 것

| 차수 | 소스 위치 | 내용 |
|---|---|---|
| 1 | `core/api`, `pages/core` | 화면에서 파일 수정(SCM-111), 줄 댓글, 파이프라인 로그·재실행, 홈(내 작업), git 토큰, 가입 승인·사용자·팀, 시스템 등록, 감사 조회 |
| 1 | `core/admin` | 시스템 관리자(자기 조직만, D10) 권한 확인 |
| 2 | `core/mirror`, `ext/intake` | git 읽기 사본, 소스 반입 |
| 3 | `db-tools`, 템플릿 워크플로 | Tibero에서 apply·verify·deploy 검증, `db status`, `db-drift`(매일 대조·흡수 PR), `db-work-rebuild`, `db/seed` 적재 |
| 3 | `ext/dbconfig` | 작업 스키마 변경 내역, 단계별 승격 현황(`DB_CHANGE_HISTORY`), 출처 없는 변경 |
| 4·5 | `core/deploy` | 환경·릴리스·운영 승인·증적 |
