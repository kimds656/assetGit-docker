# assetGit 서버 배포 자료 (Gitea 포함)

서버 `/data/assetgit` 에 이 폴더를 그대로 복사해 씁니다. **Gitea 도 이 compose 안에 들어 있습니다.** 별도의 `gitea-docker` 구성은 쓰지 않습니다.

> GitHub 에서 저장소째 받아(`/data/assetGit-docker`) 서버에서 이미지를 빌드해 세우는 붙여 넣기용 절차는 [SETUP.md](SETUP.md). 그 방식이면 아래 `/data/assetgit` 은 `/data/assetGit-docker/deploy/assetgit` 이다.

## 0. 서버 운영 요약 (개발 서버·운용 서버, FTP 반영)

assetGit 은 **개발 서버**와 **운용 서버**에 같은 자료를 FTP 로 올려 따로 세운다. 서버 설정은 `.env` 하나이고, 셸이 서버별·최초/이후로 나뉜다:

| | 개발 서버 | 운용 서버 |
|---|---|---|
| **최초 설치** (한 번) | `bash dev_install.sh` | `bash mng_install.sh <버전>` |
| **이후 반영** (FTP 로 올린 뒤 매번) | `bash dev_update.sh` | `bash mng_update.sh <버전>` |
| `.env` 견본 | `.env_dev.sample` | `.env_mng.sample` |

- 최초 설치: 빌드 → secrets·certs·data → Gitea·서비스 토큰 → 올림 → 첫 관리자 → platform 조직·db-tools 를 한 번에 하고 `.installed` 를 남긴다. 중간에 멈추면 고친 뒤 같은 명령을 다시 실행(된 단계는 건너뜀). 자세히는 [SETUP.md](SETUP.md) "최초 설치".
- 설치 셸을 이미 설치된 서버에서 실행하면 멈추고, 업데이트 셸을 설치 전 서버에서 실행하면 멈춘다.
- 네 셸 모두 매번 견본으로 `.env` 를 새로 만든다: 개발 `cp -f .env_dev.sample .env`, 운용 `cp -f .env_mng.sample .env` (+ `chmod 600`). 지금 버전 `ASSETGIT_VERSION` 만 이어 받고, 덮기 전 `.env` 는 `.env.bak` 으로 남긴다.
- 그러므로 서버 설정은 **PC 의 견본(`.env_dev.sample`·`.env_mng.sample`)을 고쳐 FTP 로 올린다**. 서버에서 `.env` 를 고쳐도 다음 업데이트 때 덮인다. 운용 견본의 `<...>` 는 운용 서버가 정해지면 PC 에서 채운다.
- 다른 서버용 셸을 실행하면(개발 서버에서 `mng_update.sh` 등) `.env` 의 `SERVER_ROLE` 을 보고 멈춘다.
- `<`·`>` 가 남았거나 주소에 `///` 가 있으면 멈추고 그 줄을 알려 준다.

| | 개발 서버 | 운용 서버 |
|---|---|---|
| 서버 구분(`.env`) | `SERVER_ROLE=dev` | `SERVER_ROLE=prod` |
| 버전 | 빼면 빌드 시각(`bash dev_update.sh`) | 꼭 정함(`bash mng_update.sh 1.0.0`), 이미 있는 버전은 다시 빌드 안 함 |
| 확인 | 묻지 않음 | 시작·중지·다시 시작·되돌리기·업데이트 전 `yes` 를 묻는다(`--yes` 로 생략) |
| 업데이트 직전 백업 | 매일 백업만 | 플랫폼 DB 를 `backups/pre-update-from-<이전 버전>-<시각>.dump` 로 한 번 더 |
| 반영 순서 | 먼저 올려 확인 | 개발 서버에서 확인한 같은 소스(같은 커밋)만 올린다 |

스크립트는 두 서버가 같고 `.env` 의 `SERVER_ROLE` 로 동작이 갈린다. 출력 앞에 `[개발 서버 …]`·`[운용 서버 …]` 가 붙는다. 비밀값은 `.env` 가 아니라 `secrets/` 에만 둔다.

### 0-1. FTP 업로드 대상

PC 저장소 폴더 → 서버 `/data/assetGit-docker/` 아래 **같은 경로**, **바이너리 모드**.

