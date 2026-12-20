# ICAM DB 형상관리 구성도 — Git·Gitea에서 개발 DB로

- 작성일: 2026-12-17
- 관련 문서: [ICAM_DB_형상관리방안.md](ICAM_DB_형상관리방안.md)(결정 사항·계정·확인 필요)
- 이 그림은 **작업용 스키마 풀(4세트) 권고안** 기준이다.
  - "10명 상시 개인 스키마"로 정하면 그림의 `작업용 풀`이 `개인 스키마 ×10`으로 바뀐다. 나머지 흐름은 같다.
  - 어느 쪽으로 할지는 **결정 대기**다.
- 그림은 Mermaid로 그렸다. Gitea와 GitHub 화면에서는 그림으로 보인다.

> **한 줄 요약**
> - DB 변경도 소스처럼 다룬다: Git에 올리고, Gitea가 개발 DB에 배포한다.
> - 개발자는 각자 브랜치와 로컬 H2에서 일한다. DB를 바꿀 때만 작업용 스키마를 빌린다.
> - 공용 개발 DB는 사람이 직접 바꾸지 않는다. **PR 승인 → dev 병합 → Gitea 러너**로만 바뀐다.
> - 그래서 A가 무엇을 고쳐도 B는 영향 없이 일하고, A의 변경은 원할 때 받아 온다.

---

## 1. 전체 구성

```mermaid
flowchart LR
  subgraph PCA["A 개발자 PC"]
    A1["기능 브랜치 feature/A"]
    A2["Docker: 백엔드·프런트"]
    A3["H2: 일상 쓰기 시험"]
  end
  subgraph PCB["B 개발자 PC"]
    B1["기능 브랜치 feature/B"]
    B2["Docker: 백엔드·프런트"]
    B3["H2: 일상 쓰기 시험"]
  end
  subgraph GITEA["Gitea (사내 저장소)"]
    R["저장소 icam<br/>feature/* → dev → main"]
    P["보호 규칙<br/>PR 승인·승인자·db/ CODEOWNERS"]
    RUN["Actions 러너 (사내 VM)<br/>① PR 검증 ② dev 병합→적용 ③ 매일 비교"]
  end
  subgraph DEV["개발 Tibero (공용 서버)"]
    SH["공용 ICAM·KSD·ICOM<br/>사람은 직접 변경 안 함"]
    SBX["작업용 풀 SBX1~SBX4<br/>1세트 = 스키마 4개, 쓰기 시험 허용"]
    CI["CI 스키마"]
    H["변경 이력 테이블"]
  end
  PROD["운영 Tibero<br/>DBA가 같은 스크립트로 반영"]

  A1 -- "push · PR" --> R
  R -- "pull (원할 때)" --> B1
  A1 -. "DB 바꿀 때만: 빌려서 시험" .-> SBX
  R --> P --> RUN
  RUN -- "① PR 검증" --> CI
  RUN == "② dev 병합 → 적용" ==> SH
  RUN --> H
  SH -. "③ 매일 재추출·비교" .-> RUN
  R -- "main 릴리스 태그" --> PROD
  PROD -. "운영→개발 동기화(예정)" .-> SH
  A2 -. "tibero-ro 조회" .-> SH
```

- 굵은 선(②)이 **공용 개발 DB를 바꾸는 유일한 길**이다.
- 점선은 확인 흐름이다: 매일 비교, 운영→개발 동기화, 읽기 전용 조회.

| 구역 | 하는 일 | 바뀌는 때 |
|---|---|---|
| 개발자 PC | 소스 수정, Docker로 실행, H2로 쓰기 시험, `tibero-ro`로 실데이터 조회 | 본인이 원할 때 |
| Gitea 저장소 | 소스 + DB 변경 파일 보관, PR·승인 | PR 병합 때 |
| Gitea 러너(사내 VM) | PR 검증, 개발 DB 적용, 매일 비교. 개발 DB에 닿는 곳은 이 VM뿐 | 이벤트·일정 |
| 공용 개발 DB | 모두의 기준. 웹 개발자는 읽기만 | dev 병합 때만 |
| 작업용 풀 | DB를 바꾸는 사람의 격리된 시험장 | 빌린 사람이 `db apply` 할 때 |
| 운영 DB | 실제 운영 | 릴리스 때 DBA 실행 |

---

## 2. Git·Gitea 흐름: 브랜치 셋, PR 하나

