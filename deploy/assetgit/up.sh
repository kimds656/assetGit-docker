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
for f in secrets/assetgit_db_password secrets/gitea_db_password secrets/master_key certs/server.crt certs/truststore.p12; do
  [ -s "$f" ] || { echo "!! $f 가 없습니다. 처음 설치면 bash dev_install.sh (운용 서버 bash mng_install.sh <버전>)." >&2; exit 1; }
done
if [ -d data/cms-db ] && [ ! -d data/assetgit-db ]; then
  echo "!! 예전 이름의 플랫폼 DB 폴더 data/cms-db 가 있습니다(지금 이름 data/assetgit-db, DB assetgit). 그대로 올리면 빈 DB 로 시작합니다." >&2
  echo "   데이터가 없는 새 설치면: ./down.sh && rm -rf data/cms-db secrets/cms_db_password 뒤 다시 실행" >&2
  exit 1
fi
secrets_owner || exit 1     # backend(app 사용자)가 비밀값을 읽을 수 있게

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
  echo "== backend 시작 기다림(최대 5분)"
  ok=""
  for i in $(seq 60); do
    log="$(docker compose logs --since 10m backend 2>&1 || true)"
    if grep -q "Started AssetGitApplication" <<<"$log"; then ok=1; echo "== backend 시작 완료"; break; fi
    if grep -q "APPLICATION FAILED" <<<"$log"; then ok=0; break; fi
    sleep 5
  done
fi
docker compose --profile runner ps
case "${ok-1}" in
  1) banner "화면: https://${SERVER_HOST:-<서버>}:${HTTPS_PORT:-443}" ;;
  0) echo "!! backend 시작 실패: ./ctl.sh logs backend" >&2; exit 1 ;;
  *) echo "!! 5분이 지나도 backend 가 시작되지 않았습니다: ./ctl.sh logs backend" >&2; exit 1 ;;
esac
