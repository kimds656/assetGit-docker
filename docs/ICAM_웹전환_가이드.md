# ICAM2021 웹 전환 가이드 (PowerBuilder C/S → Web)

> 개정: 2026-12-01 (v2 — 시작부터 구현·검증까지 순서대로 재구성. v1(2026-11-25)은 git 이력 참조)
> 대상: 이 프로젝트에 새로 참여하는 개발자·PM, 에이전트 구성을 이어받을 담당자
> 함께 볼 문서: [웹전환_아키텍처.md](웹전환_아키텍처.md)(목표 아키텍처 상세) · [에이전트_자동동기화_구성.md](에이전트_자동동기화_구성.md)(원본 변경 자동 반영 구상) · 프로젝트 규칙 [CLAUDE.md](../CLAUDE.md)

## 목차
1. 한눈에 보기
2. 개발 환경 (Docker 여부 포함)
3. 시작하기 — 0단계 준비
4. 분석 기반 만들기 — 1~2단계
5. 웹 공통 기반 — 3단계
6. 화면 전환 — 4단계 (빠른 경로 / 정밀 경로 / 묶음 운영)
7. 검증 — 시험·게이트·실DB 읽기 전용 확인
8. 에이전트 구조 (CLAUDE.md · agents · skills · tools · 메모리)
9. 결정 사항과 미결 사항
10. 주요 리스크
- 부록 A. 외부 도구 조사 요약
- 부록 B. 보고서(RD) 전환 검토 요약

---

## 1. 한눈에 보기

### 1.1 무엇을 바꾸나

| 구분 | 현행 (ICAM2021) | 목표 |
|---|---|---|
| 화면 | PowerBuilder 12.6 + PowerFrame, 탭 MDI | **React SPA 100%** (TypeScript, Vite, AG Grid Community, Ant Design) |
| 서버 | jTier 미들웨어(3-tier) | **Spring Boot REST API + MyBatis** (화면 렌더링 없음, JSP·Thymeleaf 금지) |
| DB | Tibero 6 | **현행 Tibero 6 그대로 재활용** — 테이블·데이터·프로시저·함수 그대로, DB 함수·프로시저는 원본 호출 |
| 보고서 | M2Soft RD(.mrd 460개) | 미결정 — 결정 전까지 JasperReports → PDF + pdf.js 가 기본안 (부록 B) |
| 라이선스 | 상용 다수 | **오픈소스만** (MIT·Apache-2.0·BSD·EPL·LGPL). 예외: Tibero JDBC 드라이버(보유 라이선스) |

```mermaid
flowchart LR
  subgraph AS["현행 ICAM2021 (C/S)"]
    direction TB
    PB["PowerBuilder 12.6 화면<br/>+ PowerFrame"]
    JT["jTier 미들웨어"]
    RD["RD 보고서 (.mrd)"]
    PB --> JT
    PB --> RD
  end
  subgraph TO["목표 (Web)"]
    direction TB
    FE["React SPA<br/>AG Grid · Ant Design"]
    BE["Spring Boot REST API<br/>+ MyBatis"]
    RP["JasperReports → PDF<br/>(기본안, 미결정)"]
    FE -->|"REST / JSON"| BE
    BE --> RP
  end
  DB[("Tibero 6<br/>테이블·데이터·프로시저·함수<br/>그대로 재활용")]
  JT --> DB
  BE -->|"SQL 원문 유지<br/>DB 함수 원본 호출"| DB
  AS ==>|"분석 기반 재개발"| TO
```

### 1.2 어떻게 바꾸나 — 분석 기반 재개발

자동 변환기나 리호스팅(Appeon)이 아니라, **원본 소스를 근거로 동작을 명세화한 뒤 웹 표준 스택으로 다시 만든다.** 원칙은 셋이다.

1. **원본과 동일하게** — 기능·순서·메시지·회사 범위까지 원본대로. 원본에 없는 보강은 "변경 제안(CA)"으로만 적고, 보안 취약점 조치는 마지막 단계에 일괄로 한다.
2. **추측 금지** — 모든 업무 규칙에 근거 `파일:라인`. 확인 못 한 것은 `확인 필요`.
3. **기계적인 일은 스크립트, 해석은 LLM** — 목록·SQL·테이블 추출은 `tools/` 스크립트가, 명세·구현은 Claude Code 에이전트가 한다.

### 1.3 전체 흐름

```mermaid
flowchart TD
  S0["0. 준비<br/>저장소 · 보안 차단 · PBL 소스 추출(UTF-8)"]
  S1["1. 인벤토리<br/>오브젝트 · 상속 · 호출 · 메뉴↔화면"]
  S2["2. 공통 분석<br/>PowerFrame · 화면 템플릿 암묵 동작"]
  S3["3. 웹 공통 기반<br/>인증 · 권한 · 탭 MDI · 그리드 · 코드 · 메시지"]
  S4{"4. 화면 전환 (반복)<br/>사실 시트로 경로 판정"}
  F["빠른 경로<br/>뼈대 → 통합 문서 1장 → BE·FE → 시험 → 게이트"]
  P["정밀 경로<br/>공통 기능 보강 → 개별 전환"]
  S5["5. 검증<br/>H2 시험 · 게이트 · 실DB 읽기 전용 비교 · 보안·감리"]
  S6["6. 이행<br/>병행 운영 · 보안 일괄 조치"]
  S0 --> S1 --> S2 --> S3 --> S4
  S4 -->|"fast"| F --> S5
  S4 -->|"precise"| P --> S5
  S5 -->|"다음 묶음"| S4
  S5 --> S6
```

### 1.4 현재 진척 (2026-12-01)

| 항목 | 수치 |
|---|---|
| 전체 화면(윈도우) | 916 |
| 전환 완료(동작 화면) | **94** (10.3%) — 원본 사용 기록(로그 건수) 기준으로는 약 23% |
| 남은 빠른 경로 | 약 340 |
| 남은 정밀 경로 | 약 480 (보고서·프로시저 DW·파일 처리 등 공통 기능 선행 필요) |
| 묶음(배치) 진행 | 1~8차 완료, 9차 진행 중 |

진척은 **"동작하는 화면 수"**로 보고한다(문서 수가 아님).

---

## 2. 개발 환경

### 2.1 Docker 개발 환경 (2026-12-01 구성)

- **개발**: Docker Compose로 화면(Nginx)·API(Spring Boot, Java 21)를 띄운다. 기본은 `local` 프로필(H2 가짜 데이터)이라 실DB에 붙지 않는다. 호스트에 JDK·Node가 없어도 실행·백엔드 시험이 된다.
- **운영**: 기존 결정대로 VM·물리 서버 직접 설치(jar + systemd, Nginx가 TLS 종료 후 `/api` 프록시, 2026-11-26, [웹전환_아키텍처.md](웹전환_아키텍처.md) 10장). Docker 구성은 개발·시험용이다.
- 에이전트의 화면 단위 시험은 지금처럼 호스트의 `mvnw`·`npx vitest`로 돌린다(빠름). Docker는 실행 확인·전체 시험·새 PC 환경 맞추기에 쓴다.