```mermaid
gitGraph
  commit id: "기준"
  branch dev
  checkout dev
  commit id: "dev 기준"
  branch featureA
  checkout featureA
  commit id: "A: V·R 파일"
  commit id: "A: 작업용 스키마 시험"
  checkout dev
  branch featureB
  checkout featureB
  commit id: "B: 작업"
  checkout dev
  merge featureA id: "A 병합 → 개발 DB 적용"
  checkout featureB
  merge dev id: "B가 dev 받아 rebase"
  commit id: "B: 수정"
  checkout dev
  merge featureB id: "B 병합 → 적용"
  checkout main
  merge dev tag: "릴리스 → 운영(DBA)"
```

| 브랜치 | 누가 바꾸나 | 바뀌면 일어나는 일 |
|---|---|---|
| `feature/*` | 개발자 본인 | 어떤 DB에도 자동 적용되지 않는다. 작업용 스키마는 본인이 `db apply`로 갱신한다 |
| `dev` | PR 병합만(직접 push 금지) | 러너가 공용 개발 DB(ICAM·KSD·ICOM)에 적용하고 이력을 남긴다 |
| `main` | 릴리스 담당이 dev에서 올림 | 릴리스 태그가 곧 운영에 낼 변경 스크립트 묶음이다. 운영 실행은 DBA가 한다 |

### Gitea에 설정할 것

| 설정 | 값 |
|---|---|
| 브랜치 보호 `dev`·`main` | 직접 push 금지, 승인 필요 수, 승인 가능자 목록, CI 통과 필수 |
| CODEOWNERS | `db/` 경로는 DB 담당자 승인 필수 |
| Actions 러너 | 사내 VM에 act_runner |
| Secrets | 배포 계정·CI 계정 비밀번호. 저장소 파일에는 넣지 않는다 |

---

## 3. A가 프로시저 하나를 고칠 때(처음부터 운영까지)

```mermaid
sequenceDiagram
  actor A as A 개발자
  participant S as 작업용 스키마(SBX)
  participant G as Gitea(저장소·러너)
  participant C as CI 스키마
  participant D as 공용 개발 DB
  actor B as B 개발자
  actor DBA as DBA
  A->>A: git switch -c feature/A-sr-xxx dev
  A->>S: db sandbox take (공용 기준으로 새로 만듦)
  A->>A: db/objects/.../SR_XXX.sql 수정
  A->>S: db apply → 실제 프로시저로 쓰기 시험
  A->>G: PR
  G->>C: 적용 → 되돌리기 → 재적용, INVALID 0, 규칙·호출 대조
  G-->>A: 검증 결과·영향 분석 댓글
  Note over G: CODEOWNERS 승인 → dev 병합
  G->>D: 적용 + 이력 기록
  B->>G: git pull --rebase (원할 때)
  B->>B: db apply (내 시험 환경에 반영)
  A->>S: db sandbox return
  G-->>DBA: main 릴리스 태그의 같은 스크립트
  DBA->>DBA: 운영 반영
```

1. **브랜치를 딴다.** `git switch -c feature/A-sr-xxx dev`
2. **작업용 스키마를 빌린다.** `db sandbox take`를 실행하면 비어 있는 SBX 세트를 공용 기준으로 새로 만든다. 구조, 프로시저 원문, 코드 등 기본정보가 들어간다.
3. **파일을 고친다.**
   - 프로시저는 `db/objects/ICAM/procedure/SR_XXX.sql` 원문을 고친다.
   - 테이블 변경은 `db/changes/V<시각>__설명.sql`과 되돌리기 `U<시각>__설명.sql`을 쓴다.
4. **내 스키마에 넣고 시험한다.** `db apply` 뒤 웹을 SBX에 붙여 실제 프로시저로 쓰기 시험을 한다. 다른 사람의 스키마와 공용 DB는 그대로다.
5. **PR을 연다.** 러너가 CI 스키마에서 다음을 확인한 뒤, 영향 분석을 PR에 단다.
   - 적용 → 되돌리기 → 다시 적용
   - INVALID 0건
   - 도메인 규칙(`docs/DB_도메인규칙.md`)
   - 프로시저 호출 대조(`tools/proc_call_check.py --strict`)
6. **승인되면 병합된다.** CODEOWNERS 승인자가 승인해야 병합된다. 병합되면 러너가 공용 개발 DB에 적용하고 이력을 남긴다.
7. **B는 원할 때 받는다.** `git pull --rebase` 뒤 `db apply`를 하면 B의 시험 환경에도 들어간다.
8. **반납하고, 릴리스 때 운영으로 간다.** `db sandbox return`으로 반납한다. 운영에는 릴리스 태그에 묶인 같은 스크립트를 DBA가 실행한다.

