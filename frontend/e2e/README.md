# assetGit 화면 기능·이벤트 점검

대상 독자: assetGit 화면을 고친 뒤 회귀 점검을 돌리는 개발자.

브라우저(설치된 Microsoft Edge, 화면 없이)로 로그인해서 화면을 열고 단추·창·입력을 실제로 눌러 본다. 화면마다 콘솔 오류, 페이지 오류, 실패한 API 응답(4xx·5xx)을 모으고 `shots/` 에 화면을 저장한다.

## 준비

- Microsoft Edge 가 깔린 PC (playwright-core 는 브라우저를 내려받지 않고 Edge 를 쓴다)
- 개발 서버: assetGit compose 가 떠 있고, 화면 개발 서버를 띄운다
  ```bash
  cd frontend && npx vite --port 5174 --strictPort
  ```
- 로그인: 로그인 화면이 미리 채워 주는 개발용 계정(local 모드)으로 들어간다. 운영 서버에 돌리지 않는다.
- 시험 저장소: 아무 저장소나 하나 정해 `E2E_REPO` 로 준다 (조직/이름, 예: `icam/sample`).

```bash
cd frontend/e2e
npm ci
E2E_REPO=<조직>/<저장소> npm run all          # PowerShell: $env:E2E_REPO='<조직>/<저장소>'; npm run all
BASE=http://localhost:18088 E2E_REPO=... npm run smoke   # 다른 주소로 돌릴 때
```

## 묶음

| 명령 | 파일 | 내용 | 데이터 변경 |
|---|---|---|---|
| `smoke` | smoke.js | 모든 화면을 열어 오류 수집 | 없음 |
| `global` | ev_global.js | 머리글, 서랍 메뉴, Home, 내 이슈·PR, 저장소 목록, Git Guides, 알림, 내 설정, 조직 | 알림 읽음 표시 정도 |
| `repo` | ev_repo.js | 저장소 탭, 코드 탐색, 이슈·라벨·마일스톤·브랜치 만들기→수정→삭제, Watch/Star | `e2e-` 이름으로 만들고 끝에 지운다 |
| `forms` | ev_forms.js | 관리·조직·설정 창: 빈 칸 확인→입력 검사→취소 | 없음 (쓰기 API 를 모두 막는다) |
| `more` | ev_more.js | DB 환경 요청 창, 객체 잠금, 파일 올리기, Wiki, 닫힌 PR | 없음 (쓰기 API 를 모두 막는다) |

결과 끝줄 `== 통과/전체 ok`. 실패하면 항목 아래에 원인이 붙고 종료 코드가 0 이 아니다.

## 주의

- `repo` 묶음은 시험 저장소에 실제로 이슈·라벨·마일스톤·브랜치를 만들었다 지운다. 중간에 멈추면 `e2e-` 로 시작하는 것이 남을 수 있으니 지운다.
- 서버에 아직 없는 API(예전 서버 컨테이너)는 `lib.js` 의 `OLD_BACKEND` 에 적어 두고 404 를 건너뛴다. 새 서버로 바꾸면 목록을 비운다.
- 화면 문구·배치를 바꾸면 선택자(단추 이름 등)도 같이 고친다.
