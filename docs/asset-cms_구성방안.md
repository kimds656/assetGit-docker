# asset-cms 형상관리 시스템 구성 방안 (통합 정리)

- 작성 2026-12-20 · 대상: 프로젝트 관리자, 아키텍트, 개발 리더, 플랫폼·DB 관리자
- 이 폴더(`cms-docker`)의 문서 28개와 배포 자료(당시 `deploy/gitea-docker`, 지금은 `deploy/asset-cms`로 합침), 도구(`tools/`, `db/tools/`)를 읽고 **지금 기준의 구성안 하나**로 묶었다.
- 문서끼리 다르면 **asset-cms 문서(12-19~12-20, 원래 이 폴더에 있던 5개)가 ICAM에서 복사해 온 문서보다 우선**한다. 다른 곳은 7장에 모았다.
- 서버 주소·계정·비밀번호는 적지 않는다. 표기: **[확정]**, **[권고]**, **[결정 필요]**, **[확인 필요]**

---

## 1. 한 줄 정의와 원칙

> **asset-cms = 외부 인터넷 없이 내부망 안에서, 소스·DB 변경을 관리하고(형상관리) 빌드·검증·배포를 자동으로 하는(CI/CD) 사내 공용 플랫폼.** 첫 적용 대상은 ICAM 웹 전환.

| # | 원칙 | 근거 |
|---|---|---|
| 1 | **Gitea = 엔진, asset-cms 화면 = 얼굴.** 저장소·권한·PR·브랜치 보호·Actions는 Gitea가 하고, 사용자는 asset-cms 화면만 쓴다 | 시스템정의서 6.2, 포털 설계서 1.1 |
| 2 | **변경의 입구는 PR 하나.** 보호 브랜치 직접 push 금지. 승인·검사 규칙은 Gitea에 두어 화면 버그로 우회되지 않게 한다 | 시스템정의서 7장 |
| 3 | **모든 작업은 asset-cms를 거친다.** DB 변경, 계정·스키마 생성, 운영 반영까지 스크립트 → PR → 승인 → 파이프라인 실행 → 이력. DBA는 실행자가 아니라 승인자 **[확정 12-20]** | DB 3단계 4A장 |
| 4 | **원본은 Git 파일.** DB에 들어 있는 것은 파일을 실행한 결과다. 프로시저와 그걸 부르는 웹 코드는 한 PR | 전체흐름 설계서 1장 |
| 5 | **한 번 빌드, 승격 배포.** 개발서버에서 검증한 산출물(해시 동일)을 그대로 운영에 낸다 | 시스템정의서 G3 |
| 6 | **asset-cms가 멈춰도 개발은 멈추지 않는다.** git은 Gitea 주소로 직접, 파이프라인은 Gitea가 돌린다 | 시스템정의서 6.2.1 |
| 7 | **오픈소스만.** 예외는 Tibero JDBC(저장소·산출물에 넣지 않고 서버 경로로만) | 통합정리 1.1 |

---

## 2. 전체 구성

```mermaid
flowchart LR
  subgraph PC["개발 PC"]
    GITC["git · 편집기"]
    DBT["db 도구"]
    APP["로컬 웹 (Docker) + H2"]
  end
  AD["사내 AD (LDAPS)"]

  subgraph CMS["asset-cms (내부망)"]
    PX["리버스 프록시 443"]
    UI["asset-cms 화면·서버<br/>React + Spring Boot"]
    PDB[("플랫폼 DB<br/>PostgreSQL 16")]
    GT["Gitea 28.4<br/>저장소·PR·보호 규칙·Actions"]
    PKG["산출물 보관소 + 미러<br/>(1차: Gitea 패키지)"]
  end
  subgraph RUNNERS["실행기 VM (분리 권고)"]
    RB["빌드용"]
    RD["개발 배포용 · DB"]
    RP["운영 배포용"]
  end
  subgraph DEVDB["개발 Tibero"]
    WORK[("공용 작업 스키마<br/>ICAM_WORK 등")]
    CI[("CI 스키마<br/>ICAM_CI 등")]
    BASE[("기준 스키마<br/>ICAM·KSD·ICOM·ICAM_FA")]
  end
  DEVSRV["개발서버"]
  PROD["운영서버 · 운영 DB"]

  GITC -- "git (개인 토큰)" --> GT
  DBT -- "선점" --> UI
  DBT -- "db apply" --> WORK
  APP -- "통합 시험" --> WORK
  PX --> UI --> GT
  UI --> PDB
  UI --> AD
  GT --> RB & RD & RP
  RB --> PKG
  RD -- "PR 검증" --> CI
  RD -- "dev 병합 적용" --> BASE
  RD --> DEVSRV
  PKG -- "승인된 산출물" --> RP
  RP -- "승인 뒤" --> PROD
```

