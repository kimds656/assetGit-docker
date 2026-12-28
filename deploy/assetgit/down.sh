#!/usr/bin/env bash
# assetGit 서버 내리기. 컨테이너만 멈추고 지운다 — data/·secrets/·backups/·이미지는 그대로라 ./up.sh 로 다시 이어진다.
#   ./down.sh            모두 내림(실행기 포함)
#   ./down.sh backend    한 서비스만 멈춤(예: backend, web)
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
[ -f .env ] || { echo "!! .env 가 없습니다(올라간 적 없음)." >&2; exit 1; }

if [ $# -gt 0 ]; then
  docker compose stop "$@"
  docker compose ps
else
  docker compose --profile runner down
  echo "== 모두 내림. 다시 올리기: ./up.sh"
fi