| 파일 | 내용 |
|---|---|
| `docker-compose.yml` | `backend`(local, 127.0.0.1:28080) · `frontend`(Nginx, 127.0.0.1:28088) · `backend-test`(시험 전용, `--profile test`) |
| `docker-compose.tibero-ro.yml` | 백엔드를 개발 Tibero 읽기 전용으로 바꾸는 덮어쓰기. 접속값은 **셸 환경변수로만**, 드라이버는 호스트 파일을 읽기 전용 마운트 |
| `web/backend/Dockerfile` | Eclipse Temurin 21 JDK로 빌드 → 21 JRE로 실행(비 root 사용자). Tibero 드라이버는 이미지에 넣지 않음 |
| `web/frontend/Dockerfile`, `web/frontend/docker/nginx.conf` | Node 24로 빌드 → Nginx가 정적 파일 제공 + `/api`를 `backend:8080`으로 프록시 |

```bash
docker compose up -d --build                              # 화면 http://127.0.0.1:28088  (API 28080)
docker compose logs -f backend                            # 기동 로그
docker compose --profile test run --rm backend-test       # 백엔드 전체 시험 (Java 21, H2)
docker compose down                                       # 정지
# 개발 Tibero 읽기 전용 (값은 셸 환경변수로: TIBERO_JDBC_JAR_HOST, TB_JDBC_URL, TB_UID, TB_PWD, ICAM_DEV_LOGIN_*)
docker compose -f docker-compose.yml -f docker-compose.tibero-ro.yml up -d --build
```

- 포트는 **127.0.0.1에만** 연다(이 PC에서만 접속). 다른 프로젝트와 겹치면 `ICAM_API_PORT`·`ICAM_WEB_PORT`로 바꾼다.
- `.env` 파일은 `.gitignore`에 등록돼 있다 — 그래도 접속정보는 `.env`에 쓰지 않는다.
- 알려진 점: Windows에서 만든 `package-lock.json`에 Linux 전용 선택 의존성(`@emnapi/*`)이 빠져 있어 컨테이너에서 `npm ci`가 거부되면 `npm install`로 보충한다(잠금 파일 정리 예정).

```mermaid
flowchart LR
  subgraph HOST["개발 PC (Windows) — Docker Desktop"]
    direction LR
    BR["브라우저"] -->|"127.0.0.1:28088"| FE
    subgraph NET["compose 네트워크 icam"]
      FE["frontend<br/>Nginx + React 빌드"] -->|"/api → backend:8080"| BE["backend<br/>Spring Boot · Java 21"]
      BE --> H2[("H2 메모리 DB<br/>local 프로필")]
      BT["backend-test<br/>mvnw test (필요할 때만)"]
    end
    JAR[/"tibero6-jdbc.jar<br/>(호스트 파일)"/] -. "읽기 전용 마운트<br/>tibero-ro 일 때만" .-> BE
  end
  BE -. "tibero-ro: SELECT만" .-> DEV[("개발 Tibero")]
```

### 2.2 필요한 것

| 구성 | 버전(현재 확인값) | 용도 |
|---|---|---|
| JDK | **21** (Eclipse Temurin, Spring Boot 3.4.13) — Docker 이미지는 21 내장 | 백엔드 빌드·시험 (Maven Wrapper `mvnw` 포함) |
| Docker | Docker Desktop (Linux 컨테이너) | 개발 환경 실행·전체 시험 (2.1) |
| Node.js | 24.x | 프론트엔드 (React 18, Vite 8, Vitest 5, TypeScript 6, AG Grid Community 36, Ant Design 5) |
| Python | 3.12 | `tools/` 추출·분석·생성 스크립트 (항상 `python -I` 로 실행) |
| Git | — | 저장소, 묶음 작업용 worktree |
| Tibero JDBC | `tibero6-jdbc.jar` (상용, 보유 라이선스) | `tibero-ro`·`prod` 실행 시에만. **저장소에 넣지 않고** 환경변수 `TIBERO_JDBC_JAR` 로 로컬 경로 지정 |
| Claude Code | VS Code 확장 또는 CLI | 에이전트 작업 (8장) |

**Java 버전: 표준은 Java 21 (LTS)**
- 목표 아키텍처의 표준은 처음부터 Java 21이었다(가이드 v1 3.2절 "Spring Boot (Java 21)", 2026-11-25). 개발 PC·CI·운영 서버 모두 JDK 21(Eclipse Temurin 21 등 오픈소스 배포판)을 쓴다.
- 현재 저장소가 17인 이유(2026-11-26, 커밋 `485bda1f`): 당시 개발 PC에 JDK 17만 설치돼 있었다. 그때 보고 없이 Java 25·Spring Boot 3.5.6으로 올라간 변경이 빌드를 깨뜨려, 사용자 결정으로 "검증된 버전" Java 17·Boot 3.4.13으로 되돌렸다. Java 21을 배제한 결정이 아니라 설치 환경에 맞춘 임시 선택이다.
- **2026-12-01 21로 전환**: `pom.xml` `java.version` 21. 전환 중 Java 21에서만 나는 컴파일 오류 1건을 고쳤다(`GroupCodeProvider` — 익명 `LinkedHashMap` 안의 `Entry`가 상속된 `Map.Entry`로 해석됨 → 한정 이름 `GroupCodeProvider.Entry`). Spring Boot 3.4.x 는 Java 17~23을 지원하므로 Boot 버전은 그대로다.
- 개발 PC: Eclipse Temurin 21 설치 완료(2026-12-01, 시스템 `JAVA_HOME`·PATH가 21을 가리킴 — 설치 전 열린 터미널은 다시 열어야 적용).
- 남은 일: `tibero-ro`가 21에서 드라이버를 싣는지 확인, 운영 서버 systemd `ExecStart`의 java 경로를 21로.

### 2.3 실행 프로필

| 프로필 | DB | 쓰임 |
|---|---|---|
| `local` (기본 개발) | 내장 H2 메모리 DB, 가짜 데이터, H2 대역 함수 | 개발·전체 시험. 실DB 접속 없음. 개발용 가짜 계정으로 로그인 |
| `tibero-ro` | 개발 Tibero(**ERP 개발자와 공용**) | **읽기 전용**으로만 붙여 실데이터 조회 확인. 연결·JDBC·MyBatis 3중으로 쓰기 차단, 저장은 403 `E_READ_ONLY_DB` ([web/backend/README_tibero.md](../web/backend/README_tibero.md)) |
| `prod` | 운영 Tibero | 운영 배포 (jar + systemd) |

