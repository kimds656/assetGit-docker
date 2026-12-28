# ICAM 형상관리 포털 ↔ Gitea API 대응표

형상관리 포털이 Gitea 화면 없이 Gitea의 기능을 모두 제공할 수 있는지, 기능마다 쓸 API를 짝지은 표입니다. 포털 설계서의 입력 자료입니다.

- 근거: 사내 Gitea가 내보낸 API 설명서(`swagger.v1.json`, **28.4.0**, 2026-12-19 받음)
  - 경로 342개, 기능 537개
  - 분류별 기능 수: repository 222, user 93, organization 83, issue 72, admin 33, miscellaneous 14, package 9, notification 7, settings 4
- 관련 문서: [ICAM_Gitea_적용절차.md](ICAM_Gitea_적용절차.md), [ICAM_DB_형상관리_구성도.md](ICAM_DB_형상관리_구성도.md)

## 0. 확정된 방향 (2026-12-19 사용자 결정)

| 항목 | 결정 |
|---|---|
| 체계 | Gitea는 엔진으로만 사용. 사용자·관리자는 **형상관리 포털**에서 모든 작업(로그인, 사용자 추가, 프로젝트 추가 포함) |
| 인증 | **A안:** 포털이 로그인을 맡고, Gitea 호출은 서비스 토큰 + **사용자 대행(Sudo)** |
| 계정 원천 | **사내 AD**(ERP 이메일 계정과 연동). 협력사와 비상용 관리자 1명만 포털 자체 계정 |
| 망 | Gitea 3000·2222 포트는 그대로 공개. 사용자는 Gitea 비밀번호를 모르므로 Gitea 화면은 사실상 관리자 비상용 |
| 포털 저장소 | Gitea 안의 `icam/scm-portal`(ICAM 업무 저장소와 분리) |

**대행 지원 확인:** 설명서의 인증 방식에 `SudoHeader`, `SudoParam`이 있습니다. 같은 목록에 `BasicAuth`, `Token`, `AccessToken`, `AuthorizationHeaderToken`, `TOTPHeader`도 있습니다.

---

## 1. 판정 요약

| 구분 | 내용 |
|---|---|
| **API로 그대로 제공** | 사용자·조직·팀 관리, 저장소 생성(템플릿 포함), 브랜치·태그 보호, 파일 보기·수정, 커밋, diff, PR 전체(리뷰·줄 댓글·승인·병합·자동 병합), 이슈 전체, **프로젝트 보드(칸반)**, 위키, 릴리스, Actions 전체, 웹훅, 알림, 활동 기록 |
| **포털이 보완** | **blame**, **코드 검색**(API 없음 → 포털의 git 사본으로), Actions **실시간 로그**(다운로드만 있음 → 주기적 다시 불러오기), "이 파일 확인함" 표시(API 없음 → 포털 자체 저장), 공백 무시 diff 본문 |
| **포털이 새로 맡음** | 로그인·**2단계 인증**(Gitea API에 등록 기능 없음 → 포털 + AD), 비밀번호(AD가 관리) |
| **서버 관리로 남김** | Gitea 서버 설정 보기·변경(`/admin/config` 같은 API 없음 → compose·`app.ini`), Gitea 업그레이드 |

---

## 2. 기능별 대응표

### 2.1 로그인·사용자
| 포털 기능 | Gitea API | 비고 |
|---|---|---|
| 로그인 | – | 포털이 AD(LDAPS)에 확인. Gitea는 관여하지 않음 |
| 2단계 인증 | – | 포털 자체 구현(OTP). Gitea API에 등록 기능 없음 |
| 사용자 추가 | `POST /admin/users` | 값: `username`, `email`, `full_name`, `password`(무작위), `must_change_password`, `visibility`, `restricted` 등 |
| 사용자 수정·잠금 | `PATCH /admin/users/{username}` | `active`, `prohibit_login`, `admin`, `max_repo_creation` 등. **`source_id` 필수**(로컬 계정은 `source_id=0`) |
| 사용자 삭제 | `DELETE /admin/users/{username}` | 포털에서는 "비활성"을 기본으로 함 |
| 사용자 검색 | `GET /admin/users` | |
| 아이디 변경 | `POST /admin/users/{username}/rename` | **쓰지 않음.** 아이디 = 스키마 ID라 고정 |
| git 개인 토큰 발급·폐기 | `POST /users/{username}/tokens`, `DELETE /users/{username}/tokens/{token}` | **확인됨(2026-12-28, Gitea 28.4):** 토큰 API 는 본인 기본 인증만 받는다(서비스 토큰·Sudo 는 401). assetGit 은 관리 API 로 무작위 비밀번호를 다시 정한 직후 기본 인증으로 발급·목록·삭제하고 비밀번호는 버린다(`core/token/GitTokenService`) |
| 내 이메일 | `GET/POST/DELETE /user/emails` | |

