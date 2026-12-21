package com.assetcms.core.api;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BranchNameTest {
    private static boolean ok(String n) { return BranchController.NEW_BRANCH.matcher(n).matches(); }

    @Test
    void allowsWorkBranches() {
        assertThat(ok("feature/SR-1234-acct-inquiry")).isTrue();
        assertThat(ok("fix/SR-99")).isTrue();
        assertThat(ok("hotfix/1.3.1")).isTrue();
        assertThat(ok("release/1.3.0")).isTrue();
        assertThat(ok("feature/kim/SR-1")).isTrue();
    }

    @Test
    void rejectsFixedAndOddNames() {
        assertThat(ok("dev")).isFalse();
        assertThat(ok("main")).isFalse();
        assertThat(ok("feature/")).isFalse();
        assertThat(ok("test/abc")).isFalse();
        assertThat(ok("feature/계좌")).isFalse();
        assertThat(ok("feature/a b")).isFalse();
        assertThat(ok("feature/a/b/c")).isFalse();
    }
}
