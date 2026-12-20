# gitea-docker 적용 자료 (ICAM 형상관리)

서버 `/data/gitea-docker` 에 그대로 복사해서 쓰는 자료입니다. 절차의 배경 설명은 [docs/ICAM_Gitea_적용절차.md](../../docs/ICAM_Gitea_적용절차.md), 포털이 쓸 API 는 [docs/ICAM_형상관리포털_Gitea_API_대응표.md](../../docs/ICAM_형상관리포털_Gitea_API_대응표.md)를 봅니다.

- 기존 `docker-compose.yml` 은 **고치지 않습니다.** 추가 설정은 `docker-compose.override.yml` 로 합쳐집니다.
- 조직·팀·사용자·저장소·브랜치 보호는 웹 화면 대신 **API 스크립트**(`ops/`)로 합니다. 포털이 나중에 같은 API 를 그대로 씁니다.
- 서버 주소·토큰·비밀번호는 이 자료에 없습니다. 토큰은 `secrets/` 파일에만 둡니다.

## 파일

| 파일 | 서버 위치 | 내용 |
|---|---|---|
| `docker-compose.override.yml` | `/data/gitea-docker/` | Actions 켜기(A1), 실행기 서비스(A7), 포털 웹훅 허용(B3, 주석) |
| `.env.example` | `/data/gitea-docker/.env` 로 복사 | 실행기 태그, 외부 액션 주소 |
| `runner/config.yaml` | `/data/gitea-docker/runner/` | 실행기 설정: 동시 1건, `icam-db` 라벨(Java 21), Tibero jar 읽기 전용 |
| `ops/lib.sh` | `/data/gitea-docker/ops/` | 공통 함수 (curl·sed·grep 만 사용, jq 불필요) |
| `ops/00-admin-token.sh` | 〃 | 작업용 관리자 토큰 → `secrets/admin_token` (600, 화면에 출력 안 함) |
| `ops/01-org-teams.sh` | 〃 | 조직 `icam`, 팀 `developers`·`db-approvers`·`admins` (A3) |
| `ops/02-users.sh` + `users.txt.example` | 〃 | 사용자 생성, 팀 배정 (A3) |
| `ops/03-repos.sh` | 〃 | `icam-docker`(빈 저장소), `icam-template`(템플릿) (A4) |
| `ops/04-branch-protection.sh` + `payloads/` | 〃 | `dev`·`main` 보호 규칙 (A5) |
| `ops/90-portal-api-test.sh` | 〃 | 포털 A안(Sudo) 가능 여부 시험 T1~T4 |
| `ops/99-revoke-admin-token.sh` | 〃 | 작업용 토큰 폐기 |
| `template-repo/` | `/data/gitea-docker/template-repo/` | 템플릿 저장소에 올릴 파일: `CODEOWNERS`, 시험 워크플로 `hello.yml`, `db/` |

모든 스크립트는 다시 실행해도 됩니다(이미 있으면 건너뛰거나 맞춥니다).

## 적용 순서

### 0. 복사와 백업 (A0)

개발 PC에서:
```bash
scp -r deploy/gitea-docker/. root@<gitea-host>:/data/gitea-docker/
```
`docker-compose.yml`, `secrets/`, `data/` 는 이 자료에 없으므로 덮어쓰지 않습니다.

서버에서:
```bash
cd /data/gitea-docker
chmod +x ops/*.sh
docker exec -u 1000 gitea-backup sh -c \
  'gitea dump -c /data/gitea/conf/app.ini -f /backups/gitea-dump-before-icam.zip'
ls -lh backups/ | tail -2          # 크기가 0 이 아닌지
cp docker-compose.yml docker-compose.yml.bak-$(date +%Y%m%d)
```

### 1. 비밀 폴더 권한 (A2)
```bash
chmod 700 secrets
```

### 2. Actions 켜기 (A1)
```bash
curl -sI https://github.com | head -1     # 응답 없으면 .env 에 GITEA_DEFAULT_ACTIONS_URL=self
cp .env.example .env && vi .env           # ACT_RUNNER_TAG 는 4단계 전에 채움
docker compose config > /dev/null && echo 설정OK
docker compose up -d gitea
docker exec gitea sh -c "env | grep '^GITEA__actions'"
```
> 2단계에서는 `up -d gitea` 처럼 서비스 이름을 꼭 지정합니다. `ACT_RUNNER_TAG` 를 채우기 전에 전체(`up -d`)를 올리면 실행기 이미지를 받지 못해 실패합니다.