### 2.2 조직·팀·권한
| 포털 기능 | Gitea API | 비고 |
|---|---|---|
| 조직 만들기 | `POST /admin/users/{username}/orgs` | 관리자 |
| 조직 수정 | `PATCH /orgs/{org}` | |
| 팀 만들기·검색 | `POST /orgs/{org}/teams`, `GET /orgs/{org}/teams/search` | |
| 팀 구성원 | `GET /teams/{id}/members` 등 | |
| 팀별 저장소 | `/teams/{id}/repos` (4개) | |
| 조직 구성원 | `/orgs/{org}/members` (3개) | |
| 저장소별 협력자 | `GET/PUT/DELETE /repos/{owner}/{repo}/collaborators/{collaborator}` | 권한 확인: `…/permission` |

### 2.3 프로젝트(저장소) 추가: 한 번에 구성
| 순서 | Gitea API | 내용 |
|---|---|---|
| 1 | `POST /repos/{template_owner}/{template_repo}/generate` | **템플릿 저장소에서 생성.** 워크플로, CODEOWNERS, `.gitattributes`, `db/` 골격이 처음부터 들어감. 옵션 `protected_branch`·`webhooks`·`git_hooks`·`labels`·`topics`로 **템플릿의 브랜치 보호·웹훅·라벨까지 복사** → 2·5단계는 템플릿과 다를 때만 |
| 1′ | `POST /orgs/{org}/repos` | 템플릿 없이 빈 저장소 |
| 2 | `POST /repos/{owner}/{repo}/branch_protections` | `dev`·`main` 보호 규칙 자동 적용(아래 2.4) |
| 3 | `POST /repos/{owner}/{repo}/tag_protections` | 운영 반영 태그 보호 |
| 4 | 팀 저장소 API | `developers`, `db-approvers` 연결 |
| 5 | 저장소 웹훅 API | 포털로 이벤트 보내기 |
| 기타 | `POST /repos/migrate` | GitHub에서 가져오기(이력 포함) |
| 기타 | `POST /repos/{owner}/{repo}/transfer` | 소유 이전 |

### 2.4 브랜치 보호: 이전 "확인 필요" 해소
`CreateBranchProtectionOption`의 필드를 실제로 확인했습니다.

| 필요한 규칙 | 필드 |
|---|---|
| PR로만 병합 | `enable_push=false` 또는 `enable_push_whitelist` |
| 승인 수 | `required_approvals` |
| 승인자 제한 | `enable_approvals_whitelist`, `approvals_whitelist_teams` |
| **코드 소유자(CODEOWNERS) 승인 필수** | **`block_on_codeowner_reviews`** ← 28.4에 있음 |
| 거절 시 차단 | `block_on_rejected_reviews` |
| 오래된 승인 무효화 | `dismiss_stale_approvals` |
| CI 통과 필수 | `enable_status_check`, `status_check_contexts` |
| **보호 파일 패턴** | `protected_file_patterns` (워크플로·적용기 보호) |
| 관리자도 우회 금지 | `block_admin_merge_override` |
| 강제 푸시 금지 | `enable_force_push=false` |
| 서명 커밋 | `require_signed_commits` (선택) |

