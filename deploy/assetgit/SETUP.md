# assetGit 서버 설치 — FTP 로 올려 처음 세우기

> 대상 독자: assetGit 서버(Linux)를 처음 세우는 관리자. **개발 서버·운용 서버 모두 같은 절차**이고, 2단계에서 고르는 `.env` 견본만 다르다.
> 서버 root 터미널에 블록을 위에서부터 차례로 붙여 넣는다. 각 블록은 오류가 나면 그 자리에서 멈추고(터미널은 닫히지 않음), 다시 실행해도 있는 값을 덮어쓰지 않는다.
> 비밀값은 화면에 내지 않고 `secrets/` 파일에만 둔다. 이 문서·저장소·채팅에 주소·비밀번호를 적지 않는다.
> 설치 뒤 업데이트·시작·중지는 [README](README.md) 0장.

서버 폴더 구성:

```
/data/assetGit-docker/              ← PC 저장소에서 FTP 로 올린 소스(backend·frontend·db-tools = 서버에서 빌드)
└─ deploy/assetgit/                 ← 여기서 스크립트·docker compose 실행
   ├─ .env                          ← 서버 설정 하나(개발 .env_dev.sample / 운용 .env_mng.sample 에서 만듦)
   ├─ secrets/, certs/              ← 서버에서 만듦 (FTP 로 덮어쓰지 않음)
   └─ data/, backups/               ← 컨테이너 데이터 (FTP 로 덮어쓰지 않음)
```

| | 개발 서버 | 운용 서버 |
|---|---|---|
| 셸 · `.env` 견본 | `dev_update.sh` · `.env_dev.sample` | `mng_update.sh` · `.env_mng.sample` |
| 첫 빌드 | `./build.sh 0.1.0` | `./build.sh 1.0.0` |
| 다른 점 | 확인 없이 진행 | 시작·중지·업데이트 전 `yes` 확인, 버전 필수, 업데이트 직전 DB 백업 |

---

## 0. 사전 점검

```bash
bash -e <<'S'
for c in docker openssl curl; do command -v $c >/dev/null || { echo "!! $c 없음"; exit 1; }; done
docker compose version
for p in 80 443 3000 2222; do ss -ltn | grep -q ":$p " && echo "!! 포트 $p 사용 중" || echo "포트 $p 비어 있음"; done
df -h /data /var/lib/docker
S
```

`!!` 줄이 있으면 먼저 해결한다. 이미지 빌드에 수 GB, 데이터·백업에 그 이상이 필요하다.

포트가 사용 중이면 무엇이 쓰는지 본다: `ss -ltnp | grep -E ':(80|443|3000|2222) '`, `docker ps --format '{{.Names}}\t{{.Ports}}'`.

| 쓰는 것 | 할 일 |
|---|---|
| 같은 서버의 다른 시스템(예: 다른 nginx 가 80·443) | 멈추지 않는다. 2단계 `.env` 의 포트를 비어 있는 번호로 바꾼다(예 `HTTPS_PORT=18443`, `HTTP_PORT=18080`). 화면 주소가 `https://<서버>:18443` 이 된다 |
| 예전에 따로 세운 Gitea(`gitea-docker` 등) | 저장소를 옮길지 정한다(README "기존 Gitea 이전"). 옮기지 않으면 그 폴더에서 `docker compose down` — 컨테이너 이름 `gitea` 가 겹쳐 멈춘 컨테이너도 남기면 안 된다. 데이터 폴더는 지우지 않고 둔다 |

## 1. FTP 로 올리기

PC 저장소 폴더의 파일을 서버 `/data/assetGit-docker/` 아래 **같은 경로**로, **바이너리 모드**로 올린다. 올릴 것·올리지 않을 것은 [README](README.md) 0-1.

올린 뒤 서버에서(FTP 가 줄바꿈을 CRLF 로 바꿨을 때 대비, 실행 권한):