### 3. 조직·팀·사용자·저장소·브랜치 보호 (A3~A5)
```bash
ops/00-admin-token.sh <관리자 아이디>
ops/01-org-teams.sh
cp ops/users.txt.example ops/users.txt && vi ops/users.txt
ops/02-users.sh                            # 임시 비밀번호는 화면에 한 번만 나옴 → 본인에게 직접 전달
ops/03-repos.sh create
```
개발 PC에서 이력 전체 push:
```bash
git remote add gitea http://<gitea-host>:3000/icam/icam-docker.git
git push gitea <통합 브랜치>:dev           # dev 시작점은 결정 필요 (적용절차 7장 5번)
git push gitea --all && git push gitea --tags
```
서버에서:
```bash
ops/03-repos.sh after-push                 # 기본 브랜치 = dev
ops/04-branch-protection.sh                # icam-docker, icam-template 의 dev·main
```

### 4. 실행기 (A6~A7)
1. 웹 화면 → 조직 `icam` 설정 → Actions → Runners → 새 실행기 → 등록 토큰 복사
2. 토큰 파일 (화면·기록에 남기지 않음):
   ```bash
   install -m 600 /dev/null secrets/runner_token
   vi secrets/runner_token
   ```
   **파일을 먼저 만들어야 합니다.** 없으면 Docker 가 같은 이름의 폴더를 만들어 실행기가 등록에 실패합니다.
3. Tibero JDBC jar 를 서버 `/opt/tibero-jdbc/` 에 둡니다(상용, 저장소에 넣지 않음).
4. 기동:
   ```bash
   mkdir -p runner && chown 1000:1000 runner
   docker compose up -d runner
   docker logs --tail 20 gitea-runner
   ```
5. Actions 비밀값·변수(`DB_JDBC_URL`, `TIBERO_JDBC_JAR`)는 적용절차 A6 표대로 웹 화면에서 넣습니다.
6. 작업 컨테이너 → 개발 Tibero 포트 확인 (적용절차 A7-7).

### 5. 동작 확인 (A8)
웹 화면 → `icam/icam-template` → Actions → `hello` → 수동 실행 → 성공.

### 6. 포털 A안 시험 (시험 사용자로만)
```bash
ops/90-portal-api-test.sh test03
```
마지막 결과 표(T1~T4)를 회신합니다. 토큰 값은 출력되지 않습니다.

### 7. 정리
```bash
ops/99-revoke-admin-token.sh <관리자 아이디>
```

## 되돌리기

| 대상 | 방법 |
|---|---|
| compose 추가분 | `mv docker-compose.override.yml docker-compose.override.yml.off && docker compose up -d --remove-orphans` |
| 실행기 | `docker compose stop runner && docker compose rm -f runner`, 웹 화면 Runners 에서 삭제 |
| 조직·사용자·저장소 | 웹 화면 관리자 메뉴에서 삭제 (스크립트는 삭제하지 않음) |
| 전체 | 0단계 백업(`gitea-dump-before-icam.zip`)과 `docker-compose.yml.bak-*` |

## 시험으로 확인할 것

| # | 항목 | 확인 방법 |
|---|---|---|
| T1~T4 | Sudo 행세, Sudo 토큰 발급, Sudo 커밋 작성자, 로그인 금지 사용자 Sudo | `ops/90-portal-api-test.sh` |
| T5 | `block_on_codeowner_reviews` + `.gitea/CODEOWNERS`: `db/` 를 바꾼 PR 이 `db-approvers` 승인 없이 막히는지 | `icam-template` 에서 시험 PR |
| T6 | 보호 파일(`.gitea/workflows/**` 등)을 바꾼 PR 이 일반 사용자는 병합 불가, `admins` 팀은 병합 가능한지 | 시험 PR. 결과에 따라 `payloads/*.json` 의 `block_admin_merge_override` 조정 |
| T7 | `dev` 직접 push 가 거부되는지 | test03 으로 push |
| T8 | 템플릿으로 만든 저장소에 브랜치 보호가 복사되는지 | `POST /repos/icam/icam-template/generate` (`protected_branch=true`) |

## 결정이 필요한 값

| 값 | 쓰이는 곳 | 상태 |
|---|---|---|
| `ACT_RUNNER_TAG` (Gitea 28.x 호환) | `.env` | 확인 필요 |
| github.com 외부 접속 여부 | `.env` `GITEA_DEFAULT_ACTIONS_URL` | 서버에서 확인 |
| `dev` 시작점(현재 통합 브랜치로 할지) | 3단계 push | 결정 필요 |
| 실행기 위치(이 서버 / 별도 VM) | 4단계 | 결정 필요 |
| 포털 서버 주소 | override 의 웹훅 허용 목록(B3) | 포털 구축 때 |