### 2.1 구성요소

| 구성요소 | 역할 | 구현 | 상태 |
|---|---|---|---|
| asset-cms 화면·서버 | 로그인(AD), 현황판, 코드·PR·리뷰, 파이프라인, 배포 승인, 감사·증적, 작업 선점 | React SPA + Spring Boot 3.4 / Java 21 (ICAM 웹과 같은 스택) | 설계 완료, 구현 전 |
| 플랫폼 DB | 사용자·세션, 시스템·확장 설정, 환경·배포 기록, 선점, 감사, 웹훅 수신 기록 | PostgreSQL 16 별도 컨테이너 | 설계 완료 |
| 저장소 엔진 | 저장소, 팀 권한, PR, 브랜치 보호, CODEOWNERS, Actions | **Gitea 28.4** (설치됨) | Actions 꺼짐(명시 설정 없음), 실행기 없음, http |
| 실행기 | 워크플로 실행. **빌드 / 개발 배포·DB / 운영 배포**로 나눔 | act_runner, 조직 단위 등록 | 설정 초안만(`runner/config.yaml`) |
| 산출물 보관소·미러 | jar·프런트 묶음 보관(버전·해시), Maven·npm·이미지·액션 사내 사본 | 1차 Gitea 패키지 저장소 겸용 **[권고]** | 미정 |
| git 읽기 사본 | API에 없는 blame·코드 검색·이력 그래프 | JGit (bare mirror) | 2차 |
| DB 형상 확장 | 작업 선점, 3단계 승격, 변경 이력, 드리프트, 영향 분석 | `ext/dbconfig` + `db` 도구(Java) + 워크플로 | 설계 완료 |
| 소스 반입 확장 | ASIS 최종본(ICAM은 PB) 업로드 → 추출·영향 분석 | `ext/intake` + `tools/pb_change_impact.py` | 도구 동작 확인, 화면 전 |

### 2.2 접속 경로

| 용도 | 주소 | 비고 |
|---|---|---|
| 모든 업무 화면 | `<asset-cms-host>` (HTTPS) | Gitea 화면은 서버 관리자 비상용 |
| git push·pull·clone | `<gitea-host>` 직접 | asset-cms가 발급한 개인 토큰. 프록시 경유 안 함 |
| asset-cms → Gitea | 내부 Docker 네트워크, 서비스 토큰 + **Sudo(사용자 대행)** | Sudo 대상은 세션에서만 정함 |
| 실행기 → 개발 Tibero | JDBC | DB에 쓰는 유일한 경로 |
| 운영 배포 실행기 → 운영 | 내부망 **[확인 필요: 방화벽 정책]** | 운영 전용 실행기만 |

---

## 3. 조직·저장소·권한

### 3.1 시스템 = Gitea 조직 (1:1)

| 조직 | 용도 | 확장 |
|---|---|---|
| `platform` | asset-cms 자체 저장소, 공용 `db` 도구, 워크플로 템플릿 **[권고 D7]** | – |
| `icam` | ICAM 웹 전환(`icam-docker`), 템플릿 저장소 | DB 형상(Tibero), 소스 반입(PB) |
| `erp`·`mail`·`chatbot` 등 | 이후 등록(화면에서 시스템 추가) | 등록 때 결정 |