| 올림 | 경로 |
|---|---|
| backend | `backend/src/`, `backend/pom.xml`, `backend/Dockerfile`, `backend/.dockerignore`, `backend/docker/` |
| frontend | `frontend/src/`, `frontend/index.html`, `frontend/package.json`, `frontend/package-lock.json`, `frontend/tsconfig.json`, `frontend/vite.config.ts`, `frontend/Dockerfile`, `frontend/.dockerignore`, `frontend/docker/` |
| db-tools | `db-tools/src/`, `db-tools/pom.xml`, `db-tools/db.sh` |
| 배포 | `deploy/assetgit/` 아래 전부(`.env_dev.sample`·`.env_mng.sample`·`*.sh`·`docker-compose.yml`·`nginx/`·`ops/`·`runner/`·`template-repo/` 등) — **단 아래 서버 값은 빼고** |

| 올리지 않음 | 까닭 |
|---|---|
| `deploy/assetgit/.env`, `.env.bak`, `.installed`, `secrets/`, `certs/`, `data/`, `backups/`, `ops/users.txt` | 서버에만 있는 설정·비밀값·데이터. 덮어쓰면 바뀌거나 사라진다 |
| `node_modules/`, `target/`, `dist/`, `frontend/e2e/`, `docs/`, `.git/` | 빌드 결과·PC 시험용·문서 — 서버 빌드에 필요 없음 |

바뀐 파일만 올릴 때는 PC 에서 목록을 뽑는다. 서버마다 마지막으로 올린 커밋에 표(태그)를 붙여 둔다:

```powershell
# 처음 한 번: 지금 서버에 올라가 있는 커밋에 표 붙이기 (개발 서버 = deployed-dev, 운용 서버 = deployed-prod)
git tag -f deployed-dev <서버에 올린 커밋>

# 올릴 목록 (A 새 파일, M 바뀜 → 올림 / D 지워짐 → 서버에서도 지움)
git diff --name-status deployed-dev HEAD -- backend frontend db-tools deploy/assetgit

# 올리고 서버 반영까지 끝나면 표 옮기기
git tag -f deployed-dev HEAD
```

운용 서버는 `deployed-prod` 로 같은 방법으로 한다. `git diff --name-status deployed-prod deployed-dev -- backend frontend db-tools deploy/assetgit` = 개발 서버에서 확인한 것 중 운용 서버에 아직 안 간 것.

### 0-2. 서버 명령 — 개발 서버

서버 root 로 `cd /data/assetGit-docker/deploy/assetgit` 뒤:

| 할 일 | 명령 |
|---|---|
| 최초 설치 (한 번) | `bash dev_install.sh` |
| 업데이트 (FTP 로 올린 뒤) | `bash dev_update.sh` |
| 시작 | `./up.sh` (실행기까지 `./up.sh runner`, 한 서비스 `./up.sh backend`) |
| 중지 | `./down.sh` (한 서비스 `./down.sh backend`) |
| 다시 시작 | `./ctl.sh restart backend` |
| 상태 · 로그 | `./ctl.sh ps` · `./ctl.sh logs backend` (Ctrl+C 로 끝) |
| 버전 보기 · 되돌리기 | `./ctl.sh versions` · `./ctl.sh rollback <이전 버전>` |
| 하나만 빌드 | `bash dev_update.sh --only backend` (`frontend`·`dbtools`) |
| db-tools 만 다시 올리기 | `./ctl.sh dbtools` |
| 오래된 이미지 정리 | `./ctl.sh prune` (최근 3개 남김) |

### 0-3. 서버 명령 — 운용 서버

같은 폴더에서. 모든 변경 명령이 `yes` 를 묻는다(자동 실행 때만 `--yes`).

| 할 일 | 명령 |
|---|---|
| 최초 설치 (한 번) | `bash mng_install.sh 1.0.0` |
| 업데이트 (개발 서버에서 확인한 소스를 FTP 로 올린 뒤) | `bash mng_update.sh 1.0.1` ← 버전 필수, 올리기 직전 플랫폼 DB 백업 |
| 시작 | `./up.sh` |
| 중지 | `./down.sh` |
| 다시 시작 | `./ctl.sh restart backend` |
| 상태 · 로그 | `./ctl.sh ps` · `./ctl.sh logs backend` |
| 버전 보기 · 되돌리기 | `./ctl.sh versions` · `./ctl.sh rollback <이전 버전>` |
| db-tools 만 다시 올리기 | `./ctl.sh dbtools` |

