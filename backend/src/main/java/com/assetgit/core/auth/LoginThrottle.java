package com.assetgit.core.auth;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 로그인 연속 실패 잠금(아이디 기준). 15분 안에 5번 틀리면 15분 동안 그 아이디의 로그인을 받지 않는다.
 * 서버(backend) 한 대 메모리에만 둔다: 재시작하면 풀린다. 자체 계정(AD 없음)에서 비밀번호 대입을 늦추는 용도.
 */
@Component
public class LoginThrottle {
    static final int MAX_FAILURES = 5;
    static final Duration WINDOW = Duration.ofMinutes(15);
    static final Duration LOCK = Duration.ofMinutes(15);

    private record State(int failures, Instant first, Instant lockedUntil) {}

    private final ConcurrentHashMap<String, State> states = new ConcurrentHashMap<>();
    private final Clock clock;

    public LoginThrottle() {
        this(Clock.systemUTC());
    }

    LoginThrottle(Clock clock) {
        this.clock = clock;
    }

    /** 잠겨 있으면 풀리는 데 남은 시간, 아니면 null. */
    public Duration lockedFor(String login) {
        State s = states.get(login);
        Instant now = clock.instant();
        if (s == null || s.lockedUntil() == null || !now.isBefore(s.lockedUntil())) return null;
        return Duration.between(now, s.lockedUntil());
    }

    /** 실패 한 번. 이번 실패로 잠기면 true. */
    public boolean failed(String login) {
        Instant now = clock.instant();
        State next = states.compute(login, (k, s) -> {
            if (s == null || s.first().plus(WINDOW).isBefore(now) || (s.lockedUntil() != null && !now.isBefore(s.lockedUntil()))) {
                s = new State(0, now, null);
            }
            int n = s.failures() + 1;
            return new State(n, s.first(), n >= MAX_FAILURES ? now.plus(LOCK) : null);
        });
        if (states.size() > 10_000) states.entrySet().removeIf(e -> e.getValue().first().plus(WINDOW.plus(LOCK)).isBefore(now));
        return next.lockedUntil() != null;
    }

    public void succeeded(String login) {
        states.remove(login);
    }
}
