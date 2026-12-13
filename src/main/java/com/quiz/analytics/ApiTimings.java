package com.quiz.analytics;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * B41: server-measured API time per route template and minute, counted in memory and written once a minute, so a
 * request never waits for it. No account, ID or path value is kept: only the route template ("/courses/{courseId}").
 */
@Component
public class ApiTimings {

    /** Upper bounds (ms) of the buckets; the last bucket is everything slower. */
    static final int[] BOUNDS = {50, 100, 250, 500, 1000, 2500};
    /** Methods kept as they are; any other (a client can send anything) is counted as OTHER. */
    static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS");
    private static final Logger log = LoggerFactory.getLogger(ApiTimings.class);

    record Key(String route, String method, Instant minute, int statusClass) {
    }

    /** [requests, totalMs, maxMs, bucket 0 … bucket 6] */
    private final Map<Key, AtomicLongArray> pending = new ConcurrentHashMap<>();
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public ApiTimings(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public void record(String route, String method, int status, long ms) {
        Key key = new Key(route.length() > 120 ? route.substring(0, 120) : route,
                METHODS.contains(method) ? method : "OTHER",
                clock.instant().truncatedTo(ChronoUnit.MINUTES), Math.max(1, Math.min(5, status / 100)));
        AtomicLongArray c = pending.computeIfAbsent(key, k -> new AtomicLongArray(3 + BOUNDS.length + 1));
        c.incrementAndGet(0);
        c.addAndGet(1, ms);
        c.accumulateAndGet(2, ms, Math::max);
        int bucket = BOUNDS.length;
        for (int i = 0; i < BOUNDS.length; i++) {
            if (ms <= BOUNDS[i]) {
                bucket = i;
                break;
            }
        }
        c.incrementAndGet(3 + bucket);
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void flush() {
        List<Object[]> rows = new ArrayList<>();
        for (Key key : List.copyOf(pending.keySet())) {
            AtomicLongArray c = pending.remove(key);
            if (c == null) {
                continue;
            }
            Object[] row = new Object[4 + c.length()];
            row[0] = key.route();
            row[1] = key.method();
            row[2] = Timestamp.from(key.minute());
            row[3] = key.statusClass();
            for (int i = 0; i < c.length(); i++) {
                row[4 + i] = c.get(i);
            }
            rows.add(row);
        }
        if (rows.isEmpty()) {
            return;
        }
        try {
            write(rows);
        } catch (RuntimeException e) {
            // timing is best effort: one bad minute must never stop the next ones
            log.warn("Could not write {} API timing rows: {}", rows.size(), e.getMessage());
        }
    }

    private void write(List<Object[]> rows) {
        jdbc.batchUpdate("""
                INSERT INTO api_timings (route, method, minute, status_class, requests, total_ms, max_ms,
                                         le_50, le_100, le_250, le_500, le_1000, le_2500, over_2500)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE requests = requests + VALUES(requests), total_ms = total_ms + VALUES(total_ms),
                  max_ms = GREATEST(max_ms, VALUES(max_ms)), le_50 = le_50 + VALUES(le_50),
                  le_100 = le_100 + VALUES(le_100), le_250 = le_250 + VALUES(le_250), le_500 = le_500 + VALUES(le_500),
                  le_1000 = le_1000 + VALUES(le_1000), le_2500 = le_2500 + VALUES(le_2500),
                  over_2500 = over_2500 + VALUES(over_2500)""", rows);
    }
}
