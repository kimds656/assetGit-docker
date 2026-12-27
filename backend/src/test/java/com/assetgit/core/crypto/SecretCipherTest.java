package com.assetgit.core.crypto;

import com.assetgit.common.ApiException;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecretCipherTest {
    private static byte[] key(int fill) {
        byte[] k = new byte[32];
        Arrays.fill(k, (byte) fill);
        return k;
    }

    @Test
    void 암호화_뒤_복호화하면_원래_값() {
        SecretCipher c = SecretCipher.ofKey(key(7));
        String enc = c.encrypt("tibero-비밀번호!");
        assertThat(enc).startsWith("v1:").doesNotContain("tibero");
        assertThat(c.decrypt(enc)).isEqualTo("tibero-비밀번호!");
    }

    @Test
    void 같은_값도_매번_다른_암호문() {
        SecretCipher c = SecretCipher.ofKey(key(7));
        assertThat(c.encrypt("x")).isNotEqualTo(c.encrypt("x"));
    }

    @Test
    void 다른_키로는_풀리지_않음() {
        String enc = SecretCipher.ofKey(key(7)).encrypt("x");
        assertThatThrownBy(() -> SecretCipher.ofKey(key(8)).decrypt(enc))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("master key");
    }

    @Test
    void 키_파일이_없으면_사용_불가() {
        assertThat(new SecretCipher("/no/such/file").available()).isFalse();
    }
}
