# ICAM Gitea 적용 절차

사내 Gitea(`icamdev` 서버, Docker)에 DB 형상관리용 설정을 적용하는 절차입니다. 서버 관리자가 이 문서 순서대로 진행합니다.

- 관련 문서: [ICAM_DB_형상관리방안.md](ICAM_DB_형상관리방안.md), [ICAM_DB_형상관리_구성도.md](ICAM_DB_형상관리_구성도.md)
- 작성 기준일: 2026-12-19
- 서버 주소는 문서에 적지 않고 `<gitea-host>`로 표기합니다.
- **적용 자료:** [deploy/gitea-docker/](../deploy/gitea-docker/README.md) — 서버 `/data/gitea-docker`에 복사해 씁니다. A1·A7은 `docker-compose.override.yml`로, A3~A5는 웹 화면 대신 API 스크립트(`ops/`)로 합니다(포털이 같은 API를 씀). 실행 순서는 그 README를 따릅니다.

---

## 1. 현재 상태 (2026-12-19 확인)

| 항목 | 상태 | 근거 |
|---|---|---|
| Gitea | **28.4.0** (`gitea/gitea:28.4`), PostgreSQL 16, 매일 백업 컨테이너 | `docker exec gitea gitea --version` |
| 워크플로 수동 실행 API | **있음** (`/repos/{owner}/{repo}/actions/workflows/{workflow_id}/dispatches`) | `swagger.v1.json` |
| 실행 조회·로그·취소·재실행 API | 있음 (`runs`, `jobs`, `logs`, `cancel`, `rerun`) | 위와 같음 |
| Actions 설정 | **명시 설정 없음** (기본값으로 동작) | `app.ini`에 `[actions]` 없음, `GITEA__actions__*` 환경변수 없음 |
| 실행기(act_runner) | **없음** | `docker compose ps` |
| 접속 방식 | **http** | `GITEA__server__ROOT_URL` |
| 계정 정책 | 가입 차단, 로그인해야 열람, 아이디 변경 금지, 개인 저장소·조직 생성 금지, 이메일 숨김 기본 | compose `environment` |

### 이 문서에서 정한 규칙
- **사용자 ID는 Gitea 아이디로 정합니다.** 이메일이 아닙니다.
  - 이메일은 숨김(`DEFAULT_KEEP_EMAIL_PRIVATE=true`)이라 API와 워크플로에서 실제 주소가 보이지 않을 수 있습니다.
  - 아이디는 변경이 금지(`change_username`)되어 있어 바뀌지 않습니다.
  - 예: 아이디 `test01` → 스키마 ID `TEST01` → `ICAM_TEST01`, `KSD_TEST01`, `ICAM_FA_TEST01`
- **비밀값은 Gitea Secrets나 서버의 `secrets/` 파일에만 둡니다.** DB 비밀번호, 토큰, 서버 주소를 저장소·문서·메신저에 남기지 않습니다.
- **DB에 쓰는 일은 파이프라인만 합니다.** 개인 계정은 공용 개발 DB에 읽기만 합니다.

---

## 2. 전체 순서

| 단계 | 시점 | 내용 |
|---|---|---|
| **A0** | 지금 | 작업 전 백업 |
| **A1** | 지금 | Actions 명시적으로 켜기 |
| **A2** | 지금 | 비밀 파일 폴더 권한 정리 |
| **A3** | 지금 | 조직·팀·사용자 |
| **A4** | 지금 | 저장소 이전(GitHub → Gitea) |
| **A5** | 지금 | 브랜치 보호 |
| **A6** | 지금~계정 생긴 뒤 | Actions 비밀값·변수 |
| **A7** | 지금 | 실행기(act_runner) 추가 |
| **A8** | 지금 | 동작 확인(DB 접속 없는 시험 워크플로) |
| B0~B4 | 관리 화면 만들 때 | HTTPS, 봇 계정, OAuth2, 웹훅, 백업 외부 복사 |

A8까지 끝나면 DB 워크플로 3종(스키마 생성, 원문 추출 PR, 공용 반영)을 붙일 수 있습니다.

