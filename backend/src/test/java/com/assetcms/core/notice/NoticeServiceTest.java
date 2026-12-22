package com.assetcms.core.notice;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NoticeServiceTest {
    @Test
    void onlyDbOpsRequestTitles() {
        assertThat(NoticeService.isDbOpsTitle("[DB 관리] 공용 작업 스키마 데이터 재적재(전체) (RELOAD)")).isTrue();
        assertThat(NoticeService.isDbOpsTitle("[DB 관리] 운용 데이터 재적재: 운용 → 기준 → 공용 (SNAPSHOT)")).isTrue();
        assertThat(NoticeService.isDbOpsTitle("[DB 관리] ICAM_WORK 스키마 만들기 (WORK)")).isFalse();
        assertThat(NoticeService.isDbOpsTitle("기능 추가 (RELOAD)")).isFalse();
    }

    @Test
    void assetTalkLinkUsesPublicUrlAndSkipsWhenUnset() {
        var on = new AssetTalkSender("http://talk.invalid/hook", "", "https://cms.example.invalid/", new ObjectMapper());
        assertThat(on.body("t", "x", "/repos/icam/app/pulls/3")).containsEntry("link", "https://cms.example.invalid/repos/icam/app/pulls/3");
        var off = new AssetTalkSender("", "", "", new ObjectMapper());
        assertThat(off.configured()).isFalse();
        assertThat(off.send("t", "x", null)).contains("미설정");
    }
}
