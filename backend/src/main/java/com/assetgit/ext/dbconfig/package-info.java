/**
 * 확장: DB 형상(구축 3단계). 오브젝트 작업 선점(SCM_DB_LOCK), 작업 스키마 변경 내역, 3단계 승격 현황(DB_CHANGE_HISTORY), 드리프트·출처 없는 변경, PR 영향 분석. DB 조회는 시스템의 READONLY 접속 정보(core/dbconn)로 읽기만 하고, 쓰기는 파이프라인만 한다(DB_형상관리방안_3단계.md).
 */
package com.assetgit.ext.dbconfig;
