# db/

DB 오브젝트 원문(기준본)과 변경 스크립트를 두는 곳입니다.
이 폴더를 바꾸는 PR 은 `db-approvers` 팀의 승인이 있어야 병합됩니다(`.gitea/CODEOWNERS`).

규칙: 저장소 루트의 `AGENTS.md`(AI 코딩 도구도 이 파일을 읽는다)

| 폴더 | 내용 |
|---|---|
| `objects/<스키마>/<종류>/<이름>.sql` | 오브젝트 원문(1파일 1객체) |
| `changes/V…__설명.sql` · `U…` | 표·데이터 변경과 되돌리기 짝. 파괴적 변경은 `V…__risk_설명.sql`(dba 승인) |
| `tests/<스키마>/<오브젝트 이름>.sql` | 스모크 시험(끝나면 되돌림) |
| `admin/` · `config/` | 관리 작업·가림 규칙 — asset-cms 요청으로만 |

## 개발자가 쓰는 명령 (`db` 도구)

```
db apply            내 브랜치 변경 넣기(코드 → 개인 스키마, 표·트리거 → 공용). 위험 구문·계약 변경 검사 포함
db test             바뀐 오브젝트의 스모크 시험 실행(되돌림)
db diff             파일과 작업 스키마 원문 비교
db restore ICAM/procedure/SR_XXX   기준(dev) 원문으로 되돌리기
```

PR 을 올리면 `db-pr` 워크플로가 CI 스키마에서 다시 검증하고 결과를 PR 댓글로 남깁니다.
병합되면 `db-deploy-dev` 가 개발 DB(기준 스키마)에 넣고, asset-cms 가 선점을 풉니다.
