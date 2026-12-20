# ICAM 웹 — 개발 PC(Docker)·개발서버·운영서버 환경 구축 가이드

- 대상: ICAM 웹 전환 개발자, 개발·운영 서버 담당자
- 기준일: 2026-12-17, 저장소 `icam-docker`
- 함께 볼 문서
  - [ICAM_전환_방법론_개발환경.md](ICAM_전환_방법론_개발환경.md): Gitea·VS Code·Claude Code 설정과 CI 예시
  - [web/backend/README.md](../web/backend/README.md): 프로필과 운영 환경변수
  - [web/backend/README_tibero.md](../web/backend/README_tibero.md): Tibero 드라이버, 읽기 전용 실행
  - 아키텍처 개선안 PPT `ICAM_개발배포_아키텍처_개선안.pptx`

> 표기
> - **[있음]**: 저장소에 이미 있는 것
> - **[안]**: 이 문서가 제안하는 것으로, 아직 만들지 않았음
> - **[결정 필요]**: 사용자·조직 결정이 있어야 진행할 수 있는 것

---

## 0. 한눈에 보기

| 환경 | 실행 방식 | DB | 배포·갱신 | 비고 |
|---|---|---|---|---|
| **개발 PC** | **Docker**(compose)로 백엔드·프런트·시험을 돌린다 | H2 메모리 DB(Oracle 모드, 가짜 데이터). 조회 확인만 개발 Tibero(`tibero-ro`, 읽기 전용) | 개인이 `docker compose up` | 고객 데이터·접속정보 없음 |
| **CI 러너** | 사내 Linux VM의 Gitea Actions 러너. 작업은 Docker 컨테이너 안에서 돈다 | H2만 | PR·병합마다 자동 | Tibero 접속정보를 갖지 않는다 |
| **개발서버** | VM에 **jar + systemd**로 설치하고, 앞단에 Nginx | Tibero 개발 DB **[결정 필요]**(웹 전용 스키마 안) | `dev` 브랜치 병합 때 자동 배포(rc 산출물) | 운영과 같은 방식으로 검증한다 |
| **운영서버** | VM·물리 서버에 **jar + systemd**로 설치하고, 앞단에 Nginx(TLS) | 현행 운영 Tibero(PB와 공용) | 승인 뒤 **개발서버에서 검증한 같은 산출물**을 반입 | 컨테이너 쓰지 않음(결정 2026-11-26) |

핵심 원칙은 다섯 가지입니다.
1. Docker는 **개발 PC와 CI에서만** 씁니다. 서버는 VM에 직접 설치합니다(`docs/웹전환_아키텍처.md` 10장의 확정 사항).
2. 산출물은 **한 번만 빌드**합니다. CI가 만든 jar와 정적 파일 묶음을 개발서버 → 운영서버 순서로 그대로 승격합니다.
3. 접속정보와 비밀값은 **환경변수로만** 넣습니다. 저장소·이미지·CI 설정에는 넣지 않습니다.
4. Tibero JDBC 드라이버(상용, 예외 승인)는 저장소와 이미지에 넣지 않고, 서버나 PC의 로컬 경로에서 불러옵니다.
5. 개발 Tibero에는 **읽기만** 합니다(CLAUDE.md DB 절대 규칙). 쓰기 시험은 H2로 합니다.

---

## 1. 개발 PC — Docker 환경

### 1.1 설치할 것

| 도구 | 필수 여부 | 용도 |
|---|---|---|
| Docker 실행 환경(1.2 참고) | 필수 | 백엔드·프런트·시험 실행 |
| Git for Windows | 필수 | `git config --global core.autocrlf false`, `git config --global core.longpaths true` |
| VS Code | 필수 | 편집. 확장 목록은 방법론 문서 4.4절 |
| JDK 21(Temurin)·Node.js 24 | **권장** | VS Code의 Java 언어 서버와 중단점 디버깅, Claude Code의 시험 실행. Docker만으로도 실행·시험은 되지만, 편집기 기능에는 호스트 JDK가 필요하다 |
| Tibero JDBC 드라이버 | 조회 확인 시만 | `tibero6-jdbc.jar`를 로컬 경로에 두기만 하고 저장소에는 넣지 않는다 |

