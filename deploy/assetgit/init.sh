#!/usr/bin/env bash
# 처음 설치 한 번: secrets/·certs/·data/·backups/ 만들기 (SETUP.md 4단계)
#   ./init.sh
# 다시 실행해도 이미 있는 비밀값·인증서는 그대로 둔다(없는 것만 만든다).
# 먼저: .env(2단계)와 이미지 빌드(3단계 또는 dev_update.sh / mng_update.sh 의 빌드)가 끝나 있어야 한다.
# 미리 올려 둘 파일(있으면 사용):
#   certs/server.crt, certs/server.key  화면 HTTPS 사내 인증서(없으면 시험용 자체 서명 인증서를 만듦)
#   certs/ad-ca.crt                     ASSETGIT_AUTH_MODE=ad 일 때만 필요(AD 사내 CA)
set -e
cd "$(dirname "$0")"
. ./role.sh
need_env
banner "처음 설치: secrets·certs·data 만들기"

img="$IMAGE_PATH/assetgit-backend:$ASSETGIT_VERSION"
if ! docker image inspect "$img" >/dev/null 2>&1; then
  echo "!! 이미지 $img 가 없습니다. 먼저 빌드하세요: ./build.sh (또는 bash dev_update.sh)" >&2; exit 1
fi

# ── secrets ──
install -d -m 700 secrets
umask 077
mk() { [ -s "secrets/$1" ] && echo "   그대로 secrets/$1" || { eval "$2" | tr -d '\n' > "secrets/$1"; echo "   만듦   secrets/$1"; }; }
mk assetgit_db_password   'openssl rand -base64 24'
mk gitea_db_password 'openssl rand -base64 24'
mk webhook_secret    'openssl rand -hex 32'
mk master_key        'openssl rand -base64 32'
touch secrets/gitea_service_token secrets/runner_token secrets/runner_db_token   # 6·11단계에서 채움
chmod 600 secrets/*
umask 022

# ── certs ──
install -d certs
if [ ! -s certs/server.crt ] || [ ! -s certs/server.key ]; then
  out=$(openssl req -x509 -nodes -newkey rsa:2048 -days 825 \
    -keyout certs/server.key -out certs/server.crt -subj "/CN=${SERVER_HOST}" 2>&1) \
    || { echo "$out" >&2; echo "!! 시험용 인증서 만들기 실패" >&2; exit 1; }
  echo "   만듦   certs/server.crt·server.key (시험용 자체 서명)"
else
  echo "   그대로 certs/server.crt·server.key"
fi
chmod 600 certs/server.key
[ -d certs/truststore.p12 ] && rmdir certs/truststore.p12    # 전에 compose 가 빈 폴더로 만들었으면 지움
if [ ! -s certs/truststore.p12 ]; then
  if [ "${ASSETGIT_AUTH_MODE:-ad}" = ad ]; then
    [ -s certs/ad-ca.crt ] || { echo "!! ASSETGIT_AUTH_MODE=ad 인데 certs/ad-ca.crt 가 없습니다. 올린 뒤 ./init.sh 다시 실행" >&2; exit 1; }
    docker run --rm -v "$PWD/certs:/c" eclipse-temurin:21-jre \
      keytool -importcert -noprompt -alias ad-ca -file /c/ad-ca.crt \
      -keystore /c/truststore.p12 -storetype PKCS12 -storepass changeit >/dev/null
  else
    # AD 없음: Java 기본 공인 CA 목록을 truststore 로(compose 가 이 파일을 꼭 붙이므로)
    docker run --rm -v "$PWD/certs:/c" eclipse-temurin:21-jre sh -c \
      'keytool -importkeystore -noprompt -srckeystore "$JAVA_HOME/lib/security/cacerts" -srcstorepass changeit \
       -destkeystore /c/truststore.p12 -deststoretype PKCS12 -deststorepass changeit' >/dev/null 2>&1
  fi
  chmod 644 certs/truststore.p12
  echo "   만듦   certs/truststore.p12"
else
  echo "   그대로 certs/truststore.p12"
fi

# ── data·backups ──
install -d data/gitea data/mirrors data/intake backups
chown 1000:1000 data/gitea backups
APP_UID=$(docker run --rm --entrypoint id "$img" -u)
[ -n "$APP_UID" ] || { echo "!! 이미지 안 app 사용자 uid 를 알 수 없습니다" >&2; exit 1; }
chown "$APP_UID" data/mirrors data/intake
secrets_owner
echo "   준비   data/gitea·mirrors·intake, backups, backend 비밀값 소유자 (app uid $APP_UID)"

docker compose config >/dev/null && echo "== compose 설정 OK"
echo "!! secrets/master_key 를 서버 밖 안전한 곳에 따로 보관하세요(잃으면 화면에 저장한 비밀값을 모두 다시 넣어야 함)"
echo "== secrets·certs·data 준비 끝"
