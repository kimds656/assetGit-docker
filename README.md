# 형상관리 구축 자료 (cms-docker)

ICAM 저장소(icam-web, 지금 PC 폴더 이름은 icam-docker)에서 형상관리 구축에 필요한 자료만 복사했습니다.
- 복사일: 2026-12-20
- 원본: 브랜치 `feat/pbl-extract-ui-designer`, 커밋 `ed0b2dfba` + 아직 커밋하지 않은 최신 작업본

**읽는 순서:** 1 → 2 → 3 → 4

| 순서 | 문서 | 내용 |
|---|---|---|
| 1 | [docs/ICAM_아키텍처_통합정리.md](docs/ICAM_아키텍처_통합정리.md) | 확정 사항·결정 대기·문서 지도(전체 구성도) |
| 2 | [docs/ICAM_소스관리_전체흐름.md](docs/ICAM_소스관리_전체흐름.md) | 병행기·정착기, 소스 전환 흐름, 형상관리 흐름(그림 1~4) |
| 3 | [docs/ICAM_형상관리포털_설계서.md](docs/ICAM_형상관리포털_설계서.md) | 포털(Gitea 기반) 설계: 인증, 화면, 개인 스키마(8.7), 온보딩(8.8), 사용가이드(8.9) |
| 4 | [docs/ICAM_Gitea_적용절차.md](docs/ICAM_Gitea_적용절차.md)(배경) + [deploy/asset-cms/](deploy/asset-cms/README.md)(실행 순서) | Gitea 설치·조직·팀·브랜치 보호·실행기 |

## asset-cms 소스 (2026-12-20 추가)

| 위치 | 내용 |
|---|---|
| [docs/asset-cms_구성방안.md](docs/asset-cms_구성방안.md) | 형상관리 시스템 구성 방안(통합 정리) |
| [docs/asset-cms_소스아키텍처.md](docs/asset-cms_소스아키텍처.md) | 소스 구조, Docker 실행, 관리자 연동 설정(Gitea 서버·DB 접속 정보) |
| `backend/`, `frontend/` | asset-cms 서버(Spring Boot)·화면(React) |
| `docker-compose.yml`, `scripts/local-init.ps1` | 개발 PC 통합 실행 |
| `deploy/asset-cms/` | 서버 배포(/data/asset-cms) |

## 폴더

| 폴더 | 내용 |
|---|---|
| `docs/` | 설계·절차 문서. 아래 표 |
| `docs/guide/` | 포털 사용가이드 원본: 형상관리 프로세스, 개발자용, 관리자용 |
| `docs/img/` | 그림(SVG): 전체 아키텍처, 단계와 수명, 병행기 구성, 동기화 흐름, 형상관리 흐름 |
| `deploy/asset-cms/` | 서버 배포 한 벌: asset-cms + **Gitea 포함** compose, Gitea 운영 스크립트(ops), 실행기 설정, 템플릿 저장소. **비밀값 없음**(secrets/는 서버에서 만듦). 이전의 `deploy/gitea-docker/`(기존 Gitea에 덧붙이는 방식)는 쓰지 않아 지웠다(2026-12-20). 문서에 남은 `deploy/gitea-docker` 경로는 `deploy/asset-cms`로 읽는다 |
| `db/tools/` | 개인 스키마 적재 도구(`load_personal.py` + `LoadPersonal.java`), H2 시험, 마스킹 규칙(빈 틀) |
| `db/personal/` | 개인 ID 대응표(빈 틀) |
| `tools/` | PB 변경 동기화(`pb_change_impact.py`, `pbl_extract.py`, `pb_inventory.py`), DB 변경 스캔(`db_change_scan.py`), Tibero 읽기 전용 실행기(`parity_sql/tibero_select.ps1`) |
| `analysis/db/` | DB 로직 Java 전환 공수 추정과 1단계 대상 목록(J1 판단 근거) |

## docs 목록

| 영역 | 문서 |
|---|---|
| 전체 | ICAM_아키텍처_통합정리, ICAM_소스관리_전체흐름, 웹전환_아키텍처(DB 부분은 폐기 표시), ICAM_웹전환_가이드 |
| 포털·Gitea | ICAM_형상관리포털_설계서, ICAM_형상관리포털_Gitea_API_대응표, ICAM_Gitea_적용절차 |
| DB 형상관리 | ICAM_DB_형상관리방안(개인 스키마·용량·적재 도구·ICAM_FA), ICAM_DB_형상관리_구성도, DB_도메인규칙 |
| 개발 환경 | ICAM_형상관리_개발환경_아키텍처검토, ICAM_개발자_온보딩, ICAM_개발서버환경_구축가이드, ICAM_전환_방법론_개발환경, ICAM_개발배포_아키텍처_개선안.pptx, 에이전트_자동동기화_구성 |
| 병행기 동기화 | ICAM_PB변경_현행화절차 |
| DB 로직 | ICAM_DB로직_Java전환_검토서 |

## 복사하지 않은 것

- **ICAM 원본과 소스:** `ICAM2021/`, `src-export/`, `web/`
- **ICAM 데이터 기준 목록:** `_pbl_manifest.csv`, `_db_manifest.csv`. 대상 환경에서 `manifest`·`scan`으로 다시 만듭니다
- **접속정보·비밀값 일체**

## 대상 환경에 옮겨 쓸 때 주의

- `tools/`의 PB·DB 도구는 ICAM 저장소 구조를 전제로 합니다.
  - `pb_change_impact.py`는 `src-export/`·`analysis/inventory/`·`web/`를 씁니다.
  - `db/tools/load_personal.py`는 `analysis/db/schema/columns.tsv`와 웹 매퍼를 씁니다.
  - 포털 저장소에서는 **참고 구현**으로 보고, 실제 실행은 각 시스템 저장소에서 합니다.

## 원래 이 폴더에 있던 문서 (손대지 않음)

ICAM_형상관리시스템_분석설계서, DB_형상관리방안_3단계, 형상관리_전체흐름_설계서, DB원문_추출적용_구현방안, 형상관리_CICD_시스템정의서