### 1.2 Docker 실행 환경 고르기 **[결정 필요]**

Windows에서 Linux 컨테이너를 돌리면 어느 방식이든 내부적으로 **WSL2**를 씁니다. 사용자가 WSL을 직접 다룰 일은 1안·2안에는 없습니다.

| 안 | 내용 | 라이선스 | 판단 |
|---|---|---|---|
| 1안 Docker Desktop | 가장 일반적이고, 현재 PC에 설치되어 있음 | **조건부 무료.** 직원 250명 이상 또는 연매출 1천만 달러 이상인 회사는 유료 구독이 필요하다(Docker 이용약관) | 회사 규모를 확인해야 함. 유료라면 구매 승인 필요 |
| 2안 Rancher Desktop | Docker Desktop 대체품. "dockerd(moby)" 모드로 두면 `docker compose` 명령이 그대로 된다 | Apache-2.0 | **유료 조건에 걸리면 이 안을 추천** |
| 3안 WSL2 Ubuntu 안에 Docker Engine 직접 설치 | 무료(Apache-2.0) | Apache-2.0 | 명령을 WSL 셸에서 쳐야 하므로 PC마다 설정 부담이 있다 |

공통 설정은 다음과 같습니다.
- WSL2 메모리는 최소 8GB, 권장 12GB입니다. `%UserProfile%\.wslconfig` 예시는 아래와 같습니다. PC 메모리에 맞춰 조정합니다.
  ```ini
  [wsl2]
  memory=12GB
  processors=6
  ```
- 사내 프록시나 자체 서명 인증서를 쓰면, Docker 엔진과 빌드 이미지가 그 인증서를 신뢰하도록 등록합니다. 그러지 않으면 Maven·npm 내려받기가 실패합니다.

### 1.3 저장소 받기

```powershell
git clone https://git.<사내도메인>/ICAM/icam.git C:\PROJECT\source\icam-docker
```

- Gitea 이전 전까지는 기존 GitHub 원격을 씁니다. Gitea 주소는 **[결정 필요]**입니다.
- 원본 `ICAM2021/`은 읽기 전용입니다. 고객자료(`kernel/PDF` 등)와 접속정보(`*.ini`, `*.bat`)는 저장소에 들어오지 않게 막혀 있습니다(`.gitignore`, `.claude/settings.json`).
- `.gitattributes`가 줄끝을 관리합니다. `mvnw`·`*.sh`는 LF, `*.cmd`는 CRLF입니다. mvnw를 CRLF로 바꾸면 컨테이너 안에서 실행되지 않습니다.

### 1.4 모드 A — 통합 실행 **[있음]**

저장소 루트의 `docker-compose.yml`로 실행합니다. 기본은 `local` 프로필(H2 + 가짜 데이터)이고, 실DB에는 접속하지 않습니다.

```powershell
docker compose up -d --build
```

| 주소 | 내용 |
|---|---|
| http://127.0.0.1:28088 | 화면. Nginx 컨테이너가 정적 파일을 주고 `/api`를 백엔드로 넘긴다 |
| http://127.0.0.1:28080 | API(Spring Boot) |

- 포트는 `127.0.0.1`에만 열려서 이 PC에서만 접속됩니다. 포트를 바꾸려면 환경변수 `ICAM_WEB_PORT`, `ICAM_API_PORT`를 씁니다.
- 개발 로그인 계정(가짜)은 `web/backend/README.md`의 "개발 전용 사용자" 절에 있습니다. 예: `dev-admin01@example.invalid`.
- 로그 보기: `docker compose logs -f backend`
- 내리기: `docker compose down`

### 1.5 시험 **[있음]**

```powershell
docker compose --profile test run --rm backend-test
```

