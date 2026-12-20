#!/bin/sh
# 운영 스크립트용 관리자 토큰 발급 → secrets/admin_token (권한 600)
#   사용: ops/00-admin-token.sh <관리자 아이디>
#   토큰은 화면에 출력하지 않는다. 작업이 끝나면 ops/99-revoke-admin-token.sh 로 폐기한다.
set -eu
OPS_DIR=$(cd "$(dirname "$0")" && pwd)
BASE_DIR=$(cd "$OPS_DIR/.." && pwd)
ADMIN_USER=${1:?사용: $0 <관리자 아이디>}
F="$BASE_DIR/secrets/admin_token"
NAME="ops-$(date +%Y%m%d%H%M)"

[ -s "$F" ] && { echo "이미 있습니다: $F  (폐기 후 다시: ops/99-revoke-admin-token.sh)"; exit 1; }

install -m 600 /dev/null "$F"
if docker exec -u 1000 gitea gitea admin user generate-access-token \
     --username "$ADMIN_USER" --token-name "$NAME" --scopes all --raw > "$F"; then
  [ -s "$F" ] || { rm -f "$F"; echo "토큰이 비었습니다"; exit 1; }
  printf '%s\n' "$NAME" > "$F.name"; chmod 600 "$F.name"
  echo "발급 완료: $F (토큰 이름 $NAME)"
else
  rm -f "$F"; echo "발급 실패"; exit 1
fi
