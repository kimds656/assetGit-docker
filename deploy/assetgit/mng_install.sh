#!/usr/bin/env bash
# assetGit 운용 서버 — 최초 설치(한 번). 개발 서버에서 확인한 소스를 FTP 로 올린 뒤 이것만 실행한다. 이후 반영은 mng_update.sh
#   bash mng_install.sh 1.0.0          버전 필수. 실행 전 yes 확인
# 1) .env 를 .env_mng.sample 로 새로 만든다(cp -f, chmod 600). 견본에 <...> 가 남아 있으면 멈춘다. 지금 .env 가 개발 서버용이면 멈춘다.
# 2) install.sh: 빌드 → secrets·certs·data → Gitea·서비스 토큰 → 올림 → 첫 관리자 → platform 조직·db-tools
#    중간에 멈추면 고친 뒤 같은 명령을 다시 실행한다(된 단계는 건너뜀).
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
sed -i 's/\r$//' *.sh 2>/dev/null || true; chmod +x *.sh 2>/dev/null || true
. ./role.sh
env_from_sample prod
exec bash ./install.sh "$@"