---

## 4. 저장소에 들어가는 것

```
db/
  baseline/     공용 개발 DB 기준선(자동 추출)
  objects/      프로시저·함수·패키지·트리거·뷰
    ICAM/procedure/SR_XXX.sql   1개 = 1파일, 바뀌면 재적용
  changes/      테이블·데이터 변경
    V20261217153000__add_remark_to_A.sql
    U20261217153000__add_remark_to_A.sql
  seed/         코드 등 기본정보 표 목록
  tools/        추출·적용·비교 도구(Java)
.gitea/workflows/
  db-pr.yml     ① PR 검증
  db-deploy.yml ② dev 병합 → 개발 DB 적용
  db-drift.yml  ③ 매일 비교
CODEOWNERS      db/ → DB 담당자
```

- 프로시저·함수는 **오브젝트 1개 = 파일 1개**로 두고, 바뀌면 다시 적용한다. 같은 프로시저를 두 사람이 고치면 Git 충돌로 드러난다.
- 테이블과 데이터 변경만 순서가 있는 V 스크립트로 쓴다. 번호는 작성 시각이라 동시에 만들어도 겹치지 않는다.
- DB 원문(`baseline/`, `objects/`)을 저장소에 처음 올리는 시점은 **사용자가 정한다**.
  - 그 전에는 변경분만 올린다.
  - 작업용 스키마는 공용 개발 DB에서 바로 복제한다.

---

## 5. A와 B가 부딪히는 경우 — 모두 병합 전에 드러난다

| 상황 | 어디서 드러나나 | 처리 |
|---|---|---|
| 같은 프로시저를 둘 다 고침 | Git 충돌(같은 파일) | 나중 PR이 rebase하며 합친다 |
| 같은 테이블을 둘 다 바꿈 | CI 경고(같은 테이블을 대상으로 하는 V 두 개) | 순서를 정하고 나중 것을 고친다 |
| A가 먼저 병합, B는 옛 기준 | CI가 dev 최신 + B 변경으로 검증 | B가 rebase 후 `db apply` |

### 격리되지 않는 것

| 공유되는 것 | 대책 |
|---|---|
| DB 링크 너머 외부 DB(`@KFIADB` 등) | 외부에 쓰는 프로시저는 작업용 스키마에서도 실행 금지 목록으로 막는다 |
| DB 스케줄러 작업 | 작업용 스키마에 복제하지 않는다(배치 중복 방지) |
| Tibero 서버 자원 | 작업용 테이블스페이스와 용량 한도 |

---

## 6. 감시와 동기화

```mermaid
flowchart LR
  ERP["ERP 개발자<br/>공용 DB 직접 변경"] -. "저장소 밖 변경" .-> SH["공용 개발 DB"]
  SH -- "매일 재추출" --> CMP{"baseline/ 과 비교"}
  CMP -- "같음" --> OK["끝"]
  CMP -- "다름" --> ISSUE["알림 + Gitea 이슈"]
  ISSUE --> FIX["담당자: V·R 파일로 흡수 또는 되돌림"]
  PROD["운영 DB"] -. "운영→개발 동기화" .-> SH
  SH -- "동기화 직후 비교" --> RE["운영에 아직 안 나간 변경만 재적용<br/>(이력 테이블·저장소 기준)"]
```

- **매일 비교:** 공용 개발 DB는 ERP 개발자와 같이 쓴다. 러너가 매일 원문·구조를 다시 뽑아 `baseline/`과 비교하고, 다르면 알리고 이슈를 만든다.
  - 자동으로 되돌리지는 않는다. 사람이 판단한다.
- **운영 → 개발 동기화 때:** 동기화하면 개발 DB에 먼저 적용한 변경이 지워진다.
  - 그 변경은 이력 테이블과 저장소에 남아 있다.
  - 동기화 직후 다시 비교해 **운영에 아직 안 나간 변경만** 다시 적용한다.

---

## 7. 사용자 PC에 설치되는 것

PC에는 **DB 서버를 설치하지 않는다.**
- Tibero는 상용이라 PC용 무료 이미지가 없다.
- Oracle XE도 오픈소스가 아니므로 쓰지 않는다.
- DB를 실제로 돌리는 곳은 개발 Tibero의 작업용 스키마이고, PC에는 접속하는 도구만 둔다.

