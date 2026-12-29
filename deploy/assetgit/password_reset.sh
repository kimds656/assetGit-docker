#!/usr/bin/env bash
# 비밀번호 초기화(로컬 계정) — 관리자도 로그인할 수 없을 때 서버에서. 터미널에서 실행.
#   아이디 또는 이메일을 묻고, 새 비밀번호를 두 번 받아 바꾼다. 비밀번호는 화면·로그·파일에 남기지 않는다.
#   AD 계정은 AD 에서 바꾼다. 다른 사람의 비밀번호는 화면(관리 → 사용자 → Edit)에서 바꿔도 된다.
#   5번 틀려 잠겼으면 15분 뒤 풀린다(바로 풀려면 docker compose restart assetgit-backend).
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
die() { echo "!! $*" >&2; exit 1; }
. ./role.sh
need_env
{ true </dev/tty; } 2>/dev/null || die "입력을 받으므로 터미널에서 실행하세요: bash password_reset.sh"
[ -n "$(docker compose ps -q assetgit-db 2>/dev/null)" ] || die "assetgit-db 가 떠 있지 않습니다: ./up.sh"
psql_() { docker compose exec -T assetgit-db psql -q -v ON_ERROR_STOP=1 -U assetgit -d assetgit "$@"; }
banner "비밀번호 초기화"

echo "로컬 계정:"
psql_ -tA -F ' | ' -c "SELECT login_name, coalesce(email,'-'), status FROM scm_user WHERE source='LOCAL' ORDER BY login_name" | sed 's/^/  - /'
read -r -p "아이디 또는 이메일: " WHO </dev/tty
[ -n "$WHO" ] || die "비었습니다"
[[ "$WHO" =~ ^[A-Za-z0-9._@+-]+$ ]] || die "아이디·이메일 형식이 아닙니다"
LOGIN="$(psql_ -tA -v who="$WHO" <<'SQL'
SELECT login_name FROM scm_user
 WHERE source = 'LOCAL' AND (login_name = lower(:'who') OR lower(email) = lower(:'who'));
SQL
)"
[ -n "$LOGIN" ] || die "로컬 계정이 없습니다: $WHO (AD 계정은 AD 에서 바꿉니다)"
[ "$(printf '%s\n' "$LOGIN" | wc -l)" -eq 1 ] || die "같은 이메일 계정이 여럿입니다. 아이디로 다시: $(echo $LOGIN)"
echo "대상: $LOGIN"

read -rs -p "새 비밀번호(10~72자, 영문+숫자): " PW </dev/tty; echo
read -rs -p "한 번 더: " PW2 </dev/tty; echo
[ "$PW" = "$PW2" ] || die "두 비밀번호가 다릅니다"
[ ${#PW} -ge 10 ] && [ ${#PW} -le 72 ] && [[ $PW =~ [A-Za-z] ]] && [[ $PW =~ [0-9] ]] \
  || die "비밀번호는 10~72자, 영문과 숫자를 섞을 것"
Q=${PW//\\/\\\\}; Q=${Q//\'/\'\'}
{ printf "\\\\set pw '%s'\n" "$Q"; cat <<'SQL'; } | psql_ -v login="$LOGIN"
CREATE EXTENSION IF NOT EXISTS pgcrypto;
UPDATE scm_user SET password_hash = '{bcrypt}' || crypt(:'pw', gen_salt('bf', 10))
 WHERE login_name = :'login' AND source = 'LOCAL';
DROP EXTENSION pgcrypto;
INSERT INTO scm_audit_log (actor, action, target) VALUES ('server-shell', 'PASSWORD_RESET', :'login');
SQL
unset PW PW2 Q
banner "$LOGIN 비밀번호를 바꿨습니다 — 아이디 또는 이메일로 로그인"