---

## 3. A단계: 지금 적용

### A0. 작업 전 백업

```bash
cd /data/gitea-docker
docker exec -u 1000 gitea-backup sh -c \
  'gitea dump -c /data/gitea/conf/app.ini -f /backups/gitea-dump-before-actions.zip'
ls -lh backups/ | tail -2
cp docker-compose.yml docker-compose.yml.bak-$(date +%Y%m%d)
```

**확인:** 백업 파일 크기가 0이 아닌지 봅니다.
**되돌리기:** 이후 단계에서 문제가 생기면 `docker-compose.yml.bak-*`로 되돌리고 `docker compose up -d`를 실행합니다.

### A1. Actions 명시적으로 켜기

먼저 서버에서 외부(github.com)로 접속이 되는지 확인합니다.

```bash
curl -sI https://github.com | head -1
```

compose의 `gitea` 서비스 `environment`에 다음을 추가합니다.

```yaml
      # Actions (기본값에 기대지 않고 명시)
      - GITEA__actions__ENABLED=true
      # 외부 접속이 안 되면 추가: 워크플로의 uses: 를 github.com 대신 이 Gitea에서 찾음
      - GITEA__actions__DEFAULT_ACTIONS_URL=self
```

| 외부 접속 결과 | `DEFAULT_ACTIONS_URL` | 워크플로 작성 방식 |
|---|---|---|
| 응답 있음(`HTTP/2 200` 등) | 넣지 않음 | `uses: actions/checkout@v4` 사용 가능 |
| 응답 없음 | `self` | `uses:` 없이 `git clone`으로 직접 받음. 필요한 액션은 Gitea에 미러 |

적용:

```bash
docker compose up -d gitea
docker exec gitea sh -c "env | grep -i '^GITEA__actions'"
```

**확인:** 웹 화면 → 저장소 → 설정에 **Actions** 항목이 보입니다.

### A2. 비밀 파일 폴더 권한

```bash
chmod 700 /data/gitea-docker/secrets
ls -ld /data/gitea-docker/secrets
docker compose restart
docker compose ps
```

- 파일 권한(644)은 그대로 둡니다. postgres(999)와 gitea(1000)가 서로 다른 계정으로 읽기 때문입니다. 대신 **폴더**를 막아서 서버의 다른 계정이 들어가지 못하게 합니다.

**확인:** 재시작 뒤 `gitea`와 `gitea-db`가 `Up`(db는 `healthy`) 상태입니다.
**되돌리기:** `chmod 755 /data/gitea-docker/secrets`

### A3. 조직·팀·사용자

가입이 막혀 있으므로 관리자가 계정을 만듭니다.

```bash
for u in test01 test02 test03; do
  docker exec -u 1000 gitea gitea admin user create \
    --username "$u" --email "$u@k-fs.co.kr" \
    --random-password --must-change-password
done
```

- 화면에 나오는 임시 비밀번호는 본인에게 직접 전달합니다. 파일, 메신저 기록, 이 문서에 남기지 않습니다.
- 첫 로그인 때 비밀번호를 바꾸도록 강제됩니다.

웹 화면에서 조직과 팀을 만듭니다.

| 항목 | 권한 | 구성원(예시) | 용도 |
|---|---|---|---|
| 조직 `icam` | – | – | 저장소 소유 |
| 팀 `developers` | 저장소 **쓰기** | test01, test02, test03 | 개발 |
| 팀 `db-approvers` | 저장소 **쓰기** | test01, test02 (**2명 이상**) | DB 변경 PR 승인. 본인 PR은 본인이 승인할 수 없음 |
| 팀 `admins` | 조직 관리자 | 관리자 | 스키마 생성 등 관리 작업 |

**확인:** 각 사용자로 로그인해 `icam` 조직이 보이는지 봅니다.

### A4. 저장소 이전 (GitHub → Gitea)

1. 웹 화면에서 `icam/icam-docker` 저장소를 **빈 상태**로 만듭니다. README나 .gitignore를 자동 생성하지 않습니다.
2. 개발 PC에서 이력 전체를 올립니다.

