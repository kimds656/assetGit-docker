---
description: 지금 고친 DB 로직을 시험할 데이터의 추출 조건(@load 줄)을 만든다 — assetGit "시험 데이터 적재 요청"에 붙여 넣는다
argument-hint: "[시험할 내용, 예: 고객 C001 의 2026년 12월 정산 반올림]"
---

# 시험 데이터 추출 조건 만들기

목적: 공용 작업 스키마에 내 수정 로직을 시험할 행이 없을 때, **개발 DB(기준 스키마)에서 필요한 행만** 공용으로 옮길 추출 조건을 만든다.
결과는 assetGit → DB 형상 → **Test data load request** 에 붙여 넣을 `@load` 줄이다. DB 에 직접 넣지 않는다(dba 승인 뒤 파이프라인이 넣는다).

시험할 내용: $ARGUMENTS

## 순서

1. 바뀐 것을 본다: `git diff origin/dev...HEAD --stat` 과 바뀐 파일(`db/objects/**`, `db/changes/**`, 매퍼·서비스 코드).
2. 시험 경로가 읽고 쓰는 **표**를 찾는다: 프로시저·패키지 본문의 `FROM`·`JOIN`·`INSERT INTO`·`UPDATE`·`MERGE`, 매퍼 SQL, 호출하는 다른 오브젝트.
   표 구조는 `db/changes/V*.sql`·`db/objects` 와 코드에서 읽는다. 기본 키·외래키(부모 표)를 확인한다.
3. 시험에 필요한 **최소 행**을 고르는 조건을 정한다.
   - 시험할 내용(위)이 비어 있으면 사람에게 무엇을 시험할지(고객·기간·건 번호 등) 먼저 묻는다. 값을 지어내지 않는다.
   - 기본 키나 업무 키로 좁힌다(예: `CUST_ID = 'C001' AND SETTLE_YM = '202612'`). 한 표 수십~수백 건이 적당하다(최대 10000).
   - 자식 표는 부모 조건을 서브쿼리로 이어 받는다: `SETTLE_NO IN (SELECT SETTLE_NO FROM ICAM.TB_SETTLE WHERE …)`.
   - 코드·공통 표(코드값·메뉴 등)는 그 로직이 읽는 코드 그룹만.
4. 아래 형식으로 줄을 만든다. **부모 표를 먼저** 적는다(외래키). 한 표는 한 줄(조건이 여럿이면 `OR`).

```
@load TB_SETTLE WHERE SETTLE_YM = '202612' AND CUST_ID = 'C001'
@load TB_SETTLE_DTL WHERE SETTLE_NO IN (SELECT SETTLE_NO FROM ICAM.TB_SETTLE WHERE SETTLE_YM = '202612' AND CUST_ID = 'C001')
```

## 규칙 (어기면 assetGit 이 거절한다)

- 조건은 **SELECT 의 WHERE 하나**만: `;`·주석(`--`, `/* */`)·DB 링크(`@`)·큰따옴표 이름·`INSERT/UPDATE/DELETE/MERGE/DDL`·`DBMS_*`/`UTL_*`·`FOR UPDATE` 금지.
- 스키마는 기준 이름(`ICAM.`)만 쓴다. `ICAM_WORK.`·`ICAM_<아이디>.` 를 쓰지 않는다. 표 이름 앞 스키마는 생략해도 된다.
- 조건 없는 표 전체는 이 요청이 아니다(관리자의 "데이터 재적재" 요청).
- 개인정보 열(이름·주민번호·전화·이메일 등)을 조건으로 쓰지 않는다. 행 안의 개인정보는 dba 가 PR 에서 확인한다.
- 이 줄로 파일을 만들거나 커밋하지 않는다(`db/admin` 은 assetGit 요청으로만 생긴다).

## 출력

1. 표마다 한 줄 설명(왜 필요한지, 대략 몇 건 예상).
2. 붙여 넣을 `@load` 줄 묶음(코드 블록 하나).
3. "assetGit → DB 형상 → Test data load request 에 붙여 넣고 **Check row counts** 로 건수를 확인한 뒤 요청하세요" 안내.