### 3.2 팀과 역할

| 팀 | 할 수 있는 일 |
|---|---|
| `developers` | 코드, PR, 리뷰, 이슈, 작업 스키마 `db apply` |
| `admins` | 보호 파일(워크플로·CODEOWNERS) 변경 병합, 그 시스템의 사용자·저장소·보호 규칙·비밀값 |
| `db-approvers` | `db/objects`·`db/changes`·`db/seed` 변경 승인 |
| `dba` | `db/admin/`(계정·스키마·권한) 승인, 운영 DB 반영 승인 |
| `release` | release/ → main 병합 승인, 릴리스 태그 |
| `prod-approvers` **(신설 권고)** | 운영 배포 승인(요청자와 다른 사람) |
| `intake-uploaders` | ASIS 최종본 업로드 |
| 감리(asset-cms 역할) | 읽기 전용 + 증적 내보내기 |

### 3.3 저장소 구조 (ICAM)

```
icam-docker/
  web/backend/ web/frontend/      웹 코드 (매퍼가 프로시저 호출)
  db/
    objects/<스키마>/<종류>/<이름>.sql   프로시저·함수·패키지·트리거·뷰. 1개 = 1파일, 재적용 대상
    changes/V<시각>__설명.sql · U…        표·인덱스·데이터. 순서 있음, 되돌리기 짝
    seed/                         기본정보(코드·메뉴·권한) 표 목록
    admin/A<시각>__설명.sql        계정·스키마·권한·테이블스페이스 (DBA 승인)
    meta/                         자동 생성: 의존 관계·인자 목록
  .gitea/workflows/               파이프라인 (보호 파일)
  .gitea/CODEOWNERS
  .githooks/ .gitattributes .editorconfig
```

- `db` 도구는 여러 시스템 공용이면 `platform/db-tools`로 분리 **[권고, 구현방안 결정 10]**.
- `.editorconfig`에서 "저장 시 끝 공백 제거"를 꺼야 한다. 원문에 줄 끝 공백 60,512줄이 있어, 켜져 있으면 손대지 않은 줄이 diff로 쏟아진다(구현방안 10.3).

### 3.4 브랜치·보호 규칙

| 항목 | 규칙 |
|---|---|
| 브랜치 | `feature/<이슈>-<설명>`, `fix/…`는 `dev`에서. `hotfix/…`는 `main`에서 |
| `dev`·`main` | 직접 push 금지, 승인 1명 이상, 반려 시 차단, 코드 소유자 승인 필수, 새 커밋 시 승인 무효 |
| 검사 | `dev`: 필수 상태 검사 `db-pr / verify (pull_request)`(모든 PR 에서 돌고 DB 변경이 없으면 바로 통과). `build`는 `build.yml`이 생기면 더함. `main`: 필수 검사 없음(DB 변경은 dev 에서 이미 검증, 작업 스키마가 앞서 있어 main 기준 대조는 틀리게 실패할 수 있음) |
| 병합 | 스쿼시 병합, `dev` 최신 반영 필요 |
| CODEOWNERS | `^db/admin/` → `dba`, `^db/` → `db-approvers`, `^\.gitea/` → `admins`. Gitea 는 맞는 줄을 모두 합치므로 `db/admin` 은 `dba`·`db-approvers` 둘 다 요청됨(T5 로 확인) |
| main 승인 허용 팀 | `release`·`admins`·`db-approvers`·`dba` |
| 보호 파일 | `.gitea/workflows/**;.gitea/CODEOWNERS;db/tools/**;db/admin/**`. 이 파일을 바꾼 PR 은 승인 뒤 `admins`(저장소 관리자)만 병합 |

---

## 4. 변경 한 건의 흐름