```bash
git remote add gitea http://<gitea-host>:3000/icam/icam-docker.git
git push gitea --all
git push gitea --tags
```

3. 브랜치를 정합니다.

| 브랜치 | 용도 | 비고 |
|---|---|---|
| `dev` | 통합(개발 DB 반영 기준) | **기본 브랜치**로 지정 |
| `main` | 운영 반영 기준 | 운영 DB 동기화 뒤 사용 |
| `feature/*` | 개인 작업 | PR로 `dev`에 병합 |

- 현재 통합 브랜치(`feat/pbl-extract-ui-designer`)를 `dev`의 시작점으로 삼을지는 따로 정합니다(확인 필요).

**확인:** Gitea 저장소의 커밋 수가 GitHub와 같습니다.

### A5. 브랜치 보호 (`dev`, `main` 각각)

웹 화면 → 저장소 설정 → 브랜치 → 보호 규칙 추가

| 설정 | dev | main |
|---|---|---|
| 직접 푸시 금지(PR로만 병합) | ✔ | ✔ |
| 필요한 승인 수 | 1 | 1 이상 |
| 승인을 지정 팀으로 제한 | – | `db-approvers` |
| 거절된 리뷰가 있으면 병합 차단 | ✔ | ✔ |
| 상태 검사(CI) 통과 필수 | ✔ (CI 워크플로가 생긴 뒤) | ✔ |
| **보호 파일 패턴** | `.gitea/workflows/**;db/tools/**;.gitea/CODEOWNERS` | 같음 |

- **보호 파일 패턴:** 여기에 걸린 파일은 지정된 사람만 바꿀 수 있습니다. 워크플로 안의 권한 검사(예: "본인 스키마만 초기화")를 아무나 고치지 못하게 막는 장치입니다.
- **DB 변경 승인:** 저장소에 `.gitea/CODEOWNERS`를 둡니다.
  ```
  db/.*   @icam/db-approvers
  ```
  Gitea 28.x 브랜치 보호에 "코드 소유자 승인 필수" 옵션이 있는지는 **확인 필요**입니다. 없으면 `dev`도 "승인을 지정 팀으로 제한 = `db-approvers`"로 대신합니다.

**확인:** test03으로 `dev`에 직접 푸시하면 거부됩니다.

### A6. Actions 비밀값·변수

웹 화면 → 조직(또는 저장소) 설정 → Actions → Secrets / Variables

| 이름 | 종류 | 용도 | 넣는 시점 |
|---|---|---|---|
| `DB_JDBC_URL` | Secret | 개발 Tibero 접속 주소(서버 주소가 들어가므로 비밀값) | 지금 |
| `TIBERO_JDBC_JAR` | Variable | 실행기 안 jar 경로(예: `/opt/tibero-jdbc/tibero6-jdbc.jar`) | 지금 |
| `CI_DB_USER` / `CI_DB_PW` | Secret | `ICAM_CI`·`KSD_CI`·`ICAM_FA_CI` 시험 | CI 계정 생성 뒤 |
| `DEPLOY_DB_USER` / `DEPLOY_DB_PW` | Secret | 공용 개발 DB 반영 | 배포 계정 방식 결정 뒤 |
| `DBA_DB_USER` / `DBA_DB_PW` | Secret | 개인 스키마 생성 | DBA와 협의 뒤(가장 나중) |

- 비밀값은 워크플로 로그에 `***`로 가려집니다. 그래도 워크플로에서 `echo`로 출력하지 않습니다.
- DBA 계정은 가능하면 Gitea에 두지 않고, 스키마 생성 전용 최소 권한 계정을 DBA에게 요청합니다.

### A7. 실행기(act_runner) 추가

1. **등록 토큰 발급:** 웹 화면 → 조직 설정 → Actions → Runners → 새 실행기 → 토큰 복사
2. **토큰 파일 저장**(화면 출력이나 기록 없이):
   ```bash
   install -m 600 /dev/null secrets/runner_token
   vi secrets/runner_token        # 토큰 붙여 넣기
   ```
