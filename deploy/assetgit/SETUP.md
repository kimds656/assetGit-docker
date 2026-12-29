# assetGit 서버 설치 — GitHub 에서 받아 처음 세우기

> 대상 독자: assetGit 서버(Linux)를 처음 세우는 관리자.
> 서버 root 터미널에 블록을 위에서부터 차례로 붙여 넣는다. 각 블록은 오류가 나면 그 자리에서 멈추고(터미널은 닫히지 않음), 다시 실행해도 있는 값을 덮어쓰지 않는다.
> 비밀값은 화면에 내지 않고 `secrets/` 파일에만 둔다. 이 문서·저장소·채팅에 주소·비밀번호를 적지 않는다.

서버 폴더 구성:

```
/data/assetGit-docker/              ← git clone (backend·frontend·db-tools 소스 = 이미지 빌드용)
└─ deploy/assetgit/                 ← 여기서 docker compose 실행
   ├─ setup.vars, .env, secrets/, certs/  ← 서버에서 만듦 (git 에 올라가지 않음)
   └─ data/, backups/               ← 컨테이너 데이터 (git 에 올라가지 않음)
```

> **`/data/assetGit-docker` 에서 `git clean -fdx` 를 절대 쓰지 않는다.** git 이 무시하는 `data/`·`secrets/`(Gitea 저장소, 플랫폼 DB, 비밀값)가 모두 지워진다.
> compose 는 `deploy/assetgit` 안에서만 실행한다. 저장소 루트의 `docker-compose.yml` 은 PC 개발용이다.

---

## 0. 사전 점검

```bash
bash -e <<'S'
for c in docker git openssl curl; do command -v $c >/dev/null || { echo "!! $c 없음"; exit 1; }; done
docker compose version
for p in 80 443 3000 2222; do ss -ltn | grep -q ":$p " && echo "!! 포트 $p 사용 중" || echo "포트 $p 비어 있음"; done
df -h /data /var/lib/docker
S
```

`!!` 줄이 있으면 먼저 해결한다. 이미지 빌드에 수 GB, 데이터·백업에 그 이상이 필요하다.

포트가 사용 중이면 무엇이 쓰는지 본다: `ss -ltnp | grep -E ':(80|443|3000|2222) '`, `docker ps --format '{{.Names}}\t{{.Ports}}'`.

| 쓰는 것 | 할 일 |
|---|---|
| 같은 서버의 다른 시스템(예: 다른 nginx 가 80·443) | 멈추지 않는다. 1단계 `setup.vars` 의 포트를 비어 있는 번호로 바꾼다(예 `HTTPS_PORT=18443`, `HTTP_PORT=18080`). 화면 주소가 `https://<서버>:18443` 이 된다 |
| 예전에 따로 세운 Gitea(`gitea-docker` 등) | 저장소를 옮길지 정한다(README "기존 Gitea 이전"). 옮기지 않으면 그 폴더에서 `docker compose down` — 컨테이너 이름 `gitea` 가 겹쳐 멈춘 컨테이너도 남기면 안 된다. 데이터 폴더는 지우지 않고 둔다 |

## 1. GitHub 에서 받기 → 변수 파일

받기 (브랜치는 `main` 병합 전이면 `feat/dialect`, 병합 후에는 `main`):

```bash
bash -e <<'S'
GIT_BRANCH="feat/dialect"
SRC=/data/assetGit-docker
if [ -d "$SRC/.git" ]; then
  cd "$SRC" && git fetch origin && git switch "$GIT_BRANCH" && git pull --ff-only
else
  git clone -b "$GIT_BRANCH" https://github.com/kimds656/assetGit-docker.git "$SRC"
fi
cd "$SRC" && git log --oneline -1
S
```

GitHub 저장소가 비공개면 비밀번호 자리에 GitHub 개인 토큰(PAT)을 넣는다.

변수 파일 `deploy/assetgit/setup.vars` — `.env` 옆에 두고 git 에는 올리지 않는다(`.gitignore`). 이후 블록이 모두 이 파일을 읽는다. 비밀값은 넣지 않는다.

