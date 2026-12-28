package com.assetgit.core.token;

import com.assetgit.common.ApiException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GitTokenServiceTest {

    @Test
    void nameIsTrimmedAndLimited() {
        assertEquals("work laptop", GitTokenService.checkName("  work laptop "));
        assertEquals("ci-1.0_x", GitTokenService.checkName("ci-1.0_x"));
        assertThrows(ApiException.class, () -> GitTokenService.checkName(""));
        assertThrows(ApiException.class, () -> GitTokenService.checkName(" "));
        assertThrows(ApiException.class, () -> GitTokenService.checkName("-starts-with-dash"));
        assertThrows(ApiException.class, () -> GitTokenService.checkName("a/b"));
        assertThrows(ApiException.class, () -> GitTokenService.checkName("x".repeat(51)));
    }

    @Test
    void scopeDefaultsToWriteRepositoryAndRejectsOthers() {
        assertEquals("write:repository", GitTokenService.checkScope(null));
        assertEquals("write:repository", GitTokenService.checkScope(" "));
        assertEquals("read:repository", GitTokenService.checkScope("read:repository"));
        assertThrows(ApiException.class, () -> GitTokenService.checkScope("all"));
        assertThrows(ApiException.class, () -> GitTokenService.checkScope("write:admin"));
    }
}
