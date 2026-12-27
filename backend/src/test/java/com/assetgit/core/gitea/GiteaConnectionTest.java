package com.assetgit.core.gitea;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GiteaConnectionTest {
    @Test
    void 문자열로_찍어도_토큰은_나오지_않는다() {
        var c = new GiteaConnection("http://gitea:3000", null, "tok-123456", "DB");
        assertThat(c.toString()).doesNotContain("tok-123456").contains("***");
    }
}
