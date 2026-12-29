# assetGit 서버 배포 자료 (Gitea 포함)

서버 `/data/assetgit` 에 이 폴더를 그대로 복사해 씁니다. **Gitea 도 이 compose 안에 들어 있습니다.** 별도의 `gitea-docker` 구성은 쓰지 않습니다.

> GitHub 에서 저장소째 받아(`/data/assetGit-docker`) 서버에서 이미지를 빌드해 세우는 붙여 넣기용 절차는 [SETUP.md](SETUP.md). 그 방식이면 아래 `/data/assetgit` 은 `/data/assetGit-docker/deploy/assetgit` 이다.

## 0. 서버 운영 요약 (개발 서버·운용 서버)

assetGit 은 **개발 서버**와 **운용 서버**에 같은 자료로 따로 세운다. 두 서버는 `setup.vars` 의 `SERVER_ROLE` 하나로 구분하고, 스크립트(`update.sh`·`build.sh`·`up.sh`·`down.sh`·`ctl.sh`)는 같다.

| | 개발 서버 | 운용 서버 |
|---|---|---|
| `setup.vars` | `SERVER_ROLE="dev"` (없으면 dev) | `SERVER_ROLE="prod"` |
| 서버 폴더 | `/data/assetGit-docker` | `/data/assetGit-docker` (서버마다 따로) |
| 버전 | 빼면 빌드 시각(`./update.sh`) | 꼭 정함(`./update.sh 1.0.0`), 이미 있는 버전은 다시 빌드 안 함 |
| 확인 | 묻지 않음 | 올리기·내리기·다시 시작·되돌리기·업데이트 전에 `yes` 를 묻는다(`--yes` 로 생략) |
| 업데이트 직전 백업 | 매일 백업만 | 플랫폼 DB 를 `backups/pre-update-from-<이전 버전>-<시각>.dump` 로 한 번 더 |
| 반영 순서 | 먼저 올려 확인 | 개발 서버에서 확인한 같은 소스(같은 커밋)만 올린다 |

모든 스크립트는 출력 앞에 `[개발 서버 …]`·`[운용 서버 …]` 를 붙여 어느 서버인지 보여 준다. 서버 주소·포트·로그인 방식은 서버마다 `setup.vars`·`.env` 에 두고, 비밀값은 `secrets/` 에만 둔다.

PC 에는 서버별 변수 파일을 따로 둔다(git 에 올라가지 않음): 개발 서버 `setup.vars`, 운용 서버 `setup.vars.prod`. 처음 설치할 때만 해당 서버에 `setup.vars` 라는 이름으로 올린다.

### 0-1. FTP 업로드 대상

PC 저장소 폴더 → 서버 `/data/assetGit-docker/` 아래 **같은 경로**, **바이너리 모드**.

| 올림 | 경로 |
|---|---|
| backend | `backend/src/`, `backend/pom.xml`, `backend/Dockerfile`, `backend/.dockerignore`, `backend/docker/` |
| frontend | `frontend/src/`, `frontend/index.html`, `frontend/package.json`, `frontend/package-lock.json`, `frontend/tsconfig.json`, `frontend/vite.config.ts`, `frontend/Dockerfile`, `frontend/.dockerignore`, `frontend/docker/` |
| db-tools | `db-tools/src/`, `db-tools/pom.xml`, `db-tools/db.sh` |
| 배포 | `deploy/assetgit/` 아래 전부 — **단 아래 서버 값은 빼고** |

| 올리지 않음 (서버에만 있는 값) | |
|---|---|
| `deploy/assetgit/.env`, `setup.vars`, `secrets/`, `certs/`, `data/`, `backups/`, `ops/users.txt` | 덮어쓰면 서버 설정·데이터가 바뀌거나 사라진다 (처음 설치 때 `setup.vars` 만 예외) |
| `node_modules/`, `target/`, `dist/`, `frontend/e2e/`, `docs/` | 빌드 결과·PC 시험용·문서 — 서버 빌드에 필요 없음 |