3. **Tibero JDBC jar 배치:** 서버의 `/opt/tibero-jdbc/`에 둡니다. 상용 드라이버라 저장소에 넣지 않습니다.
4. **실행기 설정 파일** `runner/config.yaml`(핵심 값):
   ```yaml
   runner:
     capacity: 1                  # DB 작업은 한 번에 하나만
     timeout: 3h
   container:
     valid_volumes:
       - /opt/tibero-jdbc         # 작업 컨테이너가 붙일 수 있는 볼륨은 이것만
     options: "-v /opt/tibero-jdbc:/opt/tibero-jdbc:ro"
   ```
   전체 기본 설정 파일은 `docker run --rm gitea/act_runner:<태그> generate-config > runner/config.yaml`로 만든 뒤 위 값을 고칩니다.
5. **compose에 서비스 추가:**
   ```yaml
     runner:
       image: gitea/act_runner:<Gitea 28.x에 맞는 태그>
       container_name: gitea-runner
       restart: always
       logging: *default-logging
       depends_on:
         gitea:
           condition: service_started
       environment:
         - GITEA_INSTANCE_URL=http://gitea:3000
         - GITEA_RUNNER_REGISTRATION_TOKEN_FILE=/secrets/runner_token
         - GITEA_RUNNER_NAME=icamdev-runner
         - GITEA_RUNNER_LABELS=icam-db:docker://eclipse-temurin:21-jdk
         - CONFIG_FILE=/data/config.yaml
       volumes:
         - ./runner:/data
         - ./secrets:/secrets:ro
         - /var/run/docker.sock:/var/run/docker.sock
   ```
6. **기동:**
   ```bash
   mkdir -p runner && chown 1000:1000 runner
   docker compose up -d runner
   docker logs --tail 20 gitea-runner
   ```
7. **네트워크 확인:** 작업 컨테이너에서 개발 Tibero 포트로 접속되는지 봅니다(방화벽).
   ```bash
   docker run --rm eclipse-temurin:21-jdk bash -c 'timeout 5 bash -c "</dev/tcp/<tibero-host>/<port>" && echo OK || echo FAIL'
   ```

**확인:** 웹 화면 Runners 목록에 `icamdev-runner`가 **Idle**로 보입니다.

**주의:**
- `docker.sock`을 연결하면 실행기가 이 서버의 Docker 전체를 다룰 수 있습니다.
- 이 서버에 Gitea만 있다면 감수할 만합니다. 다른 중요한 서비스가 함께 있으면 실행기를 **별도 VM**에 두십시오.
- 실행기 이미지 태그는 Gitea 28.x와 호환되는 것을 골라야 합니다(확인 필요).

### A8. 동작 확인 (DB 접속 없음)

저장소에 `.gitea/workflows/hello.yml`을 PR로 추가합니다.

```yaml
name: hello
on: workflow_dispatch
jobs:
  hello:
    runs-on: icam-db
    steps:
      - run: |
          java -version
          echo "actor=${{ gitea.actor }}"
          ls -l /opt/tibero-jdbc/
```

1. **웹 화면 실행:** 저장소 → Actions → `hello` → 수동 실행 → 성공. 로그에 Java 21 버전, 실행자 아이디, jar 파일이 보입니다.
2. **API 실행**(관리 화면이 쓸 방식). 개인 토큰은 웹 화면 → 설정 → 애플리케이션에서 발급합니다.
   ```bash
   curl -X POST \
     -H "Authorization: token <개인 토큰>" \
     -H "Content-Type: application/json" \
     -d '{"ref":"dev"}' \
     http://<gitea-host>:3000/api/v1/repos/icam/icam-docker/actions/workflows/hello.yml/dispatches
   ```
3. **실행 조회:**
   ```bash
   curl -s -H "Authorization: token <개인 토큰>" \
     "http://<gitea-host>:3000/api/v1/repos/icam/icam-docker/actions/runs?limit=1"
   ```

- 시험이 끝나면 개인 토큰은 삭제합니다.

---

## 4. B단계: 관리 화면을 만들 때