### 4.1 소스 + DB (병행기·정착기 공통)

| 단계 | 어디서 | 하는 일 | 통과 조건 |
|---|---|---|---|
| 1 | asset-cms | 이슈 확인, 고칠 오브젝트 **선점** | 다른 사람이 선점 중이 아님 |
| 2 | 개발 PC | 브랜치 → 웹 코드와 `db/` 파일 함께 수정 | – |
| 3 | 개발 PC | 단위 시험은 H2, 실제 프로시저 시험은 `db apply` → 공용 작업 스키마 | 컴파일 성공, INVALID 증가 없음 |
| 4 | 개발 PC | 커밋·push (Git 훅 검사) | 비밀정보·인코딩·규칙 |
| 5 | Gitea | PR → `build` + `db-pr` 자동 검증 | 5.1 검사 전부 통과 |
| 6 | asset-cms | 리뷰·승인(`db/`는 `db-approvers`) | CODEOWNERS 승인 |
| 7 | 파이프라인 | `dev` 병합 → **기준 스키마 적용(DB 먼저)** → 앱 빌드 → 보관소 → 개발서버 배포 | 적용 성공, INVALID 0, 상태 확인 |
| 8 | 파이프라인 | 선점 자동 해제, `DB_CHANGE_HISTORY` 기록 | – |
| 9 | asset-cms | `dev → main`, 태그 `vX.Y.Z`, 운영 배포 요청 | 릴리스 담당 |
| 10 | asset-cms | 운영 승인(요청자 ≠ 승인자, DB 포함 시 DBA) | – |
| 11 | 운영 실행기 | 적용 전 대조(운영 원문 = 직전 릴리스) → DB 적용 → **같은 산출물** 배포 | 다르면 멈춤 |
| 12 | asset-cms | 증적: PR·커밋·검사·승인·배포 한 줄로 | – |

### 4.2 DB 3단계 승격

```
파일(Git) ──db apply──▶ 공용 작업 스키마 ──PR 승인·dev 병합──▶ 기준 스키마(개발 DB) ──릴리스 승인──▶ 운영 DB
                         (개발자 공용 시험)     ▲ CI 스키마에서 "이 PR만" 검증          (파이프라인만)      (운영 실행기만)
```

- 작업 스키마에서 위로 **복사하지 않는다.** 올라가는 것은 항상 저장소 스크립트다.
- **CI 스키마는 필수.** 작업 스키마에는 남의 미병합 변경이 섞여 있어 "이 PR만으로 동작하는가"를 증명할 수 없다(DB 3단계 4.5 경우 6). 되돌리기(U) 시험도 CI 스키마에서 한다.

### 4.3 공용 작업 스키마를 같이 쓰는 문제와 장치

| 문제 | 장치 |
|---|---|
| 덮어쓰기 | 오브젝트 단위 선점(새 이름도 예약), `db apply` 적용 전 비교, 파일이 원본 |
| 깨진 상태 전파 | 호환 변경만 자유(열 추가, 인자 맨 뒤+기본값, `_V2`), 깨는 변경은 사전 공지, 적용 후 INVALID 알림, `db restore` |
| 출처 없는 변경 | `db apply` 기록, DDL 감사 **[확인 필요: Tibero 6]**, 매일 대조, 릴리스 직후 재생성(`db-work-rebuild`) |

### 4.4 병행기에만 있는 입구 (ICAM)

| 입구 | 도구 | 결과 | 컷오버 뒤 |
|---|---|---|---|
| PB 수정본 | `tools/pb_change_impact.py sync/report` (PBL 해시 → 오브젝트 시각 → 내용 해시) | 영향 표 → 작업별 PR | 걷어 냄(`asis-final` 태그) |
| ASIS DB 변경 | `tools/db_change_scan.py scan` (서버 해시 전체 스캔, 18~22초) | 변경 보고서 → PR | **드리프트 감시**로 남김 |

