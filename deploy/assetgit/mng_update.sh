#!/usr/bin/env bash
# assetGit 운용 서버 — 이후 반영(업데이트). 개발 서버에서 확인한 소스를 FTP 로 올린 뒤 이것만 실행한다. 처음 설치는 mng_install.sh
#   bash mng_update.sh 1.0.1           버전 필수. 실행 전 yes 확인, 올리기 직전 플랫폼 DB 백업
#   bash mng_update.sh 1.0.1 --yes     확인 없이(자동 실행 때만)
# 1) .env 를 매번 .env_mng.sample 로 새로 만든다(cp -f, chmod 600). 지금 버전만 이어 받고 이전 .env 는 .env.bak.
#    운용 서버 설정은 PC 의 .env_mng.sample 에서 고쳐 FTP 로 올린다. 지금 .env 가 개발 서버용이면 멈춘다.
# 2) update.sh: 빌드 → 플랫폼 DB 백업 → 기존 컨테이너 내림 → 올림 → db-tools
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
sed -i 's/\r$//' *.sh 2>/dev/null || true; chmod +x *.sh 2>/dev/null || true
. ./role.sh
env_from_sample prod
exec bash ./update.sh "$@"
