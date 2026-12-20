# ICAM 사무수탁시스템 전환 방법론 — VS Code · Gitea · Claude Code 개발 환경

> 작성 2026-12-03. PowerBuilder(C/S) ICAM2021 → Spring Boot(Java) 기반 웹 애플리케이션 전환의 **전체 방법론**과 **개발 환경 구축 절차**.
> 이미 확정된 결정(스택·DB·보안 규칙)은 [ICAM_웹전환_가이드.md](ICAM_웹전환_가이드.md)·[CLAUDE.md](../CLAUDE.md)를 따르고, 이 문서는 그 위에 **VS Code 개발 환경, Gitea 형상관리, Claude Code 작업 방식**을 더한다. (Eclipse는 쓰지 않는다 — 사용자 결정 2026-12-03)
> 표에서 `확인 필요`로 적은 항목은 도입 전에 공급사 문서·실측으로 확인한다.

## 목차
1. [전환 개요](#1-전환-개요)
2. [대안 비교표](#2-대안-비교표)
3. [목표 개발 환경 구성](#3-목표-개발-환경-구성)
4. [구축 절차](#4-구축-절차)
5. [전환 방법론 (공정)](#5-전환-방법론-공정)
6. [형상관리·품질 게이트 운영](#6-형상관리품질-게이트-운영)
7. [역할 분담 — 사람 vs Claude Code](#7-역할-분담--사람-vs-claude-code)
8. [리스크와 결정 필요 사항](#8-리스크와-결정-필요-사항)

---

## 1. 전환 개요

| 구분 | 현행 (ICAM2021) | 목표 |
|---|---|---|
| 화면 | PowerBuilder 12.6 + PowerFrame, 탭 MDI | React SPA (TypeScript, Vite, AG Grid Community, Ant Design) — 브라우저에서 실행 |
| 서버 | jTier 미들웨어 | **Spring Boot 3.4 + Java 21 + MyBatis** REST API |
| DB | Tibero 6 | **그대로 재활용** (테이블·프로시저·함수 원본 호출) |
| 보고서 | M2Soft RD(.mrd) | 미결 — 기본안 JasperReports → PDF |
| 개발 도구 | PowerBuilder IDE | **VS Code**(백엔드·프론트 공통) + **Claude Code** (Eclipse 미사용) |
| 형상관리 | (PBL 파일 단위) | **Gitea** (사내 설치형 Git 서버, PR 리뷰, Actions CI) |

"앱 버전"은 **브라우저로 쓰는 웹 애플리케이션**을 뜻하는 것으로 정리했다. 모바일 네이티브 앱은 범위 밖이며, 필요하면 같은 REST API 위에 별도로 얹는다.

전환 방식은 **분석 기반 재개발**이다: 원본 소스(`.srw/.srd/.sru`)를 UTF-8로 꺼내 → 스크립트로 사실(SQL·컬럼·이벤트)을 뽑고 → Claude Code 에이전트가 명세·코드로 옮기고 → 시험·대조 검토로 원본과 같음을 확인한다.

---

## 2. 대안 비교표

### 2.1 전환 전략

| 전략 | 방식 | 장점 | 단점 | 판단 |
|---|---|---|---|---|
| 리호스팅 | Appeon PowerServer 등으로 PB 앱을 그대로 배포 | 가장 빠름, 화면 그대로 | PB·상용 라이선스 유지, PowerFrame 지원 불확실, 기술 부채 그대로 | 제외 |
| 자동 변환 | 상용 변환기(PB → Java/.NET) | 코드량 빠르게 확보 | 변환 코드 품질·유지보수성 낮음, 고가, PowerFrame 암묵 동작 누락 | 제외 |
| 패키지 교체 | 상용 사무수탁 솔루션 도입 | 검증된 기능 | 커스터마이징 비용, 현행 업무 규칙 이식 부담, DB 재설계 | 제외 |
| **분석 기반 재개발** | 원본 근거 명세 → 표준 스택으로 재작성 (AI 보조) | 오픈소스 표준 스택, 업무 규칙 추적 가능, DB 재활용 | 화면 수(916) 만큼 공수, 원본 동일성 검증 필요 | **채택** |

### 2.2 서버(백엔드) 스택 — Spring Boot/Java 외 후보

| 기준 | **Spring Boot + Java 21** | 전자정부 표준프레임워크(eGovFrame) | Spring Boot + Kotlin | ASP.NET Core (C#) | Node.js (NestJS, TS) | Python (FastAPI/Django) |
|---|---|---|---|---|---|---|
| 라이선스 | Apache-2.0 | Apache-2.0 (Spring 기반) | Apache-2.0 | MIT | MIT | MIT/BSD |
| Tibero 접속 | **JDBC 공식 드라이버** (보유) | JDBC (동일) | JDBC (동일) | ODBC/전용 프로바이더 — 확인 필요 | 공식 드라이버 없음, ODBC 경유 — 확인 필요 | ODBC(pyodbc) 경유 — 확인 필요 |
| 원본 SQL·프로시저 호출 | MyBatis로 SQL 원문 유지 | MyBatis 내장 | MyBatis | Dapper 등 | Knex/raw SQL | SQLAlchemy core/raw |
| 엑셀·보고서 | Apache POI, JasperReports (성숙) | 동일 | 동일 | 오픈소스 선택지 적음 | ExcelJS, PDF는 별도 | openpyxl, PDF는 별도 |
| 국내 금융권 인력·레퍼런스 | **가장 많음** | 공공 중심, 많음 | 적음 | 보통 | 적음 | 적음(배치·분석 위주) |
| 트랜잭션·배치 | Spring Tx, Spring Batch | 동일 + 표준 배치 | 동일 | 보통 | 약함 | 보통 |
| VS Code 지원 | **Java·Spring Boot 확장팩** | Spring 확장팩으로 가능 (전용 도구는 Eclipse 기반) | Kotlin 지원 약함 | C# Dev Kit | 기본 지원 | Python 확장 |
| Claude Code 생성 품질 | 높음 | 높음(Spring 그대로) | 높음 | 높음 | 높음 | 높음 |
| 판단 | **채택** (확정) | 공공 감리 대응이 필요하면 호환층으로 검토 가능 | 인력 수급 때문에 비권장 | Tibero 접속 리스크 | Tibero 접속 리스크 | Tibero 접속 리스크 |

> eGovFrame은 Spring 위의 공통 컴포넌트 모음이라, 현재 Spring Boot 구조와 충돌하지 않는다. 사무수탁(민간 금융)에는 필수가 아니므로 감리 요건이 생길 때만 검토한다.

### 2.3 화면(프론트엔드) 방식

| 방식 | 예 | 라이선스 | PB DataWindow 대응 | 판단 |
|---|---|---|---|---|
| **SPA + 오픈소스 그리드** | React + AG Grid Community + Ant Design | MIT | 그리드 편집·정렬·필터 대응, 일부(피벗·엑셀 내보내기 고급) 직접 구현 | **채택** (확정) |
| SPA (다른 프레임워크) | Vue 3 / Angular | MIT | 동일 | 대안 가능, 이미 React로 94+ 화면 진행 중이라 변경 실익 없음 |
| 국산 UI 플랫폼 | Nexacro, WebSquare | 상용 | 그리드·MDI가 PB와 비슷해 전환 쉬움 | **금지** (오픈소스 원칙) |
| 서버 렌더링 | JSP / Thymeleaf | 오픈소스 | 그리드 편집 UX 약함 | **금지** (CLAUDE.md) |
| 그리드 유료판 | AG Grid Enterprise, MUI X Pro | 상용 | 기능 많음 | **금지** |

### 2.4 개발 도구(IDE)

| 기준 | Eclipse + Spring Tools | IntelliJ IDEA Community | IntelliJ IDEA Ultimate | **VS Code** |
|---|---|---|---|---|
| 라이선스 | EPL-2.0 (무료) | Apache-2.0 (무료) | 상용(유료) | MIT(코드)/무료 배포판 |
| Spring Boot 지원 | STS 플러그인: Boot Dashboard, 프로필 실행, application.yml 자동완성 | 기본 Java/Maven만 (Spring 전용 기능 없음) | 최상 | Spring Boot Extension Pack |
| React/TypeScript | Wild Web Developer (기본 수준) | 약함 | 좋음 | **좋음** |
| Git | EGit (내장) | 내장 | 내장 | 내장 |
| **Claude Code 연동** | **공식 확장 없음** → Eclipse 내장 터미널 또는 별도 터미널에서 `claude` CLI 실행 | 공식 플러그인 (JetBrains 계열) | 공식 플러그인 | **공식 확장** |
| 한 창에서 BE·FE 동시 | 약함 | 약함 | 가능 | **가능** (멀티 루트 워크스페이스) |
| 판단 | **미사용** (사용자 결정) | 백엔드 디버깅 보조로만 선택 가능 | 라이선스 원칙상 비권장 | **기본 IDE** (백엔드·프론트·Claude Code) |

**권장 조합**: VS Code 하나로 백엔드(Java)·프론트(TypeScript)를 모두 다루고, Claude Code는 VS Code 확장 또는 Claude 데스크톱 앱에서 쓴다. 저장소에 이미 `.vscode/settings.json`이 있다. 백엔드 디버깅을 무거운 IDE에서 하고 싶은 개발자만 IntelliJ Community를 보조로 쓴다(같은 폴더를 열면 된다).

### 2.5 형상관리 서버

| 기준 | **Gitea** | Forgejo | GitLab CE | GitHub (현재 원격) | SVN |
|---|---|---|---|---|---|
| 설치 형태 | 사내 설치(단일 바이너리/Docker) | 사내 설치 (Gitea 포크) | 사내 설치 | 클라우드(SaaS) | 사내 설치 |
| 자원 | **매우 가벼움** (수백 MB 메모리) | 동일 | 무거움 (4GB+ 권장) | — | 가벼움 |
| 라이선스 | MIT | GPL-3.0 | MIT(CE) | 상용 서비스 | Apache-2.0 |
| PR·코드 리뷰 | 있음 (승인 규칙, 보호 브랜치) | 동일 | 강력 | 강력 | 없음 |
| CI | **Gitea Actions** (GitHub Actions 문법 호환, act_runner) | Forgejo Actions | GitLab CI | GitHub Actions | 별도(Jenkins) |
| 고객정보·소스 반출 | **사내망에 머묾** | 동일 | 동일 | 외부 클라우드 | 사내망 |
| Claude Code 연동 | git 그대로 + `tea` CLI / Gitea MCP 서버로 PR·이슈 | 비슷 | `glab` CLI | `gh` CLI, 앱 PR 기능 | 약함(git 기반 워크트리 불가) |
| 판단 | **채택** | 동등 대안 | 자원 부담 | 금융 소스 외부 반출 문제 | Claude Code 묶음 작업(worktree)과 맞지 않음 |

### 2.6 로컬 실행 방식

| 방식 | 용도 | 비고 |
|---|---|---|
| VS Code Spring Boot Dashboard / `launch.json` 실행 (`local` 프로필) | 백엔드 디버깅(중단점) | 가장 자주 씀 |
| `mvnw` / `npm run dev` (터미널) | Claude Code가 시험·실행 확인할 때 | 빠름 |
| `docker compose up` | 새 PC 환경 맞추기, 전체 시험, 시연 | 이미 구성됨 (가이드 2.1) |
| Tomcat(WTP)에 WAR 배포 | — | 불필요 (Spring Boot 내장 서버) |

---

## 3. 목표 개발 환경 구성

```mermaid
flowchart LR
  subgraph PC["개발자 PC (Windows 11)"]
    direction TB
    VS["VS Code<br/>백엔드·프론트 편집·디버깅"]
    CC["Claude Code<br/>에이전트·스킬·CLAUDE.md"]
    REPO[("로컬 Git 저장소<br/>icam-web")]
    LH["localhost<br/>API :8080 · 화면 :5173<br/>(Docker: 28080 · 28088)"]
    H2[("H2 (MODE=Oracle)<br/>가짜 데이터")]
    VS --> REPO
    CC --> REPO
    REPO --> LH --> H2
  end
  subgraph SRV["사내 서버"]
    direction TB
    GT["Gitea<br/>저장소 · PR · 이슈"]
    RN["act_runner<br/>Gitea Actions CI"]
    GT --> RN
  end
  DEV[("개발 Tibero<br/>ERP 공용")]
  REPO <-->|"git push / pull (HTTPS·SSH)"| GT
  CC -->|"tea CLI / Gitea MCP<br/>PR 생성·조회"| GT
  LH -. "tibero-ro 프로필<br/>SELECT만" .-> DEV
```

원칙
- 개발 PC의 웹 앱은 **H2가 기본**, 개발 Tibero는 `tibero-ro`로 **조회만** (CLAUDE.md DB 절대 규칙).
- 원본 `ICAM2021/`은 읽기 전용, 고객자료·접속정보는 저장소에 올리지 않는다(`.gitignore` + `.claude/settings.json` deny).
- Gitea·CI 러너는 **사내망**에 둔다. CI는 H2 시험만 돌리고 Tibero 접속정보를 갖지 않는다.

---

## 4. 구축 절차

### 4.1 Gitea 서버 (사내 서버 1대, Docker 기준)

1. 서버 준비: Linux VM 1대(2 vCPU / 4GB / 디스크 100GB 이상 권장 — 저장소 크기 실측 후 조정), Docker 설치, 사내 DNS 이름(예: `git.<사내도메인>`) 발급.
2. Gitea 실행 — 최신 안정판 이미지, DB는 PostgreSQL 컨테이너(소규모면 SQLite도 가능). **Gitea 자체 DB로 Tibero를 쓰지 않는다**(지원 대상 아님).

   ```yaml
   # /opt/gitea/docker-compose.yml (예시 — 비밀번호는 .env 대신 서버 비밀 저장소로)
   services:
     gitea:
       image: gitea/gitea:<최신 안정판 태그>
       environment:
         - GITEA__database__DB_TYPE=postgres
         - GITEA__database__HOST=db:5432
         - GITEA__database__NAME=gitea
         - GITEA__database__USER=gitea
         - GITEA__database__PASSWD=${GITEA_DB_PASSWORD}
         - GITEA__actions__ENABLED=true
         - GITEA__service__DISABLE_REGISTRATION=true
       volumes: ["./data:/data"]
       ports: ["3000:3000", "2222:22"]
       depends_on: [db]
     db:
       image: postgres:16
       environment:
         - POSTGRES_DB=gitea
         - POSTGRES_USER=gitea
         - POSTGRES_PASSWORD=${GITEA_DB_PASSWORD}
       volumes: ["./pg:/var/lib/postgresql/data"]
   ```

3. 앞단 HTTPS: 사내 Nginx에서 TLS 종료 → `:3000` 프록시. 자가 서명 인증서면 개발 PC에 사내 CA를 신뢰 등록(Git·Java(JDK cacerts)·Node 모두).
4. 관리 설정: 회원가입 막기, 계정은 관리자가 발급(사내 LDAP/AD 연동 가능), 조직 `ICAM` 생성, 팀(개발/리뷰/관리) 권한 분리.
5. CI 러너: 같은 서버 또는 별도 VM에 `act_runner` 등록(관리 화면에서 등록 토큰 발급 → `act_runner register`). 러너 이미지는 JDK 21 + Node 24가 들어간 이미지로.
6. 백업: `gitea dump` 일 단위 + PostgreSQL 덤프, 보관 정책 수립.

### 4.2 저장소 이전 (현재 GitHub → Gitea)

현재 원격(`origin`)은 GitHub다. 이전 순서:

1. **이전 전 점검**: 저장소에 고객자료·접속정보가 없는지 이력까지 확인(gitleaks 등 오픈소스 비밀 스캐너로 전체 이력 스캔). 발견 시 이력 정리 후 이전.
2. Gitea에서 빈 저장소 `ICAM/icam` 생성(또는 Gitea "마이그레이션" 기능으로 GitHub에서 직접 가져오기 — 이슈·PR까지 옮기려면 이 방법).
3. 전체 미러 푸시:
   ```powershell
   git push --mirror https://git.<사내도메인>/icam/icam-web.git
   ```
4. 개발 PC 원격 교체(GitHub는 `github`로 남겨 두었다가 안정화 후 보관 처리):
   ```powershell
   git remote rename origin github
   ```
   ```powershell
   git remote add origin https://git.<사내도메인>/icam/icam-web.git
   ```
5. 보호 브랜치: `main` 직접 푸시 금지, PR 승인 1명 이상 + CI 통과 필수.
6. `.github/` 폴더: Gitea Actions는 `.gitea/workflows/`를 우선 읽고 없으면 `.github/workflows/`를 읽는다. 새 워크플로는 `.gitea/workflows/`에 둔다.

### 4.3 개발자 PC — 기본 도구

| 도구 | 설치 | 확인 |
|---|---|---|
| JDK 21 | Eclipse Temurin 21 (Adoptium의 오픈소스 JDK 배포판 — IDE 아님) | `java -version` |
| Git for Windows | 최신 | `git config --global core.autocrlf false` (줄끝은 `.gitattributes`가 관리) |
| Node.js 24 | LTS 설치 | `node -v` |
| Python 3.12 | `tools/` 스크립트용 | `python -I --version` |
| Docker Desktop | Linux 컨테이너 | `docker compose version` |
| Gitea CLI `tea` | 공식 배포 바이너리 | `tea login add` (토큰은 tea 설정에만, 저장소에 두지 않음) |
| VS Code | 최신 안정판 | 4.4절 확장 설치 |
| Claude Code | CLI(`npm i -g @anthropic-ai/claude-code` 또는 공식 설치 스크립트) + VS Code 확장 또는 데스크톱 앱 | `claude --version` |
| Tibero JDBC | `tibero6-jdbc.jar` 로컬 경로 | 환경변수 `TIBERO_JDBC_JAR` (저장소에 넣지 않음) |

### 4.4 VS Code 설정

1. **확장 설치** (모두 무료, 팀 공통 목록은 `.vscode/extensions.json` 권장 목록으로 저장소에 둔다)
   - Java: **Extension Pack for Java**(Red Hat Java 언어 지원·디버거·Maven·시험 실행), **Spring Boot Extension Pack**(Boot Dashboard, `application.yml` 자동완성)
   - 프론트: **ESLint**, **Vitest**, (선택) Prettier
   - 기타: **Claude Code** 공식 확장, Mermaid 미리보기(문서용), (선택) Gitea 연동 확장 — 라이선스 확인 후
2. **JDK**: 사용자 설정 `java.jdt.ls.java.home`과 `java.configuration.runtimes`에 Temurin 21 경로를 지정한다. (경로는 개인 설정에만, 저장소 `.vscode/settings.json`에는 넣지 않는다.)
3. **인코딩·줄끝(중요)**: `files.encoding = utf8`, `files.eol = \n`(셸·`.cmd`는 `.gitattributes`가 관리). Windows에서 다른 편집기로 MS949 파일을 만들면 한글 메시지·SQL 주석이 깨지므로 CI에서도 검사한다.
4. **워크스페이스 구성**: 저장소 루트를 열되, 색인 부담을 줄이려고 `files.watcherExclude`·`search.exclude`·`java.import.exclusions`에 `ICAM2021/**`, `src-export/**`, `**/node_modules/**`, `**/target/**`, `.claude/worktrees/**`를 넣는다. Java 언어 서버는 `web/backend/pom.xml`만 프로젝트로 인식하게 한다.
5. **실행·디버깅**: `.vscode/launch.json`에 `local` 프로필 실행 구성(`"args": "--spring.profiles.active=local"`)과 프론트 `npm run dev`용 작업(`tasks.json`)을 저장소 공통으로 둔다. **`tibero-ro` 구성에는 접속값을 쓰지 않는다** — `envFile`·`env`에 값을 넣으면 커밋 사고가 나므로, 값은 OS 사용자 환경변수/실행 셸에서 받는다.
6. **Git**: VS Code 내장 Git으로 원격 `origin`(Gitea)에 푸시. PR은 `tea` CLI 또는 Claude Code로 만든다(4.5).
7. **포매터**: 백엔드는 Red Hat Java 확장의 포매터 설정 파일(`java.format.settings.url`)을 저장소에 두고, 프론트는 ESLint 규칙을 따른다 — Claude Code가 만든 코드와 사람 코드의 diff 소음을 줄인다.
8. **Claude Code 연동**: VS Code 확장에서 diff 검토·선택 영역 공유가 되고, Claude Code가 고친 파일은 VS Code에 바로 반영된다(별도 새로고침 설정 불필요).

### 4.5 Claude Code 설정

이미 갖춰진 것: `CLAUDE.md`(프로젝트 규칙), `.claude/agents/`(13개 에이전트), `.claude/skills/`(4개 스킬), `.claude/settings.json`(고객자료 읽기·원본 수정 차단). 추가로 할 일:

1. **실행 위치**: 저장소 루트(`icam-web`)에서 `claude` 실행 → CLAUDE.md·에이전트가 자동 적용. VS Code에서는 Claude Code 확장 패널 또는 통합 터미널에서 실행.
2. **Gitea 연동** (GitHub 전용 기능 대체)
   - PR·이슈: `tea` CLI 사용. 예) `tea pulls create --base main --head feat/w_xxx --title "..."`. 허용 규칙에 `Bash(tea pulls *)` 등을 추가하면 확인 창이 줄어든다.
   - 또는 Gitea 공식 MCP 서버(gitea-mcp)를 `.mcp.json`에 등록 — 토큰은 **환경변수로만** 넘기고 `.mcp.json`에 값을 적지 않는다. (도입 시 라이선스·버전 확인)
   - Claude 데스크톱 앱의 PR 상태·CI 감시·자동 수정 기능은 **GitHub 전용**이므로 Gitea에서는 쓰지 않는다. CI 결과는 Gitea 화면 또는 `tea`로 확인한다.
3. **권한(settings.json)**: 기존 deny 유지 + 추가 권장
   - `Read(**/.env*)`, `Bash(git push --force*)` deny.
   - `.vscode/launch.json`은 Claude Code도 고쳐야 하므로 막지 않는다. 대신 접속값을 넣지 않는 규칙과 CI 비밀 스캔으로 지킨다.
   - DB 접속 도구(sqlplus/tbsql 등) 실행은 ask 또는 deny — DB 쓰기 금지 규칙을 도구 차원에서도 막는다.
4. **개인 설정**: 개인별 허용 목록은 `.claude/settings.local.json`(커밋 금지)에.
5. **훅(선택)**: 파일 수정 후 `npm run lint`/`mvnw -q compile` 자동 실행, 커밋 전 비밀 스캔.

### 4.6 CI (Gitea Actions) 예시

```yaml
# .gitea/workflows/ci.yml
name: ci
on: [pull_request, push]
jobs:
  backend:
    runs-on: ubuntu-latest   # act_runner 라벨에 맞춤
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: { distribution: temurin, java-version: '21', cache: maven }
      - run: cd web/backend && ./mvnw -B verify          # H2만, Tibero 접속 없음
  frontend:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-node@v4
        with: { node-version: '24', cache: npm, cache-dependency-path: web/frontend/package-lock.json }
      - run: cd web/frontend && npm ci && npm run lint && npm run typecheck && npm run test -- --run
  secrets:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
        with: { fetch-depth: 0 }
      - run: gitleaks detect --source . --redact    # 러너 이미지에 gitleaks 포함(MIT)
```

> 사내망이 인터넷 차단이면 `actions/*` 액션을 Gitea에 미러하고, Maven·npm은 사내 프록시 저장소(Nexus OSS 등)를 둔다 — 결정 필요(8장).

### 4.7 구축 완료 체크리스트

- [ ] Gitea HTTPS 접속, 계정·팀·보호 브랜치 설정
- [ ] 저장소 이전 후 비밀 스캔 결과 0건
- [ ] act_runner 등록, `ci.yml` 첫 실행 통과
- [ ] 개발 PC: `java -version` 21, VS Code 확장·UTF-8 설정, Java 언어 서버가 `web/backend` 인식, `local` 실행 → http://localhost:8080
- [ ] `npm run dev` → http://localhost:5173 로그인(가짜 계정)
- [ ] `docker compose up -d --build` → http://127.0.0.1:28088
- [ ] `claude` 실행 → CLAUDE.md 인식, 에이전트 목록 확인, `tea`로 시험 PR 생성·병합
- [ ] VS Code Claude Code 확장에서 diff 검토·적용 확인

---

## 5. 전환 방법론 (공정)

### 5.1 전체 단계

```mermaid
flowchart TD
  S0["0. 준비<br/>환경 구축(4장) · 보안 차단 · PBL 소스 UTF-8 추출"]
  S1["1. 인벤토리<br/>오브젝트·상속·호출·메뉴↔화면 (스크립트)"]
  S2["2. 공통 분석<br/>PowerFrame 암묵 동작 → 웹 공통 대응표"]
  S3["3. 웹 공통 기반<br/>인증·권한·탭 MDI·그리드·코드·메시지·엑셀"]
  S4{"4. 화면 전환 (묶음 반복)<br/>사실 시트로 경로 판정"}
  F["빠른 경로<br/>통합 문서 1장 → BE·FE → 시험 → 게이트"]
  P["정밀 경로<br/>보고서·프로시저·파일 처리 공통 보강 후 전환"]
  S5["5. 검증<br/>H2 시험 · 대조 검토 · 실DB 조회 비교 · 감리 점검"]
  S6["6. 이행<br/>병행 운영 · 보안 일괄 조치 · 운영 배포"]
  S0 --> S1 --> S2 --> S3 --> S4
  S4 -->|fast| F --> S5
  S4 -->|precise| P --> S5
  S5 -->|다음 묶음| S4
  S5 --> S6
```

| 단계 | 산출물 | 주 수행 | 완료 기준 |
|---|---|---|---|
| 0 준비 | 개발 환경, Gitea 저장소, `src-export/` | 사람 + 스크립트 | 4.7 체크리스트 통과 |
| 1 인벤토리 | `analysis/inventory/*.csv` | 스크립트 + `pb-inventory` | 전체 오브젝트·메뉴 매핑 |
| 2 공통 분석 | `analysis/framework.md` | `pb-framework-analyst` | 화면 생명주기·저장·권한 흐름 근거 포함 |
| 3 공통 기반 | `web/` 공통 모듈, 디자인 시스템 | 사람 설계 + `backend-dev`/`frontend-dev` | 표준 화면 1개가 공통만으로 동작 |
| 4 화면 전환 | 화면별 BE·FE 코드, `analysis/convert/*.md` | `screen-converter` 등 | 게이트(6.3) 통과, PR 병합 |
| 5 검증 | 시험 결과, `analysis/parity/`, 감리·보안 보고서 | `parity-reviewer`, `it-auditor`, `security-auditor` | 원본 대비 차이 0 또는 승인된 차이만 |
| 6 이행 | 배포본, 이행 계획 | 사람 | 병행 운영 기간 이상 없음 |

현재 위치: 0~3단계 완료, 4단계 11차 묶음 진행 중(화면 등록 134개). 세부는 [ICAM_웹전환_가이드.md](ICAM_웹전환_가이드.md) 3~7장.

### 5.2 화면 1개 전환 절차 (빠른 경로)

| # | 작업 | 도구 | 결과 |
|---|---|---|---|
| 1 | 사실 시트 생성 (DW SQL·컬럼·이벤트·호출) | `tools/` 스크립트 | 기계 추출 사실 |
| 2 | 뼈대 생성 (Controller/Mapper/화면 틀) | 스크립트 | 빈 구조 |
| 3 | 통합 문서 1장 (명세+설계, 근거 `파일:라인`) | `screen-converter` | `analysis/convert/<w_명>.md` |
| 4 | 백엔드: MyBatis SQL 원문 유지, DB 함수 원본 호출(`// DB CALL`) | Claude Code (+ VS Code 디버깅) | API + H2 시험 |
| 5 | 프론트: AG Grid 화면, 공통 컴포넌트 | Claude Code (+ VS Code) | 화면 + Vitest |
| 6 | 게이트 스크립트 (규칙 위반·누락 검사) | `conv_gate` | 통과 |
| 7 | 대조 검토 (원본 vs 신규, 작성자와 분리) | `parity-reviewer` | 차이 목록 0 |
| 8 | PR → CI → 사람 리뷰 → 병합 | Gitea | `main` 반영 |

### 5.3 진척 관리

- 지표는 **동작하는 화면 수**(문서 수 아님)와 원본 사용 로그 기준 가중 진척률.
- Gitea 이슈 1건 = 화면 1개(라벨: `fast`/`precise`, `묶음-11` 등), 마일스톤 = 묶음. 이슈 보드로 현황을 본다.
- 우선순위: 사용 로그가 많은 화면 → 공통 기능이 갖춰진 화면 → 보고서·프로시저 화면.

---

## 6. 형상관리·품질 게이트 운영

### 6.1 브랜치 전략 (단순 트렁크 기반)

| 브랜치 | 용도 | 규칙 |
|---|---|---|
| `main` | 통합·배포 기준 | 보호, PR + CI + 승인 1명 필수 |
| `feat/<화면ID>` | 화면 1개 전환 | 작업 후 PR, 병합 후 삭제 |
| `batch/bNN/<그룹>` | 묶음 병렬 전환(Claude Code worktree) | 그룹별 PR, 묶음 단위 병합 |
| `fix/<내용>` | 결함 수정 | 근거(원본 `파일:라인` 또는 결함 이슈) 필수 |
| `release/<버전>` | 이행·운영 배포 시점 고정 | 6단계부터 사용 |

- 커밋 메시지: `<화면ID> <무엇을>: <원본 근거 요약>` (현재 관행 유지).
- 태그: 묶음 병합마다 `batch-11` 등.

### 6.2 PR 리뷰 기준

1. 원본 동일성: 통합 문서의 근거 `파일:라인`이 코드와 일치하는가
2. DB 규칙: SQL 원문 유지, DB 함수 원본 호출 표시, 쓰기 시험은 H2만
3. 보안: 하드코딩된 계정·IP 없음(`<redacted>`), 고객 자료 미포함
4. 라이선스: 새 의존성은 PR에 라이선스 기재(오픈소스만, Tibero JDBC 예외)

### 6.3 품질 게이트

| 게이트 | 시점 | 검사 | 자동/수동 |
|---|---|---|---|
| G1 로컬 | 커밋 전 | lint, typecheck, 단위 시험 | Claude Code·훅 |
| G2 전환 | PR 전 | `conv_gate`, `parity-reviewer` | 에이전트 |
| G3 CI | PR | 빌드·전체 시험(H2)·비밀 스캔 | Gitea Actions |
| G4 리뷰 | 병합 전 | 6.2 기준 | 사람 |
| G5 실DB | 묶음 종료 | `tibero-ro` 조회 결과 비교(해시·마스킹) | 사람 실행 |
| G6 단계 | 단계 종료·감리 전 | 감리·보안 점검 보고서 | `it-auditor`, `security-auditor` |

---

## 7. 역할 분담 — 사람 vs Claude Code

| 작업 | 사람 | Claude Code |
|---|---|---|
| 스택·아키텍처·공존 방식 결정 | **결정** | 비교 자료 작성 |
| 원본 분석·명세 | 검토·승인 | **작성** (근거 `파일:라인`) |
| 공통 모듈 설계 | **설계** | 구현·시험 |
| 화면 전환 코드 | 리뷰·디버깅(VS Code) | **작성**·시험 |
| 실DB(Tibero) 조회 확인 | **실행** (접속정보 보유) | 비교 스크립트 제공 (접속정보 없음) |
| DB 쓰기·프로시저 실행 | 명시 요청 시에만 | 하지 않음 (CLAUDE.md 절대 규칙) |
| PR 병합·배포 | **수행** | PR 생성·리뷰 의견 |
| 형상관리 서버 운영 | **수행** | — |

---

## 8. 리스크와 결정 필요 사항

### 8.1 리스크

| 리스크 | 영향 | 대응 |
|---|---|---|
| VS Code Java 지원이 전용 IDE보다 가벼움 | 대규모 리팩터링·프로파일링 기능 부족 | 필요한 개발자만 IntelliJ Community 보조 사용 |
| 저장소 크기(원본·`src-export`) 때문에 VS Code·Java 언어 서버가 느려짐 | 편집·색인 지연 | 4.4-4 제외 설정 |
| Windows 인코딩(MS949) 파일 유입 | 한글 깨짐·잘못된 커밋 | `files.encoding` UTF-8, `.gitattributes`, CI에서 인코딩 검사 |
| GitHub → Gitea 이전 중 이력의 비밀정보 | 사내 서버로 옮겨도 이력에 남음 | 이전 전 전체 이력 비밀 스캔 |
| 사내망 인터넷 차단 | CI 액션·Maven·npm 다운로드 실패 | 사내 프록시 저장소(Nexus OSS 등), 액션 미러 |
| Claude 데스크톱 앱 PR 기능이 GitHub 전용 | CI 자동 감시·자동 수정 불가 | `tea`/Gitea MCP + Gitea 알림 |
| `launch.json`·`.env`·`.mcp.json`에 접속값 저장 | 접속정보 커밋 | 값은 환경변수로만, deny 규칙·비밀 스캔 |
| 화면 수(916) 대비 공수 | 일정 지연 | 사용 로그 우선순위, 묶음 병렬, 미사용 화면 제외 협의 |

### 8.2 결정 필요 사항

| # | 사항 | 선택지 | 권장 |
|---|---|---|---|
| 1 | Gitea 서버 위치·사양 | 사내 VM / 기존 서버 동거 | 전용 VM (4.1) |
| 2 | GitHub 저장소 처리 | 이전 후 보관(Archive) / 삭제 / 미러 유지 | 이전·안정화 후 보관, 비공개 확인 |
| 3 | 백엔드 보조 IDE 허용 | VS Code 단일 / IntelliJ Community 보조 허용 | VS Code 표준, 보조는 개인 선택 |
| 4 | Claude Code ↔ Gitea | `tea` CLI / Gitea MCP | `tea`부터, 필요 시 MCP |
| 5 | CI 의존성 저장소 | 인터넷 직접 / 사내 Nexus OSS | 망 정책에 따름 — 확인 필요 |
| 6 | 계정 연동 | Gitea 자체 계정 / LDAP·AD | 사내 계정 정책에 따름 |
| 7 | 기존 미결(보고서 RD 유지 여부, 공존 방식, 운영 컨테이너화) | 가이드 9장 | 별도 결정 |
