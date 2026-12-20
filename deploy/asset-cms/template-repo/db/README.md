# db/

DB 오브젝트 원문(기준본)과 변경 스크립트를 두는 곳입니다.
이 폴더를 바꾸는 PR 은 `db-approvers` 팀의 승인이 있어야 병합됩니다(`.gitea/CODEOWNERS`).

규칙: 저장소의 `docs/ICAM_DB_형상관리방안.md`

## 개발자가 쓰는 명령 (`db` 도구)

```
db apply            내 브랜치 변경을 공용 작업 스키마에 넣기(먼저 asset-cms 에서 선점)
db diff             파일과 작업 스키마 원문 비교
db restore ICAM/procedure/SR_XXX   기준(dev) 원문으로 되돌리기
```

PR 을 올리면 `db-pr` 워크플로가 CI 스키마에서 다시 검증하고 결과를 PR 댓글로 남깁니다.
병합되면 `db-deploy-dev` 가 개발 DB(기준 스키마)에 넣고, asset-cms 가 선점을 풉니다.
