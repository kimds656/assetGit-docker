package com.assetgit.core.hook;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class WebhookSignatureTest {
    private final byte[] body = "{\"ref\":\"refs/heads/dev\"}".getBytes(StandardCharsets.UTF_8);

    @Test
    void 맞는_서명은_통과() {
        String sig = WebhookSignature.sign("s3cret", body);
        assertThat(WebhookSignature.verify("s3cret", body, sig)).isTrue();
        assertThat(WebhookSignature.verify("s3cret", body, sig.toUpperCase())).isTrue();
    }

    @Test
    void 비밀값이나_본문이_다르면_거절() {
        String sig = WebhookSignature.sign("s3cret", body);
        assertThat(WebhookSignature.verify("other", body, sig)).isFalse();
        assertThat(WebhookSignature.verify("s3cret", "{}".getBytes(StandardCharsets.UTF_8), sig)).isFalse();
    }

    @Test
    void 비밀값이_없거나_서명이_없으면_거절() {
        assertThat(WebhookSignature.verify(null, body, "abc")).isFalse();
        assertThat(WebhookSignature.verify("", body, "abc")).isFalse();
        assertThat(WebhookSignature.verify("s3cret", body, null)).isFalse();
    }
}
