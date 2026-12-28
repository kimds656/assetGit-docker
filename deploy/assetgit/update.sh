#!/usr/bin/env bash
# assetGit 서버 업데이트 한 번에: 소스를 FTP·git 으로 올린 뒤 실행한다.
#   ./update.sh               셸 줄바꿈(CRLF→LF)·실행 권한 정리 → 로그인 방식 확인 → 빌드·올림(./build.sh --up) → db-tools 올림
#   ./update.sh --pull        빌드 전에 git pull --ff-only (소스가 git clone 일 때)
#   ./update.sh 0.2.0         버전을 정해서(빼면 빌드 시각)
#   ./update.sh --only backend  하나만 빌드(backend | frontend | dbtools). db-tools 는 dbtools 일 때만 올림
# 실행 권한이 없으면: bash update.sh
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
say() { echo "== $*"; }
die() { echo "!! $*" >&2; exit 1; }

[ -f .env ] || die ".env 가 없습니다. 처음 설치는 SETUP.md 를 따르세요."

say "셸 줄바꿈·실행 권한 정리"
for f in *.sh ops/*.sh setup.vars; do
  [ -f "$f" ] && sed -i 's/\r$//' "$f"
done
chmod +x *.sh ops/*.sh 2>/dev/null || true

if ! grep -q '^ASSETGIT_AUTH_MODE=' .env; then
  mode="$(. ./setup.vars 2>/dev/null; echo "${AUTH_MODE:-ad}")"
  echo "ASSETGIT_AUTH_MODE=$mode" >> .env
  say ".env 에 ASSETGIT_AUTH_MODE=$mode 추가 (setup.vars 의 AUTH_MODE)"
fi
say "로그인 방식: $(sed -n 's/^ASSETGIT_AUTH_MODE=//p' .env | tail -1)"

./build.sh --up "$@"

only=""
args=("$@")
for i in "${!args[@]}"; do
  [ "${args[$i]}" = --only ] && only="${args[$((i + 1))]:-}"
done
if [ -z "$only" ] || [ "$only" = dbtools ]; then
  ./ctl.sh dbtools
else
  say "db-tools 는 빌드하지 않아 올리지 않음"
fi
say "업데이트 끝. 상태: ./ctl.sh ps · 되돌리기: ./ctl.sh rollback <이전 버전>"