```mermaid
flowchart LR
  subgraph PC["개발 PC (호스트 직접 실행 또는 Docker — 2.1)"]
    direction TB
    V["Vite 개발 서버 :5173<br/>React SPA"]
    SB["Spring Boot :8080"]
    H2[("H2 메모리 DB<br/>MODE=Oracle<br/>가짜 데이터 + 대역 함수")]
    V -->|"/api 프록시"| SB
    SB -->|"local 프로필<br/>입력·수정·삭제 시험"| H2
  end
  DEV[("개발 Tibero<br/>ERP 개발자와 공용")]
  SB -.->|"tibero-ro 프로필<br/>SELECT만 (3중 차단)"| DEV
  subgraph OPS["운영 서버 (VM·물리 직접 설치)"]
    direction TB
    NG["Nginx<br/>TLS · 정적 파일"]
    JAR["icam-backend.jar<br/>systemd"]
    NG -->|"/api"| JAR
  end
  PRD[("운영 Tibero")]
  JAR -->|"prod 프로필"| PRD
```

읽기 전용(`tibero-ro`) 차단 구조:

```mermaid
flowchart LR
  Q["애플리케이션 SQL"] --> M["① MyBatis 인터셉터<br/>INSERT·UPDATE·DELETE·CALL 거부"]
  M --> J["② ReadOnlyDataSource<br/>SELECT/WITH 외 · FOR UPDATE · NEXTVAL 거부"]
  J --> C["③ 연결·트랜잭션<br/>setReadOnly · SET TRANSACTION READ ONLY"]
  C --> T[("개발 Tibero")]
  M -.->|"거부"| E["403 E_READ_ONLY_DB"]
  J -.->|"거부"| E
```

```bash
# 백엔드 (web/backend) — Windows 는 mvnw.cmd
./mvnw spring-boot:run -Dspring-boot.run.profiles=local   # http://localhost:8080
./mvnw verify                                             # 빌드 + 전체 시험(H2만)

# 프론트엔드 (web/frontend)
npm run dev          # http://localhost:5173, /api → 8080 프록시
npm run test -- --run
npm run typecheck    # tsc -b --noEmit (시험 파일 포함)
npm run lint
```

접속정보(`TB_*`, `ICAM_DEV_LOGIN_*`)는 **실행하는 셸의 환경변수로만** 넣는다. 파일·커밋·문서·채팅에 남기지 않는다.

---

## 3. 시작하기 — 0단계 준비

### 3.1 저장소와 보안 차단 (가장 먼저)

1. Git 저장소를 만들고 `.gitignore`에 고객 자료·접속정보·바이너리를 등록한다(PDF·xlsx·ini·bat·exe·dll·pbd·TEMP).
2. `.claude/settings.json`의 `permissions.deny`로 Claude Code가 **고객 자료·접속정보를 읽지 못하게** 하고, 원본 폴더 수정을 막는다.

```json
{ "permissions": { "deny": [
  "Read(/ICAM2021/kernel/PDF/**)", "Read(/ICAM2021/kernel/TEMP/**)", "Read(/ICAM2021/kernel/Excel/**)",
  "Read(/ICAM2021/kernel/KOFIA/**)", "Read(/ICAM2021/kernel/SAFE_UPLOAD/**)", "Read(/ICAM2021/kernel/BLOBFILE)",
  "Read(**/*.xlsx)", "Read(**/*.xls)", "Read(**/*.pdf)", "Read(**/*.ini)", "Read(**/*.bat)", "Read(**/*.db)", "Read(**/*.mdb)",
  "Edit(/ICAM2021/**)", "Write(/ICAM2021/**)" ] } }
```

3. 소스를 외부 모델로 보내도 되는지 사내 보안 심의를 확인한다.

### 3.2 PBL에서 소스 꺼내기

- 원본 `ICAM2021/`은 **읽기 전용**. 소스는 PBL 바이너리 안에 있다.
- 자체 추출기로 꺼낸다(PB IDE·OrcaScript 불필요, 2026-11-26 검증: IDE export본과 겹치는 25개 본문 100% 일치).

```bash
python -I tools/pbl_extract.py ICAM2021/kernel src-export   # PBL 84개 → 소스 4,291개, src-export/<PBL명>/ 에 UTF-8
```

- 원본 `.sr*`는 UTF-16LE. 분석은 항상 `src-export/`의 UTF-8 사본으로 한다(`pb-encoding` 스킬, `tools/pb_to_utf8.py`).

```mermaid
flowchart LR
  A["ICAM2021/kernel<br/>PBL 84개 (바이너리)<br/>읽기 전용"] -->|"tools/pbl_extract.py"| B["src-export/PBL명/<br/>소스 4,291개 (UTF-8)"]
  B --> C["tools/ 스크립트<br/>인벤토리 · 사실 시트"]
  B --> D["Claude Code 에이전트<br/>해석 · 명세 · 구현"]
  X["고객 자료 · 접속정보<br/>PDF · xlsx · ini · bat"] -.-x|"deny: 읽기 금지"| D
```
- 상속 해석 순서는 `ICAM2021/kernel/ICAM2021.pbt`의 LibList를 따른다.

### 3.3 0단계 체크리스트

- [x] 저장소·`.gitignore`·deny 규칙
- [x] PBL 전체 추출(손상 2건 `US00/d_usnr080_v1·v2.srd` 은 IDE export로 재확인 필요)
- [x] Tibero 버전 확인(Tibero 6 FS07_PS02, 읽기 전용 조회)
- [x] 목표 스택 확정(1.1), DB 전략 확정(Tibero 재활용, 2026-11-29)
- [x] 운영 환경 확정(VM·물리 직접 설치)
- [ ] 누락 타깃 `../icam_email/pbnismtp.pbt` 소스 확보
- [ ] PowerFrame 기능가이드·사용자 매뉴얼 텍스트화 (`docs/reference/`)

---

## 4. 분석 기반 만들기 — 1~2단계

### 4.1 인벤토리 (스크립트)

| 산출물 | 도구 | 위치 |
|---|---|---|
| 오브젝트 목록·상속·호출 관계 | `tools/pb_inventory.py`, `tools/pbl_deps.py` | `analysis/inventory/` |
| PBL ↔ 업무영역, 전환 순서 | `pb-inventory` 에이전트 | `analysis/inventory/pbl_전환순서.md` |
| 메뉴 ↔ 화면(pgm_no) | `tools/menu_map.py` | `analysis/inventory/` |
| RD 보고서 호출 목록 (.mrd 내용은 읽지 않음) | `tools/rd_usage.py` | `analysis/reports/` |
| 테이블 CRUD 매트릭스 | `db-mapper` 에이전트 | `analysis/db/` |

### 4.2 공통·프레임워크 분석 (에이전트)