```bash
cd /data/assetGit-docker/deploy/assetgit
sed -i 's/\r$//' *.sh ops/*.sh .env_*.sample
chmod +x *.sh ops/*.sh
ls -l /data/assetGit-docker/{backend,frontend,db-tools}/pom.xml /data/assetGit-docker/frontend/package.json 2>&1 | grep -v "^-" || echo "== 소스 있음"
```

## 2. `.env` — 개발·운용 견본에서

```bash
cd /data/assetGit-docker/deploy/assetgit
bash dev_update.sh           # 개발 서버: .env 가 없으면 .env_dev.sample 을 .env 로 복사하고 멈춤
# bash mng_update.sh 1.0.0   # 운용 서버: .env_mng.sample 을 복사
vi .env
```

`▼ 서버에 맞게 고칠 값` 칸의 `<...>` 를 모두 채운다(남아 있으면 스크립트가 멈추고 줄을 알려 준다):

| 값 | 내용 |
|---|---|
| `SERVER_HOST` | 서버 호스트 이름 또는 IP |
| `MAIL_DOMAIN` | Gitea 서비스 계정 이메일 도메인 |
| `HTTPS_PORT`, `HTTP_PORT` | 0단계에서 80·443 이 사용 중이면 비어 있는 번호(예 18443·18080) |
| `GITEA_DOMAIN`, `GITEA_ROOT_URL` | 개발 PC 가 `git clone` 에 쓰는 주소. `GITEA_HTTP_PORT` 를 바꾸면 URL 포트도 |
| `ASSETGIT_AUTH_MODE` | `accounts`(사내 AD 없음, 기본) 또는 `ad`. `ad` 면 `AD_DOMAIN`·`AD_URL`·`AD_ROOT_DN` 도 |

`SERVER_ROLE` 은 견본 그대로 둔다(개발 `dev`, 운용 `prod`). 처음 설치는 이어서 3~4단계를 하고, 그 뒤 업데이트는 `bash dev_update.sh`(운용 `bash mng_update.sh <버전>`) 하나다.

## 3. 이미지·db-tools 빌드 (서버에서 컴파일)

```bash
cd /data/assetGit-docker/deploy/assetgit
./build.sh 0.1.0             # 개발 서버
# ./build.sh 1.0.0           # 운용 서버
```

- backend(Maven 컴파일·테스트)·frontend(npm 빌드) 이미지 `platform/assetgit-*:<버전>` 과 `db-tools/target/db-tools.jar` 를 만들고 `.env` 의 `ASSETGIT_VERSION` 을 그 버전으로 바꾼다. 처음은 의존성을 받느라 몇 분 걸린다.

## 4. `secrets/`·`certs/`·`data/`·`backups/`

미리 올려 둘 파일:

| 파일 | 내용 | 없으면 |
|---|---|---|
| `certs/ad-ca.crt` | AD(LDAPS) 사내 CA 인증서. `ASSETGIT_AUTH_MODE=ad` 일 때만 | ad 면 블록이 멈춘다(올린 뒤 다시 실행). accounts 면 필요 없음 |
| `certs/server.crt`, `certs/server.key` | 화면 HTTPS 사내 인증서 | 시험용 자체 서명 인증서를 만든다 |

