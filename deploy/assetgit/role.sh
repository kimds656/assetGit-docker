# 서버 설정(.env)과 서버 구분(개발·운용) 공통 — 모든 셸이 읽는다. 직접 실행하지 않는다.
# .env 는 서버마다 견본에서 만든다:  개발 dev_install.sh·dev_update.sh(.env_dev.sample)  /  운용 mng_install.sh·mng_update.sh(.env_mng.sample)
#   SERVER_ROLE=dev : 버전을 빼면 빌드 시각, 확인 없이 진행
#   SERVER_ROLE=prod: 버전을 꼭 정함, 같은 버전 다시 빌드 금지, 시작·중지·다시 시작·되돌리기·업데이트 전 yes 확인,
#                     업데이트 직전 플랫폼 DB 를 backups/pre-update-*.dump 로 백업
ROLE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

# .env 의 KEY=값 을 셸 변수로(줄 끝 # 설명·앞뒤 공백·따옴표 제거). source 하지 않으므로 값이 실행되지 않는다.
load_env() {
  local f="$ROLE_DIR/.env" line k v
  [ -f "$f" ] || return 0
  while IFS= read -r line || [ -n "$line" ]; do
    line="${line%$'\r'}"
    [[ "$line" =~ ^[[:space:]]*([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]] || continue
    k="${BASH_REMATCH[1]}"; v="${BASH_REMATCH[2]}"
    [[ "$v" == \#* ]] && v=""
    v="${v%%[[:space:]]#*}"                          # 줄 끝 # 설명
    v="${v#"${v%%[![:space:]]*}"}"; v="${v%"${v##*[![:space:]]}"}"   # 앞뒤 공백
    v="${v#\"}"; v="${v%\"}"; v="${v#\'}"; v="${v%\'}"
    printf -v "$k" '%s' "$v"
  done < "$f"
}
load_env

need_env() {
  if [ ! -f "$ROLE_DIR/.env" ]; then
    echo "!! .env 가 없습니다. 개발 서버: cp .env_dev.sample .env / 운용 서버: cp .env_mng.sample .env → vi .env" >&2; exit 1
  fi
  if grep -qE '^[^#]*=[^#]*[<>]' "$ROLE_DIR/.env"; then
    echo "!! .env 에 아직 채우지 않았거나 잘못된 <...> 값이 있습니다:" >&2; grep -nE '^[^#]*=[^#]*[<>]' "$ROLE_DIR/.env" >&2; exit 1
  fi
  if grep -qE '^[^#]*=[^#]*https?:///' "$ROLE_DIR/.env"; then
    echo "!! .env 주소에 / 가 하나 더 있습니다:" >&2; grep -nE '^[^#]*=[^#]*https?:///' "$ROLE_DIR/.env" >&2; exit 1
  fi
}

SERVER_ROLE="${SERVER_ROLE:-dev}"
case "$SERVER_ROLE" in
  dev)  ROLE_NAME="개발 서버" ;;
  prod) ROLE_NAME="운용 서버" ;;
  *) echo "!! .env 의 SERVER_ROLE 은 dev 또는 prod: $SERVER_ROLE" >&2; exit 1 ;;
esac
IMAGE_PATH="${IMAGE_PATH:-platform}"
DB_TOOLS_VERSION="${DB_TOOLS_VERSION:-0.1.0}"
SRC="$(cd "$ROLE_DIR/../.." && pwd)"     # 소스 = deploy/assetgit 의 두 단계 위(/data/assetGit-docker)
ASSUME_YES="${ASSUME_YES:-0}"

banner() { echo "== [$ROLE_NAME${SERVER_HOST:+ $SERVER_HOST}] $*"; }

# .env 의 KEY 값을 v 로 바꿈(없으면 추가)
set_env() {
  local k="$1" v="$2" f="$ROLE_DIR/.env"
  if grep -q "^$k=" "$f"; then sed -i -E "s|^$k=[^#]*(#.*)?$|$k=$v        \\1|; s|^($k=$v)[[:space:]]+$|\\1|" "$f"
  else echo "$k=$v" >> "$f"; fi
}

# .env 를 견본에서 새로 만든다(cp -f, chmod 600) — dev_install·dev_update(dev) / mng_install·mng_update(prod) 가 부름.
# 지금 버전(ASSETGIT_VERSION)만 이어 받고 덮기 전 .env 는 .env.bak. 지금 .env 가 다른 서버용이면 덮지 않고 멈춘다.
env_from_sample() {
  local want="$1" sample other have ver=""
  case "$want" in
    dev)  sample=.env_dev.sample; other="운용 서버는 mng_install.sh / mng_update.sh" ;;
    prod) sample=.env_mng.sample; other="개발 서버는 dev_install.sh / dev_update.sh" ;;
  esac
  ( cd "$ROLE_DIR"
    [ -f "$sample" ] || { echo "!! $sample 가 없습니다. FTP 로 올리세요." >&2; exit 1; }
    sed -i 's/\r$//' "$sample"
    if [ -f .env ]; then
      sed -i 's/\r$//' .env
      have="$(sed -n 's/^SERVER_ROLE=\([a-z]*\).*/\1/p' .env | tail -1)"
      [ "${have:-dev}" = "$want" ] || { echo "!! 이 서버의 .env 는 SERVER_ROLE=${have:-dev} 입니다. 덮지 않습니다 — $other" >&2; exit 1; }
      ver="$(sed -n 's/^ASSETGIT_VERSION=\([^[:space:]#]*\).*/\1/p' .env | tail -1)"
      cp -f .env .env.bak
    fi
    cp -f "$sample" .env && chmod 600 .env
    [ -n "$ver" ] && sed -i -E "s|^ASSETGIT_VERSION=[^[:space:]#]*|ASSETGIT_VERSION=$ver|" .env
    echo "== .env 새로 만듦($sample${ver:+, 지금 버전 $ver 이어 받음, 이전 .env → .env.bak})"
  )
}

# backend 는 이미지 안 app 사용자(root 아님)로 돌므로, backend 가 읽는 비밀값 파일을 그 uid 소유로(600 유지).
# assetgit-db·Gitea 는 root 로 읽으므로 상관없다. up.sh·init.sh·install.sh 가 부른다.
secrets_owner() {
  local img="${REGISTRY:-}$IMAGE_PATH/assetgit-backend:${ASSETGIT_VERSION:-}" uid f
  uid="$(docker run --rm --entrypoint id "$img" -u 2>/dev/null)" || { echo "!! 이미지 $img 에서 app uid 를 알 수 없습니다" >&2; return 1; }
  for f in assetgit_db_password gitea_service_token webhook_secret master_key; do
    [ -f "$ROLE_DIR/secrets/$f" ] && chown "$uid" "$ROLE_DIR/secrets/$f" && chmod 600 "$ROLE_DIR/secrets/$f"
  done
  return 0
}

# 운용 서버에서만 묻는다. --yes(ASSUME_YES=1) 면 묻지 않음.
confirm_prod() {
  [ "$SERVER_ROLE" = prod ] || return 0
  [ "$ASSUME_YES" = 1 ] && return 0
  local a=""
  if ! { true </dev/tty; } 2>/dev/null; then
    echo "!! 운용 서버: 확인할 터미널이 없습니다. 맞으면 --yes 를 붙여 다시 실행하세요." >&2; exit 1
  fi
  read -r -p "!! 운용 서버입니다. $* — 계속하려면 yes: " a </dev/tty || true
  [ "$a" = yes ] || { echo "!! 그만둠" >&2; exit 1; }
}