### 2.5 코드 보기
| 포털 기능 | Gitea API | 비고 |
|---|---|---|
| 폴더·파일 보기 | `GET /repos/{owner}/{repo}/contents/{filepath}`, `contents-ext/{filepath}`, `file-contents` | 여러 파일 한 번에 가능 |
| 원본·바이너리 | `GET /raw/{filepath}`, `GET /media/{filepath}` | |
| 화면에서 수정·추가·삭제 | `PUT/POST/DELETE /contents/{filepath}`, **여러 파일 한 번에** `POST /contents` | Monaco 편집기 |
| 트리·블롭·참조 | `GET /git/trees/{sha}`, `/git/blobs/{sha}`, `/git/refs` | |
| 커밋 목록·상세 | `GET /commits`, `GET /git/commits/{sha}` | |
| 커밋 diff | `GET /git/commits/{sha}.{diffType}` (diff/patch) | |
| 커밋 → PR | `GET /commits/{sha}/pull` | |
| 브랜치·태그 | `/branches` (6), `/tags` (7) | |
| 언어 비율, 압축 내려받기 | `GET /languages`, `GET /archive/{archive}` | |
| **blame** | **없음** | 포털의 git 사본(JGit)으로 |
| **코드 검색** | **없음** (저장소·이슈·토픽 검색만 있음) | 포털의 git 사본에서 `git grep`, 필요하면 자체 색인 |
| 이력 그래프 | 없음 | git 사본 |

### 2.6 diff·PR·리뷰
| 포털 기능 | Gitea API | 비고 |
|---|---|---|
| PR 만들기·목록·수정 | `/pulls` 계열 | 수정 시 `content_version`으로 동시 수정 충돌 감지(이슈도 같음) |
| **PR diff 전체** | `GET /pulls/{index}.{diffType}` (diff/patch, `binary` 옵션) | diff2html·react-diff-view·Monaco(모두 MIT)로 표시 |
| **변경 파일 목록** | `GET /pulls/{index}/files` (**`whitespace` 옵션**, 페이지 나눔, 응답 헤더 `X-Total-Count`·`X-HasMore`) | 공백 무시 목록 가능. diff 본문의 공백 무시는 git 사본으로 |
| 브랜치·커밋 비교 | `GET /compare/{basehead}` (`files`, `output` 옵션) | |
| PR 커밋 | `GET /pulls/{index}/commits` | |
| 리뷰어 요청·취소 | `POST/DELETE /pulls/{index}/requested_reviewers` | |
| 리뷰 작성·제출·삭제 | `POST /pulls/{index}/reviews`, `POST …/reviews/{id}`, `DELETE …/reviews/{id}` | |
| **줄 단위 댓글** | 리뷰 생성의 `comments[]`: `path`, `new_position`, `old_position`, `body` | **줄 번호 기준.** diff 화면 줄 ↔ 줄 번호 변환이 핵심 작업 |
| 댓글에 답글 | `POST /pulls/{index}/comments/{id}/replies` | |
| 댓글 해결·해결 취소 | `POST /pulls/comments/{id}/resolve`, `…/unresolve` | |
| 패치 적용 | `POST /repos/{owner}/{repo}/diffpatch` | 화면에서 만든 패치를 커밋으로 |
| 리뷰 무효화·취소 | `…/dismissals`, `…/undismissals` | |
| 병합(방식 선택) | `POST /pulls/{index}/merge` | |
| **검사 통과 뒤 자동 병합** 취소 | `DELETE /pulls/{index}/merge` | 예약 병합 지원 |
| 대상 브랜치 반영 | `POST /pulls/{index}/update` | |
| CI 결과 | `GET /commits/{ref}/status`, `/statuses` | |
| "이 파일 확인함" | **없음** | 포털 DB에 저장 |

### 2.7 이슈·보드·위키·릴리스
| 포털 기능 | Gitea API | 비고 |
|---|---|---|
| 이슈·댓글 | `/issues`, `/issues/{index}/comments` | |
| 라벨·마일스톤·토픽 | `/labels` (15), `/milestones` (5), `/topics` (5) | |
| 담당·구독 | `/issues/{index}/subscriptions` | |
| 반응·첨부 | `/reactions` (6), `…/assets` | |
| 작업 시간·의존 관계 | `/times` (7), `/dependencies` (3), `/blocks` | |
| 고정·잠금 | `/issues/{index}/pin`, `/lock` | |
| **프로젝트 보드(칸반)** | `/repos/{owner}/{repo}/projects`, `/orgs/{org}/projects`, 열(columns)·이슈 이동(`…/issues/{issue_id}/move`) | 이전 "확인 필요" 해소: **있음** |
| 위키 | `POST /wiki/new`, `GET/DELETE /wiki/page/{pageName}`, `/wiki/pages`, 이력 `GET /wiki/revisions/{pageName}` | |
| 릴리스 | `/releases` (13) | |
| 이슈 전체 검색 | `GET /repos/issues/search` | |

