#!/usr/bin/env bash
# 관리자(PORTAL_ADMIN) 만들기 — 최초 설치 때 install.sh 가 부르고, 따로 실행해도 된다(SETUP.md 8단계). 터미널에서 실행.
#   ASSETGIT_AUTH_MODE=accounts: 아이디·Gitea 아이디·이메일·비밀번호를 묻고 계정을 만든다(이미 있는 아이디면 관리자 권한만 더함)
#   ASSETGIT_AUTH_MODE=ad      : 먼저 브라우저로 본인 AD 계정 로그인('가입 대기') → 실행하면 대기 중인 사람을 보여 주고, 고른 사람을 승인·관리자로
# 두 방식 모두 같은 아이디의 Gitea 계정도 만든다. 다음 사람부터는 화면(관리 → 사용자)에서 한다.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
die() { echo "!! $*" >&2; exit 1; }
. ./role.sh
need_env
{ true </dev/tty; } 2>/dev/null || die "입력을 받으므로 터미널에서 실행하세요: ./admin_add.sh"
[ -n "$(docker compose ps -q assetgit-db 2>/dev/null)" ] || die "assetgit-db 가 떠 있지 않습니다: ./up.sh"
ask() { local a; read -r -p "$1${2:+ [$2]}: " a </dev/tty; printf '%s' "${a:-${2:-}}"; }
psql_() { docker compose exec -T assetgit-db psql -q -v ON_ERROR_STOP=1 -U assetgit -d assetgit "$@"; }
mode="${ASSETGIT_AUTH_MODE:-ad}"
banner "관리자 만들기 (로그인 방식 $mode)"

if [ "$mode" = ad ]; then
  pending="$(psql_ -tA -c "SELECT login_name FROM scm_user WHERE status='PENDING' ORDER BY user_id")"
  [ -n "$pending" ] || die "가입 대기 중인 사람이 없습니다. 먼저 브라우저로 본인 AD 계정에 로그인하세요"
  echo "가입 대기:"; echo "$pending" | sed 's/^/  - /'
fi

LOGIN="$(ask "로그인 아이디")"
[ -n "$LOGIN" ] || die "아이디가 비었습니다"
if [ "$mode" = ad ]; then
  echo "$pending" | grep -Fx "$LOGIN" >/dev/null || die "가입 대기 목록에 없는 아이디: $LOGIN"
else
  [[ "$LOGIN" =~ ^[a-z][a-z0-9._-]*$ ]] || die "아이디는 영문 소문자로 시작, 소문자·숫자·. _ - 만"
fi
GITEA_ID="$(ask "Gitea 아이디(= 스키마 아이디, 나중에 못 바꿈)" "$(printf '%s' "$LOGIN" | tr 'A-Z' 'a-z')")"
[[ "$GITEA_ID" =~ ^[a-z][a-z0-9._-]*$ ]] || die "Gitea 아이디는 영문 소문자로 시작, 소문자·숫자·. _ - 만"
EMAIL="$(ask "이메일")"
[[ "$EMAIL" =~ ^[^@[:space:]]+@[^@[:space:]]+$ ]] || die "이메일 형식이 아닙니다"

if [ "$mode" = ad ]; then
  psql_ -v login="$LOGIN" -v gid="$GITEA_ID" -v mail="$EMAIL" <<'SQL'
UPDATE scm_user SET status='ACTIVE', gitea_username=:'gid', email=:'mail',
       approved_by='bootstrap', approved_at=now()
 WHERE login_name=:'login' AND status='PENDING';
INSERT INTO scm_user_role(user_id, role)
SELECT user_id, 'PORTAL_ADMIN' FROM scm_user WHERE login_name=:'login'
ON CONFLICT DO NOTHING;
SELECT login_name, gitea_username, status FROM scm_user WHERE login_name=:'login';
SQL
else
  read -rs -p "비밀번호(10~72자, 영문+숫자): " PW </dev/tty; echo
  read -rs -p "한 번 더: " PW2 </dev/tty; echo
  [ "$PW" = "$PW2" ] || die "두 비밀번호가 다릅니다"
  [ ${#PW} -ge 10 ] && [ ${#PW} -le 72 ] && [[ $PW =~ [A-Za-z] ]] && [[ $PW =~ [0-9] ]] \
    || die "비밀번호는 10~72자, 영문과 숫자를 섞을 것"
  Q=${PW//\\/\\\\}; Q=${Q//\'/\'\'}
  { printf "\\\\set pw '%s'\n" "$Q"; cat <<'SQL'; } | psql_ -v login="$LOGIN" -v gid="$GITEA_ID" -v mail="$EMAIL"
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
  unset PW PW2 Q
fi

# 포털 관리자 = Gitea 사이트 관리자(팀 구성과 상관없이 모든 조직·저장소를 본다)
if docker exec -u 1000 gitea gitea admin user list | awk '{print $2}' | grep -Fx "$GITEA_ID" >/dev/null; then
  [ -s secrets/gitea_service_token ] || die "secrets/gitea_service_token 이 없습니다(설치 3단계)"
  code="$(curl -s -o /dev/null -w '%{http_code}' -X PATCH \
    -H @<(printf 'Authorization: token %s\n' "$(cat secrets/gitea_service_token)") -H 'Content-Type: application/json' \
    -d "{\"login_name\":\"$GITEA_ID\",\"source_id\":0,\"admin\":true}" \
    "http://127.0.0.1:${GITEA_HTTP_PORT:-3000}/api/v1/admin/users/$GITEA_ID")"
  [ "$code" = 200 ] || die "Gitea 사이트 관리자 지정 실패(HTTP $code): $GITEA_ID"
  echo "   그대로 Gitea 계정 $GITEA_ID (사이트 관리자로 지정)"
else
  docker exec -u 1000 gitea gitea admin user create --username "$GITEA_ID" \
    --email "$EMAIL" --random-password --must-change-password=false --admin >/dev/null
  echo "   만듦   Gitea 계정 $GITEA_ID (사이트 관리자)"
fi
banner "관리자 $LOGIN 준비 끝 — https://${SERVER_HOST}:${HTTPS_PORT:-443} 에 로그인하면 머리글에 관리 메뉴가 보인다"