업무 화면 대부분은 로직을 **상위 클래스**(화면 템플릿 `wt_*`, `w_winpage`, DW 컨트롤 `u_dw`, PowerFrame `fw_*`)에 맡긴다. 파일럿 `w_sgde110`은 142줄 중 실제 로직이 25줄뿐이었다. 그래서 화면보다 **공통을 먼저** 분석한다.

| 산출물 | 내용 |
|---|---|
| `analysis/framework.md` | PowerFrame 생명주기(오픈→조회→저장→권한→메시지) |
| `analysis/common/CLASS_TOP_화면패턴.md` | 템플릿 W1~W6 별 공통 동작 (조회·입력·삭제·저장·W003 삭제 확인 등) |
| `analysis/common/공통PBL_전환범위_승인안.md` | 공통 PBL 전환 범위, **A안(빠른 경로) 결정** |
| `analysis/common/COMM_공통팝업.md`, `SUB_함수분류.md` | 공통 팝업·함수 분류 |

### 4.3 화면 사실 시트와 경로 판정 (스크립트)

```bash
python -I tools/screen_facts.py <window>        # analysis/facts/<window>.json·.md
python -I tools/screen_facts.py --all            # 전체 → analysis/facts/_summary.csv
```

사실 시트는 화면의 상속, 재정의 스크립트, DW·SQL, 코드·메시지·팝업·RD 호출, 사용 로그 건수를 기계적으로 모으고 **경로를 판정**한다.

| 경로 | 조건 | 처리 |
|---|---|---|
| **fast (빠른 경로)** | 템플릿 W1~W3, 규모 작음, 단순 DW | `screen-converter` 에이전트가 화면 1개를 끝까지 |
| **precise (정밀 경로)** | 템플릿 W4~W6·기타, 500줄 이상, 임베디드 SQL 다수, **프로시저 DW(`procedure=`)**, 동적 SQL | 필요한 공통 기능을 먼저 만든 뒤 개별 전환 |

```mermaid
flowchart TD
  W["화면 w_xxx"] --> F["screen_facts.py<br/>사실 시트 생성"]
  F --> Q1{"템플릿 W1~W3 ?"}
  Q1 -->|"아니오"| PR["정밀 경로"]
  Q1 -->|"예"| Q2{"500줄 미만 ·<br/>임베디드 SQL 적음 ?"}
  Q2 -->|"아니오"| PR
  Q2 -->|"예"| Q3{"프로시저 DW ·<br/>동적 SQL 없음 ?"}
  Q3 -->|"아니오"| PR
  Q3 -->|"예"| FA["빠른 경로<br/>screen-converter"]
  FA --> Q4{"작업 중 RD 보고서 · 로컬 파일 ·<br/>BLOB · 공통에 없는 구조 발견 ?"}
  Q4 -->|"예: 건너뛰고 보고"| PR
  Q4 -->|"아니오"| OK["전환 완료"]
```

> 2026-12-01 보정: 프로시저를 데이터 원천으로 쓰는 DW(`procedure="1 execute ..."`)를 판정이 놓쳐 90개 화면을 precise 로 바로잡았다.

---

## 5. 웹 공통 기반 — 3단계

화면을 만들기 전에 아래 공통 모듈이 있어야 한다. 대부분 완료됐고 사용법은 각 README에 있다.

| 영역 | 내용 | 위치·문서 |
|---|---|---|
| 인증·세션·회사 전환 | 로그인(원본 비밀번호 규칙), 세션 회사(`corp_gr`) 테넌트, 개발 전용 로그인 | `web/backend/README.md` C4 |
| 권한·메뉴 | FW 권한 테이블을 실행 시 읽음(AuthzCache), 버튼 권한, 메뉴 트리 | C3 |
| 화면 틀 | 탭 MDI, 화면 템플릿(목록·목록+상세·마스터+탭 등), 화면 자동 등록(`pages/**/screen.ts`) | `web/frontend/README.md` |
| 그리드 | AG Grid Community 공통(행 상태 I/U/D·변경분 저장·합계행·붙여넣기) | `src/common/grid` |
| 코드·코드검색 | 원본 DDDW·코드검색을 **자동 생성**(`tools/meta_codegen.py` + `tools/codegen_overrides.csv`) | C5 |
| 메시지 | 원본 메시지 코드 기반 공통 모달 | C5 |
| 날짜 | 작업일자·영업일(PC 시계 금지) | C2 |
| 엑셀·보고서 뷰어 | ExcelJS/POI, pdf.js 뷰어 | `src/common/excel`, `report` |
| 디자인 표준 | 디자인 시스템 v2.0, 공통 CSS 16개 파일 | `analysis/ui/_design-system.md`, `src/common/theme/styles/` |

```mermaid
flowchart TB
  subgraph SCR["업무 화면 (pages/영역/화면)"]
    direction LR
    s1["w_code33"]
    s2["w_szze179"]
    s3["w_ksd001u"]
    s4["… 94개"]
  end
  subgraph CMN["웹 공통 기반"]
    direction LR
    c1["화면 템플릿<br/>목록 · 목록+상세 · 마스터+탭"]
    c2["그리드<br/>행 상태 · 변경분 저장"]
    c3["코드 · 코드검색<br/>(자동 생성)"]
    c4["메시지 · 날짜"]
    c5["인증 · 권한 · 메뉴 · 탭 MDI"]
    c6["엑셀 · PDF 뷰어"]
  end
  SCR --> CMN
  CMN --> API["Spring Boot 공통<br/>세션 테넌트 · 권한 검사 · 감사로그 · 일괄 저장"]
```

**아직 없는 공통 기능** (정밀 경로 화면 상당수가 기다림)

| 기능 | 기다리는 화면 예 |
|---|---|
| 보고서 본문(RD → JasperReports) | w_weekly_report, w_syur000, w_uyjs031 등 — 지금은 보고서 요청 시 501 |
| 프로시저 DW 처리 | w_sjb040, w_uyjs031_ja 팝업 등 |
| Data Loader(파일 적재) | w_load_temp, w_ksd500 |
| 세션 "현재 펀드"(CR-E15) | w_ksd410, w_szze171, w_szze179 등 |
| 마스터 연동 두 번째 상세 그리드 | w_szze180 |
| DB 저장 파일(BLOB) 내려받기 | w_szm0fd_doc |

---

## 6. 화면 전환 — 4단계

### 6.1 빠른 경로: 화면 1개 = 8단계 (`screen-converter` 에이전트)

