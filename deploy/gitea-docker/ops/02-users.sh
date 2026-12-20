#!/bin/sh
# A3-2. 사용자 만들기 + 팀에 넣기 (ops/users.txt 기준, 이미 있으면 팀만 맞춤)
#   사용: ops/02-users.sh [명단파일]
#
#   - 새 사용자는 무작위 임시 비밀번호 + 첫 로그인 때 변경 강제.
#   - 임시 비밀번호는 이 화면에 한 번만 보인다. 본인에게 직접 전달하고 파일·메신저에 남기지 않는다.
#   - 포털(AD 로그인)이 생기면 포털이 같은 API(POST /admin/users)로 대신한다.
. "$(dirname "$0")/lib.sh"
need_token
LIST=${1:-$OPS_DIR/users.txt}
[ -s "$LIST" ] || fail "명단 파일이 없습니다: $LIST (users.txt.example 참고)"

gen_pw() {
  # 정책: 8자 이상, 소문자·숫자·특수문자
  printf '%s%s' "$(tr -dc 'a-z0-9' < /dev/urandom | head -c 14)" '#7k'
}

grep -v '^[[:space:]]*#' "$LIST" | grep -v '^[[:space:]]*$' | while read -r U EMAIL TEAMS _rest; do
  log "사용자 $U"
  case "$U" in *[!a-z0-9_]*) fail "아이디는 영문 소문자·숫자·_ 만: $U" ;; esac

  api GET "/users/$U"
  if [ "$CODE" = 200 ]; then
    skip "이미 있음"
  else
    PW=$(gen_pw)
    api POST "/admin/users" "{\"username\":\"$U\",\"email\":\"$EMAIL\",\"password\":\"$PW\",\"must_change_password\":true,\"send_notify\":false,\"visibility\":\"private\",\"source_id\":0,\"login_name\":\"$U\"}"
    [ "$CODE" = 201 ] || fail "사용자 생성 ($CODE)"
    ok "생성 — 임시 비밀번호: $PW   (본인에게 직접 전달)"
    PW=
  fi

  for T in $(printf '%s' "$TEAMS" | tr ',' ' '); do
    TID=$(team_id "$T")
    [ -n "$TID" ] || fail "팀이 없습니다: $T (01-org-teams.sh 먼저)"
    api PUT "/teams/$TID/members/$U"
    [ "$CODE" = 204 ] || fail "팀 $T 에 넣기 ($CODE)"
    ok "팀 $T"
  done
done
