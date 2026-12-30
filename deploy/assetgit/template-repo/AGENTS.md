# 저장소 규칙 (AI 코딩 도구·사람 공통)

이 저장소는 assetGit 형상관리를 따른다. **Git 저장소가 유일한 기준**이고, DB 에는 저장소 파일만 `db` 도구·파이프라인으로 넣는다.
아래 규칙을 어기는 변경은 push 때의 `db-me`, PR 때의 `db-pr` 이 막는다. 예시의 `ICAM` 은 기준 스키마 이름 자리다(저장소마다 다름). 이 파일을 바꾸는 PR 은 `admins` 승인이 필요하다.

## 1. 폴더

| 경로 | 내용 | 규칙 |
|---|---|---|
| `db/objects/<스키마>/<종류>/<이름>.sql` | 프로시저·함수·패키지(`package`, `package_body`)·뷰·트리거·타입·동의어 원문 | 1파일 1객체. 스키마·이름은 대문자, 종류 폴더는 소문자(예: `db/objects/ICAM/procedure/SP_SETTLE_CALC.sql`) |
| `db/changes/V<14자리 시각>__설명.sql` | 표·열·인덱스·시퀀스·데이터 변경 | 반드시 되돌리기 짝 `U<같은 시각>__설명.sql` 을 함께 만든다. **이미 병합된 V/U 는 고치거나 지우지 않는다**(새 V 로) |
| `db/changes/V…__risk_설명.sql` | 데이터가 사라지는 변경(DROP TABLE·DROP COLUMN·TRUNCATE) | 이 이름일 때만 허용, `dba` 승인 필수 |
| `db/seed/R__설명.sql` | 기준 데이터(코드·메뉴 행) | 바뀔 때마다 다시 실행된다. `MERGE INTO … WHEN NOT MATCHED THEN INSERT` 로 **두 번 돌아도 같은 결과**가 나오게 쓴다. DDL 금지 |
| `db/tests/<스키마>/<오브젝트 이름>.sql` | 스모크 시험 | 그 오브젝트가 바뀌면 `db-pr` 이 CI 스키마에서 실행하고 되돌린다 |
| `db/admin/` · `db/config/` · `.gitea/` | 관리 작업·가림 규칙·워크플로 | **AI 가 만들거나 고치지 않는다.** assetGit 화면의 요청으로만 생긴다 |

## 2. DB 원문 작성 규칙

- 오브젝트 파일은 `CREATE OR REPLACE <종류> <이름> …` 로 쓰고, PL/SQL 은 끝에 혼자 있는 `/` 줄을 둔다.
- 스키마 이름은 파일에 **기준 스키마 이름(예: `ICAM.`)** 으로 쓴다. `ICAM_WORK.`·`ICAM_DEV01.` 같은 작업 스키마 이름을 쓰지 않는다(도구가 넣을 때 바꾼다).
- **SP·함수·패키지 본문·트리거 안에 `COMMIT`·`ROLLBACK`(SAVEPOINT 되돌리기 제외)·`PRAGMA AUTONOMOUS_TRANSACTION` 을 새로 넣지 않는다.** 트랜잭션은 부르는 쪽(화면·배치)이 정한다.
  꼭 필요하면 파일에 `-- @lint-allow commit: 사유` 처럼 사유를 적는다(검토자가 본다). 규칙 이름: `commit`, `rollback`, `autonomous`, `dynamic-ddl`.
- `EXECUTE IMMEDIATE 'DROP …'`·`'TRUNCATE …'` 같은 동적 DDL 을 새로 넣지 않는다.
- **파라미터·반환형·패키지 명세(호출 계약)를 바꾸지 않는 것이 기본이다.** 바꿔야 하면 사람에게 먼저 묻고, 화면·배치·다른 DB 코드의 호출부를 같은 PR 에서 고친다. 기존 `EXCEPTION` 처리와 오류 코드를 지우지 않는다.
- 변경 스크립트의 `UPDATE`·`DELETE` 에는 반드시 `WHERE` 를 쓴다(새 열로 옮기기처럼 모든 행이 맞으면 `-- @lint-allow no-where: 사유`). `GRANT ALL` 은 쓰지 않는다(권한은 `db/admin`).
- 새 열은 NULL 허용이나 기본값을 두어 기존 코드가 깨지지 않게 한다(호환 변경). 열 삭제·형식 변경은 assetGit "열 추가·삭제 요청"을 쓴다.
  표는 공용 작업 스키마 한 벌이라 push 하면 모든 개발자에게 바로 보인다. 그래서 호환 안 되는 변경(기본값 없는 NOT NULL 추가, `MODIFY`, 이름 바꾸기, `__risk_` 파일)은
  push 해도 공용에 넣지 않고 PR 병합 때 넣는다(`db-me` 경고). 그 V 뒤의 V 도 순서를 지키려고 함께 미뤄진다.
