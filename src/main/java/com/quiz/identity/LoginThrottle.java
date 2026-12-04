package com.quiz.identity;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;

/**
 * Failed-login limits that a stranger can't use to lock a lecturer out:
 * <ul>
 *   <li>per (email + client address): {@value #PAIR_LIMIT} failures in 15 minutes block that pair only, with
 *       {@code login_rate_limited};</li>
 *   <li>per email from any address: from {@value #EMAIL_SLOWDOWN_AFTER} failures in 15 minutes on, every attempt
 *       waits 1 s, 2 s, 4 s … (at most 30 s) and admins get an audit alert, but a correct password still signs
 *       in.</li>
 * </ul>
 * Only failures count. In memory, per instance, in bounded caches.
 */
@Component
public class LoginThrottle {

    static final Duration WINDOW = Duration.ofMinutes(15);
    static final int PAIR_LIMIT = 10;
    static final int EMAIL_SLOWDOWN_AFTER = 20;
    static final Duration MAX_DELAY = Duration.ofSeconds(30);
    static final long MAX_KEYS = 200_000;

    /** Waits; replaced in tests so they don't really sleep. */
    interface Sleeper {
        void sleep(Duration d) throws InterruptedException;
    }

    private final Clock clock;
    private final AuditService audit;
    private final Cache<String, Deque<Instant>> pairFailures = newCache();
    private final Cache<String, Deque<Instant>> emailFailures = newCache();
    Sleeper sleeper = d -> Thread.sleep(d);

    public LoginThrottle(Clock clock, AuditService audit) {
        this.clock = clock;
        this.audit = audit;
    }

    /** Call before checking the password: refuses a blocked pair, slows down a heavily attacked email. */
    public void beforeAttempt(String email, String clientAddress) {
        Instant now = clock.instant();
        Deque<Instant> pair = pairFailures.getIfPresent(pairKey(email, clientAddress));
        if (pair != null) {
            synchronized (pair) {
                prune(pair, now);
                if (pair.size() >= PAIR_LIMIT) {
                    long seconds = Math.max(1, Duration.between(now, pair.peekFirst().plus(WINDOW)).toSeconds() + 1);
                    throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "login_rate_limited",
                            "Too many failed sign-ins from here. Try again later.",
                            Map.of("retryAfterSeconds", seconds));
                }
            }
        }
        Duration delay = delayFor(email, now);
        if (!delay.isZero()) {
            try {
                sleeper.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public void failed(String email, String clientAddress) {
        Instant now = clock.instant();
        record(pairFailures, pairKey(email, clientAddress), now);
        int count = record(emailFailures, email, now);
        if (count == EMAIL_SLOWDOWN_AFTER) {
            audit.record(Actor.anonymous(), "login.alert", "email:" + email,
                    "Many failed sign-ins for one email; attempts are being slowed down",
                    Map.of("email", email, "failures", count, "windowMinutes", WINDOW.toMinutes()));
        }
    }

    /** A correct password clears this address's failures for the email (not other addresses'). */
    public void succeeded(String email, String clientAddress) {
        pairFailures.invalidate(pairKey(email, clientAddress));
    }

    /** 0 below the threshold, then 1 s doubling per further failure, capped at {@link #MAX_DELAY}. */
    Duration delayFor(String email, Instant now) {
        Deque<Instant> failures = emailFailures.getIfPresent(email);
        if (failures == null) {
            return Duration.ZERO;
        }
        int count;
        synchronized (failures) {
            prune(failures, now);
            count = failures.size();
        }
        if (count < EMAIL_SLOWDOWN_AFTER) {
            return Duration.ZERO;
        }
        int steps = count - EMAIL_SLOWDOWN_AFTER;
        return steps >= 5 ? MAX_DELAY : Duration.ofSeconds(Math.min(1L << steps, MAX_DELAY.toSeconds()));
    }

    private static int record(Cache<String, Deque<Instant>> cache, String key, Instant now) {
        Deque<Instant> failures = cache.get(key, k -> new ArrayDeque<>());
        synchronized (failures) {
            prune(failures, now);
            failures.addLast(now);
            // keep memory per key small: more than this many changes nothing
            while (failures.size() > EMAIL_SLOWDOWN_AFTER + 10) {
                failures.removeFirst();
            }
            return failures.size();
        }
    }

    private static void prune(Deque<Instant> failures, Instant now) {
        Instant cutoff = now.minus(WINDOW);
        while (!failures.isEmpty() && !failures.peekFirst().isAfter(cutoff)) {
            failures.removeFirst();
        }
    }

    private static String pairKey(String email, String clientAddress) {
        return email + "|" + addressGroup(clientAddress);
    }

    /**
     * IPv4 as is; IPv6 by its /64 prefix, since one client usually holds a whole /64 and could otherwise use a
     * new address for every attempt. Only literal addresses are parsed (no DNS lookup).
     */
    static String addressGroup(String clientAddress) {
        if (clientAddress == null || clientAddress.isBlank()) {
            return "";
        }
        if (!clientAddress.contains(":")) {
            return clientAddress;
        }
        try {
            String literal = clientAddress.replace("[", "").replace("]", "");
            int zone = literal.indexOf('%');
            byte[] bytes = InetAddress.getByName(zone < 0 ? literal : literal.substring(0, zone)).getAddress();
            if (bytes.length != 16) {
                return clientAddress;   // an IPv4-mapped address comes back as IPv4
            }
            StringBuilder prefix = new StringBuilder();
            for (int i = 0; i < 8; i += 2) {
                prefix.append(String.format("%02x%02x:", bytes[i], bytes[i + 1]));
            }
            return prefix.append(":/64").toString();
        } catch (UnknownHostException e) {
            return clientAddress;
        }
    }

    private static Cache<String, Deque<Instant>> newCache() {
        return Caffeine.newBuilder().expireAfterAccess(WINDOW).maximumSize(MAX_KEYS).build();
    }
}