- 백엔드 전체 시험을 Java 21·H2로 돌립니다. Maven 저장소는 이름 있는 볼륨 `m2-cache`에 캐시합니다.
- 프런트 시험(vitest)용 서비스는 아직 없습니다. 지금은 호스트에서 `npm test`로 돌립니다. 컨테이너용은 부록 A의 **[안]**입니다.

### 1.6 개발 Tibero 조회 확인 **[있음]**

```powershell
$env:TIBERO_JDBC_JAR_HOST='C:\tools\tibero\tibero6-jdbc.jar'
$env:TB_JDBC_URL='jdbc:tibero:thin:@<host>:<port>:<db>'; $env:TB_UID='<계정>'; $env:TB_PWD='<비밀번호>'
docker compose -f docker-compose.yml -f docker-compose.tibero-ro.yml up -d --build backend frontend
```

- 값은 **그 셸에서만** 넣습니다. `.env`, compose 파일, 커밋, 메모에는 쓰지 않습니다.
- 쓰기·프로시저(허용 목록 밖)·잠금 SQL은 연결·JDBC·MyBatis 세 단계에서 막혀, 403 `E_READ_ONLY_DB`가 납니다.

### 1.7 모드 B — 고치면 바로 반영되는 개발 모드 **[안]**

모드 A는 이미지를 다시 빌드해야 고친 내용이 반영됩니다. 화면을 만드는 동안에는 다음 둘 중 하나를 씁니다.

| 방법 | 내용 | 권장 |
|---|---|---|
| B-1 호스트 실행 | `mvnw spring-boot:run -Dspring-boot.run.profiles=local`(백엔드 8080), `npm run dev`(프런트 5173, `/api`를 8080으로 프록시) | **가장 빠르다.** 디버깅·Claude Code 시험과 같은 방식이다 |
| B-2 컨테이너 개발 모드 | 소스를 컨테이너에 붙이고(bind mount) Vite 개발 서버와 `spring-boot:run`을 컨테이너에서 돌린다(부록 A) | PC마다 JDK·Node를 설치하지 않으려 할 때 |

B-2를 Windows에서 쓸 때 알아둘 점입니다.
- Windows 폴더(`C:\...`)를 Linux 컨테이너에 붙이면 파일 읽기가 느리고, 파일 변경 감지가 전달되지 않습니다.
  - Vite에는 `CHOKIDAR_USEPOLLING=true` 같은 polling 설정이 필요합니다.
  - `node_modules`는 컨테이너 볼륨에 둡니다.
- 더 빠르게 하려면 저장소를 **WSL2 파일시스템**(`\\wsl$\Ubuntu\home\<사용자>\...`)에 두는 방법이 있습니다. 다만 원본 `ICAM2021/` 위치와 Claude Code 작업 경로를 함께 옮겨야 하므로, 팀 표준으로 정할 때 결정합니다.

### 1.8 자주 생기는 문제

| 증상 | 원인·조치 |
|---|---|
| `npm ci` 실패(lock 파일) | Windows에서 만든 lock에 Linux 전용 선택 의존성이 빠진 경우입니다. Dockerfile이 `npm install`로 자동 보충합니다 **[있음]** |
| 포트 사용 중 | `ICAM_WEB_PORT`·`ICAM_API_PORT`로 바꿉니다 |
| 백엔드 시험 중 메모리 부족 | `.wslconfig` 메모리를 늘립니다. 시험을 동시에 여러 개 돌리지 않습니다 |
| `./mvnw: not found` 또는 `\r` 오류 | mvnw 줄끝이 CRLF로 바뀐 경우입니다. `git checkout -- web/backend/mvnw` |
| 보고서 PDF의 한글이 빈칸 | 컨테이너에 한글 글꼴이 없어서입니다. 운영과 같은 방식(`ICAM_REPORT_FONT_PATH`)으로 글꼴을 붙입니다 **[결정 필요: 글꼴 선정 C6c-07]** |

---

## 2. CI — Gitea Actions

방법론 문서 4.1절(Gitea 서버)과 4.6절(`ci.yml` 예시)을 따릅니다. 여기에는 배포와 이어지는 부분만 적습니다.

