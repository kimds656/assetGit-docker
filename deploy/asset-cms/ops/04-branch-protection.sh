#!/bin/sh
# A5. 브랜치 보호 (dev, main) — 있으면 고치고, 없으면 만든다
#   사용: ORG=<조직> ops/04-branch-protection.sh [저장소 ...]     (기본: 견본 저장소 <조직>-template)
#
#   규칙 내용은 ops/payloads/protect-dev.json, protect-main.json
#   - 직접 push 금지(PR 로만), 강제 push 금지
#   - 승인 1명, 거절 리뷰가 있으면 차단, 새 커밋이 오면 이전 승인 무효
#   - CODEOWNERS(.gitea/CODEOWNERS) 의 코드 소유자 승인 필수
#   - main 은 release·admins·db-approvers·dba 팀의 승인만 인정(웹 릴리스는 release, DB 변경은 코드 소유자 팀)
#   - 보호 파일(워크플로·CODEOWNERS·db/tools·db/admin)을 바꾼 PR 은 일반 병합이 막히고,
#     저장소 관리자(admins 팀)만 병합할 수 있다 → block_admin_merge_override=false 로 둔 이유 (시험 항목 T6)
#   - 태그 v*(운영 반영 시작)는 asset-cms 서비스 계정만 만든다. 사람은 asset-cms 운영 반영 요청 → 다른 사람 승인으로만
#   - dev 는 필수 검사 "db-pr / verify (pull_request)" 통과해야 병합(db-pr 은 모든 PR 에서 돌고, DB 변경이 없으면 바로 통과)
#     build.yml 이 생기면 status_check_contexts 에 그 검사 이름을 더한다
#   - main 은 필수 검사를 걸지 않는다: release/·hotfix/ PR 의 DB 변경은 dev 에서 이미 검증됐고,
#     공용 작업 스키마(<기준>_WORK)가 앞서 있어 main 기준 대조는 틀리게 실패할 수 있다
#   - main 의 승인 허용 팀(release, dba)은 ops/01-org-teams.sh 로 먼저 만들어 둔다
#   - 태그 보호 v*: release 팀만 릴리스 태그를 만들 수 있다. 태그가 운영 DB 반영(db-deploy-prod)을 시작하므로
#     태그를 밀 수 있는 사람 = 운영 반영 승인자다 (Gitea 1.21 이상)
. "$(dirname "$0")/lib.sh"
need_token
# 태그를 만들 수 있는 유일한 계정 = 이 토큰의 주인(asset-cms 서비스 계정, asset-cms 의 Gitea 서버 설정과 같아야 함)
api GET "/user"
[ "$CODE" = 200 ] || fail "토큰 주인 조회 ($CODE)"
SVC=$(json_get login)
[ -n "$SVC" ] || fail "토큰 주인을 알 수 없습니다"
[ $# -gt 0 ] || set -- "$TEMPLATE"

for R in "$@"; do
  for B in dev main; do
    log "저장소 $ORG/$R · 규칙 $B"
    BODY=$(cat "$OPS_DIR/payloads/protect-$B.json")
    api GET "/repos/$ORG/$R/branch_protections/$B"
    if [ "$CODE" = 200 ]; then
      api PATCH "/repos/$ORG/$R/branch_protections/$B" "$BODY"
      [ "$CODE" = 200 ] || fail "수정 ($CODE)"
      ok "수정"
    else
      api POST "/repos/$ORG/$R/branch_protections" "$BODY"
      [ "$CODE" = 201 ] || fail "생성 ($CODE)"
      ok "생성"
    fi
  done
  # 운영 승인 게이트: 태그 v* 는 운영 반영(db-deploy-prod)을 시작한다. 사람은 만들 수 없고 asset-cms 서비스 계정만 만든다.
  # 사람은 asset-cms(저장소 → 운영 반영)에서 요청하고, 다른 사람(release·admins 팀)이 승인하면 asset-cms 가 태그를 만든다.
  log "저장소 $ORG/$R · 태그 보호 v* (서비스 계정 $SVC 만)"
  TAG_BODY="{\"name_pattern\":\"v*\",\"whitelist_usernames\":[\"$SVC\"],\"whitelist_teams\":[]}"
  api GET "/repos/$ORG/$R/tag_protections"
  [ "$CODE" = 200 ] || fail "태그 보호 조회 ($CODE)"
  TID=$(tr '{' '\n' < "$RESP" | grep '"name_pattern":"v\*"' | grep -o '"id":[0-9]*' | head -n1 | cut -d: -f2)
  if [ -n "$TID" ]; then
    api PATCH "/repos/$ORG/$R/tag_protections/$TID" "$TAG_BODY"
    [ "$CODE" = 200 ] || fail "태그 보호 수정 ($CODE)"
    ok "수정(서비스 계정만)"
  else
    api POST "/repos/$ORG/$R/tag_protections" "$TAG_BODY"
    [ "$CODE" = 201 ] || fail "태그 보호 생성 ($CODE)"
    ok "생성(서비스 계정만)"
  fi
done
