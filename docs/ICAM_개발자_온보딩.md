# ICAM 개발자 온보딩 — 처음 설정, 작업 폴더, 받기(pull), 접속정보

작성 2026-12-20 · 대상: ICAM 개발자(신규 합류자 포함), 형상관리 포털 관리자

이 문서는 개발자 한 명이 **처음 합류해서 PC를 준비하고, 매일 받고 올리는 방법**을 정리합니다. 포털 쪽 기능 설계는 [포털 설계서 8.7·8.8](ICAM_형상관리포털_설계서.md)에 있습니다.

**포털 구축 전에는** 1장의 ①~④를 관리자가 대신하고, 설치기는 `-Manual` 모드로 실행합니다(5장).

---

## 0. 한눈에 보기

| 단계 | 누가 | 어디서 | 걸리는 시간 |
|---|---|---|---|
| ① 포털 로그인 → 가입 승인 | 개발자 → 관리자 | 포털 | 승인 대기 |
| ② ICAM 시스템 `developers` 팀 배정 | 관리자 | 포털 SCM-900 | 1분 |
| ③ 개인 스키마 만들기 요청 → 승인 → 생성 | 개발자 → DB 관리자 → 워크플로 | 포털 SCM-500·505 | 승인 뒤 약 10~20분(시범 1벌로 측정 예정) |
| ④ 설치기 내려받기 + 설정 코드 발급 | 개발자 | 포털 SCM-810 | 1분 |
| ⑤ 설치기 실행 | 개발자 | 내 PC | 10~30분(도구 설치 여부에 따라) |
| ⑥ 점검(`icam doctor`) → 첫 PR | 개발자 | 내 PC | — |

**배포 원칙: 내려받는 파일은 모두 같고, 개인 값은 파일에 들어 있지 않습니다.**
- 설치기 `icam-setup.ps1`은 모든 개발자에게 같은 파일입니다. 저장소의 `tools/setup/icam-setup.ps1`이 원본이고, 포털이 SHA-256과 함께 내려 줍니다.
- 개인 값(git 토큰, 개인 DB 계정 비밀번호)은 내려받는 파일에 넣지 않습니다. 설치기가 **한 번 쓰고 버리는 설정 코드**(10분 유효)로 포털에서 직접 받아, 내 PC의 정해진 곳에만 저장합니다.
- 그래서 설치기가 메일이나 메신저로 퍼져도 개인 값은 새지 않습니다.

---

## 1. 처음 설정

### 1.1 미리 설치할 것

[개발서버환경 구축가이드 1.1](ICAM_개발서버환경_구축가이드.md)과 같습니다. 설치기가 있는지 확인하고, 없으면 사내 배포본 위치를 알려 줍니다.

| 도구 | 필수 | 비고 |
|---|---|---|
| Git for Windows | 필수 | Git Credential Manager 포함 |
| Docker 실행 환경(Docker Desktop 또는 Rancher Desktop) | 필수 | 라이선스 결정은 구축가이드 1.2 |
| JDK 21(Temurin), Node.js 24 | 필수 | 편집기 기능, `db` 도구, Claude Code의 시험 실행 |
| VS Code + Claude Code | 필수 | 프로젝트 설정(`.claude/`, CLAUDE.md)은 저장소에 들어 있음 |
| Tibero JDBC 드라이버 | 필수(DB 작업) | 보유 라이선스라 포털의 **ICAM 개발자 전용 다운로드**로 받음. 사내 배포 범위는 라이선스 조건을 확인해야 함(아키텍처 A5) |

사내망이 막혀 있으면 포털 "설치 파일" 페이지나 사내 파일 공유의 오프라인 꾸러미를 씁니다.

**작업 환경은 Windows가 표준이고, WSL2는 Docker 밑단으로만 씁니다.**

Linux 컨테이너(백엔드·Gitea·CI)를 돌리려면 WSL2가 꼭 있어야 합니다. 하지만 Docker Desktop(또는 Rancher Desktop)이 자기 전용 WSL 공간을 만들어 관리하므로 개발자가 그 안에 들어가 작업할 일은 없습니다. Ubuntu 셸, Linux 쪽 JDK·Node·git 설치, 소스를 Linux 파일시스템으로 옮기는 일은 하지 않습니다.