| 단계 | 하는 일 | 도구·산출물 |
|---|---|---|
| 1. 사실 시트 읽기 | 상속·재정의 스크립트·DW·SQL·메시지·팝업 파악, 상위 템플릿 동작 확인 | `analysis/facts/<window>.md` |
| 2. 뼈대 생성 | BE(Controller·Service·Mapper·DTO·XML)·FE(index·columns·api·types·schema·screen)·H2 조각·시험 뼈대를 기계 생성. `TODO(scaffold)` 표시 | `python -I tools/screen_scaffold.py <window> --out web --gate` |
| 3. 통합 문서 1장 | 명세+설계를 한 문서에: 개요, 업무 규칙 R-xx(근거 `파일:라인`), API·DTO, SQL, 저장·권한·테넌트·감사로그, 화면 배치, **CA·확인 필요**, 시험 목록 BT·FT | `analysis/design/<window>.md` |
| 4. 백엔드 | TODO 해소, SQL은 Tibero 문법 그대로(바인드만 `#{}`), DB 함수는 원본 호출(`// DB CALL <이름>`), H2 가짜 데이터 | `web/backend/src/main/java/com/icam/<영역>/<화면>/` |
| 5. 프론트엔드 | 조건 기본값(작업일자), 컬럼 형식, 팝업·코드검색, 화면 고유 버튼 | `web/frontend/src/pages/<영역>/<화면>/` |
| 6. 시험 | BE `XxxApiTest`(H2), FE `index.test.tsx`(mock API) — 화면 단위로 실행 | `./mvnw -q test -Dtest=XxxApiTest`, `npx vitest run src/pages/<영역>/<화면>` |
| 7. 게이트 | 규칙 위반 error 0, `TODO(scaffold)` 0건 | `python -I tools/conv_gate.py --screen <화면ID>` |
| 8. 보고 | 생성 파일, 시험·게이트 결과, 확인 필요, CA | — |

화면 하나에 대략 30~60분(시험 실행 대기 포함)이 든다.

```mermaid
flowchart LR
  A["1 사실 시트"] --> B["2 뼈대 생성<br/>TODO(scaffold) 표시"]
  B --> C["3 통합 문서 1장<br/>업무 규칙 R-xx<br/>근거 파일:라인"]
  C --> D["4 백엔드<br/>Controller · Service<br/>Mapper XML · H2 조각"]
  C --> E["5 프론트엔드<br/>화면 · 컬럼 · API"]
  D --> T["6 시험<br/>ApiTest · index.test"]
  E --> T
  T --> G{"7 게이트<br/>error 0 · TODO 0"}
  G -->|"통과"| R["8 보고<br/>확인 필요 · CA"]
  G -->|"실패"| D
```

### 6.2 SQL·DB 규칙 (요약 — 상세 `dw-to-mybatis` 스킬)

- DW·임베디드 SQL을 **Tibero(Oracle 호환) 문법 그대로** MyBatis로 옮긴다. 바꾸는 것은 바인드(`:arg` → `#{}`, 배열 → `<foreach>`, 회사 → 세션 `#{corpGr}`)뿐. `${}` 금지.
- DB 함수·프로시저는 Java로 다시 만들지 않고 **원본을 호출**한다.
- 로컬 시험은 H2에서 돌리므로, DB 함수는 **H2 대역 함수**(`com.icam.local.h2fn`, `CREATE ALIAS`)로 대신한다. 원문을 모르면 "시험용 가짜(원문 미확인)"로 만들고, 메인 세션이 개발 Tibero의 `ALL_SOURCE`를 **읽기 전용**으로 조회해 원문대로 고친다.
- H2가 못 하는 문법(`(+)` 외부조인 등)은 같은 뜻의 ANSI 문법으로 바꾸고 CA에 기록한다 — 실DB 결과가 같은지는 `tibero-ro` 점검에서 확인.

```mermaid
flowchart LR
  DW["원본 DataWindow SQL<br/>(Tibero 문법)"] -->|"바인드만 변환<br/>:arg → #{arg}"| MX["MyBatis Mapper XML<br/>// DB CALL F_XXX"]
  MX -->|"운영 · tibero-ro"| TB[("Tibero<br/>원본 함수 F_XXX")]
  MX -->|"local 시험"| H2[("H2<br/>대역 함수 F_XXX<br/>(Java, CREATE ALIAS)")]
  TB -. "ALL_SOURCE 읽기 전용 조회로<br/>원문 확보" .-> H2
```

### 6.3 정밀 경로

빠른 경로 판정이 났어도 작업 중에 아래가 나오면 **건너뛰고 사유를 보고**한다: 프로시저 DW, 동적 SQL, RD 보고서 본문, 로컬 파일·BLOB, 공통에 없는 화면 구조. 정밀 경로는 5장의 "아직 없는 공통 기능"을 먼저 만든 뒤 진행한다(설계 `web-designer`·`ui-designer` → 구현 `backend-dev`·`frontend-dev` → 대조 `parity-reviewer`).

### 6.4 묶음(배치) 운영 — 여러 화면을 병렬로

한 번에 화면 12~19개를 영역별 6~7개 묶음으로 나눠 에이전트를 동시에 돌린다.

```
① 후보 선정   analysis/facts/_summary.csv 에서 path=fast · 미전환 · 사용 로그 많은 순 (보고서 화면은 공통 기능 전까지 제외)
② 작업 공간   git worktree add -b b<N>/<묶음> .claude/worktrees/b<N>-<묶음> HEAD
              + web/frontend/node_modules 를 본 저장소로 junction 연결 (mklink /J)
③ 에이전트    묶음마다 screen-converter 1개 (백그라운드). 공유 파일은 고치지 않고 "공유 파일 변경 필요"로 보고
④ 커밋        묶음이 끝날 때마다 그 브랜치에 커밋
⑤ 병합        모든 묶음 완료 후 순서대로 --no-ff 병합 (같은 대역 함수 충돌은 한쪽으로 합침)
⑥ 공유 파일   코드검색 허용 pgm(codegen_overrides.csv → meta_codegen 재생성), 화면 등록 시험 목록(screens.test.ts)
⑦ 전체 시험   본 저장소에서 BE 전체 + FE 전체 + tsc -b + eslint (묶음당 1회)
⑧ 정리        junction 먼저 끊고(rmdir) → worktree remove → branch -d
```

```mermaid
flowchart TB
  M["메인 세션<br/>후보 선정 (_summary.csv)"] --> WT["작업 공간 생성<br/>git worktree × 6~7"]
  WT --> A1["묶음 1<br/>screen-converter<br/>화면 3개"]
  WT --> A2["묶음 2<br/>screen-converter<br/>화면 3개"]
  WT --> A3["…"]
  WT --> A6["묶음 6<br/>screen-converter<br/>화면 3개"]
  A1 --> CM["묶음별 커밋"]
  A2 --> CM
  A3 --> CM
  A6 --> CM
  CM --> MG["메인 브랜치에 병합<br/>공유 파일 반영 · 코드 재생성"]
  MG --> FT["전체 시험<br/>BE · FE · tsc · eslint"]
  FT --> DBC["실DB 읽기 전용 확인<br/>메뉴 · 권한 · DB 함수 원문"]
  DBC --> CL["작업 공간 정리"]
  CL -->|"다음 묶음"| M
```

