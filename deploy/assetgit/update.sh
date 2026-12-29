#!/usr/bin/env bash
# assetGit 서버 업데이트 한 번에: 소스를 FTP·git 으로 올린 뒤 실행한다.
#   ./update.sh               (개발 서버) 버전 = 빌드 시각
#   ./update.sh 1.0.0         버전을 정해서 (운용 서버는 꼭 정함)
#   ./update.sh --pull        빌드 전에 git pull --ff-only (소스가 git clone 일 때)
#   ./update.sh --only backend  하나만 빌드(backend | frontend | dbtools). db-tools 는 dbtools 일 때만 올림
#   --yes                     운용 서버에서 확인을 묻지 않음
# 순서: 셸 줄바꿈(CRLF→LF)·실행 권한 정리 → 로그인 방식 확인 → 빌드 → (운용) 플랫폼 DB 백업 → 올림 → db-tools 올림
# 실행 권한이 없으면: bash update.sh
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
say() { echo "== $*"; }
die() { echo "!! $*" >&2; exit 1; }

[ -f .env ] || die ".env 가 없습니다. 처음 설치는 SETUP.md 를 따르세요."

for f in *.sh ops/*.sh setup.vars; do
  [ -f "$f" ] && sed -i 's/\r$//' "$f"
done
chmod +x *.sh ops/*.sh 2>/dev/null || true

args=(); for a in "$@"; do [ "$a" = --yes ] && ASSUME_YES=1 || args+=("$a"); done
set -- ${args[@]+"${args[@]}"}
. ./role.sh

ver="" only=""
while [ $# -gt 0 ]; do
  case "$1" in
    --only) only="${2:-}" ;;
    --pull) ;;
    -*) ;;
    *) [ "${prev:-}" = --only ] || ver="$1" ;;
  esac
  prev="$1"; shift
done
set -- ${args[@]+"${args[@]}"}
[ "$SERVER_ROLE" = prod ] && [ -z "$ver" ] && die "운용 서버는 버전을 정해서 업데이트합니다: ./update.sh 1.0.0 (지금 버전: ./ctl.sh versions)"

banner "업데이트 시작 (버전 ${ver:-빌드 시각}, 지금 $(sed -n 's/^ASSETGIT_VERSION=//p' .env | tail -1))"
confirm_prod "버전 $ver 로 업데이트(빌드 → 플랫폼 DB 백업 → 올림 → db-tools)"
export ASSUME_YES=1        # 한 번 확인했으니 아래 단계는 묻지 않음

if ! grep -q '^ASSETGIT_AUTH_MODE=' .env; then
  echo "ASSETGIT_AUTH_MODE=${AUTH_MODE:-ad}" >> .env
  say ".env 에 ASSETGIT_AUTH_MODE=${AUTH_MODE:-ad} 추가 (setup.vars 의 AUTH_MODE)"
fi
say "로그인 방식: $(sed -n 's/^ASSETGIT_AUTH_MODE=//p' .env | tail -1)"

prev_ver="$(sed -n 's/^ASSETGIT_VERSION=//p' .env | tail -1)"
IN_UPDATE=1 ./build.sh "$@"

if [ "$SERVER_ROLE" = prod ] && [ "$only" != dbtools ]; then
  f="backups/pre-update-from-${prev_ver:-unknown}-$(date +%Y%m%d-%H%M).dump"
  say "플랫폼 DB 백업 → $f"
  docker compose exec -T cms-db pg_dump -U assetcms -d assetcms -Fc > "$f" || { rm -f "$f"; die "백업 실패: 올리지 않음(새 이미지는 빌드됨). cms-db 상태 확인: ./ctl.sh ps"; }
  [ -s "$f" ] || die "백업 파일이 비었습니다: $f"
fi

if [ "$only" != dbtools ]; then ./up.sh; fi

if [ -z "$only" ] || [ "$only" = dbtools ]; then
  ./ctl.sh dbtools
else
  say "db-tools 는 빌드하지 않아 올리지 않음"
fi
banner "업데이트 끝: ${prev_ver:--} → $(sed -n 's/^ASSETGIT_VERSION=//p' .env | tail -1). 상태: ./ctl.sh ps · 되돌리기: ./ctl.sh rollback ${prev_ver:-<이전 버전>}"