WSL을 작업 환경으로 삼지 않는 이유는 다음과 같습니다.
- Tibero 조회 도구(32비트 PowerShell), PB 원본 반출, PC exe 실행이 Windows 전용입니다.
- 원본 `ICAM2021/`, 접속정보 `%USERPROFILE%\.icam\`, Claude Code 메모리가 모두 Windows 경로 기준입니다.

| 시점 | 할 일 | 누가 |
|---|---|---|
| 설치 전 | BIOS 가상화(VT-x/AMD-V) 켜기. 꺼져 있으면 WSL2가 동작하지 않음 | **전산팀 요청** |
| 처음 설치 | WSL 기능 켜기(`wsl --install` 또는 Docker 설치 프로그램 안내)와 재부팅. **관리자 권한** 필요 | **전산팀 요청**(관리자 권한이 없으면) |
| 설치 후 1회 | `%USERPROFILE%\.wslconfig`에 메모리 한도(권장 12GB, 최소 8GB). 없으면 Docker가 메모리를 과하게 차지 | 개발자(설치기가 만들 수 있음) |
| 가끔 | `wsl --update`(안내가 뜰 때), `wsl --shutdown`(Docker가 멈추거나 메모리가 줄지 않을 때) | 개발자 |

예외는 컨테이너 안에서 소스를 고치며 바로 반영하는 모드(구축가이드 1.7의 B-2)입니다. 이 모드에서는 저장소를 WSL 파일시스템에 두는 편이 빠릅니다. 표준 모드(B-1, Windows에서 JDK·Node 직접 실행)에는 해당하지 않습니다.

**VS Code Java 기준 버전을 21로 고정합니다.**

PC에 JDK가 여러 개(예: 17과 21) 있으면 VS Code Java 확장이 낮은 버전을 골라 `web/backend/target/classes`를 덮어 컴파일할 수 있습니다. 그러면 Maven 시험은 클래스가 소스보다 새것이라고 보고 다시 컴파일하지 않고, Java 21 기능을 쓰는 곳에서 `Unresolved compilation problems`로 실패합니다(2026-12-20 실제 사례: `PcExeRunner`의 `Thread.ofVirtual()`).

`.vscode/settings.json`(git 제외 파일이라 PC마다 넣음)에 다음을 넣고, `Java: Clean Java Language Server Workspace`로 다시 시작합니다.

```json
"java.configuration.runtimes": [
    { "name": "JavaSE-21", "path": "C:\\Program Files\\Eclipse Adoptium\\jdk-21.<버전>-hotspot", "default": true }
]
```

이미 이렇게 실패했다면 `.\mvnw.cmd clean test`로 `target`을 비우고 다시 돌립니다.

### 1.2 개인 스키마 만들기 (포털 SCM-500)

1. 포털 → ICAM → **내 스키마** → "만들기 요청"
2. DB 관리자(`db-approvers` 팀)가 SCM-505에서 승인합니다. 스키마 생성은 공용 DB 작업이라 사람의 승인이 필요합니다(CLAUDE.md "건별 요청").
3. 워크플로가 다음을 만듭니다. 화면에 진행 로그가 보입니다.
   - 계정 1개: `ICAM_<ID>`
   - 스키마 4개: `ICAM_<ID>`, `KSD_<ID>`, `ICAM_FA_<ID>`, `ICOM_<ID>`(ICOM은 P1 결정에 따름)
   - 스키마별 용량 한도(QUOTA): 4GB, 1GB, 0.2GB, 0.2GB
   - 기준선(표·인덱스·시퀀스·프로시저 원문·동의어. 동의어 대상은 내 스키마로 바뀜)
   - 기본정보(코드·메뉴·권한, ICAM_FA 표 7개)
   - 공용 스키마 읽기 권한
4. 상태가 "사용 중"이 되면 끝입니다.

`<ID>`는 Gitea 아이디입니다(포털 설계서 D3). 바꿀 수 없습니다.

### 1.3 설치기 내려받기와 설정 코드 (포털 SCM-810)

포털 → 내 설정 → **개발 환경 설정**에서 다음을 합니다.
- `icam-setup.ps1`을 내려받습니다. 화면에 SHA-256이 보입니다.
- **설정 코드**를 발급합니다. 10분 동안 한 번만 쓸 수 있습니다.

### 1.4 설치기 실행

```powershell
# 내려받은 폴더에서 (PowerShell 5.1 이상)
powershell -ExecutionPolicy Bypass -File .\icam-setup.ps1 -Code 7KQ2-9XHM
```

설치기가 하는 일은 다음과 같습니다.

| 순서 | 하는 일 | 결과 |
|---|---|---|
| 1 | 설치 도구 점검(1.1) | 없는 것을 목록으로 알림 |
| 2 | 설정 코드로 포털에서 내 값 받기 | Gitea 주소, 아이디, 이메일, **새 git 토큰**, 개인 DB 계정·비밀번호, 개발 DB 주소 |
| 3 | git 설정 | `user.name`, `user.email`, `core.autocrlf false`, `core.longpaths true`. 토큰은 **Git Credential Manager**에 저장(파일에 남기지 않음) |
| 4 | 작업 폴더 만들기·받기 | `C:\PROJECT\source\icam-web`에 `git clone`, `dev` 브랜치. 다른 위치는 `-Root`로 지정 |
| 5 | 접속정보 파일 만들기 | `%USERPROFILE%\.icam\db.env`. 권한은 **본인만 읽기**(ACL)로 설정 |
| 6 | Tibero JDBC 드라이버 | 포털에서 받아 `%USERPROFILE%\.icam\lib\`에 두고 `TIBERO_JDBC_JAR`를 지정 |
| 7 | VS Code Java 기준 버전 | `.vscode/settings.json`에 `java.configuration.runtimes`(JDK 21, default) 추가(1.1) |
| 8 | 점검 `icam doctor` | 3장 |

### 1.5 작업 폴더 구조

```
C:\PROJECT\source\icam-web\        ← 저장소(작업 폴더). 모든 도구·설정이 여기에 들어 있다
  web\backend, web\frontend            TOBE 소스
  db\                                  기준선·변경 스크립트·도구(db, load_personal)
  pb-drop\                             PB 수정본 받는 곳(병행기, git 제외)
  .claude\, CLAUDE.md                  Claude Code 프로젝트 규칙
