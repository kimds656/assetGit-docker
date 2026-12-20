#!/bin/sh
# 운영 스크립트용 관리자 토큰 폐기 (Gitea 에서 삭제 + 파일 삭제)
#   사용: ops/99-revoke-admin-token.sh <관리자 아이디>
. "$(dirname "$0")/lib.sh"
ADMIN_USER=${1:?사용: $0 <관리자 아이디>}
need_token
NAME=$(cat "$TOKEN_FILE.name" 2>/dev/null || true)
[ -n "$NAME" ] || fail "토큰 이름 파일이 없습니다: $TOKEN_FILE.name (웹 화면 → 설정 → 애플리케이션에서 직접 삭제)"

# 토큰 삭제 API 는 Gitea 가 기본 인증을 요구할 수 있다 → 실패하면 웹 화면에서 삭제
api DELETE "/users/$ADMIN_USER/tokens/$NAME"
case "$CODE" in
  204) ok "Gitea 에서 토큰 $NAME 삭제" ;;
  *)   log "  [안내] API 삭제 실패($CODE). 웹 화면 → 설정 → 애플리케이션에서 '$NAME' 을 삭제하세요." ;;
esac
rm -f "$TOKEN_FILE" "$TOKEN_FILE.name"
ok "파일 삭제"
