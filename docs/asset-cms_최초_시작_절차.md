# asset-cms 최초 시작 절차 — 도입부터 첫 배포까지

> 작성 2026-12-24 · 대상: asset-cms 관리자, DBA, ICAM 개발자
>
> 처음 도입할 때 **한 번** 하는 일을 순서대로 적었다. 도입 뒤 매일 하는 일·문제 해결은 [최종 아키텍처 및 업무절차](asset-cms_최종_아키텍처_및_업무절차.md) 시나리오 D~O, 기능 전체는 [기능 목록](asset-cms_기능목록.md).
>
> 표기: **[관리자]** asset-cms 관리자 · **[DBA]** `dba` 팀 · **[개발자]** · **[자동]** asset-cms·Gitea·파이프라인이 하는 일 · **[미구현]** · **[확인 필요]** 실제 서버에서 시험할 것
>
> 접속 주소·계정·비밀번호는 이 문서와 저장소에 적지 않는다. `<개발 DB 주소>` 같은 자리는 관리자가 따로 전달한다.

## 0. 한눈에 보기

| 단계 | 누가 | 어디서 | 결과 | 걸리는 일 |
|---|---|---|---|---|
| **1. 시스템 준비** | 관리자·DBA | 서버, asset-cms 관리 메뉴 | asset-cms·Gitea 가동, 저장소, 실행기, 공용·CI 스키마, 기준선 | 1~2일 |
| **2. 사용자 설정** | 관리자·DBA | 관리 → 사용자 / DB 환경 | 개발자 계정·팀, 개인 스키마 `ICAM_<아이디>`, 조회 계정 | 사람당 10분 + 승인 대기 |
| **3. 개발자 PC 최초 설정** | 개발자 | 내 PC | 저장소 받기, db 도구, 개인 설정 파일, 개인 동의어 | 30분 |
| **4. 개발 → 배포** | 개발자 → 승인자 → 자동 | 내 PC, asset-cms PR 화면 | 개인 스키마 시험 → PR → 기준 스키마 → 릴리스 → 운영 | 변경마다 |

영역(화면·장비)·역할·자동/수동을 한 표로 보려면 **6장**.

```mermaid
flowchart LR
  subgraph S1["1. 시스템 준비 (관리자·DBA)"]
    A1[서버·Gitea] --> A2[저장소·보호 규칙] --> A3[DB 접속·실행기] --> A4[공용·CI 스키마] --> A5[기준선 커밋]
  end
  subgraph S2["2. 사용자 설정 (관리자·DBA)"]
    B1[사용자·팀] --> B2[개인 스키마 요청] --> B3[dba 승인·병합 → 계정 생성]
  end
  subgraph S3["3. 개발자 PC"]
    C1[clone] --> C2[dev-setup.ps1] --> C3[db.properties] --> C4[db overlay sync]
  end
  subgraph S4["4. 개발 → 배포"]
    D1[선점·수정] --> D2[db apply·db test] --> D3[PR·db-pr] --> D4[승인·병합] --> D5[기준 스키마] --> D6[릴리스 태그 → 운영]
  end
  S1 --> S2 --> S3 --> S4
```

---

## 1. 시스템 준비 (처음 한 번) — 관리자·DBA

### 1.1 서버와 Gitea

**[관리자]**

1. 개발 서버에 `deploy/asset-cms` 한 벌을 올린다(`deploy/asset-cms/README.md`). 채울 값: HTTPS 인증서, AD 연결, 메일(`SPRING_MAIL_HOST`), assetTalk(`ASSETTALK_WEBHOOK_URL`·`ASSETTALK_TOKEN`), 외부 주소(`ASSET_CMS_PUBLIC_URL`).
2. Gitea 기본 설정 스크립트를 순서대로 실행한다.
   ```bash
   cd /data/asset-cms/ops
   ./00-admin-token.sh          # 임시 관리 토큰
   ./01-org-teams.sh            # 조직 icam, 팀 developers·db-approvers·dba·admins·release
   ./02-users.sh users.txt      # (선택) 사용자 일괄 등록 — 2장 화면으로 해도 된다
   ./03-repos.sh                # 저장소 + 템플릿 파일(AGENTS.md, .gitattributes, tools/, setup/, db/, 워크플로)
   ./04-branch-protection.sh    # dev·main 보호, 필수 검사 db-pr, 태그 보호 v*(release 팀만)
   ./99-revoke-admin-token.sh   # 임시 토큰 회수
   ```
3. asset-cms **관리 → Gitea 서버**: 주소·서비스 토큰 저장 → 연결 시험.
4. **관리 → 조직**: `icam` 조직 웹훅 연결(선점 해제·공지가 이 웹훅으로 동작).
5. **관리 → Gitea 사이트 관리 → 실행기**: 등록 토큰으로 실행기 2대 등록.
   - `icam-db`: 개발 DB 에 닿는 곳. JDK 21, Tibero JDBC(`/opt/tibero-jdbc`), git, curl, python3.
   - `icam-prod`: 운영 DB 에만 닿는 곳(운영 반영·운용 반출 전용) [확인 필요: 위치].