### 7.1 모든 개발자
[ICAM_개발서버환경_구축가이드.md](ICAM_개발서버환경_구축가이드.md) 1.1절과 같다.

| 설치 | 필수 | 용도 |
|---|---|---|
| Docker 실행 환경(Docker Desktop 또는 Rancher Desktop) | 필수 | 백엔드·프런트·시험 실행 |
| Git for Windows | 필수 | `core.autocrlf false`, `core.longpaths true` |
| VS Code (+ Mermaid 미리보기 확장) | 필수 | 편집, 이 문서의 그림 보기 |
| JDK 21(Temurin)·Node.js 24 | 권장 | 편집기 Java 기능·디버깅. **`db` 도구도 JDK 21로 돈다** |
| Tibero JDBC 드라이버(`tibero6-jdbc.jar`) | 조회 확인 때 | 로컬 경로에만 둔다(`TIBERO_JDBC_JAR`). 저장소에 넣지 않는다 |

### 7.2 DB를 바꾸는 개발자(추가)
| 설치·설정 | 필수 | 용도 |
|---|---|---|
| Tibero JDBC 드라이버 | **필수** | `db` 도구가 작업용 스키마에 접속할 때 |
| `db` 도구 | 설치 없음 | 저장소 `db/tools/`에 들어 있다. `db.cmd`(Windows)·`db.sh`로 실행한다: `db sandbox take`, `db apply`, `db diff`, `db sandbox return` |
| 접속 정보 파일(저장소 밖) | 필수 | 예: `%USERPROFILE%\.icam\db.env`. 개발 DB 주소, 읽기 계정, 빌린 SBX 계정을 둔다. 도구가 읽어 환경변수로만 쓴다. 커밋·공유 금지 |
| 개발 DB 네트워크 접근 | 필수 | 사내망 또는 VPN에서 개발 DB 리스너 포트로 접속할 수 있어야 한다 |
| DBeaver Community(Apache-2.0) | 선택 | 작업용 스키마 탐색. Tibero는 일반 JDBC 연결로 붙인다(동작 **확인 필요**) |
| Tibero 클라이언트 `tbsql` | 선택 | DBA와 같은 방식으로 스크립트를 확인할 때. 사내 배포본이 있을 때만 쓴다 |

### 7.3 PC에서 하는 DB 작업 범위
| 대상 | 읽기 | 쓰기·DDL·프로시저 실행 |
|---|---|---|
| 내가 빌린 작업용 스키마(SBX) | ○ | ○ |
| 공용 ICAM·KSD·ICOM | ○(읽기 계정) | **×** — 러너만 한다 |
| 운영 DB | × | × |

---

## 8. DB에 필요한 것

개발 DB에 만들 것은 DBA가 한 번 만든다. 아래 표의 "누가"가 "DBA" 또는 "건별 요청"인 항목은 계정이 없어도 가능한 일이 아니다.

### 8.1 계정
| 계정 | 개수 | 권한 | 누가 쓰나 |
|---|---|---|---|
| 읽기 계정 `ICAM_RO` | 1 | `CREATE SESSION`, 공용 ICAM·KSD·ICOM 테이블·뷰 SELECT, 데이터 사전 읽기(원문 추출용 — Tibero의 해당 권한 이름 **확인 필요**) | 개발자 조회, 웹 `tibero-ro`, 기준선 추출 |
| 작업용 풀 `ICAM_SBXn`·`KSD_SBXn`·`ICOM_SBXn`·`ICAM_FA_SBXn` | 4세트 × 4 = 16 | `CREATE SESSION`, 자기 스키마 안 `CREATE TABLE·VIEW·SEQUENCE·PROCEDURE·TRIGGER·TYPE·SYNONYM`, 작업용 테이블스페이스 용량, 읽기 롤(기본정보 복사용). **`ANY` 권한은 주지 않는다** | 빌린 개발자(`db` 도구) |
| CI `ICAM_CI`·`KSD_CI`·`ICOM_CI`·`ICAM_FA_CI` | 4 | 작업용 풀과 같다 | Gitea 러너 |
| 배포 | — | 공용 ICAM·KSD·ICOM에 오브젝트를 만들고 바꾸는 권한 | Gitea 러너만 |