두 입구에서 나온 일도 4.1의 1~12단계를 그대로 탄다.

---

## 5. 파이프라인 (워크플로)

| 워크플로 | 시점 | 실행기 | DB 계정 | 하는 일 |
|---|---|---|---|---|
| `build` | PR·병합 | 빌드용 | 없음 | 백엔드·프런트 빌드, H2 단위 시험, 규칙·보안 점검, 미러만 사용 |
| `db-pr` | PR | 개발 배포·DB | CI 계정 | 아래 5.1 |
| `db-deploy-dev` | `dev` 병합 | 개발 배포·DB | 배포 계정(개발) | V 적용 → 바뀐 objects 재적용 → 재컴파일 → INVALID 0 → 이력 |
| `deploy-dev` | `db-deploy-dev` 성공 뒤 | 개발 배포 | – | 보관소 산출물 → 개발서버(jar + systemd, Nginx 정적) → 상태 확인 |
| `deploy-prod` | 운영 승인 | **운영 전용** | 배포 계정(운영) | 적용 전 대조 → DB → 같은 산출물 배포 |
| `db-admin` | `db/admin/` 병합 | 개발 배포·DB | 관리 계정 | 계정·스키마·권한 (이 워크플로만 관리 비밀값 접근) |
| `db-work-rebuild` | 수동(관리자) | 개발 배포·DB | 작업 스키마 계정 | 작업 스키마 재생성 + 열린 PR 재적용 |
| `db-drift` | 매일 | 개발 배포·DB | 읽기 | 작업 ↔ 저장소, 기준 ↔ `dev`(차이는 **자동 PR**), 운영 ↔ `main`(알림) |
| `intake-pb` | 업로드 시 | ICAM 전용 | 없음 | PB 추출·영향 표 → 현행화 PR (병행기만) |

### 5.1 `db-pr` 검사 항목

| 검사 | 내용 |
|---|---|
| 규칙 | `DB_도메인규칙.md`, V/U 짝, 번호 중복, 이미 적용된 스크립트 수정 금지 |
| CI 스키마 적용 | 기준 상태로 맞춘 뒤 이 PR만 적용 → 되돌리기 → 재적용, INVALID 0 |
| 작업 스키마 대조 | PR 파일 원문 = 작업 스키마 실제 원문(시험한 것 = 올린 것) |
| 호출 대조 | `proc_call_check --strict` (매퍼 ↔ 프로시저 인자) |
| 충돌 경고 | 같은 표·오브젝트를 바꾸는 다른 열린 PR |
| 영향 분석 | 의존 오브젝트, 매퍼·PB 참조 → PR 댓글 |

### 5.2 실행 계정 분리

| 계정 | 권한 | 비밀값 위치 |
|---|---|---|
| 작업 스키마 계정 | 자기 스키마 안 전부 (개인별 권고) | 개발 PC 설정, Actions 비밀값 |
| CI 계정 | CI 스키마 안 전부 | Actions 비밀값 |
| 배포 계정(개발) | 기준 스키마 오브젝트 변경 | Actions 비밀값(개발 환경) |
| 배포 계정(운영) | 운영 스키마 오브젝트 변경 | 운영 환경 비밀값(운영 실행기만) |
| 관리 계정 | 계정·권한·테이블스페이스 | `db-admin` 전용 환경 |

사람 계정에서는 기준 스키마·운영 DB 변경 권한을 뺀다. 최초 1회(배포·관리 계정 생성)만 DBA가 만들고 `db/admin/A000…__bootstrap.sql`로 기록한다.

---

## 6. 구축 순서