1. **러너**: 사내 Linux VM 1대에 `act_runner`를 둡니다. 작업은 Docker 컨테이너 안에서 돌고, 러너 이미지에는 JDK 21·Node 24·gitleaks를 넣습니다.
2. **PR마다** 다음을 돌립니다. 모두 통과해야 병합할 수 있습니다.
   - 백엔드 `./mvnw -B verify`(H2만)
   - 프런트 `npm ci && npm run lint && npm run typecheck && npm test -- --run`
   - 비밀 스캔
   - conv_gate
3. **`dev`에 병합되면** 산출물을 만들어 보관합니다 **[안]**.
   - 백엔드: `icam-backend-<버전>.jar`
   - 프런트: `icam-frontend-<버전>.tar.gz`(`npm run build`의 `dist/`)
   - 각각 sha256을 함께 둡니다.
   - 보관 위치는 **Gitea 패키지 저장소(Generic)**를 추천합니다. Gitea 내장 기능이고 MIT입니다.
   - 버전 규칙: `dev`는 `1.2.3-rc.<빌드번호>`, `main` 태그는 `v1.2.3`
4. 산출물이 만들어지면 **개발서버 자동 배포**를 실행합니다. 러너가 배포 스크립트(3.6절)를 SSH로 부릅니다.
5. 사내망이 인터넷을 막고 있으면 Maven·npm 프록시 저장소(Nexus OSS 등)와 `actions/*` 미러가 필요합니다 **[결정 필요]**.

---

## 3. 개발서버 구축 (VM)

운영과 **같은 방식**(jar + systemd + Nginx)으로 설치합니다. 그래야 개발서버에서 검증한 것이 운영에서도 그대로 동작합니다.

### 3.1 구성과 운영체제 **[결정 필요]**

- **1대 구성**: Nginx + API를 한 VM에 둡니다. 배치·연계는 필요해지면 나눕니다.
- 크기는 4 vCPU / 16GB / 디스크 200GB를 출발점으로 하고, 실측 뒤 조정합니다. 보고서 작업 폴더와 업로드 파일 용량에 따라 달라집니다.
- **운영체제를 고를 때 꼭 볼 점**: "PC 프로그램 서버 실행(C14)"으로 옮긴 원본 exe 17개(`PcExeCatalog`: us_jonga, dart_baed, fx_rate 등)는 **Windows 실행 파일**입니다.

| 안 | 내용 |
|---|---|
| Linux 서버 | jar·Nginx 운영은 표준적입니다. 다만 C14 exe를 돌리려면 ① exe 전용 Windows 작업 서버를 따로 두고 호출 방식을 바꾸거나, ② 파이썬 원본 소스를 받아 Linux용으로 다시 만들어야 합니다 |
| Windows Server | C14 exe를 그대로 돌릴 수 있습니다. 대신 서비스 등록은 systemd가 아니라 WinSW 등 Windows 서비스 래퍼(MIT)를 씁니다. Nginx 대신 IIS 역방향 프록시를 쓸 수도 있습니다 |

이 문서의 예시는 Linux 기준입니다. Windows Server로 정하면 같은 항목을 Windows 방식으로 바꿔 적습니다.

### 3.2 설치

```bash
# 예: RHEL 계열·Ubuntu 공통 개념 — 사내 표준 OS 패키지 방식을 따른다
# 1) JDK 21 (Eclipse Temurin), Nginx, 한글 글꼴(OFL — 선정 결정 후)
# 2) 서비스 계정과 폴더
sudo useradd -r -s /sbin/nologin icam
sudo mkdir -p /opt/icam/releases /etc/icam /var/log/icam /var/lib/icam/report-work /opt/tibero
sudo chown -R icam:icam /opt/icam /var/log/icam /var/lib/icam
sudo chmod 700 /var/lib/icam/report-work
# 3) Tibero JDBC 드라이버 — 보유 라이선스 파일을 서버에만 둔다(저장소·산출물에 넣지 않음)
sudo cp tibero6-jdbc.jar /opt/tibero/ && sudo chmod 644 /opt/tibero/tibero6-jdbc.jar
```