- **배포 계정은 두 가지 방법 중 고른다(결정 필요).**
  - (가) 러너가 소유자 계정(ICAM·KSD·ICOM)으로 직접 접속한다. 새 권한이 필요 없다. 비밀번호는 러너 Secrets에만 둔다.
  - (나) 별도 배포 계정에 다른 스키마를 바꿀 수 있는 `ANY` 권한을 준다. 권한이 넓어 권하지 않는다.
- **작업용 스키마 초기화에 DBA 권한이 필요 없게 한다.**
  - 사용자를 지우고 다시 만드는 방식(`DROP USER`·`CREATE USER`)은 쓰지 않는다.
  - `db` 도구가 그 스키마 계정으로 접속해 **자기 오브젝트를 모두 지운 뒤** 다시 만든다.
- **같은 세트 안의 권한은 직접 부여한다.**
  - 예: `ICAM_SBX1`의 프로시저가 `KSD_SBX1`의 표를 쓰는 경우다.
  - 프로시저 안에서는 롤로 받은 권한이 통하지 않는다(Oracle 호환 규칙, Tibero **확인 필요**).
  - 그래서 `db` 도구가 각 소유자 계정으로 `GRANT … TO ICAM_SBX1`을 직접 실행한다.

### 8.2 저장 공간·롤
| 항목 | 내용 |
|---|---|
| 작업용 테이블스페이스 | 공용 데이터와 분리한다. 세트당 용량 한도를 둔다. 크기 기준은 구조 + 기본정보 실측(**확인 필요**) |
| 읽기 롤 `ICAM_READ_ROLE` | 공용 ICAM·KSD·ICOM 테이블·뷰 SELECT를 묶는다. 읽기 계정·작업용·CI 계정에 준다 |

### 8.3 새로 만들 표(배포 관리용, 소유: 배포 관리 스키마 1개)
| 표 | 주요 열 | 용도 |
|---|---|---|
| `DB_CHANGE_HISTORY` | 버전, 종류(V/R/U), 파일 이름, 해시, 대상 스키마, 적용자, 적용 시각, 결과, 소요 시간 | 어느 변경이 어디까지 들어갔나. 운영에도 같은 표를 두고 DBA 실행 스크립트가 기록한다 |
| `DB_SANDBOX_LEASE` | 세트 이름, 빌린 사람(Gitea 사용자명), 브랜치, 빌린 시각, 반납 시각 | 작업용 풀 대여 관리. `db sandbox take`·`return`이 쓴다 |

- 열 이름·자료형은 [DB_도메인규칙.md](DB_도메인규칙.md)를 따른다.
- 이 표를 만드는 것도 공용 DB 작업이라 건별 요청이나 DBA가 한다.

