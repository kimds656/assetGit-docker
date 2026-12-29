#!/usr/bin/env bash
# assetGit 서버 내리기(중지). 컨테이너만 멈추고 지운다 — data/·secrets/·backups/·이미지는 그대로라 ./up.sh 로 다시 이어진다.
#   ./down.sh            모두 내림(실행기 포함)
#   ./down.sh backend    한 서비스만 멈춤(예: backend, web)
#   --yes                운용 서버에서 확인을 묻지 않음
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
args=(); for a in "$@"; do [ "$a" = --yes ] && ASSUME_YES=1 || args+=("$a"); done
set -- ${args[@]+"${args[@]}"}
. ./role.sh
[ -f .env ] || { echo "!! .env 가 없습니다(올라간 적 없음)." >&2; exit 1; }

banner "내림: ${*:-모두}"
confirm_prod "내림(${*:-모두}) — 그동안 사용자가 접속할 수 없음"
if [ $# -gt 0 ]; then
  docker compose stop "$@"
  docker compose ps
else
  docker compose --profile runner down
  echo "== 모두 내림. 다시 올리기: ./up.sh"
fi