### 2.8 Actions(파이프라인)
| 포털 기능 | Gitea API | 비고 |
|---|---|---|
| 워크플로 목록·수동 실행·켜기/끄기 | `/actions/workflows`, `…/dispatches`, `…/enable`, `…/disable` | `dispatches`에 `return_run_details=true`를 주면 실행 번호·주소를 바로 받음 |
| 실행 승인 | `POST /actions/runs/{run}/approve` | 외부 기여 실행 승인 |
| 실행·작업 목록 | `/actions/runs`, `/actions/runs/{run}/jobs`, `/actions/jobs` | 전체: `GET /admin/actions/runs`, `/admin/actions/jobs` |
| 취소·재실행 | `…/cancel`, `…/force-cancel`, `…/rerun`, `…/rerun-failed-jobs`, `…/jobs/{job_id}/rerun` | |
| 로그 | `GET /actions/jobs/{job_id}/logs`, `GET /actions/runs/{run}/logs` | **실시간 흐름 없음** → 몇 초 간격으로 다시 받음 |
| 산출물 | `/actions/artifacts` | |
| 비밀값·변수 | `/actions/secrets`, `/actions/variables` | 관리자만. 비밀값은 등록만 되고 조회 불가 |
| 실행기 | `/actions/runners`, `/admin/actions/runners`, 등록 토큰 | |

### 2.9 알림·활동·웹훅·관리
| 포털 기능 | Gitea API | 비고 |
|---|---|---|
| 알림 | `GET/PUT /notifications`, `GET /notifications/new` | + 웹훅으로 즉시 반영 |
| 활동 기록 | `/repos/{owner}/{repo}/activities/feeds`, `/orgs/{org}/…`, `/teams/{id}/…`, `/users/{username}/…`, `/heatmap` | |
| 웹훅 | 저장소·조직·전체(`/admin/hooks`) | 포털 수신 시 서명 검증 |
| 예약 작업 | `GET /admin/cron`, `POST /admin/cron/{task}` | |
| 전체 이메일 | `GET /admin/emails`, `/admin/emails/search` | |
| 패키지 | `/packages` (10) | 지금은 쓰지 않음 |
| 미러 | `POST /mirror-sync`, `/push_mirrors` | GitHub 동기화에 사용 가능 |
| 버전 | `GET /version` | 포털 시스템 화면 |
| **서버 설정** | **없음** | compose·`app.ini`로 서버 관리 |

---

## 3. 포털이 직접 만들어야 하는 것 (API에 없음)

| 기능 | 방법 | 작업량 영향 |
|---|---|---|
| 로그인, 2단계 인증, 잠금 | 포털 + 사내 AD(LDAPS) | 1차 필수 |
| blame, 코드 검색, 이력 그래프, 공백 무시 diff 본문 | 포털 서버의 **git 읽기 사본**(JGit, EDL 라이선스). 웹훅을 받을 때마다 갱신 | 2차 |
| 실시간 로그 | 주기적으로 다시 받기 | 작음 |
| "이 파일 확인함" | 포털 DB | 작음 |
| ICAM 고유: 스키마 상태, DB 변경, 영향 분석, 감리 증적 | 포털 DB + 개발 DB 읽기 전용 + `tools/proc_call_check.py` 결과 | 3차 |

---

## 4. 시험으로 확인할 것 (설명서만으로는 판단 불가)

1. **대행(Sudo)으로 다른 사용자의 토큰 생성이 되는지.** Gitea 구현상 토큰 생성에 기본 인증을 요구할 수 있습니다. 안 되면 2.1의 대안을 씁니다.
2. `prohibit_login=true`인 사용자를 대행할 수 있는지. 사용자가 Gitea 화면에 직접 로그인하지 못하게 막는 용도로 검토합니다. 안 되면 무작위 비밀번호만으로 막습니다.
3. 대행 호출의 이력(커밋, PR, 리뷰, 병합)에 실제 사용자 이름이 남는지
4. `block_on_codeowner_reviews`와 `.gitea/CODEOWNERS`가 함께 동작하는지
5. 큰 PR(파일 수백 개)의 `pulls/{index}/files` 페이지 나눔과 응답 시간

위 항목은 시험용 저장소와 시험 사용자로 확인합니다. 운영 저장소에서는 하지 않습니다.