```bash
F=/data/assetGit-docker/deploy/assetgit/setup.vars
[ -f "$F" ] || cat > "$F" <<'VARS'
# ▼ 서버에 맞게 고칠 값 ─────────────────────────────
SERVER_ROLE="dev"                         # dev: 개발 서버 | prod: 운용 서버(버전 필수·yes 확인·업데이트 전 DB 백업)
SERVER_HOST="<서버 호스트 이름 또는 IP>"
AUTH_MODE="ad"                            # ad: 사내 AD 계정 | accounts: 사내 AD 없음(assetGit 자체 계정)
AD_DOMAIN="<corp.local>"                  # AD 3개는 AUTH_MODE="ad" 일 때만. accounts 면 "" 로
AD_URL="ldaps://<AD서버>:636"
AD_ROOT_DN="<DC=corp,DC=local>"
MAIL_DOMAIN="<사내 메일 도메인>"           # Gitea 서비스 계정 이메일용
HTTPS_PORT=443                            # 0단계에서 사용 중이면 비어 있는 번호로(예 18443)
HTTP_PORT=80                              #   (예 18080)
GITEA_HTTP_PORT=3000
GITEA_SSH_PORT=2222
# ▲ ──────────────────────────────────────────────────
SRC=/data/assetGit-docker
DEPLOY=$SRC/deploy/assetgit
IMAGE_PATH=platform
ASSETGIT_VERSION=0.1.0
DB_TOOLS_VERSION=0.1.0
VARS
chmod 600 "$F"
vi "$F"
```

## 2. 이미지·db-tools 빌드 (서버에서 컴파일)

```bash
cd /data/assetGit-docker/deploy/assetgit
chmod +x *.sh
./build.sh 0.1.0
```

- backend(Maven 컴파일·테스트)·frontend(npm 빌드) 이미지 `platform/assetgit-*:0.1.0` 과 `db-tools/target/db-tools.jar` 를 만든다. 처음은 의존성을 받느라 몇 분 걸린다.
- 끝나면 `setup.vars` 의 `ASSETGIT_VERSION` 을 그 버전으로 바꾼다(3단계 `.env` 가 이 값을 쓴다).
- 버전을 빼면(`./build.sh`) 빌드 시각 `yyyyMMdd-HHmm` 이 버전이 된다. 업데이트 때는 이렇게 매번 새 버전으로 빌드해 이전 이미지를 되돌리기용으로 남긴다(맨 끝 "운영").

## 3. `.env`·`secrets/`·`certs/`·`data/`·`backups/`

미리 올려 둘 파일:

| 파일 | 내용 | 없으면 |
|---|---|---|
| `certs/ad-ca.crt` | AD(LDAPS) 사내 CA 인증서. `AUTH_MODE="ad"` 일 때만 | ad 면 블록이 멈춘다(올린 뒤 다시 실행). accounts 면 필요 없음 |
| `certs/server.crt`, `certs/server.key` | 화면 HTTPS 사내 인증서 | 시험용 자체 서명 인증서를 만든다 |

