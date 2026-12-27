# 저장소 규칙 (AI 코딩 도구·사람 공통)

이 저장소는 asset-cms 형상관리를 따른다. **Git 저장소가 유일한 기준**이고, DB 에는 저장소 파일만 `db` 도구·파이프라인으로 넣는다.
아래 규칙을 어기는 변경은 push 때의 `db-me`, PR 때의 `db-pr` 이 막는다. 예시의 `ICAM` 은 기준 스키마 이름 자리다(저장소마다 다름). 이 파일을 바꾸는 PR 은 `admins` 승인이 필요하다.

## 1. 폴더

| 경로 | 내용 | 규칙 |
|---|---|---|
| `db/objects/<스키마>/<종류>/<이름>.sql` | 프로시저·함수·패키지(`package`, `package_body`)·뷰·트리거·타입·동의어 원문 | 1파일 1객체. 스키마·이름은 대문자, 종류 폴더는 소문자(예: `db/objects/ICAM/procedure/SP_SETTLE_CALC.sql`) |
| `db/changes/V<14자리 시각>__설명.sql` | 표·열·인덱스·시퀀스·데이터 변경 | 반드시 되돌리기 짝 `U<같은 시각>__설명.sql` 을 함께 만든다. **이미 병합된 V/U 는 고치거나 지우지 않는다**(새 V 로) |
| `db/changes/V…__risk_설명.sql` | 데이터가 사라지는 변경(DROP TABLE·DROP COLUMN·TRUNCATE) | 이 이름일 때만 허용, `dba` 승인 필수 |
| `db/seed/R__설명.sql` | 기준 데이터(코드·메뉴 행) | 바뀔 때마다 다시 실행된다. `MERGE INTO … WHEN NOT MATCHED THEN INSERT` 로 **두 번 돌아도 같은 결과**가 나오게 쓴다. DDL 금지 |
| `db/tests/<스키마>/<오브젝트 이름>.sql` | 스모크 시험 | 그 오브젝트가 바뀌면 `db-pr` 이 CI 스키마에서 실행하고 되돌린다 |
| `db/admin/` · `db/config/` · `.gitea/` | 관리 작업·가림 규칙·워크플로 | **AI 가 만들거나 고치지 않는다.** asset-cms 화면의 요청으로만 생긴다 |

## 2. DB 원문 작성 규칙

- 오브젝트 파일은 `CREATE OR REPLACE <종류> <이름> …` 로 쓰고, PL/SQL 은 끝에 혼자 있는 `/` 줄을 둔다.
- 스키마 이름은 파일에 **기준 스키마 이름(예: `ICAM.`)** 으로 쓴다. `ICAM_WORK.`·`ICAM_DEV01.` 같은 작업 스키마 이름을 쓰지 않는다(도구가 넣을 때 바꾼다).
- **SP·함수·패키지 본문·트리거 안에 `COMMIT`·`ROLLBACK`(SAVEPOINT 되돌리기 제외)·`PRAGMA AUTONOMOUS_TRANSACTION` 을 새로 넣지 않는다.** 트랜잭션은 부르는 쪽(화면·배치)이 정한다.
  꼭 필요하면 파일에 `-- @lint-allow commit: 사유` 처럼 사유를 적는다(검토자가 본다). 규칙 이름: `commit`, `rollback`, `autonomous`, `dynamic-ddl`.
- `EXECUTE IMMEDIATE 'DROP …'`·`'TRUNCATE …'` 같은 동적 DDL 을 새로 넣지 않는다.
- **파라미터·반환형·패키지 명세(호출 계약)를 바꾸지 않는 것이 기본이다.** 바꿔야 하면 사람에게 먼저 묻고, 화면·배치·다른 DB 코드의 호출부를 같은 PR 에서 고친다. 기존 `EXCEPTION` 처리와 오류 코드를 지우지 않는다.
- 변경 스크립트의 `UPDATE`·`DELETE` 에는 반드시 `WHERE` 를 쓴다(새 열로 옮기기처럼 모든 행이 맞으면 `-- @lint-allow no-where: 사유`). `GRANT ALL` 은 쓰지 않는다(권한은 `db/admin`).
- 새 열은 NULL 허용이나 기본값을 두어 기존 코드가 깨지지 않게 한다(호환 변경). 열 삭제·형식 변경은 asset-cms "열 추가·삭제 요청"을 쓴다.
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

1. asset-cms 작업 선점(DB 형상 → 작업 선점): 표·트리거·동의어는 필수, 코드는 권장.
2. 작업 브랜치(`feature/<이슈>-<설명>`)에서 원문 수정 → 커밋 → **push**.
3. push 하면 asset-cms 가 `db-me` 를 실행한다: 검사 → 코드는 내 개인 스키마(`<기준>_<내 아이디>`), 표 변경·트리거는 공용 작업 스키마 → 스모크 시험(되돌림).
   결과는 asset-cms → 저장소 → 파이프라인 → `db-me`. 실패하면 고쳐서 다시 push.
4. 개인 스키마(SQL 도구·로컬 웹)로 시험 → PR(→ `dev`). `db-pr` 통과·승인 뒤 병합되면 파이프라인이 기준 스키마에 넣는다.

- DB 에 SQL 도구로 직접 `CREATE OR REPLACE` 하지 않는다. 매일 대조(`db-drift`)가 찾아 흡수 PR 을 만든다.
- 접속 정보·비밀번호를 파일·커밋·PR 에 쓰지 않는다. DB 에 넣는 일은 asset-cms 서버가 하므로 사용자 PC 에 db 도구·접속 파일이 없다.
- 개인 스키마 정리(내 덧씌움 모두 풀기)는 파이프라인 → `db-me` → 실행(action=clean).