| 순서 | 항목 | 내용 | 이유 |
|---|---|---|---|
| **B0** | HTTPS | 리버스 프록시(사내 인증서)를 앞에 두고 `GITEA__server__ROOT_URL`을 https로 | OAuth 로그인 토큰과 비밀번호가 평문으로 흐르지 않게. **B2 전에 필수** |
| **B1** | 봇 계정 `icam-bot` | `developers` 팀. 토큰 범위는 저장소 쓰기, 조직·사용자 읽기만 | 관리 화면 서버가 쓰는 계정. 관리자 권한 없음 |
| **B2** | OAuth2 앱 등록 | 설정 → 애플리케이션 → OAuth2. 되돌아갈 주소 = 관리 화면 주소 | 관리 화면 로그인 = Gitea 로그인 |
| **B3** | 웹훅 | 저장소 → 웹훅. 이벤트: PR, 푸시, 워크플로 실행. **비밀값 서명 사용** | 관리 화면 현황 갱신. 위조 알림 차단 |
| **B4** | 백업 외부 복사 | `backups/`를 다른 서버·NAS로 매일 복사 | 서버 장애 시 저장소와 백업을 함께 잃지 않게 |

---

## 5. 관리 화면 ↔ Gitea 역할 나누기 (참고)

| 작업 | 실행 방식 | 승인 | 권한 검사 위치 |
|---|---|---|---|
| 내 스키마 생성·초기화 | 관리 화면 → `dispatches` API | 없음 | 워크플로: 실행자 아이디 = 대상 ID |
| 새 사용자·남의 스키마 | 관리 화면 → `dispatches` API | – | 워크플로: 실행자가 `admins` 팀 |
| 원문(기준본) 추출 | `dispatches` → 비밀정보 검사 → PR 자동 생성 | PR 리뷰 | 브랜치 보호 |
| 공용 개발 DB 반영 | `dev` 병합 시 자동 | PR 리뷰 + `db-approvers` | 브랜치 보호 |
| 현황·로그 | `runs`·`jobs`·`logs` API + DB 이력 표(읽기 전용) | – | – |

- 승인 규칙은 관리 화면이 아니라 **Gitea**(브랜치 보호, CODEOWNERS)에 둡니다. 관리 화면에 버그가 있어도 승인을 건너뛸 수 없게 하기 위해서입니다.

---

## 6. 점검표

| # | 항목 | 완료 |
|---|---|---|
| A0 | 백업 파일 생성, compose 사본 보관 | ☐ |
| A1 | Actions 켜짐(저장소 설정에 Actions 보임), 외부 접속 여부에 따라 `DEFAULT_ACTIONS_URL` 결정 | ☐ |
| A2 | `secrets/` 폴더 700, 재시작 후 정상 | ☐ |
| A3 | 사용자 3명, 조직 `icam`, 팀 3개 | ☐ |
| A4 | 저장소 이전, 커밋 수 일치, 기본 브랜치 `dev` | ☐ |
| A5 | `dev`·`main` 보호, 보호 파일 패턴, CODEOWNERS | ☐ |
| A6 | `DB_JDBC_URL`, `TIBERO_JDBC_JAR` 등록 | ☐ |
| A7 | 실행기 Idle, Tibero 포트 접속 확인 | ☐ |
| A8 | `hello` 웹·API 실행 성공, 시험 토큰 삭제 | ☐ |

---

## 7. 확인이 필요한 항목

1. 서버에서 github.com 외부 접속 가능 여부 → A1의 `DEFAULT_ACTIONS_URL`
2. Gitea 28.x 브랜치 보호의 "코드 소유자 승인 필수" 옵션 유무 → A5
3. Gitea 28.x와 호환되는 `act_runner` 이미지 태그 → A7
4. 실행기 → 개발 Tibero 네트워크(방화벽) → A7
5. 현재 통합 브랜치를 `dev`의 시작점으로 삼을지 → A4
6. 실행기를 이 서버에 둘지, 별도 VM에 둘지 → A7 주의
7. 공용 반영용 배포 계정 방식(소유 계정 / ANY 권한) → A6, [구성도 8장](ICAM_DB_형상관리_구성도.md)