```bash
bash -e <<'S'
. /data/assetGit-docker/deploy/assetgit/setup.vars
cd "$DEPLOY"
if [ ! -f .env ]; then
  cat > .env <<ENV
REGISTRY=
IMAGE_PATH=${IMAGE_PATH}
ASSETGIT_VERSION=${ASSETGIT_VERSION}
GITEA_TAG=28.4
ACT_RUNNER_TAG=0.6.1
HTTPS_PORT=${HTTPS_PORT:-443}
HTTP_PORT=${HTTP_PORT:-80}
GITEA_HTTP_PORT=${GITEA_HTTP_PORT:-3000}
GITEA_SSH_PORT=${GITEA_SSH_PORT:-2222}
GITEA_DOMAIN=${SERVER_HOST}
GITEA_ROOT_URL=http://${SERVER_HOST}:${GITEA_HTTP_PORT:-3000}/
GITEA_DEFAULT_ACTIONS_URL=self
GITEA_WEBHOOK_ALLOWED_HOSTS=private
ASSETGIT_AUTH_MODE=${AUTH_MODE:-ad}
AD_DOMAIN=${AD_DOMAIN}
AD_URL=${AD_URL}
AD_ROOT_DN=${AD_ROOT_DN}
ENV
  chmod 600 .env; echo "== .env 만듦"
else echo "== .env 있음: 그대로 둠"; fi

install -d -m 700 secrets
umask 077
[ -s secrets/cms_db_password ]   || openssl rand -base64 24 | tr -d '\n' > secrets/cms_db_password
[ -s secrets/gitea_db_password ] || openssl rand -base64 24 | tr -d '\n' > secrets/gitea_db_password
[ -s secrets/webhook_secret ]    || openssl rand -hex 32    | tr -d '\n' > secrets/webhook_secret
[ -s secrets/master_key ]        || openssl rand -base64 32 | tr -d '\n' > secrets/master_key
touch secrets/gitea_service_token secrets/runner_token secrets/runner_db_token
chmod 600 secrets/*
umask 022

install -d certs
if [ ! -s certs/server.crt ] || [ ! -s certs/server.key ]; then
  openssl req -x509 -nodes -newkey rsa:2048 -days 825 \
    -keyout certs/server.key -out certs/server.crt -subj "/CN=${SERVER_HOST}" 2>/dev/null
  echo "== 시험용 자체 서명 HTTPS 인증서 만듦"
fi
chmod 600 certs/server.key
[ -d certs/truststore.p12 ] && rmdir certs/truststore.p12
if [ ! -s certs/truststore.p12 ]; then
  if [ "${AUTH_MODE:-ad}" = ad ]; then
    [ -s certs/ad-ca.crt ] || { echo "!! certs/ad-ca.crt 없음: 올린 뒤 이 블록 다시 실행"; exit 1; }
    docker run --rm -v "$PWD/certs:/c" eclipse-temurin:21-jre \
      keytool -importcert -noprompt -alias ad-ca -file /c/ad-ca.crt \
      -keystore /c/truststore.p12 -storetype PKCS12 -storepass changeit >/dev/null
  else
    # AD 없음: Java 기본 공인 CA 목록을 그대로 truststore 로(compose 가 이 파일을 꼭 붙이므로)
    docker run --rm -v "$PWD/certs:/c" eclipse-temurin:21-jre sh -c \
      'keytool -importkeystore -noprompt -srckeystore "$JAVA_HOME/lib/security/cacerts" -srcstorepass changeit \
       -destkeystore /c/truststore.p12 -deststoretype PKCS12 -deststorepass changeit' >/dev/null 2>&1
  fi
  chmod 644 certs/truststore.p12; echo "== truststore.p12 만듦"
fi

install -d data/gitea data/mirrors data/intake backups
chown 1000:1000 data/gitea backups
APP_UID=$(docker run --rm --entrypoint id $IMAGE_PATH/assetgit-backend:$ASSETGIT_VERSION -u)
chown "$APP_UID" data/mirrors data/intake

docker compose config >/dev/null && echo "== compose 설정 OK"
echo "!! secrets/master_key 를 서버 밖 안전한 곳에 따로 보관할 것"
S
```

| 만들어지는 것 | 설명 |
|---|---|
| `.env` | 이미지 이름·버전, Gitea 주소, 로그인 방식(`ASSETGIT_AUTH_MODE`)·AD 값. 비밀값 없음 |
| `secrets/` | 플랫폼·Gitea DB 비밀번호, 웹훅 비밀값, 마스터 키(잃으면 화면에 저장한 비밀값을 모두 다시 넣어야 함). 빈 파일 3개는 5·10단계에서 채움 |
| `certs/truststore.p12` | backend 가 믿는 CA: ad 면 사내 CA, accounts 면 Java 기본 공인 CA(비밀번호 `changeit` 은 compose 와 맞춤). 이 파일이 없는 채로 compose 를 올리면 Docker 가 같은 이름의 빈 폴더를 만들어 backend 가 뜨지 않는다 |
| `data/gitea`, `backups/` | 소유자 uid 1000 (Gitea·Gitea 백업) |
| `data/mirrors`, `data/intake` | 소유자 = 이미지 안 app 사용자 |
| `data/cms-db`, `data/gitea-db` | 만들지 않는다. PostgreSQL 이 처음 시작할 때 만든다 |