| 단계 | 내용 | 끝 기준 | 바탕 자료 |
|---|---|---|---|
| **0. 엔진 준비** | Gitea 백업, Actions 켜기, 조직·팀·사용자, 저장소 이전(GitHub → Gitea), 브랜치 보호, 실행기(별도 VM), HTTPS, Sudo 시험 T1~T10 | 시험 결과 표, `hello` 워크플로 성공 | `deploy/asset-cms/` (Gitea 포함 compose, ops 00~04, 90) |
| **1. 형상관리** | asset-cms 1차: AD 로그인·가입 승인, 코드·커밋·브랜치, PR·리뷰·병합, 파이프라인 화면, git 토큰, 감사, 사용가이드 | 개발자 3명이 Gitea 화면 없이 PR 1건 병합 | 포털 설계서 7장(차수 1), `docs/guide/` |
| **2. CI** | 미러(Maven·npm·이미지·액션), 빌드 템플릿, `build` 필수 검사, 산출물 보관 | 검사 통과가 병합 조건, 빌드 중 외부 접속 0건 | 시스템정의서 9장 |
| **3. DB 형상** | 기준선 일괄 커밋(약 2,932개 원문) + 왕복 시험, `db` 도구·적용기(Java), `db/admin`으로 `ICAM_WORK`·`ICAM_CI` 생성, `db-pr`·`db-deploy-dev`·`db-drift`, 선점 화면 | DB 변경 PR 1건이 선점 → 작업 스키마 → 검증 → 승인 → 개발 DB까지 화면에 보임 | DB 3단계, 구현방안 |
| **4. CD(개발)** | 환경 정의, 개발서버 자동 배포, 배포 이력, 되돌리기 | `dev` 병합 뒤 개발서버 자동 반영 | 시스템정의서 |
| **5. CD(운영)** | 릴리스, 운영 승인, 운영 전용 실행기, 적용 전 대조, 증적 내보내기 | 릴리스 1건이 승인을 거쳐 운영 반영 + 증적 | 전체흐름 7장 |
| **6. 확장** | 소스 반입 화면, git 사본(blame·검색), 이슈·위키, 두 번째 시스템 등록 | 두 번째 시스템 적용 | 포털 설계서 8.5·8.6 |

- 3단계(DB 형상)를 4단계보다 앞에 둔 이유: ICAM의 주 모듈이 프로시저라 DB 흐름이 없으면 개발서버 배포가 의미가 없다. 일반 웹 시스템은 3단계를 건너뛴다.
- 병행기 동기화 도구(PB·DB 스캔)는 단계와 상관없이 지금처럼 수동으로 돌리고, 6단계에서 화면에 붙인다.

---

## 7. 문서·자료끼리 다른 곳 (정리 필요)

| # | 다른 점 | 정리안 |
|---|---|---|
| 1 | **시스템 이름**: ICAM 문서·`deploy`는 `scm-portal`·"형상관리 포털" / asset-cms 문서는 `asset-cms` | `asset-cms`로 통일. 포털 저장소는 `platform/asset-cms` |
| 2 | **DB 격리 방식**: 개인 스키마 10명(방안) / 작업용 풀 4세트(구성도·분석설계서 결정 2) / **공용 작업 스키마 1벌 + CI 스키마**(3단계, `ICAM_WORK` 확정) | 공용 작업 스키마로 통일. 포털 설계서 SCM-500·505·540(개인 스키마·풀 대여)을 "작업 선점·작업 스키마 변경 내역"으로 바꿈. `db/tools/load_personal.py`는 작업 스키마 적재 도구로 용도 변경 검토 |
| 3 | **DB 작업 주체**: ICAM 문서는 "스키마 생성은 건별 요청", "운영 반영 DBA 수동" / asset-cms는 **모두 파이프라인 + DBA 승인** | asset-cms 4A장 기준. ICAM_DB_형상관리방안 3장·5장, 통합정리 1.5 수정 |
| 4 | **범위**: 포털 설계서는 형상관리 + 확장까지 / 시스템정의서는 CI·CD·보관소·미러·운영 배포까지 | 시스템정의서 기준. 포털 설계서에 환경·배포·승인·미러 화면 추가 필요(지금 화면 목록에 없음) |
| 5 | **환경 단수**: 통합정리는 검증 DB 필수(A3) / 시스템정의서는 개발·운영 2단으로 시작 | 2단으로 시작하되, 운영 마스킹 사본 검증 DB를 4~5단계 사이에 추가하는 것을 권고 **[결정 필요]** |
| 6 | **Gitea 사용자 ID = 스키마 ID** (`ICAM_TEST01`): 개인 스키마 전제 | 공용 작업 스키마에서는 "작업 스키마 접속 계정 개인별"일 때만 의미가 있음. 규칙은 유지(이력에 사람을 남기는 용도) |

