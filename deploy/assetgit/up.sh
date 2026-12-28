#!/usr/bin/env bash
# assetGit 서버 올리기. 데이터(data/)·비밀값(secrets/)은 그대로 이어서 쓴다.
#   ./up.sh            assetGit·Gitea·DB·백업 모두 올림
#   ./up.sh runner     실행기(DB 워크플로)까지 올림
#   ./up.sh backend    한 서비스만 올림(예: backend, web, gitea)
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
[ -f .env ] || { echo "!! .env 가 없습니다. SETUP.md 3단계부터 하세요." >&2; exit 1; }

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
    docker compose logs --since 10m backend 2>&1 | grep -q "APPLICATION FAILED" && { echo "!! backend 시작 실패: docker compose logs --tail 100 backend" >&2; break; }
    sleep 5
  done
fi
docker compose --profile runner ps
port=$(sed -n 's/^HTTPS_PORT=//p' .env | tail -1)
echo "== 화면: https://<서버>:${port:-443}"
