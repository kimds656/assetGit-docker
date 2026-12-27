package com.assetcms.dbtools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 결과 불명 확인 지시(@history-resolve)와, 지시만 있는 관리 요청 파일. */
class HistoryResolveTest {
    @Test
    void 확인_지시_읽기() {
        String text = "-- 실행 결과 확인 처리\n-- 사유: 운영 반영 중 접속 끊김\n"
                + "-- @history-resolve DB_PROD 20261228090000 OK\n"
                + "--  @history-resolve DB_WORK 20261227100000 FAIL \n"
                + "-- @history-resolve DB_PROD 2026 OK\n";     // 버전 형식이 틀리면 무시
        assertEquals(List.of(new History.Resolve("DB_PROD", "20261228090000", true), new History.Resolve("DB_WORK", "20261227100000", false)),
                History.directives(text));
        assertTrue(History.directives(null).isEmpty());
    }

    @Test
    void 주석만_있는_요청_파일은_실행할_문장이_없다() {
        assertTrue(SqlScript.split("-- 실행 결과 확인 처리\n-- @history-resolve DB_PROD 20261228090000 OK\n").isEmpty());
    }
}