## 4. JDBC 드라이버 (대상 DB 가 정해지면)

```bash
install -d /opt/jdbc
# 예: PC 에서 scp tibero7-jdbc.jar root@<서버>:/opt/jdbc/
chmod 644 /opt/jdbc/*.jar; ls -l /opt/jdbc
```

없어도 서버는 뜬다. DB 접속 연결 시험 때 필요하다. 상용 드라이버는 이미지에 넣지 않는다.

## 5. Gitea 올리기 → 서비스 계정·토큰

```bash
bash -e <<'S'
. /data/assetGit-docker/deploy/assetgit/setup.vars
cd "$DEPLOY"
docker compose up -d gitea-db gitea
echo "== Gitea healthy 기다림"
for i in $(seq 60); do
  [ "$(docker inspect -f '{{.State.Health.Status}}' gitea)" = healthy ] && break; sleep 5
done
docker inspect -f '{{.State.Health.Status}}' gitea | grep -q healthy || { echo "!! Gitea 가 뜨지 않음: docker compose logs gitea"; exit 1; }

if ! docker exec -u 1000 gitea gitea admin user list --admin | awk '{print $2}' | grep -qx assetgit; then
  docker exec -u 1000 gitea gitea admin user create --admin --username assetgit \
    --email "assetgit@${MAIL_DOMAIN}" --random-password --must-change-password=false >/dev/null
  echo "== 서비스 계정 assetgit 만듦"
fi
if [ ! -s secrets/gitea_service_token ]; then
  umask 077
  docker exec -u 1000 gitea gitea admin user generate-access-token --username assetgit \
    --token-name "assetgit-$(date +%Y%m%d%H%M)" --scopes all --raw > secrets/gitea_service_token
  chmod 600 secrets/gitea_service_token
  echo "== 서비스 토큰 저장"
fi
S
```

## 6. assetGit 올리기

```bash
bash -e <<'S'
. /data/assetGit-docker/deploy/assetgit/setup.vars
cd "$DEPLOY"
docker compose up -d
for i in $(seq 60); do
  docker compose logs backend 2>&1 | grep -q "Started AssetGitApplication" && break; sleep 5
done
docker compose ps
docker compose logs backend 2>&1 | grep -q "Started AssetGitApplication" \
  && echo "== backend 시작 완료: https://${SERVER_HOST}:${HTTPS_PORT:-443}" \
  || { echo "!! backend 로그 확인: docker compose logs --tail 100 backend"; exit 1; }
S
```

이미지를 서버에서 빌드했으므로 `docker compose pull` 은 하지 않는다(받을 곳이 없어 실패한다). 이후로는 `./up.sh`·`./down.sh` 로 올리고 내린다(맨 끝 "운영").

## 7. 첫 관리자 만들기 (한 번)

`AUTH_MODE` 에 따라 7-A 또는 7-B 하나만 한다.

### 7-A. `AUTH_MODE="accounts"` (사내 AD 없음)

AD 가 없으므로 첫 관리자 계정을 DB 에 직접 만든다. 세 값을 채워 실행하면 비밀번호를 두 번 묻는다(화면에 보이지 않음). 비밀번호는 10~72자, 영문과 숫자를 섞는다.