- 업데이트 순서(`dev_update.sh`·`mng_update.sh` → 공통 `update.sh`): 셸·`.env` 줄바꿈(CRLF→LF)·실행 권한 정리 → 서버에서 컴파일·이미지 빌드 → (운용) 플랫폼 DB 백업 → 기존 컨테이너 내림(`down.sh`) → 올림(실행기가 떠 있었으면 함께) → db-tools 올림. 빌드가 실패하면 내리지 않으므로 돌고 있는 버전은 그대로다. 내림~올림 사이(보통 1~2분)는 화면에 접속할 수 없다.
- 중지(`down.sh`)는 컨테이너만 지운다. `data/`·`secrets/`·`backups/`·이미지는 남아서 `./up.sh` 로 그대로 이어진다.
- 컨테이너 이름은 `docker-compose.yml` 의 `container_name` 으로 고정했다(뒤에 `-1` 이 붙지 않음). 셸은 서비스 이름(`docker compose logs backend` 등)으로 다루고, `docker` 명령으로 직접 볼 때는 아래 컨테이너 이름을 쓴다(예: `docker logs -f assetgit-backend`). 이름이 고정이라 같은 서버에 같은 이름의 컨테이너가 있으면 올리기가 멈춘다.

| 서비스 | 컨테이너 이름 | 내용 |
|---|---|---|
| `proxy` | `assetgit-proxy` | 화면 HTTPS(`HTTPS_PORT`)·HTTP(`HTTP_PORT`) |
| `web` | `assetgit-web` | 화면(frontend) |
| `backend` | `assetgit-backend` | assetGit API |
| `assetgit-db` · `assetgit-db-backup` | `assetgit-db` · `assetgit-db-backup` | 플랫폼 DB(PostgreSQL)·매일 백업 |
| `gitea` | `gitea` | Gitea(`GITEA_HTTP_PORT`·`GITEA_SSH_PORT`) |
| `gitea-db` · `gitea-backup` | `assetgit-gitea-db` · `assetgit-gitea-backup` | Gitea DB·매일 백업 |
| `runner-build` · `runner-db` | `assetgit-runner-build` · `assetgit-runner-db` | 실행기(`./up.sh runner` 때만) |
- 되돌리기는 화면·API 버전만 되돌린다. 새 버전에서 플랫폼 DB 표가 바뀌었으면(Flyway) 운용 서버는 업데이트 직전 백업으로 DB 도 되돌려야 한다 **[확인 필요: 복원 절차는 표가 바뀌는 첫 업데이트 때 정리]**.

| 파일·폴더 | 내용 |
|---|---|
| `docker-compose.yml` | assetGit(proxy·web·backend·assetgit-db) + Gitea(gitea·gitea-db) + 매일 백업 2종 + 실행기 2종(profile `runner`) |
| `.env_dev.sample`, `.env_mng.sample` | 개발·운용 서버 설정 견본 → 서버에서 `.env` 로 복사 (비밀값 없음) |
| `dev_install.sh`, `mng_install.sh`, `install.sh`, `init.sh`, `admin_add.sh` | 최초 설치(0장, SETUP.md). `init.sh` = secrets·certs·data, `admin_add.sh` = 관리자 만들기 |
| `password_reset.sh` | 로컬 계정 비밀번호 초기화(관리자도 로그인 못 할 때). 아이디 또는 이메일 → 새 비밀번호 두 번. 터미널에서 `bash password_reset.sh` |
| `dev_update.sh`, `mng_update.sh`, `update.sh`, `build.sh`, `up.sh`, `down.sh`, `ctl.sh`, `role.sh` | 서버 업데이트·빌드·시작·중지·운영 (0장) |
| `nginx/proxy.conf` | assetGit 화면 HTTPS |
| `ops/` | Gitea API 스크립트: 관리자 토큰, 조직·팀, 사용자, 저장소, 브랜치 보호, Sudo 시험(T1~T4), 토큰 폐기 |
| `runner/config.yaml` | DB 워크플로 실행기 설정(라벨 `db-dev`, JDBC 드라이버 `/opt/jdbc` 읽기 전용, 동시 1건) |
| `template-repo/` | 템플릿 저장소에 올릴 파일: `CODEOWNERS`, 시험 워크플로 `hello.yml`, `db/` |