**주의 (실제로 겪은 사고)**

| 문제 | 대처 |
|---|---|
| `git worktree remove`가 junction 안(본 저장소 node_modules)까지 따라 들어가 지울 수 있음 | 지우기 전에 반드시 `cmd /c rmdir <worktree>\web\frontend\node_modules`로 연결만 끊는다 |
| junction 때문에 `node_modules/.vitest-cache`도 공유 → 에이전트가 vitest를 돌리는 중에 본 저장소 시험을 돌리면 전 파일이 "Vitest failed to find the current suite"로 실패 | 본 저장소 FE 시험은 **에이전트가 모두 끝난 뒤** `.vitest-cache`를 지우고 돌린다 |
| 작업 공간 vitest의 pdfjs `?url` "Denied ID" | 시험 파일 안에서 `vi.mock('@/common/report/pdfjsLoader')` |
| 공용 H2를 여러 시험이 함께 써서 다른 시험이 가짜 데이터를 지움 | 데이터 파일을 되풀이 실행 가능하게(MERGE / 자기 키만 DELETE 후 INSERT) 쓰고 `@BeforeEach`에서 다시 적재 |
| 작업 공간에서 FE 시험을 못 돌린 채 병합 → 본 저장소에서 실패 | 에이전트가 FE 시험을 한 번은 실제로 돌리게 하고, 못 돌렸으면 병합 직후 확인 |
| AG Grid 화면 밖 열 미렌더 / 행 선택자 변경(ag-grid 36) | `gridProps: { suppressColumnVirtualisation: true }`, 행은 `.ag-row[row-id]`(pinned 제외)로 찾기 |

---

## 7. 검증

| 관문 | 무엇을 | 언제 | 도구 |
|---|---|---|---|
| 화면 시험 | API·화면 동작(업무 규칙 R-xx별) | 화면마다 | JUnit(`ApiTestSupport`, H2), Vitest |
| 전환 게이트 | SQL 규칙(`${}` 금지, PostgreSQL 문법 금지, `// DB CALL`, H2 미지원 문법), 권한 표기, TODO 잔존 등 | 화면마다 | `tools/conv_gate.py` |
| 전체 시험 | 화면 간 간섭(공용 데이터), 공통 회귀 | 묶음마다 | `mvnw verify`, `vitest run`, `tsc -b`, eslint |
| 코드 생성 일치 | 생성물이 설정과 같은지 | 생성 후 | `python -I tools/meta_codegen.py --check` |
| 실DB 읽기 전용 확인 | 메뉴 등록·권한 건수·변경로그 등록·키·DB 함수 원문 | 묶음 후 | `tools/parity_sql/tibero_select.ps1`(SELECT만 허용, 실행 전 차단 판정) |
| 실DB 조회 API 점검 | 실데이터로 SQL 문법·날짜·조인 결과 | 묶음 후 | `tibero-ro` 프로필 + 개발 로그인 (결과는 상태·행 수·시간만 기록) |
| 조회 동등성 | 원본 SQL vs 새 SQL 결과 비교(값은 해시·마스킹) | 필요 시 | `tools/parity_sql` → `analysis/parity/` |
| 원본 대조 리뷰 | 누락 규칙·SQL 차이 | 정밀 경로·대표 화면 | `parity-reviewer` |
| 보안·감리 | 시큐어코딩·OWASP / 추적성·산출물 | 최종 단계 일괄, 감리 전 | `security-auditor`, `it-auditor` |

```mermaid
flowchart LR
  subgraph L1["화면마다"]
    a["화면 시험<br/>(H2)"] --> b["전환 게이트<br/>conv_gate"]
  end
  subgraph L2["묶음마다"]
    c["전체 시험<br/>BE · FE · 타입 · lint"] --> d["실DB 읽기 전용 확인<br/>메뉴 · 권한 · 함수 원문"] --> e["실DB 조회 API 점검<br/>tibero-ro"]
  end
  subgraph L3["단계·감리 전"]
    f["원본 대조 리뷰<br/>parity-reviewer"] --> g["보안 점검<br/>security-auditor"] --> h["감리 점검<br/>it-auditor"]
  end
  L1 --> L2 --> L3
```

**실DB 절대 규칙**: 개발 Tibero(공용)에는 **SELECT만**. 입력·수정·삭제·DDL·프로시저 실행·NEXTVAL·잠금은 사용자가 그 작업 1건을 명시적으로 요청하지 않는 한 하지 않는다. 서브에이전트에는 접속정보를 넘기지 않는다(실DB 작업은 메인 세션만).

---

## 8. 에이전트 구조

### 8.1 구성 요소와 관계

```mermaid
flowchart TB
  U(["사용자 · 개발자"]) <--> MS
  subgraph RULE["규칙 계층 (모든 세션·에이전트가 읽음)"]
    direction LR
    CM["CLAUDE.md<br/>프로젝트 규칙"]
    ST[".claude/settings.json<br/>읽기 금지 · 원본 수정 금지"]
    MEM["메모리<br/>사용자 결정 · 주의사항"]
  end
  RULE -.-> MS
  MS["메인 세션<br/>공정 운영 · 병합 · 전체 시험 · 커밋<br/>실DB 읽기 전용 조회 (메인만)"]
  MS --> AG
  subgraph AG["서브에이전트 .claude/agents/*.md"]
    direction LR
    AN["분석<br/>pb-inventory · pb-framework-analyst<br/>dw-analyst · screen-analyst · db-mapper"]
    DS["설계<br/>web-designer · ui-designer"]
    DV["개발<br/>screen-converter · backend-dev · frontend-dev"]
    QA["품질<br/>parity-reviewer · security-auditor · it-auditor"]
  end
  SK["스킬 .claude/skills<br/>screen-spec · dw-to-mybatis<br/>react-screen · pb-encoding"] -.->|"절차 · 규칙"| AG
  TL["스크립트 tools/<br/>추출 · 사실 시트 · 뼈대 · 게이트 · 코드 생성"] -.->|"기계 작업"| AG
  AG --> OUT["산출물<br/>analysis/ · web/"]
  MS --> DB[("개발 Tibero<br/>SELECT만")]
```

### 8.2 CLAUDE.md 요약 (프로젝트 규칙)