### 7.1 Gitea 설정 자료에서 고칠 것 (지금 위치: `deploy/asset-cms`)

2026-12-21: 보호 규칙·CODEOWNERS·팀(아래 표의 앞 5줄)을 반영했다. 2026-12-20: 기존 Gitea에 덧붙이던 `deploy/gitea-docker`는 쓰지 않기로 하고, Gitea를 asset-cms compose 안에 넣었다. 아래 표의 compose·`.env` 항목(실행기 분리, `DEFAULT_ACTIONS_URL=self`)은 새 compose에 반영했다. 나머지(보호 규칙·CODEOWNERS·팀)는 아직 그대로다.

| 파일 | 지금 | 고칠 것 |
|---|---|---|
| `ops/payloads/protect-*.json` | ~~`enable_status_check: false`~~ | **반영(2026-12-21)**: dev 에 `true` + `db-pr / verify (pull_request)`. `db-pr.yml`은 paths 필터를 빼고 DB 변경이 없으면 바로 통과. `build`는 `build.yml` 작성 뒤 추가 |
| 〃 | ~~보호 파일에 `db/admin/**` 없음~~ | **반영** |
| `protect-main.json` | ~~승인 허용 팀이 `db-approvers`만~~ | **반영**: `release`·`admins`·`db-approvers`·`dba`(코드 소유자 팀이 빠지면 DB 변경이 든 릴리스의 코드 소유자 승인이 인정되지 않음) |
| `template-repo/.gitea/CODEOWNERS` | ~~`db/admin` 규칙 없음~~ | **반영**: `^db/admin/.*$ @icam/dba`. 이미 만든 저장소(`icam-web`)는 PR 로 같은 줄을 넣어야 함 |
| `ops/01-org-teams.sh` | ~~`developers`·`db-approvers`·`admins`~~ | **반영**: `dba`·`release` 추가. 남은 것: `prod-approvers`(운영 배포 워크플로와 함께), `platform` 조직 |
| `docker-compose.override.yml` | 실행기를 Gitea 서버에 `docker.sock`으로 | 별도 VM 권고(분석설계서 결정 1). 같은 서버면 빌드용만 두고 DB·운영 실행기는 분리 |
| `runner/config.yaml` | 라벨 `icam-db` 1개, 동시 1건 | 실행기별로 라벨 분리(`build`, `icam-db`, `prod-deploy`). DB 실행기는 동시 1건 유지 |
| `.env` | `DEFAULT_ACTIONS_URL=github` 기본 | 내부망이므로 `self` + 사내 액션 미러 |

---

## 8. 결정 필요 (우선순위 순)

