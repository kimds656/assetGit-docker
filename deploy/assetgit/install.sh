#!/usr/bin/env bash
# assetGit 최초 설치 공통 — dev_install.sh / mng_install.sh 가 .env 를 만든 뒤 부른다.
#   [버전]     운용 서버는 필수
#   --yes      운용 서버에서 확인을 묻지 않음
#   --force    이미 설치된 서버(.installed 있음)에서도 다시 돌림(된 단계는 건너뜀)
# 순서: (예전 이름 cms-db 정리) → 1 빌드(이미지가 이미 있으면 건너뜀, 예전 이미지면 새로 빌드) → 2 secrets·certs·data(init.sh) → 3 Gitea·서비스 계정·토큰
#       → 4 올림(up.sh) → 5 첫 관리자(admin_add.sh) → 6 platform 조직·db-tools → .installed 남김
# 단계마다 이미 된 것은 건너뛰므로 중간에 멈추면 고친 뒤 같은 명령을 다시 실행한다.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
die() { echo "!! $*" >&2; exit 1; }
step() { echo; echo "== ($1/6) $2"; }

for f in *.sh ops/*.sh .env; do [ -f "$f" ] && sed -i 's/\r$//' "$f"; done
chmod +x *.sh ops/*.sh 2>/dev/null || true

force=0; args=()
for a in "$@"; do case "$a" in --yes) ASSUME_YES=1 ;; --force) force=1 ;; *) args+=("$a") ;; esac; done
set -- ${args[@]+"${args[@]}"}
. ./role.sh
need_env
if [ "$SERVER_ROLE" = prod ]; then inst=mng_install.sh; upd="mng_update.sh <버전>"; else inst=dev_install.sh; upd=dev_update.sh; fi

if [ -f .installed ] && [ "$force" = 0 ]; then
  die "이미 설치된 서버입니다($(cat .installed)). 이후 반영은 bash $upd   (설치를 다시 돌리려면 bash $inst --force)"
fi
ver="${1:-}"
[ "$SERVER_ROLE" = prod ] && [ -z "$ver" ] && die "운용 서버는 버전을 정해서 설치합니다: bash mng_install.sh 1.0.0"
for c in docker openssl curl; do command -v "$c" >/dev/null || die "$c 가 없습니다"; done
docker compose version >/dev/null 2>&1 || die "docker compose 가 없습니다"

banner "최초 설치 시작 (버전 ${ver:-빌드 시각}, 로그인 방식 ${ASSETGIT_AUTH_MODE:-ad})"
confirm_prod "최초 설치(빌드 → secrets·certs → Gitea → 올림 → 관리자 → db-tools)"
export ASSUME_YES=1        # 한 번 확인했으니 아래 단계는 묻지 않음

# ── 예전 이름(cms-db) 정리 — 설치를 끝내지 못한 서버만(데이터가 없으므로 지워도 됨) ──
if [ -d data/cms-db ] || [ -f secrets/cms_db_password ]; then
  [ -f .installed ] && die "설치가 끝난 서버에 예전 플랫폼 DB 폴더 data/cms-db 가 있습니다. 데이터가 있을 수 있어 자동으로 지우지 않습니다"
  echo "== 예전 이름(cms-db) 정리: 컨테이너 내림 → data/cms-db·secrets/cms_db_password 지움"
  docker compose --profile runner down --remove-orphans
  rm -rf data/cms-db secrets/cms_db_password
fi

# ── 1 빌드 ──
step 1 "이미지·db-tools 빌드"
target="${ver:-${ASSETGIT_VERSION:-}}"
# 예전 이미지(옛 환경변수 CMS_DB_*)면 쓰지 않고 새로 빌드
new_img() { docker run --rm --entrypoint grep "$IMAGE_PATH/assetgit-backend:$1" -q ASSETGIT_DB_PASSWORD_FILE /app/entrypoint.sh >/dev/null 2>&1; }
if [ -n "$target" ] \
   && docker image inspect "$IMAGE_PATH/assetgit-backend:$target" "$IMAGE_PATH/assetgit-frontend:$target" >/dev/null 2>&1 \
   && [ -s "$SRC/db-tools/target/db-tools.jar" ] \
   && { new_img "$target" || { echo "   버전 $target 은 예전 이미지(옛 DB 환경변수) → 새로 빌드"; false; }; }; then
  echo "   이미 빌드됨: 버전 $target (건너뜀)"
  [ "$target" = "${ASSETGIT_VERSION:-}" ] || set_env ASSETGIT_VERSION "$target"
else
  IN_UPDATE=1 ./build.sh $ver
fi
load_env

# ── 2 secrets·certs·data ──
step 2 "secrets·certs·data·backups"
./init.sh

# ── 3 Gitea·서비스 계정·토큰 ──
step 3 "Gitea 올리기 → 서비스 계정 assetgit·토큰"
docker compose up -d gitea-db gitea
health() { docker inspect -f '{{.State.Health.Status}}' gitea 2>/dev/null || true; }
echo "   Gitea healthy 기다림(최대 5분)"
for i in $(seq 60); do [ "$(health)" = healthy ] && break; sleep 5; done
[ "$(health)" = healthy ] || die "Gitea 가 뜨지 않음: docker compose logs gitea"
if docker exec -u 1000 gitea gitea admin user list --admin | awk '{print $2}' | grep -x assetgit >/dev/null; then
  echo "   그대로 서비스 계정 assetgit"
else
  docker exec -u 1000 gitea gitea admin user create --admin --username assetgit \
    --email "assetgit@${MAIL_DOMAIN}" --random-password --must-change-password=false >/dev/null
  echo "   만듦   서비스 계정 assetgit"
fi
if [ -s secrets/gitea_service_token ]; then
  echo "   그대로 secrets/gitea_service_token"
else
  ( umask 077
    docker exec -u 1000 gitea gitea admin user generate-access-token --username assetgit \
      --token-name "assetgit-$(date +%Y%m%d%H%M)" --scopes all --raw > secrets/gitea_service_token )
  [ -s secrets/gitea_service_token ] || die "서비스 토큰을 만들지 못했습니다"
  secrets_owner
  echo "   만듦   secrets/gitea_service_token"
  # 토큰 없이 먼저 떠 있던 backend 가 있으면 새 토큰을 읽도록 다시 시작
  [ -n "$(docker compose ps -q backend 2>/dev/null)" ] && docker compose restart backend >/dev/null && echo "   backend 다시 시작(새 토큰)"
fi

# ── 4 올림 ──
step 4 "assetGit 올리기"
./up.sh

# ── 5 첫 관리자 ──
step 5 "첫 관리자"
admins="$(docker compose exec -T assetgit-db psql -U assetgit -d assetgit -tAc \
  "SELECT count(*) FROM scm_user_role WHERE role='PORTAL_ADMIN'" | tr -d '[:space:]')"
need_admin=0
if [ "${admins:-0}" != 0 ]; then
  echo "   그대로 관리자 ${admins}명 있음"
elif [ "${ASSETGIT_AUTH_MODE:-ad}" = accounts ] && { true </dev/tty; } 2>/dev/null; then
  ./admin_add.sh
else
  need_admin=1
  echo "   건너뜀: 관리자는 아래 '남은 일' 대로 ./admin_add.sh 로 만든다"
fi

# ── 6 platform 조직·db-tools ──
step 6 "platform 조직·db-tools.jar 올리기"
H="Authorization: token $(cat secrets/gitea_service_token)"
API="http://localhost:${GITEA_HTTP_PORT:-3000}/api/v1"
code="$(curl -s -o /dev/null -w '%{http_code}' -H "$H" "$API/orgs/platform" || true)"
if [ "$code" = 200 ]; then
  echo "   그대로 조직 platform"
else
  curl -fsS -o /dev/null -H "$H" -H 'Content-Type: application/json' -X POST "$API/orgs" \
    -d '{"username":"platform","full_name":"assetGit platform","visibility":"limited"}'
  echo "   만듦   조직 platform"
fi
./ctl.sh dbtools

echo "$(date '+%F %T') 버전 $ASSETGIT_VERSION" > .installed
echo
banner "최초 설치 끝: 버전 $ASSETGIT_VERSION — https://${SERVER_HOST}:${HTTPS_PORT:-443}"
echo "남은 일:"
if [ "$need_admin" = 1 ]; then
  if [ "${ASSETGIT_AUTH_MODE:-ad}" = ad ]; then
    echo "  - 첫 관리자: 브라우저로 본인 AD 계정 로그인('가입 대기' 가 나오면 정상) → 서버에서 ./admin_add.sh"
  else
    echo "  - 첫 관리자: 터미널에서 ./admin_add.sh"
  fi
fi
echo "  - 화면 설정(SETUP.md 10단계): 관리 → Gitea 서버, Gitea 시스템 웹훅. 웹훅 비밀값은 cat secrets/webhook_secret"
echo "  - 실행기(DB 워크플로를 돌릴 때, SETUP.md 11단계), JDBC 드라이버(/opt/jdbc, SETUP.md 5단계)"
echo "  - secrets/master_key 를 서버 밖 안전한 곳에 따로 보관"
echo "이후 반영: FTP 로 올린 뒤 bash $upd"