| 항목 | 내용 |
|---|---|
| 현행 시스템 | PB 12.6, PowerFrame, Tibero 6, jTier, RD. 원본 `ICAM2021/` **절대 수정 금지**, 분석은 `src-export/` UTF-8 사본 |
| 접두어 규칙 | `w_` 윈도우, `d_` DataWindow, `u_`/`uo_` UserObject, `n_` NVO, `f_` 함수, `s_`/`str_` 구조체, `m_` 메뉴, `fw_`/`pf_` PowerFrame |
| 폴더 | `src-export/` 소스, `analysis/`(inventory·framework·screens·dw·db·design·ui·security·audit·convert·parity·facts), `web/backend`·`web/frontend`, `tools/` |
| 작업 원칙 | 추측 금지·근거 `파일:라인`, 상위 클래스까지 추적, 기계 추출은 스크립트 |
| 목표 스택 | React SPA + Spring Boot REST + MyBatis, DB는 Tibero 재활용·원본 함수 호출(`// DB CALL`), 개발 중 실DB는 `tibero-ro` 읽기 전용, 쓰기 시험은 H2 |
| 라이선스 | 오픈소스만. 예외 Tibero JDBC(로컬 경로 `TIBERO_JDBC_JAR`) |
| 보안 | 고객 자료·접속정보 파일 읽기 금지(우회 포함), 하드코딩 계정·IP는 `<redacted>` |
| DB 접근 | SELECT만, 그 밖은 명시 요청 1건에만, 서브에이전트에 접속정보 금지, 접속정보는 환경변수로만 |

### 8.3 에이전트 정의 (`.claude/agents/<이름>.md`)

에이전트 1개 = Markdown 파일 1개. 앞머리(frontmatter)에 이름·언제 쓰는지·쓸 수 있는 도구·모델을 적고, 본문에 역할·절차·금지사항을 쓴다.

```markdown
---
name: screen-converter
description: A안 빠른 경로 화면 전환 전담. 사실 시트 → 뼈대 → 통합 문서 → BE·FE 구현·시험 → conv_gate 까지 화면 1개를 끝낸다.
tools: Read, Grep, Glob, Write, Edit, Bash
model: opus
maxTurns: 200
---
너는 ICAM2021 → React SPA + Spring Boot 전환 화면 1개를 맡는 개발자다. ...
## 대원칙 / ## 입력·전제 / ## 작업 순서(1~8) / ## 보안·DB(절대 규칙)
```

| 팀 | 에이전트 | 모델 | 도구 | 하는 일 | 쓰는 곳 | 현재 쓰임 |
|---|---|---|---|---|---|---|
| 분석 | `pb-inventory` | sonnet | R·G·Gl·Bash·W | 오브젝트·상속·호출 관계, PBL↔업무영역 | `analysis/inventory/` | 0~1단계 |
| 분석 | `pb-framework-analyst` | opus | R·G·Gl·W | PowerFrame 생명주기, 웹 공통 대응표 | `analysis/` | 2단계 |
| 분석 | `dw-analyst` | sonnet | R·G·Gl·W | DW SQL·인자·키·검증식·DDDW | `analysis/dw/` | 정밀 경로 |
| 분석 | `screen-analyst` | sonnet | R·G·Gl·W | 화면 기능 명세(screen-spec) | `analysis/screens/` | 정밀 경로 |
| 분석 | `db-mapper` | sonnet | R·G·Gl·Bash·W | CRUD 매트릭스, DB 오브젝트 사용 | `analysis/db/` | 1단계 |
| 설계 | `web-designer` | opus | R·G·Gl·W·E | API·DTO·Mapper·트랜잭션·권한·테넌트 | `analysis/design/` | 정밀 경로 |
| 설계 | `ui-designer` | opus | R·G·Gl·W·E | 디자인 시스템, 화면 UI 설계 | `analysis/ui/` | 디자인 표준 |
| 개발 | **`screen-converter`** | opus | R·G·Gl·W·E·Bash | **빠른 경로 화면 1개 끝까지** | `analysis/design/`, `web/` | **묶음 전환 주력** |
| 개발 | `backend-dev` | opus | R·G·Gl·W·E·Bash | 설계서대로 Spring Boot·MyBatis | `web/backend/` | 공통·정밀 경로 |
| 개발 | `frontend-dev` | opus | R·G·Gl·W·E·Bash | 설계서대로 React·AG Grid | `web/frontend/` | 공통·결함 수정 |
| 품질 | `parity-reviewer` | opus | R·G·Gl (읽기 전용) | 원본 대비 누락·차이 | 없음 | 대표 화면 |
| 보안 | `security-auditor` | opus | R·G·Gl·Bash·W | 시큐어코딩·OWASP, 스캐너 판정 | `analysis/security/` | 최종 단계 일괄 |
| 감리 | `it-auditor` | opus | R·G·Gl·Bash·W | 추적성·산출물·변경관리·시험 증적 | `analysis/audit/` | 감리 전·정기 |

(도구 약어: R=Read, G=Grep, Gl=Glob, W=Write, E=Edit)

에이전트가 쓰이는 순서 (빠른 경로는 `screen-converter` 하나가 3~7을 혼자 한다):

```mermaid
flowchart LR
  subgraph AN["분석"]
    pi["pb-inventory"] --> pf["pb-framework-analyst"]
    sa["screen-analyst"]
    da["dw-analyst"]
  end
  subgraph DS["설계"]
    wd["web-designer"]
    ud["ui-designer"]
  end
  subgraph DV["개발"]
    bd["backend-dev"]
    fd["frontend-dev"]
  end
  subgraph QA["품질"]
    pr["parity-reviewer"] --> sec["security-auditor"] --> ita["it-auditor"]
  end
  pf --> sa & da
  sa & da --> wd & ud
  wd --> bd
  ud --> fd
  bd & fd --> pr
  sc["screen-converter<br/>(빠른 경로: 분석~개발 일괄)"] --> pr
```

### 8.4 스킬 (`.claude/skills/<이름>/SKILL.md`)

| 스킬 | 내용 | 주로 쓰는 에이전트 |
|---|---|---|
| `screen-spec` | 화면 명세 템플릿·체크리스트 | screen-analyst, screen-converter |
| `dw-to-mybatis` | DW SQL·update 속성 → MyBatis 규칙(Tibero 문법 유지, 바인드 변환) | backend-dev, screen-converter |
| `react-screen` | React 화면 표준 구조, 공통 컴포넌트, PB 개념 대응 | frontend-dev, screen-converter |
| `pb-encoding` | UTF-16LE → UTF-8 사본 절차 | 메인 세션 |

### 8.5 스크립트 (`tools/`)

| 스크립트 | 용도 |
|---|---|
| `pbl_extract.py` | PBL 바이너리 → 소스 추출 |
| `pb_to_utf8.py` | UTF-16LE → UTF-8 |
| `pb_inventory.py`, `pbl_deps.py`, `menu_map.py` | 인벤토리·의존성·메뉴 매핑 |
| `rd_usage.py` | RD 보고서 호출 목록(.mrd 내용은 읽지 않음) |
| `screen_facts.py` | 화면 사실 시트·경로 판정 (`--all` → `_summary.csv`) |
| `screen_scaffold.py` | 화면 뼈대 생성 ([README_screen_scaffold.md](../tools/README_screen_scaffold.md)) |
| `conv_gate.py` | 전환 게이트(규칙 검사) |
| `meta_codegen.py` (+`codegen_overrides.csv`) | 공통코드·코드검색 자동 생성, `--check` 일치 검사 |
| `parity_sql/` | 실DB 읽기 전용 실행기(`tibero_select.ps1`)·조회 동등성 비교 |
| `test_*.py` | 위 도구의 단위 시험 (`python tools/test_x.py`) |

