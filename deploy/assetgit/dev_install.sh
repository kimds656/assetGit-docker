#!/usr/bin/env bash
# assetGit 개발 서버 — 최초 설치(한 번). FTP 로 소스를 올린 뒤 이것만 실행한다. 이후 반영은 dev_update.sh
#   bash dev_install.sh                버전 = 빌드 시각(이미 빌드한 이미지가 있으면 그 버전을 씀)
#   bash dev_install.sh 0.1.0          버전을 정해서
# 1) .env 를 .env_dev.sample 로 새로 만든다(cp -f, chmod 600). 지금 .env 가 운용 서버용이면 멈춘다.
# 2) install.sh: 빌드 → secrets·certs·data → Gitea·서비스 토큰 → 올림 → 첫 관리자 → platform 조직·db-tools
#    중간에 멈추면 고친 뒤 같은 명령을 다시 실행한다(된 단계는 건너뜀).
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
sed -i 's/\r$//' *.sh 2>/dev/null || true; chmod +x *.sh 2>/dev/null || true
. ./role.sh
env_from_sample dev
exec bash ./install.sh "$@"
