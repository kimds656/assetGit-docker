#!/usr/bin/env bash
# assetGit 개발 서버 업데이트 — FTP 로 소스를 올린 뒤 이것만 실행한다.
#   bash dev_update.sh               버전 = 빌드 시각
#   bash dev_update.sh 0.2.0         버전을 정해서
#   bash dev_update.sh --only backend  하나만(backend | frontend | dbtools)
# 1) .env 를 매번 .env_dev.sample 로 새로 만든다(cp -f, chmod 600). 개발 서버 설정은 PC 의 .env_dev.sample 에서 고쳐 FTP 로 올린다.
#    지금 돌고 있는 버전(ASSETGIT_VERSION)만 이어 받고, 덮기 전 .env 는 .env.bak 으로 남긴다.
# 2) 지금 .env 가 운용 서버용(SERVER_ROLE=prod)이면 덮지 않고 멈춘다 — 운용 서버는 mng_update.sh
# 3) update.sh 실행: 빌드 → 올림 → db-tools
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
SAMPLE=.env_dev.sample

sed -i 's/\r$//' *.sh "$SAMPLE" 2>/dev/null || true
chmod +x *.sh 2>/dev/null || true
[ -f "$SAMPLE" ] || { echo "!! $SAMPLE 가 없습니다. FTP 로 올리세요." >&2; exit 1; }

ver=""
if [ -f .env ]; then
  sed -i 's/\r$//' .env
  have="$(sed -n 's/^SERVER_ROLE=\([a-z]*\).*/\1/p' .env | tail -1)"
  if [ "${have:-dev}" != dev ]; then
    echo "!! 이 서버의 .env 는 SERVER_ROLE=$have 입니다(운용 서버). 덮지 않습니다 — 운용 서버는 mng_update.sh" >&2
    exit 1
  fi
  ver="$(sed -n 's/^ASSETGIT_VERSION=\([^[:space:]#]*\).*/\1/p' .env | tail -1)"
  cp -f .env .env.bak
fi

cp -f "$SAMPLE" .env && chmod 600 .env
if [ -n "$ver" ]; then
  sed -i -E "s|^ASSETGIT_VERSION=[^[:space:]#]*|ASSETGIT_VERSION=$ver|" .env
fi
echo "== .env 새로 만듦($SAMPLE${ver:+, 지금 버전 $ver 이어 받음}${ver:+, 이전 .env → .env.bak})"

exec bash ./update.sh "$@"