%USERPROFILE%\.icam\                   ← 저장소 밖. 내 PC에만 있는 개인 값
  db.env                               개발 DB 접속정보(본인만 읽기)
  lib\tibero6-jdbc.jar                 드라이버(저장소에 넣지 않음)
  load-personal.log                    개인 스키마 적재 기록(값 없음)
```

---

## 2. 접속정보: "사람마다 고정"으로 관리하는 방법

| 값 | 누구에게 같은가 | 어디에 두나 | 바뀌는 때 |
|---|---|---|---|
| 개발 DB 주소(`TB_JDBC_URL`) | 모두 같음 | `db.env` | 서버 이전 때만. 설치기 `-Refresh`로 다시 받음 |
| 개인 DB 계정(`TB_UID` = `ICAM_<ID>`) | **사람마다 고정** | `db.env` | 바뀌지 않음 |
| 개인 DB 비밀번호(`TB_PWD`) | 사람마다 | `db.env`(본인만 읽기) | 포털 "비밀번호 재발급" 때만. 재발급하면 이전 값은 바로 무효 |
| git 토큰 | 사람마다 | Git Credential Manager | 180일마다 포털이 재발급을 안내 |

**계정 하나로 다 합니다.** 개인 계정 `ICAM_<ID>`는 두 가지 권한을 가집니다.
- 내 스키마 4개: 전권
- 공용 ICAM·KSD·ICAM_FA: 읽기만

그래서 개발자는 접속정보 **한 벌**만 가지면 됩니다. 공용 개발 DB 조회(`tibero-ro`)도 이 계정으로 합니다. 공용에 쓰는 일은 DB 권한이 막습니다.

`db.env` 형식은 다음과 같습니다.

```ini
# %USERPROFILE%\.icam\db.env — 설치기가 만듦. 커밋·공유·복사 금지
TB_JDBC_URL=jdbc:tibero:thin:@<개발DB주소>:<포트>:<DB>
TB_UID=ICAM_<ID>
TB_PWD=<설치기가 받은 값>
TIBERO_JDBC_JAR=C:\Users\<나>\.icam\lib\tibero6-jdbc.jar
ICAM_PERSONAL_ID=<ID>
```

- **쓰는 곳:** `db` 도구, `load_personal.py`, `docker-compose.tibero-ro.yml`이 이 파일을 읽어 **환경변수로만** 씁니다. 파일 내용을 출력하거나 다른 곳에 복사하지 않습니다.
- **Claude Code:** 이 파일을 열어 보지 않습니다. 도구가 환경변수로만 넘깁니다. 지금 쓰는 `~/.icam/dev-tibero.md` 방식과 같은 원칙입니다.
- **잃어버렸거나 샌 것 같을 때:** 포털에서 "비밀번호 재발급"을 누른 뒤 `icam-setup.ps1 -Refresh -Code <새 코드>`를 실행합니다.

---

## 3. 점검 (`icam doctor`)

| 항목 | 확인 |
|---|---|
| 도구 | git, docker, java 21, node 24 버전 |
| 편집기 Java 기준 | `.vscode/settings.json`의 기본 런타임이 JDK 21인지, `target/classes`에 Java 21보다 낮은 버전(바이트코드 65 미만) 클래스가 없는지 |
| 저장소 | 원격 주소가 Gitea인지, `git fetch`가 되는지(토큰) |
| 접속정보 파일 | 있는지, 권한이 본인만인지 |
| 개인 DB | `ICAM_<ID>`로 접속, 내 스키마 4개가 보이는지, 공용 읽기가 되는지, **공용 쓰기가 거절되는지** |
| 로컬 실행 | `docker compose up` 뒤 화면(28088)·API(28080) 응답 |
| 시험 | 백엔드 시험 일부(빠른 묶음) |

---

## 4. 매일 하는 일 (받기·작업·올리기)

```powershell
cd C:\PROJECT\source\icam-web
git switch dev
git pull                                   # 최신 받기
git switch -c feature/<ID>-<내용>           # 작업 브랜치(직접 dev에 push 금지)

