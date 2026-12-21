package io.workflowgod.server.auth;

import io.workflowgod.core.engine.EngineException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginLimiterTest {

    static final class MovableClock extends Clock {
        Instant now = Instant.parse("2026-12-21T10:00:00Z");

        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @Test
    void tooManyWrongPasswordsFromOneAddressPauseSignInForAWhile() {
        MovableClock clock = new MovableClock();
        LoginLimiter limiter = new LoginLimiter(3, clock);
        for (int i = 0; i < 3; i++) {
            limiter.check("10.0.0.1");
            limiter.failed("10.0.0.1");
        }
        assertThatThrownBy(() -> limiter.check("10.0.0.1")).isInstanceOf(EngineException.class)
                .hasMessageContaining("Too many wrong passwords")
                .extracting(e -> ((EngineException) e).kind()).isEqualTo(EngineException.Kind.TOO_MANY);
        assertThatCode(() -> limiter.check("10.0.0.2")).as("other addresses are not affected").doesNotThrowAnyException();

        clock.now = clock.now.plus(LoginLimiter.WINDOW).plus(Duration.ofSeconds(1));
        assertThatCode(() -> limiter.check("10.0.0.1")).doesNotThrowAnyException();
        limiter.forgetOld();
    }
}
