package com.assetcms.core.dbconn;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcProbeTest {

    @Test
    void 오류_문구의_비밀번호는_가린다() {
        assertThat(JdbcProbe.safe("login failed for pw=abc123", "abc123")).isEqualTo("login failed for pw=***");
        assertThat(JdbcProbe.safe(null, "abc")).isEmpty();
    }

    @Test
    void 드라이버가_없는_주소는_실패로_돌려준다() {
        JdbcProbe.Result r = new JdbcProbe("/no/such/dir").test("jdbc:tibero:thin:@127.0.0.1:8629:x", "u", "p");
        assertThat(r.ok()).isFalse();
        assertThat(r.message()).contains("driver");
    }
}