| 폴더 | 용도 |
|---|---|
| `/opt/icam/releases/<버전>/` | 산출물(jar, 프런트 정적 파일). `/opt/icam/current`는 이 폴더를 가리키는 심볼릭 링크 |
| `/etc/icam/icam-backend.env` | 환경변수(소유 root:icam, 권한 0640) |
| `/var/lib/icam/report-work` | 보고서 작업 폴더(필수, 700) |
| 공유 스토리지(NAS) | 업로드·첨부·연계 파일과 엑셀 양식. 운영 이중화 대비 **[결정 필요]** |

### 3.3 환경변수 파일 **[있음 — README 기준]**

개발서버도 `prod` 프로필로 띄우고, 값만 개발 DB로 넣습니다. `prod`는 이름과 달리 "Tibero에 쓰기 가능한 서버용 프로필"입니다. `local`은 H2 전용이고 `tibero-ro`는 읽기 전용입니다.

```ini
# /etc/icam/icam-backend.env — 값은 저장소에 커밋하지 않는다
ICAM_DB_URL=jdbc:tibero:thin:@<db-host>:<port>:<db>
ICAM_DB_USERNAME=<계정>
ICAM_DB_PASSWORD=<비밀번호>
ICAM_ROW_KEY_SECRET=<32바이트 이상 임의 값>
ICAM_LOGIN_KEY_SECRET=<16자 이상 임의 값>
ICAM_DB_GROUP=<jTier_dbname 대응 값>
ICAM_REPORT_WORK_DIR=/var/lib/icam/report-work
ICAM_REPORT_FONT_PATH=<한글 글꼴 TTF>
ICAM_REPORT_FONT_BOLD_PATH=<한글 굵은 글꼴 TTF>
ICAM_TRUSTED_PROXIES=127\.0\.0\.1|::1
TIBERO_JDBC_JAR=/opt/tibero/tibero6-jdbc.jar
# C14 서버 실행 exe 폴더 — 비우면 exe 단추는 '미설정' 메시지(원본 실패 문구)를 낸다
ICAM_PCEXE_BASE_DIR=<exe 폴더>
```

- 필수 값이 비어 있으면 기동이 실패합니다. `local` 프로필과 함께 켜도 기동이 막힙니다.
- **화면별 설정**(`icam.asis.<화면>.*`)도 채워야 합니다. 예: 엑셀 양식 폴더 `icam.asis.pyjs140.template-dir`·`pyjs150.template-dir`, 관리 사번 `…manage-user`, FTP·메일 정보. 목록은 6장의 명령으로 뽑습니다.

### 3.4 systemd 서비스

```ini
# /etc/systemd/system/icam-backend.service
[Unit]
Description=ICAM web backend (Spring Boot)
After=network-online.target
Wants=network-online.target

[Service]
User=icam
Group=icam
EnvironmentFile=/etc/icam/icam-backend.env
Environment=TZ=Asia/Seoul
ExecStart=/usr/bin/java -Duser.timezone=Asia/Seoul -Dfile.encoding=UTF-8 \
  -Dloader.path=/opt/tibero/tibero6-jdbc.jar \
  -jar /opt/icam/current/icam-backend.jar --spring.profiles.active=prod
SuccessExitStatus=143
Restart=on-failure
RestartSec=10

[Install]
WantedBy=multi-user.target
```

- `-Dloader.path`로 Tibero 드라이버를 싣습니다. `web/backend/README.md`의 예시 서비스 파일에는 이 줄이 빠져 있으니 위 내용을 씁니다.
- 시간대는 반드시 Asia/Seoul입니다. 앱과 DB 서버 모두 NTP로 동기화합니다(README 운영 전제).

### 3.5 Nginx

