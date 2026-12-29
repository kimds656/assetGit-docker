#!/usr/bin/env bash
# assetGit 서버 업데이트 한 번에: 바뀐 소스를 FTP 로 올린 뒤 실행한다.
#   개발 서버: bash update.sh              버전 = 빌드 시각
#   운용 서버: bash update.sh 1.0.0        버전을 꼭 정함(개발 서버에서 확인한 소스만)
#   --only backend   하나만 빌드(backend | frontend | dbtools). db-tools 는 dbtools·전체일 때만 올림
#   --yes            운용 서버에서 확인을 묻지 않음
# 순서: 셸 줄바꿈(CRLF→LF)·실행 권한 정리 → 빌드 → (운용) 플랫폼 DB 백업 → 기존 컨테이너 내림(./down.sh) → 올림 → db-tools 올림
# 빌드가 실패하면 내리지 않으므로 돌고 있는 버전은 그대로다. 실행기가 떠 있었으면 다시 올릴 때 함께 올린다.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
say() { echo "== $*"; }
die() { echo "!! $*" >&2; exit 1; }

# FTP 로 올리며 CRLF 가 섞였을 수 있으므로 먼저 정리
for f in *.sh ops/*.sh .env; do [ -f "$f" ] && sed -i 's/\r$//' "$f"; done
chmod +x *.sh ops/*.sh 2>/dev/null || true

args=(); for a in "$@"; do [ "$a" = --yes ] && ASSUME_YES=1 || args+=("$a"); done
set -- ${args[@]+"${args[@]}"}
. ./role.sh
need_env
if [ ! -s secrets/master_key ]; then
  [ "$SERVER_ROLE" = prod ] && die "아직 설치하지 않은 서버입니다. 최초 설치: bash mng_install.sh <버전>"
  die "아직 설치하지 않은 서버입니다. 최초 설치: bash dev_install.sh"
fi

ver="" only="" prev=""
for a in "$@"; do
  if [ "$prev" = --only ]; then only="$a"
  elif [[ "$a" != -* ]]; then ver="$a"; fi
  prev="$a"
done
[ "$SERVER_ROLE" = prod ] && [ -z "$ver" ] && die "운용 서버는 버전을 정해서 업데이트합니다: bash update.sh 1.0.0 (지금 버전: ./ctl.sh versions)"

prev_ver="${ASSETGIT_VERSION:-}"
banner "업데이트 시작 (버전 ${ver:-빌드 시각}, 지금 ${prev_ver:--}, 로그인 방식 ${ASSETGIT_AUTH_MODE:-ad})"
confirm_prod "버전 $ver 로 업데이트(빌드 → 플랫폼 DB 백업 → 올림 → db-tools)"
export ASSUME_YES=1        # 한 번 확인했으니 아래 단계는 묻지 않음

IN_UPDATE=1 ./build.sh "$@"

if [ "$SERVER_ROLE" = prod ] && [ "$only" != dbtools ]; then
  install -d backups
  f="backups/pre-update-from-${prev_ver:-unknown}-$(date +%Y%m%d-%H%M).dump"
  say "플랫폼 DB 백업 → $f"
  docker compose exec -T assetgit-db pg_dump -U assetgit -d assetgit -Fc > "$f" \
    || { rm -f "$f"; die "백업 실패: 올리지 않음(새 이미지는 빌드됨). assetgit-db 상태: ./ctl.sh ps"; }
  [ -s "$f" ] || die "백업 파일이 비었습니다: $f"
fi

if [ "$only" != dbtools ]; then
  runner=""
  [ -n "$(docker compose --profile runner ps -q runner-build runner-db 2>/dev/null)" ] && runner=runner
  if [ -n "$(docker compose --profile runner ps -q 2>/dev/null)" ]; then
    say "기존 컨테이너 내림"
    ./down.sh
  fi
  ./up.sh $runner
fi

if [ -z "$only" ] || [ "$only" = dbtools ]; then
  ./ctl.sh dbtools
else
  say "db-tools 는 빌드하지 않아 올리지 않음"
fi
. ./role.sh
banner "업데이트 끝: ${prev_ver:--} → ${ASSETGIT_VERSION:-}. 상태 ./ctl.sh ps · 되돌리기 ./ctl.sh rollback ${prev_ver:-<이전 버전>}"
