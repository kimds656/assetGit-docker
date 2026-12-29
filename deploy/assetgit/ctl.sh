#!/usr/bin/env bash
# assetGit 서버 운영: 빌드·올리기·내리기·상태·로그·되돌리기·db-tools 올리기. 컴파일은 서버에서(./build.sh).
#
#   ./ctl.sh up [runner|서비스]  올림 = ./up.sh (runner 를 붙이면 실행기도)
#   ./ctl.sh down [서비스]      내림 = ./down.sh (데이터·비밀값·이미지는 그대로)
#   ./ctl.sh restart [서비스]   다시 시작(예: backend)
#   ./ctl.sh ps                상태
#   ./ctl.sh logs [서비스]      로그 따라 보기(Ctrl+C 로 끝)
#   ./ctl.sh build [옵션]      서버에서 컴파일·이미지 빌드 = ./build.sh (예: ./ctl.sh build --pull --up)
#   ./ctl.sh versions          서버에 있는 assetGit 이미지 버전과 지금 버전
#   ./ctl.sh rollback <버전>   이전 버전 이미지로 되돌림(web·backend)
#   ./ctl.sh dbtools [jar]     db-tools.jar 를 Gitea 패키지에 올림(같은 버전이 있으면 지우고 다시)
#   ./ctl.sh prune [남길 수]    오래된 assetGit 이미지 지움(기본: 최근 3개 남김, 지금 것은 늘 남김)
#   --yes                      운용 서버(setup.vars SERVER_ROLE="prod")에서 확인을 묻지 않음
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
args=(); for a in "$@"; do [ "$a" = --yes ] && ASSUME_YES=1 || args+=("$a"); done
set -- ${args[@]+"${args[@]}"}
. "$HERE/role.sh"                     # setup.vars 와 서버 구분
DEPLOY="$HERE"
export ASSUME_YES
IMAGE_PATH="${IMAGE_PATH:-platform}"
DB_TOOLS_VERSION="${DB_TOOLS_VERSION:-0.1.0}"

say()  { echo "== $*"; }
die()  { echo "!! $*" >&2; exit 1; }
dc()   { (cd "$DEPLOY" && docker compose "$@"); }
need_env() { [ -f "$DEPLOY/.env" ] || die "$DEPLOY/.env 가 없습니다. 처음이면 SETUP.md 3단계부터 하세요."; }
current() { [ -f "$DEPLOY/.env" ] && sed -n 's/^ASSETGIT_VERSION=//p' "$DEPLOY/.env" | tail -1 || true; }

set_version() {   # .env 와 setup.vars 의 ASSETGIT_VERSION 을 v 로
  local v="$1" f
  for f in "$DEPLOY/.env" "$DEPLOY/setup.vars"; do
    [ -f "$f" ] || continue
    if grep -q '^ASSETGIT_VERSION=' "$f"; then sed -i "s/^ASSETGIT_VERSION=.*/ASSETGIT_VERSION=$v/" "$f"
    else echo "ASSETGIT_VERSION=$v" >> "$f"; fi
  done
}

has_image() { docker image inspect "$IMAGE_PATH/assetgit-$1:$2" >/dev/null 2>&1; }

wait_backend() {
  local i
  for i in $(seq 60); do
    dc logs --since 10m backend 2>&1 | grep -q "Started AssetGitApplication" && { say "backend 시작 완료"; return 0; }
    dc logs --since 10m backend 2>&1 | grep -q "APPLICATION FAILED" && break
    sleep 5
  done
  echo "!! backend 가 뜨지 않았습니다: ./ctl.sh logs backend" >&2
  return 1
}

cmd_up()   { need_env; bash "$DEPLOY/up.sh" "$@"; }      # 같은 일: ./up.sh

cmd_down() { need_env; bash "$DEPLOY/down.sh" "$@"; }    # 같은 일: ./down.sh

cmd_restart() { need_env; confirm_prod "다시 시작(${*:-모두})"; if [ $# -gt 0 ]; then dc restart "$@"; else dc restart; fi; dc ps; }

cmd_logs() { need_env; dc logs -f --tail 200 "$@"; }

cmd_build() { bash "$DEPLOY/build.sh" "$@"; }    # 같은 일: ./build.sh

cmd_versions() {
  banner "지금: $(current || echo '-')"
  docker images --format '{{.Repository}}:{{.Tag}}  {{.CreatedSince}}  {{.Size}}' | grep "^$IMAGE_PATH/assetgit-" || true
}

cmd_rollback() {
  local v="${1:-}"
  [ -n "$v" ] || die "버전을 주세요(./ctl.sh versions 로 확인)."
  need_env
  has_image backend "$v" && has_image frontend "$v" || die "$v 이미지가 서버에 없습니다."
  confirm_prod "버전 $(current) → $v 로 되돌림"
  set_version "$v"
  dc up -d web backend
  wait_backend || true
  say "버전 $v 로 되돌림. DB 이력(Flyway)은 되돌리지 않습니다 — 새 버전에서 DB 표가 바뀌었으면 되돌리기 전에 확인하세요."
}

cmd_dbtools() {
  need_env
  local jar="${1:-${SRC:-/data/assetGit-docker}/db-tools/target/db-tools.jar}"
  [ -f "$jar" ] || die "db-tools.jar 가 없습니다. 먼저 ./build.sh --only dbtools"
  local G="http://localhost:${GITEA_HTTP_PORT:-3000}" H
  H="Authorization: token $(cat "$DEPLOY/secrets/gitea_service_token")"
  local url="$G/api/packages/platform/generic/db-tools/$DB_TOOLS_VERSION"
  if [ "$(curl -s -o /dev/null -w '%{http_code}' -H "$H" -X DELETE "$url")" = 204 ]; then say "기존 db-tools $DB_TOOLS_VERSION 지움"; fi
  curl -fsS -o /dev/null -H "$H" -T "$jar" "$url/db-tools.jar"
  say "db-tools $DB_TOOLS_VERSION 올림 ($jar). 워크플로는 다음 실행부터 새 jar 를 받습니다."
}

cmd_prune() {
  local keep="${1:-3}" cur; cur="$(current || true)"
  for name in backend frontend; do
    docker images --format '{{.Tag}}' "$IMAGE_PATH/assetgit-$name" | grep -v '<none>' | tail -n +"$((keep + 1))" | while read -r t; do
      [ "$t" = "$cur" ] && continue
      docker rmi "$IMAGE_PATH/assetgit-$name:$t" >/dev/null && say "지움 $name:$t"
    done
  done
}

case "${1:-}" in
  up)       shift; cmd_up "$@" ;;
  down)     shift; cmd_down "$@" ;;
  restart)  shift; cmd_restart "$@" ;;
  ps)       need_env; banner "버전 $(current)"; dc --profile runner ps ;;
  logs)     shift; cmd_logs "$@" ;;
  build)    shift; cmd_build "$@" ;;
  versions) cmd_versions ;;
  rollback) shift; cmd_rollback "$@" ;;
  dbtools)  shift; cmd_dbtools "$@" ;;
  prune)    shift; cmd_prune "$@" ;;
  *) sed -n '2,14p' "$HERE/ctl.sh" | sed 's/^# \{0,1\}//'; exit 1 ;;
esac