```nginx
server {
    listen 443 ssl http2;
    server_name icam-dev.<사내도메인>;
    ssl_certificate     /etc/nginx/tls/icam.crt;
    ssl_certificate_key /etc/nginx/tls/icam.key;
    add_header Strict-Transport-Security "max-age=31536000" always;

    root /opt/icam/current/frontend;
    client_max_body_size 50m;

    location /api/ {
        proxy_pass http://127.0.0.1:8080;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $remote_addr;   # 덮어쓴다 — $proxy_add_x_forwarded_for 금지(C4-SEC-R01)
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_read_timeout 300s;
    }
    location /assets/ { try_files $uri =404; add_header Cache-Control "public, max-age=31536000, immutable"; }
    location /        { try_files $uri /index.html; add_header Cache-Control "no-cache"; }
}
```

- `/api` 경로와 SPA 처리(`try_files … /index.html`)는 개발 PC 컨테이너의 `web/frontend/docker/nginx.conf`와 같습니다.
- 세션·CSRF 쿠키는 `prod`에서 항상 Secure이므로 **HTTPS가 필수**입니다.

### 3.6 배포 스크립트 **[안]**

CI 러너가 개발서버에 SSH로 접속해 실행합니다. 운영에서는 승인자가 실행합니다.

```bash
# /opt/icam/bin/deploy.sh <버전>
set -euo pipefail
V="$1"; R=/opt/icam/releases/$V
mkdir -p "$R/frontend"
# 1) 산출물 받기(Gitea 패키지 저장소)와 sha256 검증
curl -fsSLO "https://git.<사내도메인>/api/packages/ICAM/generic/icam/$V/icam-backend-$V.jar"
curl -fsSLO "https://git.<사내도메인>/api/packages/ICAM/generic/icam/$V/icam-frontend-$V.tar.gz"
curl -fsSLO "https://git.<사내도메인>/api/packages/ICAM/generic/icam/$V/SHA256SUMS"
sha256sum -c SHA256SUMS
mv "icam-backend-$V.jar" "$R/icam-backend.jar"; tar -xzf "icam-frontend-$V.tar.gz" -C "$R/frontend"
# 2) 전환과 재시작
ln -sfn "$R" /opt/icam/current
systemctl restart icam-backend
# 3) 상태 확인(로그인 없이 열리는 경로)
for i in $(seq 1 30); do curl -fs http://127.0.0.1:8080/api/auth/csrf >/dev/null && exit 0; sleep 2; done
echo "기동 확인 실패 — 이전 버전으로 되돌린다"; exit 1
```

- 되돌리기: 이전 버전 폴더로 `ln -sfn`한 뒤 재시작합니다. 최근 5개 버전은 남겨 둡니다.
- 상태 확인 전용 경로(Spring Boot Actuator의 health)는 아직 없습니다. 위 예시는 `GET /api/auth/csrf`로 대신합니다. Actuator 추가는 후속 과제입니다 **[안]**.

### 3.7 개발서버 DB **[결정 필요]**

| 안 | 내용 | 비고 |
|---|---|---|
| A. 웹 전용 스키마(추천) | 개발 Tibero에 웹 시험용 스키마를 따로 만들고, 표 구조·코드 표·원본 프로시저를 복제한다 | 저장·삭제·프로시저 실행 시험이 가능하다. 매퍼 SQL에 박힌 스키마 접두어(ICAM.·KFS.·KSD.) 처리와 **CLAUDE.md DB 규칙 개정**이 필요하다 |
| B. 개발자별 개인 스키마 | A안을 개발자 수만큼 둔다 | 충돌이 없지만 관리 부담이 있다 |
| C. 현행 유지 | 개발서버도 개발 Tibero에 읽기 전용(`tibero-ro`)으로 붙는다 | 저장 시험은 H2로만 한다 |

---

## 4. 운영서버 구축

개발서버(3장)와 같고, 아래만 다릅니다.