6. db 도구를 Gitea 패키지에 올린다(버전은 저장소 `tools/db-tools.version` 과 같게).
   ```bash
   curl -u <관리자>:<토큰> -T db-tools/target/db-tools.jar \
     "<Gitea 주소>/api/packages/platform/generic/db-tools/0.1.0/db-tools.jar"
   ```

### 1.2 DB 접속과 공용·CI 스키마

**[관리자]**

1. **관리 → DB 접속** — 시스템 `icam` 에 용도별 접속 정보를 넣고 연결 시험 → **Actions 비밀값 반영**.

   | 용도 | 계정 | 쓰는 곳 |
   |---|---|---|
   | `DEV` | 기준 스키마 배포 계정 | `db-deploy-dev`, `db-drift` |
   | `ADMIN` | 관리 계정(계정·권한 만들기) | `db-admin`, 비교·재적재 |
   | `READONLY` | asset-cms 조회용 | 이력·드리프트 화면 |
   | `PROD` | 운영 배포 계정 | `db-deploy-prod` (운영 실행기만) |

2. 저장소 변수(저장소 → 설정 → Actions 변수):
   `DB_DEV_SCHEMA_MAP=ICAM=ICAM`, `DB_WORK_SCHEMA_MAP=ICAM=ICAM_WORK`, `DB_CI_SCHEMA_MAP=ICAM=ICAM_CI`, `DB_ADMIN_SCHEMA_MAP=ICAM=ICAM`, `DB_PROD_SCHEMA_MAP=ICAM=ICAM`, `DB_SNAP_SCHEMA=ICAM_SNAP`, `DB_TOOLS_VERSION=0.1.0`.
3. **관리 → DB 환경 → 스키마 만들기 요청** 을 용도별로 한 번씩: `WORK`(ICAM_WORK), `CI`(ICAM_CI), (운용 재적재를 쓸 때) `SNAP`(ICAM_SNAP).

**[DBA]** 요청마다 생긴 PR(`db/admin/A…__create_….sql`)을 검토·승인 → **[admins]** 병합.

**[자동]** `db-admin` 이 관리 계정으로 `CREATE USER …` 를 실행한다.

**[관리자]** **관리 → DB 환경 → 공용 다시 채우기 요청** → dba 승인·병합 → `db-admin` 이 기준 `ICAM` 의 표·열·코드를 `ICAM_WORK` 에 맞추고 데이터를 채운다.
> 주의: 다시 채우기는 원래 "조금 어긋난 것 맞추기"용이라, 빈 스키마에 쓰면 표를 `CREATE TABLE … AS SELECT … WHERE 1=0` 으로 만들어 **PK·인덱스·기본값·제약·시퀀스·뷰가 빠진다.** 처음 복제는 6.3 의 12번(Tibero export/import, [미구현])으로 하고, 다시 채우기는 그 뒤 코드 원문 맞추기에 쓴다. 순서는 6.3 을 따른다. CI 도 **CI 다시 채우기 요청**(구조·코드만).
그다음 `WORK`·`CI` 연결 시험 → Actions 비밀값 반영(`DB_WORK_*`, `DB_CI_*`).

### 1.3 최초 원본 올리기 (기준선 커밋)

저장소가 비어 있으면 매일 대조와 반영 전 대조가 모두 "저장소에 없음"으로 나온다. **흐름을 시작하기 전에** 지금 기준 스키마의 원문을 한 번에 커밋한다.

**[관리자 또는 DBA]** (`icam-db` 실행기나 DEV 접속이 되는 PC에서)

```bash
git clone <Gitea 주소>/icam/icam-web.git && cd icam-web
git switch dev && git switch -c baseline/2026-12
# 기준 스키마에서 원문을 파일로 쓴다(프로시저·함수·패키지·트리거·타입, 약 2,932개)
tools/db.sh drift --target DB_DEV --absorb
git add db/objects && git commit -m "DB 기준선: ICAM 원문"
git push -u origin baseline/2026-12      # → PR → db-approvers 승인 → 병합
```

- 저장소가 비어 있으므로 모든 오브젝트가 "스키마에만 있음" 오류로 나오고 실행 결과는 실패(1)다. 정상이다 — 파일이 써졌는지 `git status` 로 본다.
- 뷰·동의어는 원문 대조 대상이 아니라 `--absorb` 가 쓰지 않는다. 필요하면 손으로 추가한다 [미구현: 뷰 추출].
- 표 구조는 파일로 두지 않는다(표 변경은 V/U 로만). 지금 DB 구조가 기준이다.
- 웹 소스(ICAM Java·화면)는 저장소 화면의 **빠른 설정 → 파일 올리기** 또는 `git push` 로 같은 PR 에 넣거나 따로 올린다.
- 기준선 PR 은 원문을 그대로 옮긴 것이라 위험 구문 검사가 "새로 늘어난 COMMIT" 등을 오류로 낼 수 있다. 기준선에 한해 `db-pr` 결과를 보고 **dba 판단으로 병합**한다 [확인 필요: 오탐 수].

### 1.4 시스템 준비 점검

