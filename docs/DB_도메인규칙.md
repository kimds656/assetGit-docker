# DB 도메인 규칙 (열 이름 → 자료형)

> **자동 생성 — 직접 수정 금지.** `python -I tools/domain_rules.py` 로 다시 만든다. 사람의 결정은 `tools/domain_rules_overrides.csv` 에 넣는다.
> 입력: `analysis/db/schema/columns.tsv`(현행 Tibero 데이터 사전 추출본, 스키마 ICAM·ICOM·KSD) · 입력 해시 `727e7330380575d1`
> 표본: 표 1,729개, 열 43,130개. 접미어 규칙 88개(확정 24 · 권장 11 · 결정 필요 53), 이름 규칙 43개.

## 1. 적용 규칙 (Claude Code·개발자 공통)

열을 새로 만들거나(ALTER TABLE … ADD) 표를 만들 때 이 순서로 정한다.

1. **이름**: 대문자 + 밑줄. 기존 용어(아래 접미어)를 그대로 쓴다. 같은 뜻의 새 약어를 만들지 않는다 — 예: 비고는 `REMARK` 가 아니라 현행 다수인 `BIGO`.
2. **자료형**: 이름 전체가 2장 표에 있으면 그 형, 없으면 접미어(3장)의 표준형을 쓴다.
   - `확정`·`확정(사람)` → 그대로 쓴다.
   - `권장` → 쓰되, 같은 표의 비슷한 열과 맞는지 확인한다.
   - `결정 필요` 또는 표에 없음 → **제안만 하고 사용자에게 묻는다.** 정해지면 overrides 에 넣고 다시 생성한다.
3. **NULL 여부**: 새 열은 기본 NULL 허용으로 추가한다. 기존 행이 있는 표에 NOT NULL 을 붙이려면 기본값과 함께 사용자에게 묻는다.
4. **문자형 표기**: 데이터 사전은 `VARCHAR` 로 보이지만 Tibero 에서 `VARCHAR2` 와 같다. DDL 에는 `VARCHAR2(n)` 으로 쓴다.
5. **주석**: `COMMENT ON COLUMN 표.열 IS '한글 용어'` 를 함께 만든다(현행 열 주석은 일부만 있다).

### 1.1 DDL 을 만들 때의 절차

1. 규칙대로 DDL 과 되돌리기 DDL 을 만든다 — `db/changes/V<번호>__<내용>.sql`, `db/changes/U<번호>__<내용>.sql`.
2. **영향 분석**(실행 전 필수): 그 표를 쓰는 곳을 PB 소스(`src-export/`)·DB 원문(프로시저·함수)·웹 매퍼에서 찾는다.
   - 특히 **열 목록 없는 `INSERT INTO 표 VALUES (…)`** 와 `SELECT *` 결과를 위치로 쓰는 코드 — 열을 더하면 깨진다(예: 원본 w_sg130d·w_sg150d 의 KSD_GIJUNGA INSERT).
   - 같은 표를 보는 뷰·시노님·트리거.
3. 사용자에게 DDL·되돌리기·영향 목록을 보여 주고, **그 1건의 실행 요청**을 받는다(CLAUDE.md DB 규칙 — 일괄 허용 없음). 개발 DB 는 ERP 개발자 공용이다.
4. 실행 뒤 조회로 확인: 열 존재(`ALL_TAB_COLUMNS`), 무효 오브젝트(`ALL_OBJECTS WHERE status='INVALID'`).
5. 데이터 사전 추출본(`analysis/db/schema/`)을 갱신하고 이 문서를 다시 생성한다. H2 시험 표(`web/backend/src/main/resources/db/local/schema-*.sql`)에 같은 열이 필요하면 함께 고친다.

## 2. 이름 전체 규칙 (자주 쓰는 열)

같은 이름이 40번 이상 나오는 열. 이 표에 있으면 접미어 규칙보다 우선한다.