바뀐 파일만 올릴 때는 PC 에서 목록을 뽑는다. 서버마다 마지막으로 올린 커밋에 표(태그)를 붙여 둔다:

```powershell
# 처음 한 번: 지금 서버에 있는 커밋에 표 붙이기 (개발 서버 = deployed-dev, 운용 서버 = deployed-prod)
git tag -f deployed-dev <서버에 올린 커밋>

# 올릴 목록 (A 새 파일, M 바뀜, D 지워짐 → 서버에서도 지움)
git diff --name-status deployed-dev HEAD -- backend frontend db-tools deploy/assetgit

# 올리고 서버 반영까지 끝나면 표 옮기기
git tag -f deployed-dev HEAD
```

운용 서버는 `deployed-dev` 를 `deployed-prod` 로 바꿔 같은 방법으로 한다(`git diff --name-status deployed-prod deployed-dev` = 개발 서버에서 확인한 것 중 운용에 아직 안 간 것).

### 0-2. 서버 명령 (시작·중지·업데이트)

서버 root 로 `cd /data/assetGit-docker/deploy/assetgit` 뒤:

| 할 일 | 개발 서버 | 운용 서버 |
|---|---|---|
| 업데이트(FTP·git 반영 후) | `bash update.sh` | `bash update.sh 1.0.0` |
| git 으로 받아 업데이트 | `bash update.sh --pull` | `bash update.sh --pull 1.0.0` |
| 시작 | `./up.sh` | `./up.sh` (yes 확인) |
| 시작(실행기 포함) | `./up.sh runner` | `./up.sh runner` |
| 중지 | `./down.sh` | `./down.sh` (yes 확인) |
| 한 서비스만 시작·중지 | `./up.sh backend` · `./down.sh backend` | 같음 |
| 다시 시작 | `./ctl.sh restart backend` | 같음 (yes 확인) |
| 상태 | `./ctl.sh ps` | 같음 |
| 로그 | `./ctl.sh logs backend` (Ctrl+C 로 끝) | 같음 |
| 버전 보기 | `./ctl.sh versions` | 같음 |
| 되돌리기 | `./ctl.sh rollback <이전 버전>` | 같음 (yes 확인) |
| db-tools 만 다시 올리기 | `./ctl.sh dbtools` | 같음 |
| 오래된 이미지 정리 | `./ctl.sh prune` (최근 3개 남김) | 같음 |

- `update.sh` 순서: 셸 줄바꿈·실행 권한 정리 → `.env` 로그인 방식 확인 → 서버에서 컴파일·이미지 빌드 → (운용) 플랫폼 DB 백업 → 올림 → db-tools 올림. 빌드가 실패하면 돌고 있는 버전은 그대로다.
- 중지(`down.sh`)는 컨테이너만 지운다. `data/`·`secrets/`·`backups/`·이미지는 남아서 `./up.sh` 로 그대로 이어진다.
- 되돌리기는 화면·API 버전만 되돌린다. 새 버전에서 플랫폼 DB 표가 바뀌었으면(Flyway) 운용 서버는 업데이트 직전 백업(`backups/pre-update-from-*.dump`)으로 DB 도 되돌려야 한다 **[확인 필요: 복원 절차는 표가 바뀌는 첫 업데이트 때 정리]**.
- 처음 설치 절차는 [SETUP.md](SETUP.md).

| 파일·폴더 | 내용 |
|---|---|
| `docker-compose.yml` | assetGit(proxy·web·backend·cms-db) + Gitea(gitea·gitea-db) + 매일 백업 2종 + 실행기 2종(profile `runner`) |
| `.env.example` | 이미지 태그, Gitea 주소, AD 값 (비밀값 없음) |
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
cp .env.example .env && vi .env
install -d -m 700 secrets
install -d certs data backups
umask 077
openssl rand -base64 24 | tr -d '\n' > secrets/cms_db_password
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
| 플랫폼 DB | `cms-db-backup`이 매일 `backups/assetcms-YYYYMMDD.dump`(14일 보관) |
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