| 확인 | 방법 | 기대 |
|---|---|---|
| 로그인 | asset-cms 로그인(AD) | 첫 화면 |
| 웹훅 | 저장소에 아무 PR → 닫기 | 알림 화면에 표시 |
| 필수 검사 | DB 변경 없는 PR | `db-pr` 바로 통과 |
| 매일 대조 | 저장소 → 파이프라인 → `db-drift` 수동 실행 | 기준선 직후라 "다름 0" |
| 공지 | 관리 → DB 환경 → 원본과 비교 | 파이프라인에 결과, 차이 없음 |

---

## 2. 사용자 설정 (사람마다) — 관리자·DBA

### 2.1 계정과 팀

**[관리자]** **관리 → 사용자 → 사용자 추가**

| 항목 | 사내 직원 | 협력사 |
|---|---|---|
| 로그인 방식 | AD(사내 비밀번호) | 자체 계정(첫 비밀번호 전달) — 운영에서는 2단계 인증 전까지 쓰지 않음 [미구현] |
| 팀 | `developers`. DB 검토자면 `db-approvers`, DBA 면 `dba`, 릴리스 담당이면 `release` | `developers` |
| 이메일 | 사내 메일 | 회사 메일 |

**[자동]** asset-cms 사용자 + Gitea 계정 생성, 팀 반영. 개발자는 Gitea 비밀번호를 쓰지 않는다(화면은 asset-cms, git 은 토큰).

스스로 가입한 사람은 **관리 → 사용자 → 가입 대기** 에서 승인하고 팀을 정한다.

### 2.2 개인 스키마 (개발자마다)

**[관리자]** **관리 → DB 환경 → 개인 스키마 요청**

| 항목 | 예 |
|---|---|
| 용도 | `ME` 개인 덧씌움 |
| 이름 | `ICAM_DEV01` (아이디에서 자동 제안) |
| 공용 스키마 | `ICAM_WORK` |
| 첫 비밀번호 | 만들기 버튼 → 저장소 비밀값으로만 저장, 파일에는 자리표시자 |

**[DBA]** PR 검토(권한 범위·테이블스페이스) → 승인 → **[admins]** 병합.

**[자동]** `db-admin`: `CREATE USER ICAM_DEV01 …`, 코드 만들기 권한, `ICAM_WORK` 표·뷰·시퀀스·코드 권한을 **계정에 직접**.

**[관리자]** 첫 비밀번호와 공용 작업 계정 정보를 개발자에게 **따로**(대면·사내 보안 메신저) 전달한다. 메일·문서·이슈에 쓰지 않는다.

> 같은 용도의 요청 PR 이 열려 있으면 다음 요청이 막힌다(비밀값 자리가 하나라서). 여러 명이면 하나씩 병합하며 진행한다.

### 2.3 (선택) 조회 전용 계정

SQL 도구로 데이터·실행계획만 볼 계정이 필요하면 **스키마 만들기 요청 → 용도 `RO`** (예: `ICAM_RO`). 기준·공용 스키마 표·뷰 `SELECT` 만 있다. 여러 사람이 같이 쓰므로 비밀번호 관리에 주의한다.

### 2.4 저장소 권한·알림

**[관리자 또는 프로젝트 관리자]** 저장소 → 설정
- **협업자·팀**: 팀 단위가 기본. 프로젝트 관리자는 사람별로 `관리` 권한.
- **프로젝트 알림 메일**: 받는 주소·보낼 일(PR·릴리스·실패한 실행) → 시험 메일.

---

## 3. 개발자 PC 최초 설정 — 개발자

### 3.1 미리 설치

| 도구 | 비고 |
|---|---|
| Git for Windows | Git Credential Manager 포함 |
| JDK 21 | db 도구 실행 |
| Tibero JDBC 드라이버 | 폴더 하나에 jar (예: `C:\tibero\jdbc`) — 관리자에게 받음 |
| VS Code (+ Claude Code 등 AI 도구) | 저장소의 `AGENTS.md`·`CLAUDE.md` 를 읽는다 |
| SQL 도구 | 조회·실행계획용. **DB 에 직접 `CREATE OR REPLACE` 하지 않는다** |

### 3.2 Gitea 개인 토큰

Gitea 화면(설정 → 애플리케이션)에서 토큰을 만든다. 권한은 `write:repository`, 패키지 받기용 `read:package`.
이 토큰이 git 비밀번호, db 도구 받기, 선점 확인(`ASSET_CMS_TOKEN`)에 쓰인다. [미구현: asset-cms 안의 토큰 발급 화면 — 지금은 내 설정 → git 토큰 안내]

### 3.3 저장소 받기 (최초 pull)

```powershell
cd D:\work
git clone <Gitea 주소>/icam/icam-web.git     # 저장소 화면의 복제 주소. 비밀번호 자리에 3.2 토큰
cd icam-web
git config user.name "홍길동"
git config user.email "dev01@회사"
git switch dev                               # 작업 기준 브랜치
```

받으면 저장소에 이미 들어 있는 것:

| 파일 | 하는 일 |
|---|---|
| `AGENTS.md`, `CLAUDE.md` | AI·사람 공통 규칙(폴더 규칙, SP 작성 규칙, 스모크 시험 쓰는 법) |
| `.gitattributes`, `.editorconfig` | SQL 을 UTF-8·LF 로 고정(원문 대조가 틀어지지 않게) |
| `.gitignore` | 개인 값 파일(`db.properties`, `.env`, `CLAUDE.local.md`)이 올라가지 않게 |
| `tools/db.cmd`, `tools/db.sh` | db 도구 실행 |
| `setup/dev-setup.ps1` | 이 PC 최초 설정 |
| `setup/db.properties.example` | 접속 정보 견본 |
| `setup/CLAUDE.local.md.example` | 내 AI 메모 견본 |

### 3.4 최초 설정 스크립트

```powershell
powershell -ExecutionPolicy Bypass -File setup\dev-setup.ps1
```

하는 일: git·JDK 21 확인 → `%USERPROFILE%\.asset-cms` 폴더 → db 도구 jar 받기(토큰을 물어보고 저장하지 않음) → `db.properties` 견본 복사(없을 때만) → git 이름·SQL 줄바꿈 확인 → 다음 할 일 안내. [확인 필요: 실제 Gitea 패키지 받기]

### 3.5 개인 설정 파일 — 저장소 밖, 사람마다

| 파일 | 위치 | 내용 | 저장소에 |
|---|---|---|---|
| `db.properties` | `%USERPROFILE%\.asset-cms\` | 개인 스키마·공용 작업 접속, 선점 확인 토큰 | **넣지 않음** |
| `CLAUDE.local.md` | 저장소 루트 | 내 스키마 이름, 맡은 일 등 AI 메모(비밀번호 금지) | 넣지 않음(`.gitignore`) |
| `AGENTS.md`·`CLAUDE.md` | 저장소 루트 | 모두 같은 규칙 | 넣음(admins 승인) |

`db.properties` 채우기(견본의 `<…>` 자리):

```properties
DB_DRIVER_DIR=C:/tibero/jdbc
DB_ME_JDBC_URL=jdbc:tibero:thin:@<개발 DB 주소>:<포트>:<DB 이름>
DB_ME_USER=ICAM_DEV01
DB_ME_PASSWORD=<바꾼 비밀번호>
DB_ME_SCHEMA_MAP=ICAM=ICAM_DEV01
DB_WORK_JDBC_URL=jdbc:tibero:thin:@<개발 DB 주소>:<포트>:<DB 이름>
DB_WORK_USER=<공용 작업 계정>
DB_WORK_PASSWORD=<…>
DB_WORK_SCHEMA_MAP=ICAM=ICAM_WORK
ASSET_CMS_URL=https://<asset-cms 주소>
ASSET_CMS_SYSTEM=icam
ASSET_CMS_TOKEN=<Gitea 개인 토큰>
```

### 3.6 첫 비밀번호 바꾸기, 개인 동의어

```sql
-- SQL 도구로 ICAM_DEV01 에 접속해서(본인 계정이라 직접 가능)
ALTER USER ICAM_DEV01 IDENTIFIED BY <새 비밀번호>;
```

```powershell
tools\db.cmd overlay sync      # 공용 ICAM_WORK 의 이름마다 개인 동의어
#  [OK] 동의어 새로 3,412개, 지움 0개
tools\db.cmd overlay status    # "덧씌운 오브젝트가 없습니다(모두 공용을 씁니다)" → 준비 끝
```

로컬 ICAM 웹은 접속 계정 `ICAM_DEV01`, 접속 직후 `ALTER SESSION SET CURRENT_SCHEMA = ICAM_DEV01` [ICAM 쪽 작업: 매퍼의 `ICAM.` 접두어 제거가 전제].

### 3.7 PC 준비 점검

| 확인 | 명령 | 기대 |
|---|---|---|
| 도구 | `tools\db.cmd --help` | 사용법 출력 |
| 접속 | `tools\db.cmd overlay status` | 오류 없음 |
| 선점 연결 | asset-cms → DB 형상 → 작업 선점에서 아무 것 선점 → `tools\db.cmd apply --dry-run` | 선점 확인 메시지(경고 "선점 확인을 건너뜁니다" 가 없어야) |
| 줄바꿈 | `git ls-files --eol -- *.sql` | `w/lf` |

---

## 4. 개발 → 배포

예시: 이슈 #123 "정산 수수료 반올림 오류" — `SP_SETTLE_SAVE` 수정.

### 4.1 전체 흐름

```mermaid
sequenceDiagram
  autonumber
  actor Dev as 개발자
  participant Me as 개인 스키마 ICAM_DEV01
  participant CMS as asset-cms / Gitea
  participant CI as CI 스키마 (db-pr)
  participant Base as 기준 ICAM + 공용 ICAM_WORK
  actor Apv as db-approvers / release
  participant Prod as 운영 DB
  Dev->>CMS: 선점 (표·트리거 필수, 코드 권장)
  Dev->>Me: tools\db.cmd apply / test
  Dev->>CMS: push → PR (→ dev)
  CMS->>CI: db-pr: 위험 구문·계약 검사 → 적용 → INVALID → 스모크 시험 → U 왕복 → 원상복구
  Apv->>CMS: 검토·승인 → 병합
  CMS->>Base: db-deploy-dev: 반영 전 대조 → 기준·공용 반영 → 선점 해제
  Apv->>CMS: dev → main PR → 병합 → 태그 v1.4.0
  CMS->>Prod: db-deploy-prod: 직전 태그와 대조 → 운영 반영 → 공지
