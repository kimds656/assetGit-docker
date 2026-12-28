package com.assetgit.core.auth;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoginThrottleTest {

    /** 시각을 앞으로 돌릴 수 있는 시계. */
    static final class MovableClock extends Clock {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
        void plus(Duration d) { now = now.plus(d); }
    }

    @Test
    void locksAfterFiveFailuresAndUnlocksLater() {
        var clock = new MovableClock();
        var t = new LoginThrottle(clock);
        for (int i = 1; i < LoginThrottle.MAX_FAILURES; i++) assertFalse(t.failed("kim"));
        assertNull(t.lockedFor("kim"));
        assertTrue(t.failed("kim"));
        assertNotNull(t.lockedFor("kim"));
        assertNull(t.lockedFor("lee"), "other users are not affected");

        clock.plus(LoginThrottle.LOCK.plusSeconds(1));
        assertNull(t.lockedFor("kim"));
        assertFalse(t.failed("kim"), "counting starts over after the lock ends");
    }

    @Test
    void successAndOldFailuresReset() {
        var clock = new MovableClock();
        var t = new LoginThrottle(clock);
        for (int i = 1; i < LoginThrottle.MAX_FAILURES; i++) t.failed("kim");
        t.succeeded("kim");
        assertFalse(t.failed("kim"));

        for (int i = 2; i < LoginThrottle.MAX_FAILURES; i++) t.failed("kim");
        clock.plus(LoginThrottle.WINDOW.plusSeconds(1));
        assertFalse(t.failed("kim"), "failures older than the window are forgotten");
    }
}
