#!/bin/sh
# 포털(A안: 서비스 토큰 + Sudo 대행) 가능 여부 시험 — 대응표 4장
#   사용: ops/90-portal-api-test.sh <시험 사용자>      (예: test03. developers 팀이어야 함)
#
#   T1 Sudo 로 그 사용자 행세가 되는지 (GET /user)
#   T2 Sudo 로 그 사용자의 git 토큰을 만들 수 있는지 (POST /users/{u}/tokens) — 만들어지면 바로 삭제
#   T3 Sudo 로 만든 커밋에 실제 사용자 이름이 남는지 — 임시 저장소 zz-portal-test 를 만들고 끝나면 삭제
#   T4 prohibit_login=true 인 사용자도 Sudo 가 되는지 — 시험 뒤 원래 값으로 되돌림
#
#   운영 저장소·운영 사용자로 하지 않는다. 결과 표를 그대로 회신하면 된다(토큰 값은 출력하지 않음).
. "$(dirname "$0")/lib.sh"
need_token
U=${1:?사용: $0 <시험 사용자>}
TR="zz-portal-test"
R1=; R2=; R3=; R4=

api GET "/users/$U"; [ "$CODE" = 200 ] || fail "사용자 $U 없음 ($CODE)"

log "T1 Sudo 행세"
api GET "/user" "" "$U"
WHO=$(json_get login)
if [ "$CODE" = 200 ] && [ "$WHO" = "$U" ]; then R1="성공"; else R1="실패($CODE, login=$WHO)"; fi
log "  $R1"

log "T2 Sudo 로 토큰 만들기"
TN="portal-test-$(date +%H%M%S)"
api POST "/users/$U/tokens" "{\"name\":\"$TN\",\"scopes\":[\"read:repository\"]}" "$U"
if [ "$CODE" = 201 ]; then
  R2="가능"
  api DELETE "/users/$U/tokens/$TN" "" "$U"
  [ "$CODE" = 204 ] && log "  만든 토큰 삭제함" || log "  [안내] 토큰 '$TN' 삭제 실패($CODE) → 웹 화면 관리자 메뉴에서 삭제"
else
  R2="불가($CODE) → 대안: 무작위 비밀번호 재설정 후 기본 인증으로 발급"
fi
log "  $R2"

log "T3 Sudo 커밋의 작성자"
api POST "/orgs/$ORG/repos" "{\"name\":\"$TR\",\"private\":true,\"auto_init\":true,\"readme\":\"Default\",\"default_branch\":\"dev\"}"
[ "$CODE" = 201 ] || fail "임시 저장소 생성 ($CODE)"
CONTENT=$(printf 'portal sudo test\n' | base64 -w0)
api POST "/repos/$ORG/$TR/contents/sudo-test.txt" "{\"branch\":\"dev\",\"message\":\"sudo test\",\"content\":\"$CONTENT\"}" "$U"
if [ "$CODE" = 201 ]; then
  api GET "/repos/$ORG/$TR/commits?sha=dev&limit=1&stat=false"
  A=$(grep -o '"login":"[^"]*"' "$RESP" | sed 's/"login":"//; s/"//' | sort -u | tr '\n' ' ')
  case " $A " in *" $U "*) R3="실제 사용자로 기록 (계정: $A)";; *) R3="확인 필요 (계정: $A)";; esac
else
  R3="커밋 실패($CODE) — $U 가 developers 팀인지 확인"
fi
api DELETE "/repos/$ORG/$TR"; [ "$CODE" = 204 ] && log "  임시 저장소 삭제함" || log "  [안내] $ORG/$TR 삭제 실패($CODE) → 직접 삭제"
log "  $R3"

log "T4 로그인 금지 사용자 Sudo"
api PATCH "/admin/users/$U" "{\"source_id\":0,\"login_name\":\"$U\",\"prohibit_login\":true}"
if [ "$CODE" = 200 ]; then
  api GET "/user" "" "$U"
  if [ "$CODE" = 200 ]; then R4="가능 → 포털 사용자는 Gitea 직접 로그인 금지로 둘 수 있음"; else R4="불가($CODE) → 무작위 비밀번호로만 막음"; fi
  api PATCH "/admin/users/$U" "{\"source_id\":0,\"login_name\":\"$U\",\"prohibit_login\":false}"
  [ "$CODE" = 200 ] && log "  로그인 금지 해제(원복)함" || log "  [주의] 원복 실패($CODE) → 관리자 메뉴에서 $U 로그인 금지 해제"
else
  R4="설정 실패($CODE)"
fi
log "  $R4"

log ""
log "===== 결과 (Gitea $(curl -s "$API/version" | grep -o '[0-9][0-9.]*' | head -n1)) ====="
log "T1 Sudo 행세            : $R1"
log "T2 Sudo 토큰 발급        : $R2"
log "T3 Sudo 커밋 작성자      : $R3"
log "T4 로그인 금지 + Sudo    : $R4"
