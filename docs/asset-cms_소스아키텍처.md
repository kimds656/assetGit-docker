# asset-cms 소스 아키텍처 (Docker 환경)

- 작성 2026-12-20 · 대상: asset-cms 개발자, 플랫폼 관리자
- 구성 방안은 [asset-cms_구성방안.md](asset-cms_구성방안.md), 화면·API 설계는 [ICAM_형상관리포털_설계서.md](ICAM_형상관리포털_설계서.md)를 따른다. 이 문서는 **소스가 어디에 무엇으로 있는지**만 적는다.

---

## 1. 저장소 구조

```
cms-docker/
  backend/                  asset-cms 서버 (Spring Boot 3.4, Java 21, Maven, MyBatis, Flyway)
  frontend/                 asset-cms 화면 (React 18, TypeScript, Vite, Ant Design 5, TanStack Query, Zustand)
  docker-compose.yml        개발 PC 통합 실행: 화면·서버·플랫폼 DB + Gitea·Gitea DB (+ 실행기, 시험)
  .env.example              포트·사내 미러 주소 (비밀값 없음)
  scripts/local-init.ps1    개발 PC 첫 준비: 비밀값 파일, Gitea 서비스 계정·토큰, 시험 조직·사용자
  secrets/                  비밀값 파일 (저장소에 넣지 않음, .gitignore)
  deploy/
    asset-cms/              서버 배포(/data/asset-cms) 한 벌: HTTPS 프록시, 화면, 서버, 플랫폼 DB, Gitea, Gitea DB, 백업,
                            실행기(profile), Gitea 운영 스크립트(ops/), 실행기 설정(runner/), 템플릿 저장소
  docs/ db/ tools/ analysis/  설계 문서, ICAM DB·PB 도구(참고 구현)
```

## 2. 실행 구성

```mermaid
flowchart LR
  B["브라우저"] --> FE["frontend<br/>Nginx: 정적 화면 + /api 넘김"]
  FE -- "/api" --> BE["backend<br/>Spring Boot :8080"]
  BE --> DB[("cms-db<br/>PostgreSQL 16")]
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
| 서버 | `deploy/asset-cms/docker-compose.yml` | **Gitea 포함** 한 벌(별도 Gitea compose 없음). HTTPS 프록시, AD 로그인, 매일 백업(플랫폼 DB·Gitea), 실행기는 profile `runner`. asset-cms 이미지는 보관소에서 받음(서버에서 빌드 안 함) |

| 서비스 | 개발 PC 주소 |
|---|---|
| 화면 | http://127.0.0.1:18088 |
| 서버 API | http://127.0.0.1:18080 (`/actuator/health`) |
| Gitea | http://127.0.0.1:13000 (서버 관리자 비상용), SSH 13222 |

## 3. 서버 패키지 (`backend/src/main/java/com/assetcms`)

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
| `core/api` | 화면용 REST(지금은 저장소 목록) | 일부 |
| `core/hook` | 웹훅 서명 검증·중복 제거·기록 | 구현(SSE·확장 전달은 다음) |
| `core/audit` | 감사 기록 | 구현 |
| `core/mirror` | git 읽기 사본(blame·검색·그래프) | 자리만(2차) |
| `core/deploy` | 환경·릴리스·운영 배포 승인·증적 | 자리만(4·5단계) |
| `ext/dbconfig` | DB 형상: 작업 선점, 승격 현황, 드리프트 | 자리만(3단계, 선점 표만 있음) |
| `ext/intake` | 소스 반입(ICAM PB) | 자리만(2차) |

플랫폼 DB 표는 `backend/src/main/resources/db/migration/V1__platform_schema.sql`(Flyway)에 있다.

## 4. 관리자 연동 설정

형상관리 관리자(`PORTAL_ADMIN`)는 화면의 **관리** 메뉴에서 외부 연동 값을 등록한다. 비밀값은 입력만 받고, 화면과 API 응답에는 "설정됨"만 보인다. 바꾼 사람과 바뀐 항목은 감사 기록에 남지만, 값 자체는 남지 않는다.

### 4.1 Gitea 서버 (SCM-960, `/api/admin/gitea-server`)

| 항목 | 내용 |
|---|---|
| API 주소 | asset-cms 서버가 Gitea API를 부르는 내부 주소. 같은 Docker 네트워크면 `http://gitea:3000` |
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
| `READONLY` | asset-cms 조회용 | 변경 이력·드리프트 화면 | 반영 안 함 |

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
| 플랫폼 DB 비밀번호 | `secrets/cms_db_password` | backend, cms-db |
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

## 7. 다음 차수에서 채울 것

| 차수 | 소스 위치 | 내용 |
|---|---|---|
| 1 | `core/api`, `pages/core` | 코드 보기, 커밋·브랜치, PR·리뷰·병합, 파이프라인, git 토큰, 가입 승인·사용자·팀, 시스템 등록, 감사 조회 |
| 1 | `core/admin` | 시스템 관리자(자기 조직만, D10) 권한 확인 |
| 2 | `core/mirror`, `ext/intake` | git 읽기 사본, 소스 반입 |
| 3 | `ext/dbconfig`, `platform/db-tools` | 작업 선점, `db` 도구, DB 워크플로 |
| 4·5 | `core/deploy` | 환경·릴리스·운영 승인·증적 |