### 8.6 메모리

Claude Code가 세션을 넘어 기억하는 사용자 결정·주의사항(사용자 PC에 저장, 저장소 밖). 현재 항목: 한국어 응답, 목표 스택, DB는 Tibero 6, 승인된 단계는 묻지 않고 진행, 디자인 표준 먼저, 원본 우선·보안은 마지막, 공정 재구성(동작 화면 우선·진척은 화면 수), 묶음 작업 공간 주의. **접속정보는 메모리에도 기록하지 않는다.**

---

## 9. 결정 사항과 미결 사항

| 날짜 | 결정 |
|---|---|
| 2026-11-25 | 전환 방식: 분석 기반 재개발. 화면 100% React SPA, 전 구성 오픈소스 |
| 2026-11-26 | PBL 추출은 자체 추출기, 운영은 VM·물리 직접 설치(컨테이너 미사용) |
| 2026-11-28 | 공정 재구성: 업무 화면 즉시 착수, 빠른 경로(A안, 통합 문서 1장), 진척은 동작 화면 수 |
| 2026-11-29 | DB는 **현행 Tibero 6 재활용**(PostgreSQL 이관·Java 이관 철회), DB 함수 원본 호출, 개발은 `tibero-ro` 읽기 전용 + H2 |
| 2026-12-01 | w_fw_version_manage 는 목록 조회·비고 수정만 전환(로컬 파일·BLOB 기능 제외) |
| 2026-12-01 | **Java 21로 전환** (pom 21, Docker 이미지 Temurin 21, 2.2절) |
| 2026-12-01 | **개발 환경 Docker 구성** (compose: frontend·backend·backend-test, 운영은 VM 직접 설치 유지, 2.1절) |

| 미결 | 영향 |
|---|---|
| 운영도 컨테이너로 바꿀지 | 현재는 VM·물리 직접 설치(2026-11-26 결정) |
| 보고서: RD 유지 예외 vs JasperReports 재작성 (부록 B) | 보고서 화면 전체, 정밀 경로 다수 |
| 공존 방식(아키텍처 12장 A/B/C) | 이행·병행 운영 |
| CI 파이프라인에서 Docker 이미지 사용 여부 | 개발 PC는 2026-12-01 Docker 구성 완료, CI 미정 |
| UI 라이브러리 최종 확정(Ant Design 사용 중) | — |
| 누락 타깃 `pbnismtp.pbt`, jTier 서버 측 로직 여부 | 메일·서버 로직 화면 |

---

## 10. 주요 리스크

| 리스크 | 대응 |
|---|---|
| PowerFrame·템플릿 암묵 동작 누락 | 공통 먼저 분석(4.2), 모든 명세가 템플릿 문서를 참조 |
| LLM의 그럴듯한 오답 | 근거 `파일:라인` 의무, 게이트, 시험, `parity-reviewer`, 실DB 읽기 전용 확인 |
| H2 시험과 실DB(Tibero) 차이 | 대역 함수를 원문 기준으로, `tibero-ro` 조회 점검, ANSI 변환 화면 실DB 확인 |
| 공용 개발 DB 오염 | SELECT만, 3중 읽기 전용 차단, 서브에이전트 접속 금지 |
| 고객정보 유출 | deny 규칙, 저장소 제외, 산출물에 값 미기록(건수·해시만) |
| 범위 과대(916 화면) | 사용 로그 많은 화면부터, 미사용 화면 식별, 묶음 병렬 |
| 보고서 미결정 | 결정 전 조회 화면은 전환하고 보고서 요청만 501로 표시 |

---

## 부록 A. 외부 도구 조사 요약 (2026-11-25)

- **소스 추출**: pb-devkit, pb-toolkit, powerbuilder-pbl-dump, PblExporter, PB IDE/OrcaScript를 검토 → 최종적으로 **자체 추출기 `tools/pbl_extract.py`** 채택.
- **파서**: ANTLR grammars-v4(`powerbuilder`·`powerbuilderdw`), dwparser(Rust) — 참고용. 실제 추출은 스크립트 정규식 기반.
- **상용 변환**: Appeon PowerServer/PB 2025, GAPVelocity WebMAP 등 — 비용·PowerFrame 미지원으로 제외.
- **결론**: PB → 웹 자동 변환기로 쓸 오픈소스는 없다. 추출은 스크립트, 해석·구현은 Claude Code 에이전트.
- Claude Code 공식 자료: Subagents, Skills, CLAUDE.md(Memory), Headless(`claude -p`), `code-modernization` 플러그인, Anthropic Code Modernization Playbook.

## 부록 B. 보고서(RD) 전환 검토 요약

- 현행: 화면이 OLE RD 뷰어에 서식명·파라미터만 넘김. **쿼리는 `.mrd` 안**에 있고, `.mrd`는 독자 형식이라 RD 디자이너 없이는 내용을 볼 수 없다(에이전트는 `.mrd`를 읽지 않는다).
- 2026-12-13 결정: RD 보고서는 JasperReports 로 대체(C15). `.mrd` 는 RD 6.0 태그 트리 `(태그:길이){값}` 이며 **배치·머리글 글자·보고서 인자는 평문**, SQL(SL)·필드(VF) 등은 암호화돼 있다. 사용자 승인(B안)으로 `tools/rd_extract.py` 가 평문 구조만 뽑는다(→ `analysis/reports/rd_struct/*.json`·`rd_struct.csv`·`rd_mrq.csv`; 암호화 값은 길이만, 작성자 이름 제외, 접속정보 형태는 `<redacted>`). 에이전트는 `.mrd` 를 직접 열지 않고 이 추출물만 읽는다. 암호화 해제(SQL 추출)는 회사·라이선스 확인 전 금지.
- 비교: RD는 HWP 저장·출력 통제·국내 양식에 강하지만 상용. JasperReports는 오픈소스·XML 서식(Git 관리·초안 생성 가능)이지만 460개 재작성, HWP 미지원.
- 권장: **분류 후 혼합** — ① 단순 목록형은 그리드+엑셀로 대체, ② 일반 양식은 JasperReports, ③ 대외 제출·엄격 양식은 PoC 후 개별 결정.
- 선행 필요: 사용 서식 인벤토리(`tools/rd_usage.py`), RD 디자이너로 쿼리·레이아웃 추출, 현업 확인(HWP 저장, 출력 통제, 대외 양식 수, 회사별 서식, 라이선스 만료).
