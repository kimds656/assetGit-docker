#!/bin/sh
# A5. 브랜치 보호 (dev, main) — 있으면 고치고, 없으면 만든다
#   사용: ops/04-branch-protection.sh [저장소 ...]     (기본: icam-docker icam-template)
#
#   규칙 내용은 ops/payloads/protect-dev.json, protect-main.json
#   - 직접 push 금지(PR 로만), 강제 push 금지
#   - 승인 1명, 거절 리뷰가 있으면 차단, 새 커밋이 오면 이전 승인 무효
#   - CODEOWNERS(.gitea/CODEOWNERS) 의 코드 소유자 승인 필수
#   - main 은 db-approvers 팀의 승인만 인정
#   - 보호 파일(워크플로·CODEOWNERS·db/tools)을 바꾼 PR 은 일반 병합이 막히고,
#     저장소 관리자(admins 팀)만 병합할 수 있다 → block_admin_merge_override=false 로 둔 이유 (시험 항목 T6)
#   - CI 통과 필수(enable_status_check)는 CI 워크플로가 생긴 뒤 true 로 바꾼다
. "$(dirname "$0")/lib.sh"
need_token
[ $# -gt 0 ] || set -- icam-docker icam-template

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
done