서버 주소·토큰·비밀번호는 이 자료에 없습니다. 모두 서버의 `secrets/` 파일에만 둡니다.

## 1. 처음 한 번

```bash
scp -r deploy/assetgit/. root@<server>:/data/assetgit/      # 개발 PC에서
```

서버에서:

```bash
cd /data/assetgit
cp .env_dev.sample .env && vi .env     # 운용 서버는 .env_mng.sample
install -d -m 700 secrets
install -d certs data backups
umask 077
openssl rand -base64 24 | tr -d '\n' > secrets/assetgit_db_password
openssl rand -base64 24 | tr -d '\n' > secrets/gitea_db_password
openssl rand -hex 32     | tr -d '\n' > secrets/webhook_secret
openssl rand -base64 32  | tr -d '\n' > secrets/master_key     # 잃으면 화면에서 저장한 비밀값을 모두 다시 넣어야 함. 따로 보관
: > secrets/gitea_service_token; : > secrets/runner_token; : > secrets/runner_db_token
mkdir -p data/gitea && chown 1000:1000 data/gitea backups
# 사내 인증서: certs/server.crt, certs/server.key, AD CA → certs/truststore.p12
```

## 2. Gitea 먼저 올리고 서비스 계정 만들기

```bash
docker compose up -d gitea-db gitea
docker compose ps gitea                       # healthy 확인
# 서비스 계정(사이트 관리자, Sudo 용) + 토큰 → secrets/gitea_service_token (화면에 내지 않음)
docker exec -u 1000 gitea gitea admin user create --admin --username assetgit \
  --email assetgit@<사내도메인> --random-password --must-change-password=false >/dev/null
docker exec -u 1000 gitea gitea admin user generate-access-token --username assetgit \
  --token-name assetgit-$(date +%Y%m%d) --scopes all --raw > secrets/gitea_service_token
chmod 600 secrets/gitea_service_token
```

## 3. 조직·팀·사용자·저장소·브랜치 보호 (`ops/`)

```bash
chmod +x ops/*.sh
ops/00-admin-token.sh assetgit               # 작업용 토큰 → secrets/admin_token
# 대상 시스템(조직)마다 ORG 를 준다. 아래는 예: 대상 시스템 ICAM, 저장소 icam-web
export ORG=icam ORG_NAME="ICAM"
ops/01-org-teams.sh                           # 조직 $ORG, 팀 developers·db-approvers·admins·dba·release
cp ops/users.txt.example ops/users.txt && vi ops/users.txt
ops/02-users.sh                               # 임시 비밀번호는 한 번만 표시 → 본인에게 직접 전달
ops/03-repos.sh create icam-web "ICAM 웹"      # 대상 저장소(빈 저장소) + 견본 저장소 $ORG-template
# 기존 이력 push: git remote add gitea http://<gitea-host>:3000/$ORG/icam-web.git
#                 git push gitea <통합 브랜치>:dev && git push gitea --all && git push gitea --tags
ops/03-repos.sh after-push icam-web           # 기본 브랜치 = dev
ops/04-branch-protection.sh icam-web "$ORG-template"   # dev·main 보호
ops/90-portal-api-test.sh <시험 사용자>        # Sudo 시험 T1~T4
ops/99-revoke-admin-token.sh assetgit        # 작업용 토큰 폐기
```

assetGit 화면이 생긴 뒤에는 사용자·저장소·보호 규칙을 화면에서 관리합니다. 화면도 같은 Gitea API를 씁니다.

## 4. assetGit 올리기

```bash
docker compose pull web backend
docker compose up -d
docker compose logs -f backend                # "Started AssetGitApplication" 확인
```

화면 `https://<assetgit-host>`:

1. AD 계정으로 첫 로그인 → "가입 대기". 첫 관리자만 플랫폼 DB에서 직접 승인합니다(최초 1회 준비, 기록 남김).
2. **관리 → Gitea 서버**: API 주소 `http://gitea:3000`, 복제 주소 `http://<gitea-host>:3000`, 웹훅 비밀값(`secrets/webhook_secret`) → 연결 시험 → 저장.
3. **관리 → DB 접속 정보**: 시스템·용도별 JDBC 주소·계정·비밀번호 → 연결 시험 → 저장 → 필요하면 "Actions 비밀값 반영".
4. Gitea 시스템 웹훅: 주소 `http://backend:8080/api/hooks/gitea` (같은 compose 네트워크라 내부 주소), 비밀값은 2번과 같게.

## 5. 실행기 (선택, profile `runner`)

```bash
# 등록 토큰: Gitea 사이트 관리 → Actions → Runners → 새 실행기 (전역: 모든 대상 시스템이 함께 씀)
vi secrets/runner_token        # 빌드용
vi secrets/runner_db_token     # DB 워크플로용(라벨 db-dev). 대상 DB 종류별 JDBC jar 는 서버의 /opt/jdbc 에
docker compose --profile runner up -d runner-build runner-db
```

실행기는 `docker.sock`으로 서버 Docker 전체를 다룰 수 있습니다. 운영에서는 별도 VM에 같은 서비스 정의로 두기를 권고합니다(구성방안 8장 1번).

## 6. 백업과 되돌리기

| 대상 | 방법 |
|---|---|
| 플랫폼 DB | `assetgit-db-backup`이 매일 `backups/assetgit-YYYYMMDD.dump`(14일 보관) |
| Gitea | `gitea-backup`이 매일 `backups/gitea-dump-YYYYMMDD.zip`(저장소·DB·설정, 14일 보관) |
| 다른 서버·NAS 복사 | 서버 cron으로 `backups/`를 복사 |
| 마스터 키 | `secrets/master_key`를 백업과 **다른 곳**에 따로 보관 |
| assetGit 버전 되돌리기 | `./ctl.sh rollback <이전 버전>` (= `.env`의 `ASSETGIT_VERSION`을 이전 값으로 → `docker compose up -d web backend`). 빌드·올리기·내리기는 [SETUP.md](SETUP.md) "운영" |

## 7. 시험으로 확인할 것

| # | 항목 | 확인 방법 |
|---|---|---|
| T1~T4 | Sudo 행세, Sudo 토큰 발급, Sudo 커밋 작성자, 로그인 금지 사용자 Sudo | `ops/90-portal-api-test.sh` |
| T5 | `db/`를 바꾼 PR이 `db-approvers` 승인 없이 막히는지 | `<조직>-template`에서 시험 PR |
| T6 | 보호 파일(`.gitea/workflows/**` 등) 변경 PR 병합 권한 | 시험 PR |
| T7 | `dev` 직접 push 거부 | 시험 사용자로 push |
| T8 | 견본으로 만든 저장소에 브랜치 보호가 복사되고 CODEOWNERS 의 `$REPO_OWNER` 가 조직 이름으로 바뀌는지 | `POST /repos/<조직>/<조직>-template/generate` |
| — | `ACT_RUNNER_TAG`가 Gitea 28.x와 맞는지 | 실행기 등록 로그 |

## 8. 기존 Gitea 서버(`/data/gitea-docker`)가 있을 때

기존 compose는 쓰지 않고 이 구성으로 옮깁니다.

1. 기존 서버에서 `gitea dump`로 백업합니다. 백업 파일 크기가 0이 아닌지 확인합니다.
2. 기존 compose를 내립니다(`docker compose down`). 폴더는 지우지 않고 둡니다.
3. 기존 Gitea 데이터 폴더를 `data/gitea`로, 기존 PostgreSQL 데이터 폴더를 `data/gitea-db`로 복사합니다. DB 이름·계정·비밀번호는 기존 값에 맞춰 `secrets/gitea_db_password`와 compose 값을 맞춥니다.
4. `docker compose up -d gitea-db gitea`로 올린 뒤 로그인, 저장소, Actions가 그대로인지 확인합니다.
5. 문제가 있으면 새 구성을 내리고 기존 compose를 다시 올립니다.

기존 서버의 실제 compose 파일은 이 저장소에 없습니다. 3번의 경로와 값은 서버에서 확인해야 합니다 **[확인 필요]**.