| 항목 | 운영 |
|---|---|
| 대수 | Web(Nginx) 2대, API 2대 이상, 배치·연계 1~2대(`웹전환_아키텍처.md` 10장) |
| 세션 이중화 | Spring Session(DB 저장) 또는 L4 Sticky Session **[결정 필요]** |
| 같은 값을 써야 하는 비밀 | `ICAM_ROW_KEY_SECRET`·`ICAM_LOGIN_KEY_SECRET`은 **모든 API 노드가 같아야** 한다 |
| 파일 | 업로드·보고서·연계 파일과 엑셀 양식은 **공유 스토리지(NAS)**에 둔다. API 서버 로컬에 두면 안 된다 |
| 보고서 작업 폴더 | 노드마다 다른 폴더(`ICAM_REPORT_WORK_DIR`) |
| 배포 | **자동 배포 없음.** `main` 태그 `v1.2.3` + 변경 승인 기록 뒤, 개발서버에서 검증한 **같은 산출물**(sha256 일치)을 사내 승인 경로로 반입한다 **[결정 필요: 반입 경로·승인자]** |
| DB | 현행 운영 Tibero(PB 공용). 구조를 바꾸지 않는다. PB와 함께 쓰는 기간의 메뉴·입력 통제는 공존 방식 결정 뒤 정한다(아키텍처 12장) |
| 보안 | Swagger 꺼짐(`prod` 기본). TLS·HSTS는 Nginx에서. 신뢰 프록시는 Nginx 주소만(`ICAM_TRUSTED_PROXIES`) |
| 감시·백업 | 앱 로그는 사내 표준으로 수집하고, `/etc/icam`과 서비스 파일을 백업한다. 보고서 작업 폴더 디스크 사용량을 감시한다 |

---

## 5. 환경별 비밀값·드라이버 관리

| 항목 | 개발 PC | CI | 개발서버 | 운영 |
|---|---|---|---|---|
| DB 접속정보 | 셸 환경변수(`tibero-ro`만) | **없음** | `/etc/icam/icam-backend.env` | 같은 방식, 운영 담당자만 접근 |
| Tibero JDBC jar | 로컬 경로 → 컨테이너 읽기 전용 마운트 | 없음 | `/opt/tibero/` | `/opt/tibero/` |
| 화면별 비밀(FTP·메일·API 키) | 쓰지 않음(기본 꺼짐) | 없음 | env 파일 | env 파일 |
| 저장소·이미지·산출물 | **넣지 않는다**(비밀 스캔으로 확인) | | | |

---

## 6. 서버 담당자가 채울 설정 목록 뽑기

화면을 전환하면서 원본에 하드코딩되어 있던 값(관리 사번, 양식 폴더, FTP·메일 정보 등)을 설정 키로 바꿨습니다. 서버별 설정표는 아래 명령으로 뽑아 관리합니다.

```bash
cd web/backend/src/main/java
grep -rhoE '\$\{icam\.[a-z0-9.-]+' . | sed 's/\${//' | sort -u > /tmp/icam-settings.txt
grep -rhoE 'ICAM_PCEXE_[A-Z_]+' . | sort -u >> /tmp/icam-settings.txt
```

- 키마다 기본값, 비어 있을 때의 동작(대부분은 원본의 실패 메시지가 그대로 뜸), 어느 화면이 쓰는지는 각 화면 설계서(`analysis/design/<화면>.md`)의 설정 키 항목에 있습니다.
- 스프링 설정 키는 환경변수로 넣을 때 점을 밑줄로, 소문자를 대문자로 바꿉니다. 예: `icam.asis.pyjs140.template-dir` → `ICAM_ASIS_PYJS140_TEMPLATEDIR`. 하이픈은 지웁니다.

---

## 7. 결정 필요 사항

| # | 항목 | 영향 |
|---|---|---|
| 1 | 개발 PC Docker 도구(1.2): Docker Desktop 유료 조건 해당 여부 | 해당하면 Rancher Desktop으로 표준화 |
| 2 | **서버 운영체제(3.1)**: Linux / Windows Server | C14 exe 17개의 실행 방식 |
| 3 | 개발서버 DB(3.7): A·B·C | 저장 시험 범위, CLAUDE.md 규칙 개정 |
| 4 | Gitea 주소·일정, 산출물 보관소 | CI·배포 스크립트 주소 |
| 5 | 운영 반입 경로와 승인자 | 운영 배포 절차 |
| 6 | 세션 이중화 방식 | 운영 API 2대 이상 구성 |
| 7 | 보고서 한글 글꼴(C6c-07) | PDF 출력 |
| 8 | 공존 방식(아키텍처 12장) | 운영 오픈 순서·메뉴 통제 |
| 9 | 사내망 인터넷 차단 여부 | Maven·npm·Docker 이미지 미러 필요 여부 |

