#!/usr/bin/env bash
# assetGit 서버에서 컴파일·이미지 빌드. 소스는 $SRC(기본 /data/assetGit-docker) — git pull 또는 FTP 로 먼저 갱신해 둔다.
#   ./build.sh                 버전 = 지금 시각(yyyyMMdd-HHmm). backend·frontend 이미지 + db-tools.jar  (개발 서버만)
#   ./build.sh 0.2.0           버전을 정해서 (운용 서버는 꼭 정함, 이미 있는 버전은 다시 빌드하지 않음)
#   ./build.sh --pull          빌드 전에 git pull --ff-only (소스가 git clone 일 때)
#   ./build.sh --up            빌드 뒤 바로 올림(./up.sh)
#   ./build.sh --only backend  하나만(backend | frontend | dbtools). 다른 쪽은 지금 이미지에 새 버전 이름을 붙인다
#   옵션은 섞어 쓴다: ./build.sh --pull --up
# 빌드가 끝나면 .env·setup.vars 의 ASSETGIT_VERSION 을 새 버전으로 바꾼다. 이전 버전 이미지는 남으므로 ./ctl.sh rollback <버전> 으로 되돌린다.
# 빌드 중 실패하면 버전을 바꾸지 않는다(지금 돌고 있는 것은 그대로).
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
args=(); for a in "$@"; do [ "$a" = --yes ] && ASSUME_YES=1 || args+=("$a"); done
set -- ${args[@]+"${args[@]}"}
. ./role.sh                           # setup.vars 와 서버 구분(SERVER_ROLE)
DEPLOY="$(pwd)"                       # setup.vars 의 DEPLOY 보다 이 스크립트 위치를 따른다
SRC="${SRC:-$(cd ../.. && pwd)}"
IMAGE_PATH="${IMAGE_PATH:-platform}"

say() { echo "== $*"; }
die() { echo "!! $*" >&2; exit 1; }

V="" PULL=0 UP=0 ONLY=""
while [ $# -gt 0 ]; do
  case "$1" in
    --pull) PULL=1 ;;
    --up)   UP=1 ;;
    --only) shift; ONLY="${1:-}"; [[ "$ONLY" =~ ^(backend|frontend|dbtools)$ ]] || die "--only 는 backend | frontend | dbtools" ;;
    -h|--help) sed -n '2,10p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    -*) die "모르는 옵션: $1 (./build.sh --help)" ;;
    *)  V="$1" ;;
  esac
  shift
done
if [ -z "$V" ]; then
  [ "$SERVER_ROLE" = prod ] && die "운용 서버는 버전을 정해서 빌드합니다: ./build.sh 1.0.0 (지금 버전: ./ctl.sh versions)"
  V="$(date +%Y%m%d-%H%M)"
fi
[[ "$V" =~ ^[A-Za-z0-9][A-Za-z0-9._-]*$ ]] || die "버전에는 영문·숫자·. _ - 만: $V"
[ -d "$SRC/backend" ] && [ -d "$SRC/frontend" ] && [ -d "$SRC/db-tools" ] || die "소스가 없습니다: $SRC (backend·frontend·db-tools)"

cur="$( [ -f .env ] && sed -n 's/^ASSETGIT_VERSION=//p' .env | tail -1 || true)"
if [ "$PULL" = 1 ]; then
  [ -d "$SRC/.git" ] || die "$SRC 가 git clone 이 아닙니다(--pull 없이, FTP 로 올린 소스로 빌드하세요)."
  say "git pull"
  git -C "$SRC" pull --ff-only
fi
[ -d "$SRC/.git" ] && say "소스: $(git -C "$SRC" log --oneline -1)"
if [ "$SERVER_ROLE" = prod ] && [ "$ONLY" != dbtools ] \
   && docker image inspect "$IMAGE_PATH/assetgit-backend:$V" >/dev/null 2>&1; then
  die "운용 서버에 이미 $V 이미지가 있습니다. 덮으면 되돌릴 수 없으니 새 버전으로 빌드하세요."
fi
banner "빌드 버전 $V (지금 ${cur:--})"

want() { [ -z "$ONLY" ] || [ "$ONLY" = "$1" ]; }
img() { echo "$IMAGE_PATH/assetgit-$1:$V"; }

if want backend; then
  say "backend 이미지 (Maven 컴파일·테스트)"
  docker build -t "$(img backend)" "$SRC/backend"
fi
if want frontend; then
  say "frontend 이미지 (npm 빌드)"
  docker build -t "$(img frontend)" "$SRC/frontend"
fi
if want dbtools; then
  say "db-tools.jar"
  docker run --rm -v "$SRC/db-tools:/src" -w /src -v assetgit-m2:/root/.m2 \
    maven:3.9-eclipse-temurin-21 mvn -B -q -DskipTests package
  ls -l "$SRC/db-tools/target/db-tools.jar"
fi

# 하나만 빌드했으면 나머지는 지금 버전 이미지를 새 버전 이름으로도 붙여 둔다(compose 는 두 이미지가 같은 버전이어야 함)
if [ -n "$ONLY" ] && [ "$ONLY" != dbtools ]; then
  other=backend; [ "$ONLY" = backend ] && other=frontend
  [ -n "$cur" ] && docker image inspect "$IMAGE_PATH/assetgit-$other:$cur" >/dev/null 2>&1 \
    || die "$other:$cur 이미지가 없어 버전을 맞출 수 없습니다. --only 없이 전체를 빌드하세요."
  docker tag "$IMAGE_PATH/assetgit-$other:$cur" "$(img "$other")"
  say "$other 는 지금 이미지($cur)를 $V 로 붙임"
fi

if [ "$ONLY" != dbtools ]; then
  for f in .env setup.vars; do
    [ -f "$f" ] || continue
    if grep -q '^ASSETGIT_VERSION=' "$f"; then sed -i "s/^ASSETGIT_VERSION=.*/ASSETGIT_VERSION=$V/" "$f"
    else echo "ASSETGIT_VERSION=$V" >> "$f"; fi
  done
  say "ASSETGIT_VERSION=$V 로 바꿈 (되돌리기: ./ctl.sh rollback ${cur:-<이전 버전>})"
fi
want dbtools && [ -z "${IN_UPDATE:-}" ] && say "db-tools 가 바뀌었으면 Gitea 패키지에도 올리기: ./ctl.sh dbtools"

if [ "$UP" = 1 ]; then
  [ -f .env ] || die ".env 가 없어 올리지 않습니다. 처음이면 SETUP.md 3단계부터."
  ASSUME_YES=$ASSUME_YES bash ./up.sh
else
  [ -f .env ] && [ -z "${IN_UPDATE:-}" ] && say "올리기: ./up.sh"
fi
say "끝: 버전 $V"