- `INSERT` 는 언제나 열 목록을 적는다(`INSERT INTO 표 (열, …) VALUES …`). 열 목록이 없으면 표에 열이 늘 때 깨진다(경고 `insert-columns`).
- 파일은 UTF-8, 줄바꿈 LF(`.gitattributes`). 줄 끝 공백도 원문으로 본다.

## 3. 스모크 시험 (`db/tests/`)

```sql
-- db/tests/ICAM/SP_SETTLE_CALC.sql — 끝나면 도구가 되돌린다(ROLLBACK). CI 스키마에는 데이터가 없으니 필요한 행은 직접 넣는다.
INSERT INTO ICAM.TB_SETTLE (SETTLE_ID, AMT) VALUES (-1, 1000);

DECLARE
  v_fee NUMBER;
BEGIN
  ICAM.SP_SETTLE_CALC(-1, v_fee);
  IF NVL(v_fee, -1) <> 10 THEN
    RAISE_APPLICATION_ERROR(-20001, '수수료 기대 10, 실제 ' || v_fee);
  END IF;
END;
/
```

- 실패는 예외로 알린다. 시험 안에서 `COMMIT`·DDL(`CREATE`·`ALTER`·`DROP`·`TRUNCATE`)을 쓰지 않는다.
- 시험하는 SP 가 안에서 COMMIT 하면 되돌릴 수 없다. 그래서 2장의 COMMIT 규칙이 있다.

## 4. 작업 순서

1. assetGit 작업 선점(DB 형상 → 작업 선점): 권장. 개인 스키마에는 선점 없이도 들어가지만, 같은 오브젝트를 고치는 사람이 있으면 병합 때 겹친다.
2. 작업 브랜치(`feature/<이슈>-<설명>`)에서 원문 수정 → 커밋 → **push**.
3. push 하면 assetGit 가 `db-me` 를 실행한다: 검사 → 내 변경 전부(V·오브젝트·기준 데이터)를 내 개인 스키마(`<기준>_<내 아이디>`)에만 → 스모크 시험(되돌림).
   개인 스키마는 공용 작업 스키마의 전체 구조·코드 복제본이다(데이터는 필요한 것만 직접 가져온다). 공용 작업 스키마는 dev 병합 뒤에만 바뀐다.
   결과는 assetGit → 저장소 → 파이프라인 → `db-me`. 실패하면 고쳐서 다시 push.
4. 개인 스키마(SQL 도구·로컬 웹)로 시험 → PR(→ `dev`). `db-pr` 통과·승인 뒤 병합되면 파이프라인이 기준 스키마에 넣는다.

- DB 에 SQL 도구로 직접 `CREATE OR REPLACE` 하지 않는다. 매일 대조(`db-drift`)가 찾아 흡수 PR 을 만든다.
- 접속 정보·비밀번호를 커밋·PR 에 쓰지 않는다. 내 개인 스키마 접속 파일은 assetGit → 설정 → DB connection 에서 받아 PC 에만 둔다(`~/.assetgit/db.properties`, 로컬 웹용 `application-local-tibero.properties` — git 에 올리지 않음).
- 개인 스키마 시험 데이터: 공용 작업 스키마는 SELECT 만 된다. 필요한 행만 `INSERT INTO 표 (열…) SELECT 열… FROM <공용>.표 WHERE …` 로 내 스키마에 넣는다(SELECT * 금지, 전체 복사 금지).
- 내 개인 스키마에 브랜치를 다시 넣으려면 파이프라인 → `db-me` → 실행.

## 5. 시험 데이터가 필요할 때 (개발 DB → 공용)

공용 작업 스키마에 수정 로직을 시험할 행이 없으면, 개발 DB(기준 스키마)에서 **필요한 행만** 옮겨 달라고 요청한다. DB 에 직접 넣지 않는다.

1. 추출 조건을 만든다: Claude Code 에서 `/test-data <시험할 내용>`(`.claude/commands/test-data.md`). 다른 도구도 같은 형식으로 만든다.
   ```
   @load TB_SETTLE WHERE SETTLE_YM = '202612' AND CUST_ID = 'C001'
   @load TB_SETTLE_DTL WHERE SETTLE_NO IN (SELECT SETTLE_NO FROM ICAM.TB_SETTLE WHERE SETTLE_YM = '202612' AND CUST_ID = 'C001')
   ```
   한 표 한 줄, 부모 표 먼저, 조건은 SELECT 의 WHERE 하나(`;`·주석·DB 링크·데이터를 바꾸는 말 금지), 스키마는 기준 이름, 한 표 최대 10000건.
2. assetGit → DB 형상 → **Test data load request** 에 붙여 넣기 → **Check row counts**(개발 DB 건수) → 사유 적고 요청.
   `db/admin/A…__work_load.sql` PR 이 생기고, PR 에 추출 SQL·건수가 실린다. AI 가 이 파일을 직접 만들지 않는다.
3. `dba` 가 추출 SQL·건수·개인정보를 확인하고 승인 → `admins` 병합 → `db-admin` 이 공용에 MERGE(같은 기본 키 행은 덮어씀, 다른 행은 그대로, 모두 한 트랜잭션) → 공지.