```bash
bash -e <<'S'
LOGIN="<로그인 아이디, 소문자. 예: hong>"
GITEA_ID="<Gitea 아이디 = 스키마 아이디, 소문자, 바꾸지 않음. 보통 LOGIN 과 같게>"
EMAIL="<본인 이메일>"
read -rs -p "비밀번호: " PW </dev/tty; echo
read -rs -p "한 번 더: " PW2 </dev/tty; echo
[ "$PW" = "$PW2" ] || { echo "!! 두 비밀번호가 다름"; exit 1; }
[ ${#PW} -ge 10 ] && [ ${#PW} -le 72 ] && [[ $PW =~ [A-Za-z] ]] && [[ $PW =~ [0-9] ]] \
  || { echo "!! 10~72자, 영문과 숫자를 섞을 것"; exit 1; }
Q=${PW//\\/\\\\}; Q=${Q//\'/\'\'}
cd /data/assetGit-docker/deploy/assetgit
{ printf "\\\\set pw '%s'\n" "$Q"; cat <<'SQL'; } | docker compose exec -T cms-db psql -q -v ON_ERROR_STOP=1 -U assetcms -d assetcms -v login="$LOGIN" -v gid="$GITEA_ID" -v mail="$EMAIL"
CREATE EXTENSION IF NOT EXISTS pgcrypto;
INSERT INTO scm_user (login_name, source, email, gitea_username, status, approved_by, approved_at, password_hash)
SELECT :'login', 'LOCAL', :'mail', :'gid', 'ACTIVE', 'bootstrap', now(), '{bcrypt}' || crypt(:'pw', gen_salt('bf', 10))
 WHERE NOT EXISTS (SELECT 1 FROM scm_user WHERE login_name = :'login');
INSERT INTO scm_user_role (user_id, role)
SELECT user_id, 'PORTAL_ADMIN' FROM scm_user WHERE login_name = :'login'
ON CONFLICT DO NOTHING;
DROP EXTENSION pgcrypto;
SELECT login_name, source, gitea_username, status FROM scm_user WHERE login_name = :'login';
SQL
docker exec -u 1000 gitea gitea admin user create --username "$GITEA_ID" \
  --email "$EMAIL" --random-password --must-change-password=false >/dev/null \
  && echo "== Gitea 계정 $GITEA_ID 만듦"
S
```

브라우저로 `https://<서버>:<HTTPS_PORT>` 에 이 아이디·비밀번호로 로그인하면 머리글에 관리 메뉴가 보인다.

- 다음 사람부터는 **관리 → 사용자 → Add user** 에서 아이디·이메일·Gitea 아이디·초기 비밀번호를 정해 만들고, 초기 비밀번호를 본인에게 따로 전한다.
- 본인은 로그인 후 **내 설정 → Password** 에서 바꾼다. 잊으면 관리자가 같은 화면(Edit)에서 새 비밀번호를 정해 준다.
- 15분 안에 5번 틀리면 그 아이디는 15분 동안 로그인이 막힌다(backend 를 다시 시작하면 풀림).
- 관리자 비밀번호를 잊었고 다른 관리자도 없으면, 위 블록의 `INSERT INTO scm_user ...` 대신 `UPDATE scm_user SET password_hash = '{bcrypt}' || crypt(:'pw', gen_salt('bf', 10)) WHERE login_name = :'login';` 로 바꿔 실행한다.

### 7-B. `AUTH_MODE="ad"` (사내 AD 계정)

브라우저로 `https://<서버>` 에 본인 AD 계정으로 로그인한다. "가입 대기" 가 나오면 정상이다. 서버에서:

```bash
cd /data/assetGit-docker/deploy/assetgit
docker compose exec -T cms-db psql -U assetcms -d assetcms -c \
  "SELECT user_id, login_name, status FROM scm_user ORDER BY user_id;"
```

본인 `login_name` 을 보고 세 값을 채워 실행한다:

```bash
bash -e <<'S'
LOGIN="<위 결과의 login_name 그대로>"
GITEA_ID="<Gitea 아이디 = 스키마 아이디, 소문자, 바꾸지 않음>"
EMAIL="<본인 이메일>"
cd /data/assetGit-docker/deploy/assetgit
docker compose exec -T cms-db psql -v ON_ERROR_STOP=1 -U assetcms -d assetcms \
  -v login="$LOGIN" -v gid="$GITEA_ID" -v mail="$EMAIL" <<'SQL'
UPDATE scm_user SET status='ACTIVE', gitea_username=:'gid', email=:'mail',
       approved_by='bootstrap', approved_at=now()
 WHERE login_name=:'login' AND status='PENDING';
INSERT INTO scm_user_role(user_id, role)
SELECT user_id, 'PORTAL_ADMIN' FROM scm_user WHERE login_name=:'login'
ON CONFLICT DO NOTHING;
SELECT login_name, gitea_username, status FROM scm_user WHERE login_name=:'login';
SQL
docker exec -u 1000 gitea gitea admin user create --username "$GITEA_ID" \
  --email "$EMAIL" --random-password --must-change-password=false >/dev/null \
  && echo "== Gitea 계정 $GITEA_ID 만듦"
S
```

