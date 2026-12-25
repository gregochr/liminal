package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Throttles failed logins.
 *
 * <p>{@code POST /api/auth/login} had no rate limit, lockout or backoff. BCrypt makes each
 * guess expensive; it does nothing about sustained credential stuffing against an endpoint on
 * the public internet with open registration.
 *
 * <h2>Why not a plain per-username lockout</h2>
 *
 * <p>The obvious design — lock an account after N failures — hands an attacker a denial of
 * service against a <em>named</em> user: hammer "chris" every fifteen minutes and the real
 * owner can never get in. In an app whose job is waking someone up, locking the owner out of
 * their own alarms is a worse outcome than the guessing it prevents.
 *
 * <p>So the counters are keyed to the caller:
 *
 * <ul>
 *   <li><strong>per IP</strong> — the attacker's own resource, so a brute-force run throttles
 *       itself. This is the primary defence.</li>
 *   <li><strong>per username+IP</strong> — tighter, and still attacker-scoped: someone
 *       guessing another user's password from their own address cannot lock that user out of
 *       their address.</li>
 * </ul>
 *
 * <p>A distributed attack across many IPs defeats this, which is why it is throttling rather
 * than a guarantee. The point is to make guessing uneconomic without handing out a lockout
 * weapon.
 *
 * <h2>Single instance only</h2>
 *
 * <p>In memory, so counters are per-node and reset on restart. Fine today — there is one
 * instance. V1 clustering would need shared state, and a restart loop would reset the window.
 */
@Service
@Slf4j
public class LoginThrottleService {

    static final int MAX_FAILURES_PER_IP = 10;
    static final int MAX_FAILURES_PER_USER_AND_IP = 5;
    static final Duration WINDOW = Duration.ofMinutes(15);
    static final Duration BLOCK = Duration.ofMinutes(15);

    private final Map<String, Attempts> attempts = new ConcurrentHashMap<>();

    private static final class Attempts {
        private int failures;
        private final Instant windowStartedAt;
        private Instant blockedUntil;

        private Attempts(Instant windowStartedAt) {
            this.windowStartedAt = windowStartedAt;
        }
    }

    private final Clock clock;

    /** Makes it. */
    public LoginThrottleService(Clock clock) {
        this.clock = clock;
    }

    /** True when this caller must be refused without the password even being checked. */
    public boolean isBlocked(String username, String clientIp) {
        return blocked(ipKey(clientIp)) || blocked(userKey(username, clientIp));
    }

    /** Records a failed login for the username and client address, locking either out once it fails too often. */
    public void recordFailure(String username, String clientIp) {
        // LogSafe: both of these come straight from the request, and a username containing a
        // newline could otherwise forge log entries.
        bump(ipKey(clientIp), MAX_FAILURES_PER_IP, "ip=" + LogSafe.value(clientIp));
        bump(userKey(username, clientIp), MAX_FAILURES_PER_USER_AND_IP,
                "user=" + LogSafe.value(username) + " ip=" + LogSafe.value(clientIp));
    }

    /**
     * Clears the username+IP counter after a correct password.
     *
     * <p>The per-IP counter deliberately survives. One success among many failures is what a
     * successful brute force looks like, and clearing the IP counter would let an attacker
     * reset their own budget with any account they do already own.
     */
    public void recordSuccess(String username, String clientIp) {
        attempts.remove(userKey(username, clientIp));
    }

    /** Seconds until this caller may try again, for a Retry-After header. */
    public long retryAfterSeconds(String username, String clientIp) {
        long ip = remaining(ipKey(clientIp));
        long user = remaining(userKey(username, clientIp));
        return Math.max(1, Math.max(ip, user));
    }

    private void bump(String key, int threshold, String describe) {
        attempts.compute(key, (k, existing) -> {
            Attempts a = existing;
            if (a == null || clock.instant().isAfter(a.windowStartedAt.plus(WINDOW))) {
                a = new Attempts(clock.instant());   // window elapsed — start counting again
            }
            a.failures++;
            if (a.failures >= threshold && a.blockedUntil == null) {
                a.blockedUntil = clock.instant().plus(BLOCK);
                log.warn("Login throttled — {} reached {} failures, blocked for {} minutes",
                        describe, a.failures, BLOCK.toMinutes());
            }
            return a;
        });
    }

    private boolean blocked(String key) {
        Attempts a = attempts.get(key);
        if (a == null || a.blockedUntil == null) {
            return false;
        }
        if (clock.instant().isAfter(a.blockedUntil)) {
            attempts.remove(key);   // block elapsed
            return false;
        }
        return true;
    }

    private long remaining(String key) {
        Attempts a = attempts.get(key);
        if (a == null || a.blockedUntil == null) {
            return 0;
        }
        return Math.max(0, a.blockedUntil.getEpochSecond() - clock.instant().getEpochSecond());
    }

    private static String ipKey(String clientIp) {
        return "ip:" + clientIp;
    }

    /** Lower-cased so casing variations are not a free extra budget. */
    private static String userKey(String username, String clientIp) {
        return "user:" + (username == null ? "" : username.toLowerCase()) + "@" + clientIp;
    }
}
