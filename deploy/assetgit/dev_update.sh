#!/usr/bin/env bash
# assetGit 개발 서버 — 이후 반영(업데이트). FTP 로 소스를 올린 뒤 이것만 실행한다. 처음 설치는 dev_install.sh
#   bash dev_update.sh                 버전 = 빌드 시각
#   bash dev_update.sh 0.2.0           버전을 정해서
#   bash dev_update.sh --only backend  하나만(backend | frontend | dbtools)
# 1) .env 를 매번 .env_dev.sample 로 새로 만든다(cp -f, chmod 600). 지금 버전만 이어 받고 이전 .env 는 .env.bak.
#    개발 서버 설정은 PC 의 .env_dev.sample 에서 고쳐 FTP 로 올린다. 지금 .env 가 운용 서버용이면 멈춘다.
# 2) update.sh: 빌드 → 기존 컨테이너 내림 → 올림 → db-tools
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
sed -i 's/\r$//' *.sh 2>/dev/null || true; chmod +x *.sh 2>/dev/null || true
. ./role.sh
env_from_sample dev
exec bash ./update.sh "$@"