다시 로그인하면 머리글에 관리 메뉴가 보인다. 이 직접 승인은 첫 관리자 한 명만이다(화면 승인의 감사 기록이 남지 않음). 다음 사람부터는 **관리 → 사용자** 에서 승인한다.

## 8. `platform` 조직과 db-tools.jar 올리기

DB 워크플로가 Gitea 패키지 `platform/generic/db-tools/<버전>` 에서 jar 를 받는다.

```bash
bash -e <<'S'
. /data/assetGit-docker/deploy/assetgit/setup.vars
cd "$DEPLOY"
H="Authorization: token $(cat secrets/gitea_service_token)"
G=http://localhost:${GITEA_HTTP_PORT:-3000}
API=$G/api/v1
code=$(curl -s -o /dev/null -w '%{http_code}' -H "$H" $API/orgs/platform)
if [ "$code" != 200 ]; then
  curl -fsS -o /dev/null -H "$H" -H 'Content-Type: application/json' -X POST $API/orgs \
    -d '{"username":"platform","full_name":"assetGit platform","visibility":"limited"}'
  echo "== 조직 platform 만듦"
fi
curl -fsS -o /dev/null -H "$H" -T "$SRC/db-tools/target/db-tools.jar" \
  "$G/api/packages/platform/generic/db-tools/$DB_TOOLS_VERSION/db-tools.jar" \
  && echo "== db-tools $DB_TOOLS_VERSION 올림" \
  || echo "!! 이미 같은 버전이 있으면 실패함(Gitea 패키지는 덮어쓰지 않음): ./ctl.sh dbtools 가 지우고 다시 올린다"
S
```

**[확인 필요]** 대상 저장소 워크플로 토큰이 `platform` 조직 패키지를 받을 수 있는지. 대상 시스템 준비 때 `db-drift` 를 수동 실행해 jar 받기 단계가 통과하는지 본다.

## 9. 화면 설정

1. **관리 → Gitea 서버**: API 주소 `http://gitea:3000`(compose 안 주소라 포트를 바꿔도 3000), 복제 주소 `http://<서버>:<GITEA_HTTP_PORT>`, 웹훅 비밀값(`cat secrets/webhook_secret`) → 연결 시험 → 저장.
2. **Gitea 화면 `http://<서버>:<GITEA_HTTP_PORT>` → 사이트 관리 → 시스템 웹훅**: 주소 `http://backend:8080/api/hooks/gitea`, 비밀값은 1번과 같게. Gitea 에 들어갈 계정은 7단계 Gitea 계정에 `docker exec -u 1000 gitea gitea admin user change-password --username <아이디> --password <비밀번호>` 로 비밀번호를 정해 쓴다.

## 10. 실행기 (DB 워크플로를 돌릴 때)

Gitea 사이트 관리 → Actions → Runners 에서 **전역** 등록 토큰을 받아:

```bash
cd /data/assetGit-docker/deploy/assetgit
umask 077
read -rsp "빌드 실행기 토큰: " T; printf '%s' "$T" > secrets/runner_token; echo
read -rsp "DB 실행기 토큰: "   T; printf '%s' "$T" > secrets/runner_db_token; echo; unset T
docker compose --profile runner up -d runner-build runner-db
```

Runners 화면에 2개가 Idle 이면 끝. 실행기는 `docker.sock` 으로 서버 Docker 전체를 다룰 수 있으므로 운영에서는 별도 VM 을 권한다.

---

## 다음

