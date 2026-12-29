# 서버 구분(개발·운용) 공통 — up.sh·down.sh·build.sh·update.sh·ctl.sh 가 읽는다. 직접 실행하지 않는다.
# setup.vars 의 SERVER_ROLE="dev" | "prod" 로 정한다(없으면 dev).
#   dev : 버전을 빼면 빌드 시각, 확인 없이 진행
#   prod: 버전을 꼭 정함(./update.sh 1.0.0), 같은 버전 다시 빌드 금지, 올리기·내리기·되돌리기 전 yes 확인,
#         업데이트 직전 플랫폼 DB 를 backups/pre-update-*.dump 로 백업
[ -f "$(dirname "${BASH_SOURCE[0]}")/setup.vars" ] && . "$(dirname "${BASH_SOURCE[0]}")/setup.vars"
SERVER_ROLE="${SERVER_ROLE:-dev}"
case "$SERVER_ROLE" in
  dev)  ROLE_NAME="개발 서버" ;;
  prod) ROLE_NAME="운용 서버" ;;
  *) echo "!! setup.vars 의 SERVER_ROLE 은 dev 또는 prod: $SERVER_ROLE" >&2; exit 1 ;;
esac
ASSUME_YES="${ASSUME_YES:-0}"

banner() { echo "== [$ROLE_NAME${SERVER_HOST:+ $SERVER_HOST}] $*"; }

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
