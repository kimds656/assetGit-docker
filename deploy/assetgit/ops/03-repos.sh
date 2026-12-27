#!/bin/sh
# A4. 저장소 만들기
#   사용: ORG=<조직> ops/03-repos.sh create <저장소> ["설명"]   대상 저장소 + (없으면) 견본 저장소 만들기
#         ORG=<조직> ops/03-repos.sh after-push <저장소>        이력 push 뒤 기본 브랜치를 dev 로
#   예:   ORG=icam ops/03-repos.sh create icam-web "ICAM 웹"
#
#   <조직>/<저장소>         대상 저장소. 빈 상태로 만들고 기존 이력 전체를 push 한다(저장소 견본 파일은 그다음 PR 로 넣는다).
#   <조직>/<조직>-template  새 저장소용 견본(TEMPLATE_REPO 로 바꿀 수 있음). 저장소 견본 파일을 넣고 dev·main 브랜치를 만든다.
#                       견본으로 만든 저장소는 .gitea/template 에 적힌 파일의 $REPO_OWNER 등이 그 조직 이름으로 바뀐다(CODEOWNERS 팀).
#                       브랜치 보호(04)를 걸어 두면, 템플릿으로 만든 저장소에 보호 규칙까지 복사된다
#                       (POST /repos/{템플릿}/generate 의 protected_branch=true).
. "$(dirname "$0")/lib.sh"
need_token
MODE=${1:?사용: $0 create <저장소> ["설명"] | after-push <저장소>}
REPO=${2:?저장소 이름을 주세요(예: icam-web)}
DESC=${3:-$REPO}
TPL_DIR="$BASE_DIR/template-repo"

REPO_SETTINGS='{"has_wiki":true,"has_projects":true,"has_actions":true,"has_packages":false,"allow_merge_commits":true,"allow_squash_merge":true,"allow_rebase":false,"allow_rebase_explicit":false,"default_merge_style":"merge","default_delete_branch_after_merge":true}'

create_repo() {
  _name=$1; _body=$2
  log "저장소 $ORG/$_name"
  api GET "/repos/$ORG/$_name"
  if [ "$CODE" = 200 ]; then skip "이미 있음"; return 1; fi
  api POST "/orgs/$ORG/repos" "$_body"
  [ "$CODE" = 201 ] || fail "생성 ($CODE)"
  ok "생성"
  api PATCH "/repos/$ORG/$_name" "$REPO_SETTINGS"
  [ "$CODE" = 200 ] || fail "설정 ($CODE)"
  ok "병합 방식·기능 설정"
}

upload_template_files() {
  [ -d "$TPL_DIR" ] || fail "템플릿 폴더가 없습니다: $TPL_DIR"
  _files=""
  for f in $(cd "$TPL_DIR" && find . -type f | sed 's|^\./||' | sort); do
    _b64=$(base64 -w0 "$TPL_DIR/$f")
    _files="$_files${_files:+,}{\"operation\":\"create\",\"path\":\"$f\",\"content\":\"$_b64\"}"
  done
  api POST "/repos/$ORG/$TEMPLATE/contents" "{\"branch\":\"dev\",\"message\":\"템플릿 기본 파일\",\"files\":[$_files]}"
  [ "$CODE" = 201 ] || fail "파일 올리기 ($CODE)"
  ok "템플릿 파일 올림: $(cd "$TPL_DIR" && find . -type f | wc -l)개"
}

case "$MODE" in
  create)
    create_repo "$REPO" \
      "{\"name\":\"$REPO\",\"description\":\"$DESC\",\"private\":true,\"auto_init\":false,\"default_branch\":\"dev\"}" || true

    if create_repo "$TEMPLATE" \
      "{\"name\":\"$TEMPLATE\",\"description\":\"$ORG_NAME 새 저장소 견본\",\"private\":true,\"auto_init\":true,\"readme\":\"Default\",\"default_branch\":\"dev\",\"template\":true}"; then
      upload_template_files
      api POST "/repos/$ORG/$TEMPLATE/branches" '{"new_branch_name":"main","old_branch_name":"dev"}'
      [ "$CODE" = 201 ] || fail "main 브랜치 ($CODE)"
      ok "main 브랜치 (dev 에서)"
    fi
    log ""
    log "다음: 기존 이력을 $ORG/$REPO 로 push → ORG=$ORG ops/03-repos.sh after-push $REPO"
    ;;
  after-push)
    log "저장소 $ORG/$REPO 기본 브랜치"
    api GET "/repos/$ORG/$REPO/branches/dev"
    [ "$CODE" = 200 ] || fail "dev 브랜치가 없습니다. 먼저 push 하세요 ($CODE)"
    api PATCH "/repos/$ORG/$REPO" "{\"default_branch\":\"dev\"}"
    [ "$CODE" = 200 ] || fail "기본 브랜치 변경 ($CODE)"
    ok "기본 브랜치 = dev"
    ;;
  *) fail "알 수 없는 인자: $MODE" ;;
esac
