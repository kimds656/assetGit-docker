#!/bin/sh
# asset-cms Gitea 운영 스크립트 공통 함수 — 대상 시스템(조직)마다 ORG 를 주고 실행한다
#   예: ORG=icam ORG_NAME="ICAM" ops/01-org-teams.sh
# - 서버(/data/asset-cms)에서 root 로 실행한다고 가정
# - 필요 도구: sh, curl, sed, grep, base64 (jq 불필요)
# - 관리자 토큰은 secrets/admin_token 파일에서만 읽는다. 화면·명령행에 남기지 않는다.

set -eu

OPS_DIR=$(cd "$(dirname "$0")" && pwd)
BASE_DIR=$(cd "$OPS_DIR/.." && pwd)

GITEA_URL=${GITEA_URL:-http://localhost:3000}
API="$GITEA_URL/api/v1"
ORG=${ORG:?대상 시스템의 Gitea 조직 이름을 ORG 로 주세요(예: ORG=icam)}
ORG_NAME=${ORG_NAME:-$ORG}                 # 조직 표시 이름
TEMPLATE=${TEMPLATE_REPO:-$ORG-template}   # 새 저장소용 견본 저장소(asset-cms 시스템 설정의 template_repo 와 같게)
TOKEN_FILE=${TOKEN_FILE:-$BASE_DIR/secrets/admin_token}

_TMP=$(mktemp -d)
chmod 700 "$_TMP"
trap 'rm -rf "$_TMP"' EXIT INT TERM
RESP="$_TMP/resp"

log()  { printf '%s\n' "$*"; }
ok()   { printf '  [OK]   %s\n' "$*"; }
skip() { printf '  [건너뜀] %s\n' "$*"; }
fail() { printf '  [실패] %s\n' "$*" >&2; [ -s "$RESP" ] && sed 's/^/         /' "$RESP" >&2; exit 1; }

need_token() {
  [ -s "$TOKEN_FILE" ] || { echo "토큰 파일이 없습니다: $TOKEN_FILE  (ops/00-admin-token.sh 먼저)"; exit 1; }
  # 토큰은 헤더 파일로만 curl 에 넘긴다 (ps 에 보이지 않게)
  printf 'Authorization: token %s\n' "$(cat "$TOKEN_FILE")" > "$_TMP/auth"
  chmod 600 "$_TMP/auth"
}

# api METHOD PATH [JSON본문] [대행할 사용자]
#   결과: 본문은 $RESP 파일, HTTP 코드는 $CODE
api() {
  _m=$1; _p=$2; _d=${3:-}; _sudo=${4:-}
  set -- -s -o "$RESP" -w '%{http_code}' -X "$_m" -H "@$_TMP/auth" -H 'Accept: application/json'
  [ -n "$_sudo" ] && set -- "$@" -H "Sudo: $_sudo"
  if [ -n "$_d" ]; then
    printf '%s' "$_d" > "$_TMP/body"
    set -- "$@" -H 'Content-Type: application/json' --data-binary "@$_TMP/body"
  fi
  CODE=$(curl "$@" "$API$_p") || CODE=000
}

# 본문에서 첫 번째 "키":값 꺼내기 (문자열·숫자·불리언)
json_get() {
  grep -o "\"$1\":\(\"[^\"]*\"\|[^,}]*\)" "$RESP" | head -n1 | sed "s/^\"$1\"://; s/^\"//; s/\"\$//"
}

# 조직 팀 이름 → id
team_id() {
  api GET "/orgs/$ORG/teams?limit=50"
  [ "$CODE" = 200 ] || fail "팀 목록 조회 ($CODE)"
  tr '{' '\n' < "$RESP" | grep "\"name\":\"$1\"" | grep -o '"id":[0-9]*' | head -n1 | cut -d: -f2
}