| 열 이름 | 건수 | 표준형 | 비율 | 판정 | 용어(사람) | 그 밖의 형 | 현행 주석 예 |
|---|---|---|---|---|---|---|---|
| `CORP_GR` | 1,291 | **VARCHAR(8)** | 98% | 확정 |  | VARCHAR(12) 14, VARCHAR(30) 2, VARCHAR(5) 1 | 운용(자문)사, 회사 |
| `FUND_CD` | 554 | **VARCHAR(12)** | 95% | 확정 |  | VARCHAR(20) 12, VARCHAR(5) 8, VARCHAR(30) 6 | 펀드코드, 신청펀드 |
| `JM_CD` | 431 | **VARCHAR(12)** | 96% | 확정 |  | VARCHAR(20) 7, VARCHAR(30) 4, VARCHAR(90) 4 | 종목코드, 원종목코드 |
| `TR_YMD` | 173 | **DATE** | 98% | 확정 |  | VARCHAR(20) 2, VARCHAR(8) 1 | 기준일, 매매체결일자 |
| `TR_CO_CD` | 158 | **VARCHAR(5)** | 70% | 권장 |  | VARCHAR(9) 17, VARCHAR(7) 16, VARCHAR(12) 6 | 매매처코드, 매매처 |
| `TR_CD` | 147 | **VARCHAR(3)** | 95% | 확정 |  | VARCHAR(12) 5, VARCHAR(4) 2, VARCHAR(5) 1 | 거래코드, 거래구분(V00,V11,V12) |
| `IP_USER` | 134 | **VARCHAR(10)** | 60% | 결정 필요 |  | VARCHAR(6) 45, VARCHAR(20) 4, VARCHAR(8) 2 | 입력자, 입력ID |
| `JM_NM` | 113 | **VARCHAR(100)** | 19% | 결정 필요 |  | VARCHAR(50) 20, VARCHAR(200) 17, VARCHAR(40) 13 | 종목명, 종목명 KIS>KBP>NICE |
| `UPD_USER` | 112 | **VARCHAR(10)** | 48% | 결정 필요 |  | VARCHAR(20) 29, VARCHAR(30) 19, VARCHAR(50) 5 | 변경입력자, 최종수정자 |
| `BALH_CO` | 95 | **VARCHAR(5)** | 91% | 확정 |  | VARCHAR(7) 4, VARCHAR(10) 2, VARCHAR(6) 1 | 발행회사코드, 발행기관 |
| `BS_TYPE` | 92 | **NUMBER(1)** | 78% | 권장 |  | NUMBER 19, VARCHAR(1) 1 | 종목헷지유형 |
| `SANGHW_YMD` | 89 | **DATE** | 97% | 확정 |  | VARCHAR(8) 3 | 상환일자, 만기일 |
| `TR_AEK` | 86 | **NUMBER(17)** | 53% | 결정 필요 |  | NUMBER 26, NUMBER(15) 5, NUMBER(13) 4 | 거래금액, 거래액 |
| `SEQ_NO` | 82 | **NUMBER** | 44% | 결정 필요 |  | NUMBER(5) 34, NUMBER(3) 4, NUMBER(2) 3 | 순번, 원거래순번 |
| `KOSCOM_CD` | 77 | **VARCHAR(12)** | 52% | 결정 필요 |  | VARCHAR(6) 34, VARCHAR(30) 1, VARCHAR(10) 1 | Koscom코드, KOSCOM 코드 |
| `DANC_GB` | 66 | **VARCHAR(1)** | 92% | 확정 |  | VARCHAR(2) 3, VARCHAR(15) 1, CHAR(1) 1 | 단축구분, 시장구분(A:장내,C:코스닥) |
| `BALH_YMD` | 64 | **DATE** | 95% | 확정 |  | VARCHAR(8) 3 | 발행일자, 발행일 |
| `SUNG_COST` | 64 | **NUMBER(17)** | 48% | 결정 필요 |  | NUMBER 25, NUMBER(17,4) 4, NUMBER(13) 3 | 선급비용 |
| `TYPE_TRENCH` | 64 | **VARCHAR(20)** | 100% | 확정 |  |  | 전략타입(KSDCODE)[V10]:트 |
| `IP_YMD` | 63 | **DATE** | 100% | 확정 |  |  | 입력일시 |
| `DT_WORK` | 62 | **DATE** | 100% | 확정 |  |  | 처리일, 일자 |
| `UPD_DT` | 62 | **VARCHAR(20)** | 85% | 확정 |  | DATE 9 |  |
| `CHUI_AEK` | 61 | **NUMBER(17)** | 52% | 결정 필요 |  | NUMBER 21, NUMBER(15) 3, NUMBER(17,4) 3 | 당일 장부가액, 취득액 |
| `TR_SEQ` | 58 | **NUMBER** | 40% | 결정 필요 |  | NUMBER(3) 20, NUMBER(6) 9, VARCHAR(12) 3 | 거래순번, 매매자료번호(예탁원이 부여한 일련번호 |
| `FUND_CURRENCY` | 57 | **VARCHAR(3)** | 86% | 확정 |  | VARCHAR(12) 7, VARCHAR(1) 1 | 펀드 기준통화 |
| `JASAN_GB` | 57 | **VARCHAR(2)** | 67% | 결정 필요 |  | VARCHAR(1) 12, VARCHAR(12) 3, VARCHAR(5) 2 | 자산구분(96), 자산구분 |
| `IP_TIME` | 56 | **DATE** | 96% | 확정 |  | VARCHAR(25) 2 |  |
| `PYOM_IYUL` | 56 | **NUMBER** | 86% | 확정 |  | NUMBER(11,10) 7, NUMBER(7,4) 1 | 표면이율 |
| `SYS_ID` | 55 | **VARCHAR(12)** | 91% | 확정 |  | VARCHAR(20) 3, VARCHAR(10) 2 |  |
| `REG_DT` | 53 | **VARCHAR(20)** | 100% | 확정 |  |  |  |
| `REG_ID` | 53 | **VARCHAR(12)** | 94% | 확정 |  | VARCHAR(20) 2, VARCHAR(80) 1 |  |
| `TAX_GB` | 53 | **VARCHAR(1)** | 89% | 확정 |  | VARCHAR(10) 5, VARCHAR(2) 1 |  |
| `UPD_ID` | 53 | **VARCHAR(12)** | 94% | 확정 |  | VARCHAR(20) 2, VARCHAR(80) 1 |  |
| `HAEJI_YMD` | 51 | **DATE** | 98% | 확정 |  | VARCHAR(8) 1 |  |
| `FUND_NM` | 48 | **VARCHAR(120)** | 50% | 결정 필요 |  | VARCHAR(90) 5, VARCHAR(100) 5, VARCHAR(200) 4 | 펀드코드(광고상품명), 펀드 |
| `BUY_DATE` | 46 | **VARCHAR(8)** | 93% | 확정 |  | DATE 2, VARCHAR(20) 1 | 매수일자(개별법), 매입일자 (%-매입평균) |
| `KSD_JM_CD` | 45 | **VARCHAR(12)** | 100% | 확정 |  |  | 예탁원종목코드(잔고대사용), 종목코드 |
| `SUNHU_GB` | 43 | **VARCHAR(1)** | 91% | 확정 |  | VARCHAR(2) 4 | 선후취구분(B2) |
| `AF_IJA_YMD` | 42 | **DATE** | 100% | 확정 |  |  |  |
| `AUDIT_GB` | 42 | **VARCHAR(1)** | 95% | 확정 |  | VARCHAR(2) 2 | Audit_gb, Audit구분 |
| `BF_IJA_YMD` | 42 | **DATE** | 100% | 확정 |  |  |  |
| `SANGHW_AEK` | 41 | **NUMBER(17)** | 63% | 결정 필요 |  | NUMBER 14, NUMBER(15) 1 | @상환금액 |
| `BF_GYUL_YMD` | 40 | **DATE** | 100% | 확정 |  |  | 전결산일 |

## 3. 접미어 규칙

열 이름의 마지막 `_` 뒤 토큰. 표본 30개 이상만. 판정 기준: 확정 ≥ 85%, 권장 ≥ 70%.

| 접미어 | 건수 | 표준형 | 비율 | 판정 | 용어(사람) | 그 밖의 형 | 현행 주석 예 |
|---|---|---|---|---|---|---|---|
| `CD` | 2,434 | **VARCHAR(12)** | 56% | 결정 필요 |  | VARCHAR(5) 328, VARCHAR(3) 255, VARCHAR(6) 102 | 펀드코드, 종목코드, 원종목코드 |
| `YMD` | 2,397 | **DATE** | 98% | 확정 |  | VARCHAR(8) 53, VARCHAR(20) 3 | 생성일자, 감사일자, 기준일 |
| `AEK` | 1,869 | **NUMBER** | 73% | 권장 |  | NUMBER(17) 282, NUMBER(13) 138, NUMBER(17,4) 42 | 거래금액, 금액, 결제금액 |
| `GB` | 1,548 | **VARCHAR(1)** | 71% | 권장 |  | VARCHAR(2) 314, VARCHAR(4) 35, VARCHAR(10) 26 | 자산구분(96), Audit_gb, 단축구분 |
| `GR` | 1,368 | **VARCHAR(8)** | 93% | 확정 |  | VARCHAR(2) 41, VARCHAR(4) 15, VARCHAR(12) 15 | 운용(자문)사, 회사, 회사코드 |
| `SEQ` | 734 | **NUMBER(9)** | 64% | 결정 필요 |  | NUMBER 116, NUMBER(3) 40, NUMBER(8) 24 | 생성순번, 순번, 수신순번 |
| `NM` | 573 | **VARCHAR(100)** | 18% | 결정 필요 |  | VARCHAR(50) 80, VARCHAR(40) 61, VARCHAR(80) 56 | 종목명, 종목명 KIS>KBP>NICE, 평가기관명 |
| `RT` | 446 | **NUMBER** | 76% | 권장 |  | NUMBER(10,6) 16, NUMBER(7,4) 14, NUMBER(10,4) 11 | 수익율, 수익률, 매입수익률 |
| `IJA` | 428 | **NUMBER** | 84% | 권장 |  | NUMBER(17) 43, NUMBER(13) 10, NUMBER(17,4) 7 | 미수이자, 당일미수이자, 선매출이자수령일 |
| `NO` | 423 | **NUMBER** | 22% | 결정 필요 |  | NUMBER(6) 51, NUMBER(5) 46, VARCHAR(40) 30 | 순번, 주문번호, SM_No |
| `YN` | 403 | **VARCHAR(1)** | 95% | 확정 |  | CHAR(1) 17, VARCHAR(5) 3, VARCHAR(2) 1 | 삭제여부, 순자산대상여부(Y/N), 사용여부 |
| `ID` | 375 | **VARCHAR(12)** | 41% | 결정 필요 |  | VARCHAR(10) 35, VARCHAR(20) 33, VARCHAR(40) 31 | 프로그램ID, 운용역ID, 권한ID |
| `USER` | 372 | **VARCHAR(10)** | 55% | 결정 필요 |  | VARCHAR(6) 50, VARCHAR(20) 43, VARCHAR(30) 28 | 입력자, 입력ID, 변경입력자 |
| `JUSU` | 341 | **NUMBER** | 69% | 결정 필요 |  | NUMBER(17) 24, NUMBER(13) 22, NUMBER(9) 18 | 거래주수, 수량(주수,액면), 전잔주수 |
| `TAX` | 254 | **NUMBER** | 48% | 결정 필요 |  | NUMBER(17,4) 82, NUMBER(13) 19, NUMBER(17) 10 | 거래세, 당일 예수원천세, 선납원천세 |
| `DANGA` | 249 | **NUMBER** | 47% | 결정 필요 |  | NUMBER(9,2) 67, NUMBER(10,4) 14, NUMBER(17,6) 8 | 거래단가, 평가단가, 단가 |
| `DT` | 246 | **DATE** | 52% | 결정 필요 |  | VARCHAR(20) 108, VARCHAR(8) 9 | 생성일시, 확정일, 점검일시 |
| `GA` | 227 | **NUMBER** | 65% | 결정 필요 |  | NUMBER(17) 36, NUMBER(8,2) 17, NUMBER(7) 14 | 최초기준가, 행사가격, 발행가 |
| `PER` | 199 | **NUMBER** | 61% | 결정 필요 |  | NUMBER(3) 23, NUMBER(5,2) 13, NUMBER(9,5) 12 | 손익율 |
| `TIME` | 197 | **DATE** | 76% | 권장 |  | CHAR(14) 8, VARCHAR(6) 7, VARCHAR(5) 7 | 수신일시, hh24:mi, 작업시간대 |
| `COST` | 194 | **NUMBER** | 61% | 결정 필요 |  | NUMBER(17) 48, NUMBER(13) 10, NUMBER(17,4) 9 | 선급비용 |
| `SONIK` | 187 | **NUMBER** | 82% | 권장 |  | NUMBER(13) 16, NUMBER(17) 12, NUMBER(17,2) 2 | 평가손익, 환산손익, 거래손익 |
| `AEKM` | 183 | **NUMBER(17)** | 52% | 결정 필요 |  | NUMBER 69, NUMBER(17,4) 6, NUMBER(15) 5 | 당일액면, 액면가, @액면(주수,좌수) |
| `TYPE` | 182 | **NUMBER(1)** | 40% | 결정 필요 |  | VARCHAR(1) 39, NUMBER 28, VARCHAR(2) 9 | 종목헷지유형, 유형, 펀드유형 |
| `CO` | 181 | **VARCHAR(5)** | 86% | 확정 |  | VARCHAR(8) 10, VARCHAR(7) 4, VARCHAR(10) 3 | 발행회사코드, 발행기관, 발행기관코드 |
| `QTY` | 179 | **NUMBER** | 45% | 결정 필요 |  | NUMBER(17) 77, NUMBER(12) 8, NUMBER(16) 3 | 거래수량, 매입주수, 매도주수 |
| `CURRENCY` | 174 | **VARCHAR(3)** | 94% | 확정 |  | VARCHAR(12) 7, VARCHAR(10) 1, VARCHAR(5) 1 | 통화, 펀드 기준통화, 종목통화 |
| `BIGO` | 171 | **VARCHAR(200)** | 31% | 결정 필요 |  | VARCHAR(500) 28, VARCHAR(300) 21, VARCHAR(100) 13 | 비고, 비고(운용지시내용), 비고(참고) |
| `BP` | 169 | **NUMBER** | 91% | 확정 |  | VARCHAR(1) 13, NUMBER(3) 2 |  |
| `DATE` | 159 | **DATE** | 59% | 결정 필요 |  | VARCHAR(8) 57, VARCHAR(20) 8 | 매수일자(개별법), 매입일자 (%-매입평균), 매입일자(개별법) |
| `JWA` | 157 | **NUMBER** | 83% | 권장 |  | NUMBER(17) 10, NUMBER(15) 7, NUMBER(13) 3 | 설정좌수, ys_30>당일설정좌수, ys_30>당일해지좌수 |
| `IYUL` | 126 | **NUMBER** | 60% | 결정 필요 |  | NUMBER(11,10) 34, VARCHAR(1) 15, NUMBER(5,4) 1 | 표면이율 |
| `NAME` | 105 | **VARCHAR(256)** | 34% | 결정 필요 |  | VARCHAR(80) 15, VARCHAR(100) 14, VARCHAR(30) 12 | 수신 전문파일명, 참석자이름(부서) |
| `CODE` | 101 | **VARCHAR(12)** | 40% | 결정 필요 |  | VARCHAR(30) 18, VARCHAR(20) 16, VARCHAR(4) 8 | 종류 + 분류, 모델포트폴리오 코드 |
| `SUSU` | 83 | **NUMBER** | 65% | 결정 필요 |  | NUMBER(9) 14, NUMBER(17) 5, NUMBER(13) 4 | 수수료, 수수료 cf. 채권-1만원에 대한 수, @수수료 |
| `ILSU` | 81 | **NUMBER** | 52% | 결정 필요 |  | NUMBER(5) 20, NUMBER(6) 10, NUMBER(3) 4 | 일수, 잔존일수, 잔존일수KIS채권평가값 |
| `DATA` | 78 | **VARCHAR(4000)** | 36% | 결정 필요 |  | VARCHAR(500) 12, NUMBER(9,3) 10, BLOB 7 | 수신자료, 파일자료, 수신 전문내용 |
| `BOSU` | 76 | **NUMBER** | 78% | 권장 |  | NUMBER(7) 15, NUMBER(11) 1, CLOB 1 |  |
| `CHGTIME` | 74 | **DATE** | 100% | 확정 |  |  | 생성(변경)시간, 수신일시, 변경시간 |
| `WORK` | 65 | **DATE** | 95% | 확정 |  | CHAR(32) 3 | 처리일, 일자, 처리일자 |
| `TRENCH` | 64 | **VARCHAR(20)** | 100% | 확정 |  |  | 전략타입(KSDCODE)[V10]:트 |
| `CHA` | 63 | **NUMBER** | 81% | 권장 |  | NUMBER(13) 11, NUMBER(17) 1 |  |
| `GWAMOK` | 62 | **VARCHAR(5)** | 69% | 결정 필요 |  | VARCHAR(12) 10, VARCHAR(10) 6, VARCHAR(2) 2 | 계정과목, 계정과목코드, 계정과목(GS) |
| `GIJUN` | 61 | **VARCHAR(1)** | 97% | 확정 |  | DATE 2 | 공시기준일 (Darts) cf. 공시 |
| `SIGA` | 58 | **NUMBER(3)** | 69% | 결정 필요 |  | NUMBER(17) 6, NUMBER(7) 5, NUMBER(13) 3 | 시가, 종목시가, 시장시가 |
| `VALUE` | 57 | **NVARCHAR(4000)** | 32% | 결정 필요 |  | NUMBER 16, VARCHAR(15) 4, NUMBER(15) 3 | 점검자료, 초과값, 기본값 |
| `HOICHA` | 54 | **NUMBER(2)** | 85% | 확정 |  | NUMBER(5) 8 | 총이자지급회차 |
| `SU` | 52 | **NUMBER(2)** | 44% | 결정 필요 |  | VARCHAR(1) 8, NUMBER(5) 6, NUMBER(7) 4 | 이자지급연수, 대용수량, 대차수량 |
| `CHGUSER` | 51 | **VARCHAR(6)** | 100% | 확정 |  |  | 생성(변경)자, 변경자, 생성자 |
| `TRUSTEE` | 49 | **VARCHAR(5)** | 100% | 확정 |  |  | 거래소(해외보관처) / 주식발행기관 |
| `DAY` | 48 | **NUMBER** | 92% | 확정 |  | VARCHAR(1) 3, VARCHAR(10) 1 |  |
| `ENM` | 48 | **VARCHAR(120)** | 31% | 결정 필요 |  | VARCHAR(80) 10, VARCHAR(100) 7, VARCHAR(160) 5 | 세부코드 영문약칭, 국가영문명, 통화영문명 |
| `JASAN` | 48 | **NUMBER** | 67% | 결정 필요 |  | NUMBER(13) 4, VARCHAR(20) 2, VARCHAR(3) 2 | 순자산, 순자산(종목별일때), 약관상순자산(종목별일때) |
| `01` | 47 | **NUMBER(22,15)** | 26% | 결정 필요 |  | DATE 9, NUMBER 8, VARCHAR(200) 4 | 총수익지수 (1년이하), 콜연동지수 (1년이하), 평균스프레드(%) (1년이하) |
| `02` | 47 | **NUMBER(22,15)** | 26% | 결정 필요 |  | DATE 9, NUMBER 8, VARCHAR(200) 4 | 총수익지수 (1년~2년), 콜연동지수 (1년~2년), 평균스프레드(%) (1년~2년) |
| `CNT` | 47 | **NUMBER** | 55% | 결정 필요 |  | NUMBER(5) 11, NUMBER(3) 3, NUMBER(6) 2 | 컴플라이언스건수, 컴플라이언스위반건수, 평가액이 0이 아닌 일수 |
| `AMT` | 46 | **NUMBER** | 57% | 결정 필요 |  | NUMBER(17,2) 12, NUMBER(17) 5, NUMBER(7) 2 | 단위액면, 목표치(금액등 사용자입력값), 콜제외금액 |
| `03` | 45 | **NUMBER(22,15)** | 27% | 결정 필요 |  | DATE 9, NUMBER 8, VARCHAR(200) 4 | 총수익지수 (2년~3년), 콜연동지수 (2년~3년), 평균스프레드(%) (2년~3년) |
| `05` | 45 | **NUMBER(22,15)** | 27% | 결정 필요 |  | DATE 9, NUMBER 8, VARCHAR(200) 4 | 총수익지수 (3년~5년), 콜연동지수 (3년~5년), 평균스프레드(%) (3년~5년) |
| `MSG` | 43 | **VARCHAR(500)** | 30% | 결정 필요 |  | VARCHAR(300) 10, VARCHAR(1000) 4, VARCHAR(100) 3 | 저장작업 정지이유 메세지(등록 또는 , 위반내역, 체크내역 |
| `VAT` | 43 | **NUMBER** | 98% | 확정 |  | VARCHAR(1) 1 |  |
| `CHASU` | 42 | **NUMBER** | 50% | 결정 필요 |  | NUMBER(6) 19, NUMBER(5) 2 | 차수, 송신차수 |
| `UNIT` | 42 | **NUMBER** | 43% | 결정 필요 |  | NUMBER(7) 15, NUMBER(4) 3, VARCHAR(2) 3 | 분배단위(1:단,10:10단위,100, 운용단위(원:10,천만원:20,억:3, SM계산근거(액면) 입력단위(10:원 |
| `BAED` | 41 | **NUMBER** | 95% | 확정 |  | NUMBER(17,4) 1, NUMBER(13) 1 |  |
| `CHG` | 41 | **NUMBER** | 68% | 결정 필요 |  | NUMBER(9) 7, NUMBER(10) 6 |  |
| `END` | 41 | **DATE** | 95% | 확정 |  | VARCHAR(255) 1, NUMBER(3) 1 | 신청종료일, 청약종료일 |
| `09900` | 39 | **NUMBER** | 100% | 확정 |  |  |  |
| `10` | 39 | **NUMBER** | 31% | 결정 필요 |  | DATE 9, NUMBER(20,4) 5, VARCHAR(200) 4 |  |
| `T` | 38 | **NUMBER(1)** | 39% | 결정 필요 |  | NUMBER(2) 15, NUMBER 5, NUMBER(17) 3 | 사용횟수, 전환사채 보유잔고(펀드별절사없음), 교환사채 보유잔고(펀드별절사없음) |
| `COLOR` | 37 | **VARCHAR(40)** | 70% | 권장 |  | NUMBER 6, VARCHAR(1) 4, VARCHAR(10) 1 |  |
| `GWA` | 37 | **NUMBER** | 89% | 확정 |  | NUMBER(13) 4 |  |
| `CALC` | 36 | **VARCHAR(1)** | 100% | 확정 |  |  | 과표손익 계산 방식(2718사용) 1 |
| `REMARK` | 36 | **VARCHAR(500)** | 42% | 결정 필요 |  | VARCHAR(1000) 9, VARCHAR(100) 8, VARCHAR(300) 3 | 비고, 상세설명 |
| `COUNT` | 35 | **NUMBER** | 94% | 확정 |  | NUMBER(5) 2 | 손실횟수 |
| `START` | 35 | **DATE** | 94% | 확정 |  | VARCHAR(255) 1, NUMBER(3) 1 | 신청개시일, 청약개시일 |
| `06` | 34 | **DATE** | 26% | 결정 필요 |  | NUMBER 8, VARCHAR(200) 4, NUMBER(15) 2 |  |
| `DSCR` | 34 | **VARCHAR(100)** | 24% | 결정 필요 |  | VARCHAR(900) 8, VARCHAR(400) 8, VARCHAR(30) 2 | 점검내용, 총괄내역, 점검한도 상세설명 |
| `G` | 34 | **NUMBER(1)** | 44% | 결정 필요 |  | NUMBER(2) 15, NUMBER(3) 4 |  |
| `TOT` | 34 | **NUMBER** | 41% | 결정 필요 |  | NUMBER(22,15) 12, NUMBER(17) 5, NUMBER(5,2) 2 | 전일자산총액, 전일순자산총액, 총수익지수 (종합) |
| `YMD1` | 34 | **DATE** | 88% | 확정 |  | VARCHAR(8) 4 |  |
| `04` | 33 | **DATE** | 27% | 결정 필요 |  | NUMBER 8, VARCHAR(200) 4, VARCHAR(50) 2 |  |
| `GI` | 33 | **NUMBER(3)** | 88% | 확정 |  | NUMBER(5) 3, VARCHAR(2) 1 |  |
| `RESULT` | 33 | **VARCHAR(256)** | 30% | 결정 필요 |  | VARCHAR(1) 9, VARCHAR(90) 9, VARCHAR(6000) 1 | 수신결과 |
| `07` | 32 | **DATE** | 28% | 결정 필요 |  | NUMBER 8, VARCHAR(200) 4, VARCHAR(50) 2 |  |
| `DR` | 32 | **NUMBER** | 75% | 권장 |  | NUMBER(17) 6, NUMBER(15,5) 2 | 주수변동, 평가액변동, 질권주식수변동 |
| `GIGAN` | 32 | **NUMBER(5)** | 66% | 결정 필요 |  | NUMBER(2) 5, NUMBER 2, NUMBER(3) 2 |  |
| `08` | 30 | **DATE** | 30% | 결정 필요 |  | NUMBER 8, VARCHAR(200) 4, NUMBER(30,15) 2 |  |
| `09` | 30 | **DATE** | 30% | 결정 필요 |  | NUMBER 8, VARCHAR(200) 4, NUMBER(30,15) 2 |  |

## 4. 규칙 대상이 아닌 것

- 작업표 범용 열(`C01`, `N01` 처럼 문자 1개 + 숫자) — 화면·프로시저가 임시로 쓰는 열이라 형이 제각각이다.
- 표본이 30개 미만인 접미어 — 비슷한 뜻의 기존 접미어를 쓰거나 사용자에게 묻는다.

## 5. 사람의 결정 넣기

`tools/domain_rules_overrides.csv` 에 한 줄씩 넣고 다시 생성한다. `type` 을 채우면 그 형이 `확정(사람)` 이 되고, `term` 은 한글 용어 칸에 나온다.

```csv
key,kind,type,term,note
NM,suffix,VARCHAR(100),명,이름 열 표준 길이 — 2026-12-17 결정
BIGO,name,VARCHAR(200),비고,
```
