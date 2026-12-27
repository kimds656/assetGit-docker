#!/bin/sh
# A3-1. 대상 시스템 조직과 팀 5개 만들기 (이미 있으면 건너뜀)
#   사용: ORG=<조직> ORG_NAME="<표시 이름>" ops/01-org-teams.sh     (예: ORG=icam ORG_NAME="ICAM")
#
#   팀            권한     모든 저장소   용도
#   developers    write    예            개발
#   db-approvers  write    예            DB 변경 PR 승인 (2명 이상 두기)
#   admins        admin    예            보호 파일(워크플로·CODEOWNERS·db/tools·db/admin) 변경 병합
#   dba           write    예            db/admin(계정·스키마·권한·테이블스페이스) 승인, 운영 DB 반영 승인
#   release       write    예            release/ → main 병합 승인, 릴리스 태그
. "$(dirname "$0")/lib.sh"
need_token

log "조직 $ORG"
api GET "/orgs/$ORG"
if [ "$CODE" = 200 ]; then
  skip "이미 있음"
else
  api POST "/orgs" "{\"username\":\"$ORG\",\"full_name\":\"$ORG_NAME\",\"visibility\":\"private\",\"repo_admin_change_team_access\":false}"
  [ "$CODE" = 201 ] || fail "조직 생성 ($CODE)"
  ok "생성"
fi

UNITS='"units_map":{"repo.code":"PERM","repo.issues":"PERM","repo.pulls":"PERM","repo.releases":"PERM","repo.wiki":"PERM","repo.projects":"PERM","repo.actions":"PERM","repo.ext_issues":"read","repo.ext_wiki":"read"}'

make_team() {
  _name=$1; _perm=$2; _desc=$3
  log "팀 $_name"
  if [ -n "$(team_id "$_name")" ]; then skip "이미 있음"; return; fi
  _units=$(printf '%s' "$UNITS" | sed "s/PERM/$_perm/g")
  api POST "/orgs/$ORG/teams" "{\"name\":\"$_name\",\"description\":\"$_desc\",\"permission\":\"$_perm\",\"includes_all_repositories\":true,\"can_create_org_repo\":false,$_units}"
  [ "$CODE" = 201 ] || fail "팀 생성 ($CODE)"
  ok "생성 (권한 $_perm, 모든 저장소)"
}

make_team developers   write "개발"
make_team db-approvers write "DB 변경 PR 승인"
make_team admins       admin "보호 파일 변경 병합"
make_team dba          write "db/admin 승인, 운영 DB 반영 승인"
make_team release      write "main 병합 승인, 릴리스 태그"