| # | 항목 | 권고 | 막히는 단계 |
|---|---|---|---|
| 1 | 실행기 위치·분리 (Gitea 서버 / 별도 VM, 빌드·개발·운영 3종) | 별도 VM, 3종 분리 | 0 |
| 2 | 저장소 이전 시점과 `dev` 시작점 | Gitea 시험 T1~T10 통과 직후 | 0 |
| 3 | 미러·보관소: Gitea 패키지 겸용 / 별도 서버, 빌드 서버 외부 접속 | 1차 Gitea 겸용, 미러만 허용 | 2 |
| 4 | 작업 스키마 묶음: `ICAM_WORK`만 / `KSD_WORK`·`ICOM_WORK`·`ICAM_FA_WORK` 포함 | 포함(KSD 동의어 524개). ICOM은 ICAM2021 범위 밖이라는 12-19 확인과 함께 재검토 | 3 |
| 5 | 기준선 커밋 시점(원문 약 2,932개 일괄) | 흐름 적용 **전** 한 번에 | 3 |
| 6 | 작업 스키마 접속 계정: 개인별 / 공용 | 개인별 | 3 |
| 7 | 업무 데이터 마스킹 기준 (`mask-columns.tsv` 비어 있음) | 고객 자료라 결정 필수 | 3 |
| 8 | ERP 개발자의 기준 스키마 직접 변경 관행 | 중지 공지 + 드리프트 감시 + 권한 회수 | 3 |
| 9 | 운영 배포 승인자, 환경 2단/3단 | 릴리스 담당과 다른 1명 이상, 2단 시작 | 5 |
| 10 | 비상 절차(asset-cms·Gitea 장애 중 긴급 DB 조치) | DBA 직접 실행 후 PR로 사후 승인·기록 | 5 |
| 11 | J1: DB 로직 Java 전환 여부 | 결정에 따라 `db/objects` 수명이 바뀜(전환하면 점차 줄어듦) | 전체 |

## 9. 확인 필요 (시험으로)

| # | 항목 | 방법 |
|---|---|---|
| 1 | Sudo 대행·토큰·작성자·로그인 금지 사용자 (T1~T4) | `ops/90-portal-api-test.sh` |
| 2 | CODEOWNERS 차단, 보호 파일, 직접 push 거부, 템플릿 보호 복사, 시스템 웹훅, 조직 실행기 격리 (T5~T10) | 시험 PR·API |
| 3 | `ACT_RUNNER_TAG`(Gitea 28.x 호환) | 서버에서 확인 |
| 4 | Tibero 6: `ALTER SESSION SET CURRENT_SCHEMA`, DDL 감사·트리거, 컴파일 오류 전달 방식, 트리거 원문 위치 | 작업 스키마에서 프로시저 1개 적용 |
| 5 | 원문 왕복(추출 → UTF-8 파일 → 재적용 → 재추출 = 같음) | 구현방안 7장 T1~T5 |
| 6 | 작업 스키마 1벌(구조 + 기본정보) 실제 크기, 테이블스페이스 여유 | `db-work-rebuild` 시범 |
| 7 | 실행기 → 운영 DB·서버 방화벽 | 네트워크 담당 |

---

## 10. 근거 문서

| 영역 | 문서 |
|---|---|
| 시스템 정의(기준) | [형상관리_CICD_시스템정의서.md](형상관리_CICD_시스템정의서.md) |
| 흐름·저장소·배포 | [형상관리_전체흐름_설계서.md](형상관리_전체흐름_설계서.md) |
| DB 3단계·모든 작업 asset-cms | [DB_형상관리방안_3단계.md](DB_형상관리방안_3단계.md) |
| 원문 추출·적용 방법 | [DB원문_추출적용_구현방안.md](DB원문_추출적용_구현방안.md) |
| 화면·보안·물리 배치 | [ICAM_형상관리시스템_분석설계서.md](ICAM_형상관리시스템_분석설계서.md), [ICAM_형상관리포털_설계서.md](ICAM_형상관리포털_설계서.md), [ICAM_형상관리포털_Gitea_API_대응표.md](ICAM_형상관리포털_Gitea_API_대응표.md) |
| Gitea 설치 | [ICAM_Gitea_적용절차.md](ICAM_Gitea_적용절차.md), [deploy/asset-cms](../deploy/asset-cms/README.md) |
| 병행기·컷오버 | [ICAM_소스관리_전체흐름.md](ICAM_소스관리_전체흐름.md), [ICAM_PB변경_현행화절차.md](ICAM_PB변경_현행화절차.md) |
| ICAM 결정 현황 | [ICAM_아키텍처_통합정리.md](ICAM_아키텍처_통합정리.md) |
