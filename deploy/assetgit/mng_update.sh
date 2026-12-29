#!/usr/bin/env bash
# assetGit 운용 서버 업데이트 — 개발 서버에서 확인한 소스를 FTP 로 올린 뒤 이것만 실행한다.
#   bash mng_update.sh 1.0.1         버전 필수. 실행 전 yes 확인, 올리기 직전 플랫폼 DB 백업
#   bash mng_update.sh 1.0.1 --yes   확인 없이(자동 실행 때만)
# 1) .env 를 매번 .env_mng.sample 로 새로 만든다(cp -f, chmod 600). 운용 서버 설정은 PC 의 .env_mng.sample 에서 고쳐 FTP 로 올린다.
#    지금 돌고 있는 버전(ASSETGIT_VERSION)만 이어 받고, 덮기 전 .env 는 .env.bak 으로 남긴다.
#    견본에 <...> 값이 남아 있으면 update.sh 가 멈추고 그 줄을 알려 준다.
# 2) 지금 .env 가 개발 서버용(SERVER_ROLE=dev)이면 덮지 않고 멈춘다 — 개발 서버는 dev_update.sh
# 3) update.sh 실행: 빌드 → 플랫폼 DB 백업 → 올림 → db-tools
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
SAMPLE=.env_mng.sample

sed -i 's/\r$//' *.sh "$SAMPLE" 2>/dev/null || true
chmod +x *.sh 2>/dev/null || true
[ -f "$SAMPLE" ] || { echo "!! $SAMPLE 가 없습니다. FTP 로 올리세요." >&2; exit 1; }

ver=""
if [ -f .env ]; then
  sed -i 's/\r$//' .env
  have="$(sed -n 's/^SERVER_ROLE=\([a-z]*\).*/\1/p' .env | tail -1)"
  if [ "${have:-dev}" != prod ]; then
    echo "!! 이 서버의 .env 는 SERVER_ROLE=${have:-dev} 입니다(개발 서버). 덮지 않습니다 — 개발 서버는 dev_update.sh" >&2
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