```

### 4.2 단계별

| # | 누가 | 할 일 | 명령·화면 | 막히는 경우 |
|---|---|---|---|---|
| 1 | 개발자 | 브랜치 | `git switch dev; git pull; git switch -c feature/123-settle-round` | — |
| 2 | 개발자 | 작업 선점 | asset-cms → DB 형상 → 작업 선점 `ICAM / procedure / SP_SETTLE_SAVE` | 남이 선점 중(표·트리거) |
| 3 | 개발자 | 원문 수정 | `db/objects/ICAM/procedure/SP_SETTLE_SAVE.sql` (AGENTS.md 규칙) | — |
| 4 | 개발자 | 개인 스키마에 넣기 | `tools\db.cmd apply` | 새 COMMIT·WHERE 없는 DML·risk 아닌 DROP(오류), 계약 변경(경고), 컴파일 오류, INVALID 증가 |
| 5 | 개발자 | 시험 | 로컬 웹 + `tools\db.cmd test` (`db/tests/ICAM/SP_SETTLE_SAVE.sql`) | 스모크 시험 실패 |
| 6 | 개발자 | 올리기 | `git add db/…; git commit -m "#123 …"; git push -u origin feature/123-settle-round` | — |
| 7 | 개발자 | PR | asset-cms → 저장소 → PR → 새 PR (→ `dev`) | — |
| 8 | 자동 | PR 검증 | `db-pr`(CI 스키마), PR 화면 DB 변경 분석 | 검증 실패 → 고쳐서 다시 push |
| 9 | 검토자 | 승인 | `db-approvers`(+ risk·관리·설정 파일이면 `dba`) | 변경 요청 |
| 10 | 개발자 | 병합 | PR 화면 병합(스쿼시 권장) | 승인·필수 검사 부족 |
| 11 | 자동 | 개발 DB 반영 | `db-deploy-dev`: 기준 `ICAM` → 공용 `ICAM_WORK`, 선점 해제 | 기준 원문이 저장소와 다름(저장소 밖 변경) → 멈춤 |
| 12 | 개발자 | 정리 | 다음 `tools\db.cmd apply` 때 공용과 같아진 덧씌움 자동 해제 | — |
| 13 | release | 릴리스 | `dev → main` PR → 승인·병합 → 저장소 → 릴리스 → 태그 `v1.4.0` | 태그는 release 팀만 |
| 14 | 자동 | 운영 반영 | `db-deploy-prod`(운영 실행기): `v1.3.x → v1.4.0` DB 변경 | 운영 원문이 직전 태그와 다름 → 멈춤, 공지 |
| — | 자동 | 매일·매주 | `db-drift`(06:00), `db-overlay-report`(월 09:00) | 차이 → 흡수 PR·공지 |

표 변경(열 추가·삭제), 기준 데이터, 공용 재적재 등 다른 경우는 [업무절차](asset-cms_최종_아키텍처_및_업무절차.md) 시나리오 E~L.

### 4.3 첫 PR 로 흐름 확인 (도입 주간 권장)

개발자 한 명이 아래를 끝까지 해 보고 결과를 관리자에게 알린다.

1. 영향 없는 프로시저 하나에 주석 한 줄 → 2~12 단계.
2. 같은 프로시저에 `db/tests/ICAM/<이름>.sql` 스모크 시험 추가 → `tools\db.cmd test` → PR 에서 "스모크 시험 통과" 확인.
3. 일부러 `COMMIT;` 한 줄 넣어 `tools\db.cmd apply` → `[commit]` 오류가 나는지 → 되돌리기.

---

## 5. 아직 수동이거나 없는 것

| 항목 | 지금 | 앞으로 |
|---|---|---|
| Gitea 토큰 발급 | Gitea 화면에서 직접 | asset-cms 화면 [미구현] |
| 개인 비밀번호 전달 | 관리자가 대면·보안 메신저 | 한 번 쓰는 설정 코드 [미구현] |
| 뷰·동의어 기준선 | 손으로 | 추출 명령 [미구현] |
| 로컬 웹 `CURRENT_SCHEMA` | ICAM 쪽 작업 | — |
| 웹 소스 빌드·개발 서버 자동 배포 | 수동 | `build`·`deploy-dev` 워크플로 [미구현] |
| WORK·CI 처음 복제 (제약·인덱스·시퀀스·뷰) | 공용 다시 채우기로는 표 구조·데이터·코드만 | `@work-op clone WORK`·`clone CI` (Tibero export/import) [미구현] |
| 복제 검증 (행 수) | DBA 가 SQL 로 조회 | 원본과 비교에 행 수 [미구현] |
| hotfix 뒤 `dev` 반영 | 사람이 `main` → `dev` PR | 자동 PR [미구현] |
| 운영 매일 대조 | 기본 꺼짐 | icam-prod 위치 정해지면 `DB_PROD_DRIFT=true` |
| 실제 Tibero·실행기 시험 | — | T-A~H, 기준선 오탐 수 [확인 필요] |

---

## 6. 영역·담당·방식 — DB 구축부터 운영 동기화까지

누가, 어느 화면이나 장비에서, 어떤 방식으로 하는지를 한 표로 모았다. 화면 이름은 asset-cms 메뉴 그대로다.

### 6.1 영역

| 영역 | 위치 | 누가 들어가나 |
|---|---|---|
| **CMS 관리** | asset-cms → 관리 → 사용자 · 조직 · Gitea 사이트 관리 · Gitea 서버 · **DB 환경** · **DB 접속 정보** | 관리자 |
| **CMS 저장소** | asset-cms → 프로젝트 → 저장소 → 코드 · 브랜치 · PR · 파이프라인 · 설정(Actions 비밀값·변수, 태그 보호, 알림 메일) | 모두(권한별) |
| **CMS DB 형상** | asset-cms → DB 형상 → 작업 선점(열 추가·삭제 요청 포함) | 개발자 |
| **CMS 알림** | asset-cms → 알림(머리글 배지) + assetTalk | 모두 |
| **개발자 PC** | git, `tools/db`, SQL 도구(개인 스키마 계정으로 접속) | 개발자 |
| **서버** | asset-cms·Gitea 서버(docker compose, `ops/` 스크립트) | 관리자 |
| **실행기 icam-db** | 개발 DB 에 닿는 파이프라인 실행기 | 자동 (관리자가 설치) |
| **실행기 icam-prod** | 운영 DB 에 닿는 파이프라인 실행기 [확인 필요: 위치] | 자동 (관리자·운영 담당이 설치) |
| **개발 DB** | 개발 Tibero 1대: `ICAM` · `ICAM_WORK` · `ICAM_CI` · `ICAM_SNAP` · `ICAM_<아이디>` | 직접 변경은 개발자 본인 개인 스키마만 |
| **운영 DB** | 운영 Tibero | 사람은 직접 바꾸지 않음. `db-deploy-prod`·`db-prod-snapshot` 만 |

### 6.2 역할

| 역할 | Gitea 팀 | 하는 일 |
|---|---|---|
| 관리자 | `admins` | 서버·화면 설정, 요청 만들기, `db/admin`·`db/config` 병합 |
| DBA | `dba` | `db/admin`·`db/config`·`risk_` 변경 승인, 용량·권한·가림 규칙 판단, 조회 점검 |
| 승인자 | `db-approvers` | DB 변경 PR 검토·승인, 흡수 PR 판단 |
| 릴리스 담당 | `release` | `v*` 태그 = 운영 반영 결정 |
| 개발자 | (저장소 쓰기) | 원문 수정·시험, PR, 개인 스키마 관리 |
| 자동 | — | 워크플로(`db-pr`·`db-deploy-dev`·`db-admin`·`db-drift`·`db-overlay-report`·`db-work-compare`·`db-prod-snapshot`·`db-deploy-prod`) |

방식: **화면** = 화면에서 바로 끝남 · **요청→자동** = 화면 요청 → PR → 승인·병합 → 파이프라인 실행 · **자동** = 일정·이벤트로 실행 · **수동** = 사람이 명령 실행.

### 6.3 처음 구축 (한 번)

| # | 할 일 | 영역 (화면·위치) | 시작 | 승인 | 실행 (어디서 → 어디에) | 방식 |
|---|---|---|---|---|---|---|
| 1 | 용량·오브젝트 수·INVALID·외부 의존 점검 | 개발 DB (SQL 도구, 조회만) | DBA | — | DBA → `ICAM` 조회 | 수동 (변경 없음) |
| 2 | asset-cms·Gitea 가동, 보호 규칙 | 서버 (`docker compose`, `ops/*.sh`) | 관리자 | — | 서버 | 수동 |
| 3 | Gitea 연동·웹훅 | CMS 관리 → Gitea 서버 | 관리자 | — | asset-cms | 화면 |
| 4 | 실행기 등록 | 서버(icam-db) · 운영 쪽 서버(icam-prod) | 관리자 (+운영 담당) | — | 각 서버 | 수동 |
| 5 | db 도구 패키지 올리기 | 관리자 PC → Gitea 패키지 | 관리자 | — | — | 수동 |
| 6 | DB 접속 정보 (DEV·ADMIN·READONLY·PROD), 비밀값 반영 | CMS 관리 → DB 접속 정보 | 관리자 (계정 값은 DBA 가 줌) | — | asset-cms → Actions 비밀값 | 화면 |
| 7 | 저장소 변수 (`DB_*_SCHEMA_MAP` 등) | CMS 저장소 → 설정 → Actions 비밀값·변수 | 관리자 | — | — | 화면 |
| 8 | 운용 데이터를 먼저 받을지 결정 → 가림 규칙 확정 | CMS 저장소 → PR (`db/config/masking.txt`) | 관리자 | DBA | — | PR |
| 9 | 기준선 (원문 약 2,932개 → 파일) | 관리자 PC 또는 icam-db: `tools/db.sh drift --target DB_DEV --absorb` → CMS 저장소 → PR | 관리자 | DBA·승인자 | 관리자 PC → `ICAM` 읽기 | 수동 + PR |
| 10 | `ICAM_WORK`·`ICAM_CI`·`ICAM_SNAP` 계정 | CMS 관리 → DB 환경 → **스키마 만들기 요청** | 관리자 | DBA 승인 → 관리자 병합 | `db-admin` @icam-db → 개발 DB `CREATE USER` | 요청→자동 |
| 11 | (8에서 받기로 했으면) 운용 데이터 → 기준 | CMS 관리 → DB 환경 → **운용 데이터 재적재 요청** | 관리자 | DBA | `db-prod-snapshot`: icam-prod 가 운영에서 가려 반출 → icam-db 가 `ICAM_SNAP` → `ICAM` | 요청→자동, 알림 |
| 12 | WORK·CI 처음 복제 (제약·인덱스·시퀀스·뷰 포함) | (예정) CMS 관리 → DB 환경 → 처음 복제 요청 | 관리자 | DBA | `db-admin` @icam-db → `ICAM_WORK`(데이터 포함)·`ICAM_CI`(구조만) | **[미구현]** — 지금 "공용 다시 채우기"는 PK·인덱스·시퀀스·뷰를 만들지 않는다 |
| 13 | WORK·CI 연결 시험, 비밀값 반영 | CMS 관리 → DB 접속 정보 | 관리자 | — | asset-cms | 화면 |
| 14 | 검증: 구조·코드 차이 | CMS 관리 → DB 환경 → **원본과 비교** | 관리자 | — | `db-work-compare` @icam-db | 버튼 → 자동 |
| 15 | 검증: INVALID·행 수 | 개발 DB (SQL 도구, 조회만) | DBA | — | — | 수동 (행 수 비교 기능 [미구현]) |
| 16 | 사용자·팀 | CMS 관리 → 사용자 · 조직 | 관리자 | — | asset-cms → Gitea | 화면 |
| 17 | 개인 스키마 `ICAM_<아이디>` | CMS 관리 → DB 환경 → **개인 스키마 요청** | 관리자 | DBA 승인 → 관리자 병합 | `db-admin` @icam-db → 계정·권한 | 요청→자동 |
| 18 | 첫 비밀번호 전달 | 대면·보안 메신저 | 관리자 | — | — | 수동 |
| 19 | (선택) 조회 전용 계정 | CMS 관리 → DB 환경 → 스키마 만들기 요청 (`RO`) | 관리자 | DBA | `db-admin` @icam-db | 요청→자동 |
| 20 | PC 설정, 비밀번호 변경, 개인 동의어 | 개발자 PC: `dev-setup.ps1`, `db.properties`, `ALTER USER`, `tools/db overlay sync` | 개발자 | — | 개발자 PC → 내 개인 스키마 | 수동 |

순서가 중요한 곳: **9 기준선 → 11 운용 데이터 → 12 복제 → 17 개인 스키마**. 기준선이 늦으면 그 사이 변경을 놓치고, 복제 뒤에 운용 데이터를 받으면 공용을 한 번 더 채워야 하고, 복제 전에 개인 스키마를 만들면 동의어가 가리킬 것이 없다.

### 6.4 평소 운영 (개발 쪽)

| 할 일 | 영역 | 시작 | 승인 | 실행 (어디서 → 어디에) | 방식 · 언제 | 결과·알림 |
|---|---|---|---|---|---|---|
| 선점 | CMS DB 형상 → 작업 선점 | 개발자 | — | asset-cms | 화면 | 표·트리거·동의어는 필수 |
| 열 추가·삭제 | CMS DB 형상 → 작업 선점 → 열 추가·삭제 요청 | 개발자 | 승인자 (삭제는 DBA) | asset-cms → V/U 파일 PR | 요청 → PR | 삭제는 `risk_` 이름 |
| 코드 수정·시험 | 개발자 PC: 파일 수정 → `tools/db apply` → `tools/db test` | 개발자 | — | PC → 내 개인 스키마 | 수동 | 남에게 안 보임 |
| 표 변경·트리거 시험 | 개발자 PC: `tools/db apply` | 개발자 | — | PC → `ICAM_WORK` | 수동 | 모두에게 보임 (선점 필수) |
| 데이터 시험 | 개발자 PC: SQL 도구 | 개발자 | — | PC → 동의어 → `ICAM_WORK` | 수동 | 되돌리기 권장, 커밋하면 시험 키로 지움 |
| PR 검사 | CMS 저장소 → PR | 개발자 (PR 올림) | — | `db-pr` @icam-db → `ICAM_CI` | 자동 · PR 마다 | PR 에 결과 |
| 검토·승인 | CMS 저장소 → PR | — | 승인자 (+`db/admin`·`db/config`·`risk_` 는 DBA) | — | 수동 판단 | — |
| 개발 반영 | CMS 저장소 → PR 병합 | 개발자 | (승인 뒤) | `db-deploy-dev` @icam-db → `ICAM` → `ICAM_WORK` | 자동 · 병합마다 | 선점 해제 |
| 개인 사본 정리 | 개발자 PC: `tools/db apply` | 개발자 | — | PC → 개인 스키마 | 자동 (공용과 같아진 것) | — |
| 매일 대조 | — | — | — | `db-drift` @icam-db → `ICAM`·`ICAM_WORK` | 자동 · 매일 06:00 | 차이 → 흡수 PR + 알림 |
| 흡수 PR 판단 | CMS 저장소 → PR | — | 원작성자·승인자 | — | 수동 판단 | 병합 또는 닫고 되돌리기 |
| 오래된 개인 사본 | CMS 알림 | — | — | `db-overlay-report` @icam-db | 자동 · 매주 월 09:00 | 알림만. 정리는 개발자 본인 |
| 공용 동기화·재적재·다시 채우기, CI 다시 채우기 | CMS 관리 → DB 환경 | 관리자 | DBA | `db-admin` @icam-db → `ICAM_WORK`·`ICAM_CI` | 요청→자동 | 요청·병합·완료 알림 |
| 원본과 비교 | CMS 관리 → DB 환경 → 원본과 비교 | 관리자 | — | `db-work-compare` @icam-db | 버튼 → 자동 | 파이프라인 결과 |
| 퇴사·권한 변경 | CMS 관리 → 사용자 / DB 환경 | 관리자 | DBA (스키마 지우기) | `db-admin` @icam-db | 화면 + 요청→자동 | — |

### 6.5 운영과의 동기화

| 방향 | 할 일 | 영역 | 시작 | 승인 | 실행 (어디서 → 어디에) | 방식 · 언제 |
|---|---|---|---|---|---|---|
| 개발 → 운영 | 릴리스 준비 (`dev` → `main`) | CMS 저장소 → PR | 관리자 | 승인자 | — | 수동 |
| 개발 → 운영 | **운영 반영** | CMS 저장소 → 릴리스 (태그 `v*`) | 릴리스 담당 | 태그 보호 (release 팀만) | `db-deploy-prod` @icam-prod → 운영 DB | 자동 · 태그마다. 운영 원문이 직전 태그와 다르면 반영 전에 멈춤. 성공·실패 알림 |
| 운영 → 개발 | **운용 데이터 재적재** (데이터만) | CMS 관리 → DB 환경 → 운용 데이터 재적재 요청 | 관리자 | DBA | `db-prod-snapshot`: icam-prod 반출(가림) → icam-db `ICAM_SNAP` → `ICAM` → `ICAM_WORK` | 요청→자동 · 필요할 때. 요청·완료 알림 |
| 운영 → 개발 | 가림 규칙 | CMS 저장소 → PR (`db/config/masking.txt`) | 관리자 | DBA | — | PR |
| 운영 → 개발 | 구조·코드 | — | — | — | **하지 않는다** (구조·코드의 원본은 저장소) | — |
| 운영 ↔ 저장소 | 운영 매일 대조 | CMS 저장소 → 설정 → Actions 변수 `DB_PROD_DRIFT=true` | 관리자 | — | `db-drift`(prod) @icam-prod → 운영 DB 읽기 | 자동 · 매일 (기본 꺼짐), 보고만 |
| 운영 긴급 | hotfix | 개발자 PC: `main` 에서 `hotfix/…` → CMS 저장소 → PR (→ `main`) | 개발자 | 승인자 | 태그 → `db-deploy-prod` | 수동 + 자동 |
| 운영 긴급 | hotfix 를 `dev` 에도 | CMS 저장소 → PR (`main` → `dev`) | 개발자 | 승인자 | `db-deploy-dev` | 수동 (자동 PR [미구현]) |
| 운영에서 누가 직접 고침 | 발견 → 맞으면 hotfix 로 저장소에 옮김, 틀리면 직전 태그 재배포 | CMS 알림 → 위 hotfix | 승인자·DBA 판단 | — | — | 수동 판단 |

### 6.6 영역별로 누가 무엇을 하나

| 영역 | 관리자 | DBA | 승인자 | 릴리스 담당 | 개발자 | 자동 |
|---|---|---|---|---|---|---|
| 서버 | 설치·가동·실행기 | — | — | — | — | — |
| CMS 관리 → DB 접속 정보 | 등록·비밀값 반영 | 계정 값 제공 | — | — | — | — |
| CMS 관리 → DB 환경 | 모든 요청 (스키마·개인·RO·동기화·재적재·다시 채우기·운용 재적재·비교) | — | — | — | — | — |
| CMS 관리 → 사용자·조직 | 계정·팀 | — | — | — | — | — |
| CMS DB 형상 | — | — | — | — | 선점, 열 요청 | 병합 시 선점 해제 |
| CMS 저장소 → PR | `db/admin`·`db/config` 병합 | `db/admin`·`db/config`·`risk_` 승인 | DB 변경 승인, 흡수 PR | — | PR 올림·병합 | `db-pr`, 흡수 PR 생성 |
| CMS 저장소 → 릴리스 | — | — | — | `v*` 태그 | — | `db-deploy-prod` |
| CMS 저장소 → 설정 | 변수·비밀값·보호 규칙 | — | — | — | — | — |
| CMS 알림 | 받음 | 받음 | 받음 | 받음 | 받음 | 보냄 (+assetTalk) |
| 개발자 PC | 기준선 1회 | — | — | — | 수정·`db apply`·`db test`·SQL 시험 | — |
| 개발 DB | — | 조회 점검 | — | — | 개인 스키마, 공용 데이터 시험 | 모든 구조·코드 변경 |
| 운영 DB | — | — | — | — | — | 반영·반출만 |
