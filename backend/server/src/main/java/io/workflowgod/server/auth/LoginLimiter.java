package io.workflowgod.server.auth;

import io.workflowgod.core.engine.EngineException;
import io.workflowgod.server.WgProperties;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Slows down password guessing from one network address: after too many wrong passwords in a short
 * time, sign-in from that address is refused for a while. Each account also locks itself after ten
 * wrong passwords (see {@link Accounts}); this catches someone trying many accounts.
 *
 * <p>Counts are kept in the database, so the pause holds across every server behind a load balancer.
 * Behind a proxy, set {@code server.forward-headers-strategy: framework} so the address is the
 * person's, not the proxy's.
 */
@Component
public class LoginLimiter {

    static final Duration WINDOW = Duration.ofMinutes(10);

    private final int maxFailures;
    private final Clock clock;
    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    @org.springframework.beans.factory.annotation.Autowired
    public LoginLimiter(WgProperties props, org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.maxFailures = props.loginFailuresPerAddressOrDefault();
        this.clock = Clock.systemUTC();
        this.jdbc = jdbc;
    }

    /** A limiter sharing the database counts with a different limit (tests). */
    public LoginLimiter(int maxFailures, org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.maxFailures = maxFailures;
        this.clock = Clock.systemUTC();
        this.jdbc = jdbc;
    }

    /** Counts in memory only (tests). */
    LoginLimiter(int maxFailures, Clock clock) {
        this.maxFailures = maxFailures;
        this.clock = clock;
        this.jdbc = null;
    }

    /** Refuses the attempt if this address has had too many wrong passwords lately. */
    public void check(String address) {
        if (jdbc != null) {
            Integer n = jdbc.queryForObject("select count(*) from login_failures where address = ? and at > ?", Integer.class,
                    key(address), java.sql.Timestamp.from(clock.instant().minus(WINDOW)));
            if (n != null && n >= maxFailures) {
                throw new EngineException(EngineException.Kind.TOO_MANY,
                        "Too many wrong passwords from your network. Wait a few minutes and try again");
            }
            return;
        }
        Deque<Instant> d = failures.get(key(address));
        if (d == null) {
            return;
        }
        synchronized (d) {
            trim(d);
            if (d.size() >= maxFailures) {
                throw new EngineException(EngineException.Kind.TOO_MANY,
                        "Too many wrong passwords from your network. Wait a few minutes and try again");
            }
        }
    }

    public void failed(String address) {
        if (jdbc != null) {
            jdbc.update("insert into login_failures (address, at) values (?, ?)", key(address), java.sql.Timestamp.from(clock.instant()));
            return;
        }
        Deque<Instant> d = failures.computeIfAbsent(key(address), k -> new ArrayDeque<>());
        synchronized (d) {
            trim(d);
            d.addLast(clock.instant());
        }
    }

    @Scheduled(fixedDelay = 600_000)
    void forgetOld() {
        if (jdbc != null) {
            jdbc.update("delete from login_failures where at < ?", java.sql.Timestamp.from(clock.instant().minus(WINDOW)));
            return;
        }
        failures.values().removeIf(d -> {
            synchronized (d) {
                trim(d);
                return d.isEmpty();
            }
        });
    }

    private void trim(Deque<Instant> d) {
        Instant since = clock.instant().minus(WINDOW);
        while (!d.isEmpty() && d.peekFirst().isBefore(since)) {
            d.pollFirst();
        }
    }

    private static String key(String address) {
        return address == null ? "unknown" : address.length() > 100 ? address.substring(0, 100) : address;
    }
}