---

## 8. 구축 체크리스트

**개발 PC**
- [ ] Docker 도구 설치, WSL2 메모리 설정, `docker compose version`
- [ ] 저장소 clone, `core.autocrlf false`, `core.longpaths true`
- [ ] `docker compose up -d --build` → http://127.0.0.1:28088 에서 개발 계정으로 로그인
- [ ] `docker compose --profile test run --rm backend-test` 통과
- [ ] (권장) JDK 21·Node 24, VS Code Java 언어 서버가 `web/backend`를 인식함

**CI**
- [ ] act_runner 등록, PR 시험 통과, `dev` 병합 때 산출물·sha256 업로드

**개발서버**
- [ ] 운영체제 결정, JDK 21·Nginx·글꼴 설치, 서비스 계정·폴더
- [ ] env 파일 작성(0640), Tibero 드라이버 배치, systemd 등록
- [ ] HTTPS 접속, `/api/auth/csrf` 200, 로그인·조회 확인
- [ ] 배포 스크립트로 rc 배포와 되돌리기를 한 번씩 시험

**운영서버**
- [ ] 이중화(Web 2·API 2), 같은 비밀값, NAS 마운트
- [ ] 반입 경로·승인 절차 문서화, 개발서버와 sha256 일치 확인 뒤 배포

---

## 부록 A. 컨테이너 개발 모드 compose **[안 — 아직 저장소에 없음]**

```yaml
# docker-compose.dev.yml — 소스 연결(bind mount) 개발 모드. 사용: docker compose -f docker-compose.dev.yml up
name: icam-dev
services:
  backend-dev:
    image: eclipse-temurin:21-jdk
    working_dir: /src
    command: ["./mvnw", "spring-boot:run", "-Dspring-boot.run.profiles=local",
              "-Dspring-boot.run.jvmArguments=-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=*:5005"]
    volumes:
      - ./web/backend:/src
      - m2-cache:/root/.m2
    ports:
      - "127.0.0.1:8080:8080"
      - "127.0.0.1:5005:5005"     # VS Code 원격 디버깅(attach)
  frontend-dev:
    image: node:24-bookworm-slim
    working_dir: /src
    command: ["sh", "-c", "npm ci || npm install; npm run dev -- --host 0.0.0.0"]
    environment:
      CHOKIDAR_USEPOLLING: "true"   # Windows 폴더 연결 시 변경 감지
      VITE_API_TARGET: http://backend-dev:8080   # vite.config.ts 프록시 대상 변수 — 도입 시 설정 파일에 반영 필요
    volumes:
      - ./web/frontend:/src
      - fe-node-modules:/src/node_modules
    ports:
      - "127.0.0.1:5173:5173"
  frontend-test:
    image: node:24-bookworm-slim
    profiles: ["test"]
    working_dir: /src
    command: ["sh", "-c", "npm ci || npm install; npx vitest run --pool=forks --maxWorkers=1"]
    volumes:
      - ./web/frontend:/src
      - fe-node-modules:/src/node_modules
volumes:
  m2-cache:
  fe-node-modules:
```

- 지금 `vite.config.ts`의 `/api` 프록시 대상은 `localhost:8080`으로 고정되어 있습니다. 컨테이너끼리 연결하려면 대상을 환경변수로 받도록 한 줄을 고쳐야 합니다.
- 백엔드가 고친 내용을 자동으로 다시 시작하려면 spring-boot-devtools(Apache-2.0)를 개발 의존성으로 추가해야 합니다. 이 안을 채택할 때 함께 결정합니다.