# DB: 다른 사람이 병합한 테이블 변경을 내 스키마에 반영
db apply                                    # 아직 적용하지 않은 db/changes 를 순서대로(내 스키마만)

# ... 코드 수정 + (필요하면) db/changes/V<시각>__<설명>.sql 추가
# 로컬 시험: H2 → (필요하면) 개인 스키마
git add … ; git commit -m "…" ; git push -u origin feature/<ID>-<내용>
# 포털에서 PR 만들기 → 리뷰 → CI → 병합
```

| 상황 | 할 일 |
|---|---|
| 내 스키마가 엉망이 됨 | 포털 "내 스키마 초기화" 또는 `db rebuild`. 기준선 + 내 브랜치 변경 + 기본정보로 다시 만듦 |
| 화면 시험 데이터가 필요 | `python db/tools/load_personal.py plan/apply --screen w_xxx …`, Claude Code에 "내 스키마에 w_xxx 데이터 넣어 줘"라고 요청해도 됨 |
| 새 PC로 옮김 | 설정 코드를 새로 받아 설치기를 다시 실행. 비밀번호는 그대로 받음(재발급 안 함) |
| 퇴사·장기 미사용 | 관리자가 비활성 → 워크플로가 개인 스키마 삭제, git 토큰 폐기 |

---

## 5. 포털 구축 전 (지금)

포털 3차(DB 형상 확장)가 생기기 전까지는 다음처럼 합니다.

| 포털 기능 | 지금 대신하는 방법 |
|---|---|
| 가입·팀 배정 | 관리자가 Gitea(또는 지금의 GitHub)에서 직접 |
| 개인 스키마 생성 | DBA에게 요청. 시범 1벌부터 시작(P1) |
| 설정 코드 | 없음. 설치기 `-Manual`로 실행하면 값을 직접 입력받습니다. 비밀번호는 DBA에게 별도 경로(대면·사내 보안 메신저)로 받습니다 |
| `db` 도구·`icam doctor` | 저장소에 만들 예정입니다. 지금은 `load_personal.py`와 docker compose만 있습니다 |

---

## 6. 결정·확인 필요

| ID | 내용 |
|---|---|
| O1 | ~~표준 작업 폴더~~ → **`C:\PROJECT\source\icam-web`으로 결정(2026-12-20)**. 저장소 이름 `icam/icam-web`. 지금 쓰는 PC의 `icam-docker` 폴더는 Gitea 이전 때 새로 받으면서 바꿈 |
| O2 | 개발자도 개인 계정으로 공용 개발 DB를 조회할지(권고). 아니면 공용 읽기 계정(`ICAM_RO`)을 따로 나눠 줄지 |
| O3 | Tibero JDBC 드라이버를 포털로 사내 배포해도 되는지(라이선스, A5) |
| O4 | 설치기 코드 서명 여부(사내 코드 서명 인증서가 있으면 서명, 없으면 SHA-256 대조) |
| O5 | 오프라인 설치 꾸러미 보관 위치(사내 파일 공유 또는 포털) |
