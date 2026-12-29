#!/usr/bin/env bash
# assetGit 서버 올리기(시작). 데이터(data/)·비밀값(secrets/)은 그대로 이어서 쓴다.
#   ./up.sh            assetGit·Gitea·DB·백업 모두 올림
#   ./up.sh runner     실행기(DB 워크플로)까지 올림
#   ./up.sh backend    한 서비스만 올림(예: backend, web, gitea)
#   --yes              운용 서버에서 확인을 묻지 않음
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
args=(); for a in "$@"; do [ "$a" = --yes ] && ASSUME_YES=1 || args+=("$a"); done
set -- ${args[@]+"${args[@]}"}
. ./role.sh
need_env
for f in secrets/cms_db_password secrets/gitea_db_password secrets/master_key certs/server.crt certs/truststore.p12; do
  [ -s "$f" ] || { echo "!! $f 가 없습니다. 처음 설치면 먼저 ./init.sh 를 실행하세요(SETUP.md 4단계: secrets·certs·data)." >&2; exit 1; }
done

banner "올림: ${*:-모두} (버전 ${ASSETGIT_VERSION:-})"
confirm_prod "올림(${*:-모두})"
if [ "${1:-}" = runner ]; then
  docker compose --profile runner up -d
elif [ $# -gt 0 ]; then
  docker compose up -d "$@"
else
  docker compose up -d
fi

# backend 가 뜰 때까지 기다림(최대 5분)
if [ $# -eq 0 ] || [ "${1:-}" = runner ] || [[ " $* " == *" backend "* ]]; then
  echo "== backend 시작 기다림"
  for i in $(seq 60); do
    docker compose logs --since 10m backend 2>&1 | grep -q "Started AssetGitApplication" && { echo "== backend 시작 완료"; break; }
    docker compose logs --since 10m backend 2>&1 | grep -q "APPLICATION FAILED" && { echo "!! backend 시작 실패: ./ctl.sh logs backend" >&2; break; }
    sleep 5
  done
fi
docker compose --profile runner ps
banner "화면: https://${SERVER_HOST:-<서버>}:${HTTPS_PORT:-443}"