여기까지가 서버 설치(A 단계)다. 대상 시스템 등록·사용자·저장소·DB 접속·공용·CI 스키마는 [초기 설정 따라 하기](../../docs/assetgit_초기설정_배포_따라하기.md) **B 단계** 부터 화면에서 한다. 견본 저장소가 필요하면 [README](README.md) 3장의 `ops/03-repos.sh`.

## 운영: 빌드·올리기·내리기·되돌리기 (셸)

개발 서버·운용 서버 구분(`SERVER_ROLE`), FTP 업로드 대상, 서버별 명령 요약은 [README](README.md) 0장.

서버에서 `cd /data/assetGit-docker/deploy/assetgit` 뒤. 컴파일은 서버에서 `build.sh`, 올리기·내리기는 `up.sh`·`down.sh`, 나머지는 `ctl.sh`(`./ctl.sh build`·`up`·`down` 도 같은 일):

| 할 일 | 명령 | 설명 |
|---|---|---|
| 업데이트 한 번에 | `./update.sh` | 소스를 올린 뒤 이것 하나: 셸 줄바꿈·실행 권한 정리 → `.env` 에 `ASSETGIT_AUTH_MODE` 없으면 `setup.vars` 의 `AUTH_MODE` 로 추가 → `./build.sh --up` → `./ctl.sh dbtools`. `--pull`·버전·`--only` 는 build.sh 와 같다. 실행 권한이 없으면 `bash update.sh` |
| 빌드 | `./build.sh [버전]` | 서버에서 컴파일해 backend·frontend 이미지와 db-tools.jar 를 만들고 `.env`·`setup.vars` 버전을 바꾼다. 버전을 빼면 빌드 시각. 실패하면 버전을 바꾸지 않는다 |
| | `./build.sh --pull --up` | `git pull` 받고 빌드한 뒤 바로 올림 |
| | `./build.sh --only backend` | 하나만(`backend`·`frontend`·`dbtools`). 다른 쪽은 지금 이미지에 새 버전 이름만 붙인다 |
| 올리기 | `./up.sh` | 모든 서비스, backend 시작까지 기다림. 실행기까지는 `./up.sh runner`, 한 서비스만 `./up.sh backend` |
| 내리기 | `./down.sh` | 모두 멈추고 지움(실행기 포함). `data/`·`secrets/`·`backups/`·이미지는 그대로라 `./up.sh` 하면 이어진다. 한 서비스만 멈추기 `./down.sh backend` |
| 다시 시작 | `./ctl.sh restart [서비스]` | 예: `./ctl.sh restart backend` |
| 상태 | `./ctl.sh ps` | |
| 로그 | `./ctl.sh logs [서비스]` | 따라 보기, Ctrl+C 로 끝 |
| 버전 보기 | `./ctl.sh versions` | 서버에 있는 버전과 지금 버전 |
| 되돌리기 | `./ctl.sh rollback <버전>` | 이전 이미지로 web·backend 다시 올림. DB 표 변경(Flyway)은 되돌리지 않는다 |
| db-tools 올리기 | `./ctl.sh dbtools` | 빌드한 `db-tools.jar` 를 Gitea 패키지에(같은 버전이면 지우고 다시) |
| 오래된 이미지 정리 | `./ctl.sh prune [남길 수]` | 기본: 최근 3개 남김(지금 버전은 늘 남김) |

업데이트 순서:

1. 소스 갱신 — git 이면 `./update.sh --pull` 이 받는다. FTP 면 바뀐 파일을 `/data/assetGit-docker` 아래 같은 경로에 바이너리 모드로 올린다(`deploy/assetgit` 의 `.env`·`setup.vars`·`secrets/`·`certs/`·`data/`·`backups/` 는 덮어쓰지 않는다).
2. `cd /data/assetGit-docker/deploy/assetgit && bash update.sh`
3. 문제가 있으면 `./ctl.sh rollback <이전 버전>`(빌드 끝에 이전 버전을 알려 준다).

같은 버전 이름으로 다시 빌드하면 그 이름의 이전 이미지는 덮여 되돌릴 수 없다.