```bash
bash -e <<'S'
cd /data/assetGit-docker/deploy/assetgit && . ./role.sh && need_env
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
  if [ "${ASSETGIT_AUTH_MODE:-ad}" = ad ]; then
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
| `secrets/` | 플랫폼·Gitea DB 비밀번호, 웹훅 비밀값, 마스터 키(잃으면 화면에 저장한 비밀값을 모두 다시 넣어야 함). 빈 파일 3개는 5·10단계에서 채움 |
| `certs/truststore.p12` | backend 가 믿는 CA: ad 면 사내 CA, accounts 면 Java 기본 공인 CA(비밀번호 `changeit` 은 compose 와 맞춤). 이 파일이 없는 채로 compose 를 올리면 Docker 가 같은 이름의 빈 폴더를 만들어 backend 가 뜨지 않는다 |
| `data/gitea`, `backups/` | 소유자 uid 1000 (Gitea·Gitea 백업) |
| `data/mirrors`, `data/intake` | 소유자 = 이미지 안 app 사용자 |
| `data/cms-db`, `data/gitea-db` | 만들지 않는다. PostgreSQL 이 처음 시작할 때 만든다 |

## 5. JDBC 드라이버 (대상 DB 가 정해지면)

```bash
install -d /opt/jdbc
# 예: PC 에서 scp tibero7-jdbc.jar root@<서버>:/opt/jdbc/
chmod 644 /opt/jdbc/*.jar; ls -l /opt/jdbc
```

없어도 서버는 뜬다. DB 접속 연결 시험 때 필요하다. 상용 드라이버는 이미지에 넣지 않는다.

## 6. Gitea 올리기 → 서비스 계정·토큰

```bash
bash -e <<'S'
cd /data/assetGit-docker/deploy/assetgit && . ./role.sh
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

## 7. assetGit 올리기

```bash
cd /data/assetGit-docker/deploy/assetgit
./up.sh            # 운용 서버는 yes 확인
```

`== backend 시작 완료` 와 화면 주소가 나오면 된다. 이미지는 서버에서 빌드했으므로 `docker compose pull` 은 하지 않는다(받을 곳이 없어 실패한다).

## 8. 첫 관리자 만들기 (한 번)

`.env` 의 `ASSETGIT_AUTH_MODE` 에 따라 8-A 또는 8-B 하나만 한다.

### 8-A. `ASSETGIT_AUTH_MODE=accounts` (사내 AD 없음)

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

### 8-B. `ASSETGIT_AUTH_MODE=ad` (사내 AD 계정)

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

## 9. `platform` 조직과 db-tools.jar 올리기

DB 워크플로가 Gitea 패키지 `platform/generic/db-tools/<버전>` 에서 jar 를 받는다.

```bash
bash -e <<'S'
cd /data/assetGit-docker/deploy/assetgit && . ./role.sh
H="Authorization: token $(cat secrets/gitea_service_token)"
API=http://localhost:${GITEA_HTTP_PORT:-3000}/api/v1
code=$(curl -s -o /dev/null -w '%{http_code}' -H "$H" $API/orgs/platform)
if [ "$code" != 200 ]; then
  curl -fsS -o /dev/null -H "$H" -H 'Content-Type: application/json' -X POST $API/orgs \
    -d '{"username":"platform","full_name":"assetGit platform","visibility":"limited"}'
  echo "== 조직 platform 만듦"
fi
./ctl.sh dbtools
S
```

**[확인 필요]** 대상 저장소 워크플로 토큰이 `platform` 조직 패키지를 받을 수 있는지. 대상 시스템 준비 때 `db-drift` 를 수동 실행해 jar 받기 단계가 통과하는지 본다.

## 10. 화면 설정

1. **관리 → Gitea 서버**: API 주소 `http://gitea:3000`(compose 안 주소라 포트를 바꿔도 3000), 복제 주소 `http://<서버>:<GITEA_HTTP_PORT>`, 웹훅 비밀값(`cat secrets/webhook_secret`) → 연결 시험 → 저장.
2. **Gitea 화면 `http://<서버>:<GITEA_HTTP_PORT>` → 사이트 관리 → 시스템 웹훅**: 주소 `http://backend:8080/api/hooks/gitea`, 비밀값은 1번과 같게. Gitea 에 들어갈 계정은 8단계 Gitea 계정에 `docker exec -u 1000 gitea gitea admin user change-password --username <아이디> --password <비밀번호>` 로 비밀번호를 정해 쓴다.

## 11. 실행기 (DB 워크플로를 돌릴 때)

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

여기까지가 서버 설치(A 단계)다. 대상 시스템 등록·사용자·저장소·DB 접속·공용·CI 스키마는 `docs/assetgit_초기설정_배포_따라하기.md`(PC 저장소) **B 단계** 부터 화면에서 한다. 견본 저장소가 필요하면 [README](README.md) 3장의 `ops/03-repos.sh`.