### 8.4 개발 DB 확인 결과 (2026-12-17, 읽기 전용 조회)
| 확인 | 결과 | 설계에 주는 영향 |
|---|---|---|
| 오브젝트 수 | ICAM: 테이블 997, 프로시저 2,340, 함수 382, 동의어 532, 시퀀스 20, 트리거 25, 패키지 9, 타입 7, 뷰 4, 라이브러리 6 / KSD: 테이블 545, 프로시저 76, 동의어 90, 트리거 8 / ICOM: 테이블 188, 프로시저 60, 함수 45, 동의어 54 / **ICAM_FA**: 테이블 7, 동의어 22 | 작업용 1세트에 복제할 양 |
| **스키마 사이 참조** | ICAM → KSD 동의어 **524개**, KSD → ICAM 90개, ICOM → ICAM 49개. ICAM·ICOM → ICAM_FA 동의어 12개. 의존 관계 ICAM → KSD 662건, KSD → ICAM 370건(서로 참조) | ① 스키마 사이 참조는 대부분 `KSD.` 표기가 아니라 **전용 동의어**로 되어 있다. `db` 도구가 동의어를 복제할 때 대상을 `KSD` → `KSD_SBXn`으로 바꿔 만든다. ② 서로 참조하므로 컴파일은 여러 바퀴를 돌린다. ③ **ICAM_FA도 복제 대상**이다(작업용 1세트 = 스키마 4개) |
| PUBLIC 동의어 → ICAM 오브젝트 | 3개 | 수는 적지만, 빠진 오브젝트를 공용으로 조용히 잇는 경로다. 세트를 만든 뒤 "빠진 오브젝트 0건"을 검사한다 |
| **DB 링크** | ICAM 소유(전용): `DEVDB`·`KFIADB`·`KFSDB`. PUBLIC: `AADB`·`DEV`·`DR`·`ORALINK`·`PROD` | 전용 링크는 작업용 스키마에서 보이지 않는다. `@KFIADB`를 쓰는 오브젝트(추출한 원문 중 4개: F_CUTOFF_BOYU_SEND_COUNT, F_CUTOFF_READY_YN, SR_CRON_CUTOFF_RECV_EACH, SR_LOAD_GONGSI)는 작업용 스키마에서 링크가 없어 INVALID가 된다. 처리 방법은 **결정 필요**: (가) 작업용 스키마에 같은 이름 링크를 DBA가 만들어 준다(외부 접속정보 필요) / (나) INVALID로 두고 시험 대상에서 뺀다(권고: 외부에 쓰는 일도 막힌다) |
| **PUBLIC 링크 `PROD`** | 개발 DB에서 운영 DB로 가는 공개 링크가 있다. `SR_KFIAMDB_COPY_EXEC_1`이 `@prod`에서 읽어 개발 DB에 넣는다(운영 → 개발 복사 프로시저) | ① 지금의 "운영 → 개발 동기화" 수단으로 보인다(**확인 필요**). ② 작업용 스키마에서 이 프로시저를 돌리면 운영 데이터가 작업용 스키마로 들어온다. 실행 금지 목록에 넣는다. ③ PUBLIC이라 개발 DB의 누구나 운영을 읽을 수 있다. **보안 메모**로 올린다 |
| DB 스케줄러 작업 | `DBA_JOBS` 4건(모두 시스템: 로그 정리·통계 수집·큐 갱신), 스케줄러 작업 0건 | ICAM 업무 배치 작업은 DB 안에 없다. 복제에서 뺄 것이 없다 |
| 식별자 길이 | `ALL_OBJECTS.OBJECT_NAME` 길이 128 | `ICAM_SBX1` 같은 이름은 충분하다(실제 생성 한도는 PoC에서 확인) |
| 기본 스키마 | `SYS_CONTEXT('USERENV','CURRENT_SCHEMA')` 지원 | `ALTER SESSION SET CURRENT_SCHEMA` 자체는 아직 시험하지 않았다(PoC) |
| 공용 데이터 크기 | ICAM 약 234GB(표 103·인덱스 76·LOB 55), KSD 약 712GB(표 667·인덱스 45), ICOM 약 0.15GB | 업무 데이터를 통째로 복제하는 것은 불가능하다. **구조 + 기본정보**가 맞다 |
| 테이블스페이스 | ICAM·KSD·ICOM 각자 DATA/INDEX/LOB 테이블스페이스를 쓴다. `DATA_ICOM`은 남은 공간 10MB | 작업용은 **별도 테이블스페이스**로 둔다. 원문 DDL의 저장 절(`STORAGE`, `TABLESPACE`)은 `db` 도구가 빼고 만든다. 그러지 않으면 빈 표 1,700여 개가 원본 크기의 초기 공간을 잡을 수 있다 |

### 8.5 네트워크
| 경로 | 필요 |
|---|---|
| Gitea 러너 VM → 개발 DB 리스너 포트 | 필수(PR 검증·배포·매일 비교) |
| 개발자 PC → 개발 DB 리스너 포트 | DB를 바꾸는 개발자·조회 확인 때 |
| 러너 VM → 운영 DB | **열지 않는다.** 운영 반영은 DBA가 한다 |

---

## 9. 도입 순서

| 단계 | 할 일 | DB 쓰기 | 시점 |
|---|---|---|---|
| 1. 기준선·비교 도구 | 읽기 전용 추출, 드리프트 비교, `db/` 규칙 | 없음 | 지금 |
| 2. Gitea 연결 | 저장소 이전, 보호 규칙, CODEOWNERS, 매일 비교 작업 | 없음 | Gitea 준비 뒤 |
| 3. DBA 협조 | 배포 계정 결정, 계정 21개(읽기 1·작업용 16·CI 4), 작업용 테이블스페이스 | 계정 생성(DBA 또는 건별 요청) | — |
| 4. 도구·파이프라인 | 적용기, 매퍼 `ICAM.` 제거·`KSD.` 변수화, PR 검증·배포 | 작업용·CI 스키마만 | 91차 뒤 |
| 5. 운영 동기화 | 재추출·비교, 미반영분 재적용 | 공용(파이프라인) | 동기화 뒤 |

- 1~2단계만 해도 "DB가 지금 어떤 상태인지, 언제 누가 바꿨는지"를 알 수 있다. 형상관리의 핵심 효과는 대부분 여기서 나온다.
