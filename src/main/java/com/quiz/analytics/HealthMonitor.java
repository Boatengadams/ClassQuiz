package com.quiz.analytics;

import com.quiz.push.PushNotifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * B42: every 5 minutes, checks the database answers (recorded for uptime), then runs the alert rules. An alert is
 * opened when its rule fires, kept while it does, and closed when it stops. A newly opened alert is pushed to the
 * admins, at most once an hour per rule. Messages hold counts, codes and lecture ids only.
 */
@Component
class HealthMonitor {

    static final int MIN_SPIKE = 10;
    static final int SLOW_MS = 500;
    static final int MIN_REQUESTS_PER_MINUTE = 10;
    static final int MIN_PUSHES = 20;
    static final Duration GAP = Duration.ofMinutes(10);
    static final Duration PUSH_EVERY = Duration.ofHours(1);
    private static final Logger log = LoggerFactory.getLogger(HealthMonitor.class);
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("d MMM HH:mm").withZone(ZoneOffset.UTC);

    record Firing(String key, String message) {
    }

    private final JdbcTemplate jdbc;
    private final HealthQueries queries;
    private final PushOutcomes pushes;
    private final PushNotifier notifier;
    private final Clock clock;

    HealthMonitor(JdbcTemplate jdbc, HealthQueries queries, PushOutcomes pushes, PushNotifier notifier, Clock clock) {
        this.jdbc = jdbc;
        this.queries = queries;
        this.pushes = pushes;
        this.notifier = notifier;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 300_000)
    void scheduled() {
        Instant now = clock.instant();
        check(now);
        try {
            evaluate(now);
        } catch (RuntimeException e) {
            log.warn("Health alert rules failed: {}", e.getMessage());
        }
    }

    /** Is the database answering within 1 s? Recorded if it can be (a failure to record shows as a gap). */
    void check(Instant now) {
        long start = System.nanoTime();
        boolean ok;
        try {
            jdbc.queryForObject("SELECT 1", Integer.class);
            ok = true;
        } catch (RuntimeException e) {
            ok = false;
        }
        int ms = (int) Math.min(Integer.MAX_VALUE, (System.nanoTime() - start) / 1_000_000);
        try {
            record(now, ok && ms <= 1000, ms);
        } catch (RuntimeException e) {
            log.warn("Health check not recorded: {}", e.getClass().getSimpleName());
        }
    }

    void record(Instant at, boolean ok, int ms) {
        jdbc.update("INSERT INTO health_checks (checked_at, ok, db_ms) VALUES (?, ?, ?)", Timestamp.from(at), ok, ms);
    }

    /** Runs every rule at {@code now}; returns the rules that pushed. */
    List<String> evaluate(Instant now) {
        Map<String, List<Firing>> rules = new LinkedHashMap<>();
        rules.put("spike", spikes(now));
        rules.put("slow_api", slowApi(now));
        rules.put("health_check", healthChecks(now));
        rules.put("push_failures", pushFailures(now));
        List<String> pushed = new ArrayList<>();
        rules.forEach((rule, firing) -> {
            if (apply(rule, firing, now)) {
                pushed.add(rule);
            }
        });
        return pushed;
    }

    // ---- rules ------------------------------------------------------------------------------------------------

    /** One code (or one lecture's refusals) at 3× the usual for this hour of the week, and at least 10. */
    List<Firing> spikes(Instant now) {
        List<Firing> out = new ArrayList<>();
        Instant from = now.minus(Duration.ofHours(1));
        Map<String, long[]> current = codeCounts(from, now);
        List<Map<String, long[]>> before = new ArrayList<>();
        for (int week = 1; week <= 4; week++) {
            Duration back = Duration.ofDays(7L * week);
            before.add(codeCounts(from.minus(back), now.minus(back)));
        }
        current.forEach((key, counted) -> {
            long count = counted[0];
            List<Double> usualValues = new ArrayList<>();
            before.forEach(m -> usualValues.add((double) m.getOrDefault(key, new long[2])[0]));
            double usual = HealthQueries.median(usualValues);
            if (count >= MIN_SPIKE && count >= 3 * usual) {
                String[] parts = key.split("\\|", 2);
                out.add(new Firing(cut(parts[0] + ":" + parts[1], 80), cut(howMany(count, counted[1], usual,
                        label(parts[0]) + " '" + parts[1] + "'", "", "in the last hour", "usual"), 200)));
            }
        });

        Map<Long, long[]> lectures = new HashMap<>();
        jdbc.query("SELECT lecture_session_id, COUNT(*), COUNT(DISTINCT analytics_id) FROM analytics_events "
                + "WHERE name = 'student.checkin_refused' AND lecture_session_id IS NOT NULL AND at >= ? AND at < ? "
                + "GROUP BY lecture_session_id", rs -> {
                    lectures.put(rs.getLong(1), new long[] {rs.getLong(2), rs.getLong(3)});
                }, Timestamp.from(from), Timestamp.from(now));
        if (!lectures.isEmpty()) {
            List<Double> perLecture = jdbc.queryForList("SELECT COUNT(*) FROM analytics_events "
                    + "WHERE name = 'student.checkin_refused' AND lecture_session_id IS NOT NULL AND at >= ? AND at < ? "
                    + "GROUP BY lecture_session_id", Long.class, Timestamp.from(now.minus(Duration.ofDays(28))),
                    Timestamp.from(from)).stream().map(Long::doubleValue).toList();
            Double usualOrNull = HealthQueries.median(perLecture);
            double usual = usualOrNull == null ? 0 : usualOrNull;
            lectures.forEach((lecture, counted) -> {
                long count = counted[0];
                if (count >= MIN_SPIKE && count >= 3 * usual) {
                    out.add(new Firing("lecture:" + lecture, howMany(count, counted[1], usual, "check-in refusals",
                            " in lecture " + lecture, "in the last hour", "usual per lecture")));
                }
            });
        }
        return out;
    }

    /**
     * B54: an alert's numbers follow System health's rules: with 1–4 accounts behind the spike no number is given,
     * else the count and the usual are rounded to the nearest 5.
     */
    static String howMany(long count, long accounts, double usual, String what, String where, String when,
                          String usualLabel) {
        if (HealthQueries.fewerThan5(accounts)) {
            return "A spike of " + what + where + " " + when + " (fewer than 5 accounts)";
        }
        return HealthDtos.rounded(count) + " × " + what + where + " " + when + " (" + usualLabel + " "
                + format(HealthDtos.rounded(usual)) + ")";
    }

    /** {events, distinct accounts} per "name|code". */
    private Map<String, long[]> codeCounts(Instant from, Instant to) {
        Map<String, long[]> out = new HashMap<>();
        jdbc.query("SELECT name, code, COUNT(*), COUNT(DISTINCT analytics_id) FROM analytics_events "
                + "WHERE name IN (?, ?, ?) AND code IS NOT NULL AND at >= ? AND at < ? GROUP BY name, code", rs -> {
                    out.put(rs.getString(1) + "|" + rs.getString(2), new long[] {rs.getLong(3), rs.getLong(4)});
                }, HealthQueries.DIFFICULTIES.get(0), HealthQueries.DIFFICULTIES.get(1),
                HealthQueries.DIFFICULTIES.get(2), Timestamp.from(from), Timestamp.from(to));
        return out;
    }

    /** p95 over 500 ms in each of the last 5 complete minutes (each with at least 10 requests). */
    List<Firing> slowApi(Instant now) {
        Instant end = now.truncatedTo(ChronoUnit.MINUTES);
        int worst = 0;
        for (int i = 1; i <= 5; i++) {
            Instant minute = end.minus(Duration.ofMinutes(i));
            Long requests = jdbc.queryForObject("SELECT COALESCE(SUM(requests), 0) FROM api_timings WHERE minute = ?",
                    Long.class, Timestamp.from(minute));
            Integer p95 = queries.apiP95(minute, minute.plus(Duration.ofMinutes(1)));
            if (requests == null || requests < MIN_REQUESTS_PER_MINUTE || p95 == null || p95 <= SLOW_MS) {
                return List.of();
            }
            worst = Math.max(worst, p95);
        }
        return List.of(new Firing("api", "API p95 over " + SLOW_MS + " ms for 5 minutes (up to " + worst + " ms)"));
    }

    /** Two failed database checks in a row, or a gap of over 10 minutes between the last two checks. */
    List<Firing> healthChecks(Instant now) {
        List<Object[]> last = jdbc.query("SELECT checked_at, ok FROM health_checks WHERE checked_at <= ? "
                + "ORDER BY checked_at DESC, id DESC LIMIT 2", (rs, n) -> new Object[] {
                        rs.getTimestamp(1).toInstant(), rs.getBoolean(2)}, Timestamp.from(now));
        List<Firing> out = new ArrayList<>();
        if (last.size() == 2 && !(Boolean) last.get(0)[1] && !(Boolean) last.get(1)[1]) {
            out.add(new Firing("database", "The database check failed twice in a row"));
        }
        if (last.size() == 2) {
            Instant latest = (Instant) last.get(0)[0];
            Instant previous = (Instant) last.get(1)[0];
            if (Duration.between(previous, latest).compareTo(GAP) > 0) {
                out.add(new Firing("gap", "No health checks from " + HHMM.format(previous) + " to "
                        + HHMM.format(latest) + " UTC: the server may have been down"));
            }
        }
        return out;
    }

    /** Over 20 % of at least 20 push sends in the last hour failed. */
    List<Firing> pushFailures(Instant now) {
        long[] counts = pushes.lastHour(now);
        long total = counts[0] + counts[1];
        if (total >= MIN_PUSHES && counts[1] * 5 > total) {
            return List.of(new Firing("push", counts[1] + " of " + total + " push sends failed in the last hour"));
        }
        return List.of();
    }

    // ---- alert state ------------------------------------------------------------------------------------------

    /** Opens, keeps and closes this rule's alerts; pushes a new one if the rule hasn't pushed for an hour. */
    private boolean apply(String rule, List<Firing> firing, Instant now) {
        Timestamp t = Timestamp.from(now);
        Map<String, Long> open = new HashMap<>();
        jdbc.query("SELECT id, alert_key FROM health_alerts WHERE rule = ? AND cleared_at IS NULL", rs -> {
            open.put(rs.getString(2), rs.getLong(1));
        }, rule);
        Firing opened = null;
        for (Firing f : firing) {
            Long id = open.remove(f.key());
            if (id != null) {
                jdbc.update("UPDATE health_alerts SET last_at = ?, message = ? WHERE id = ?", t, f.message(), id);
            } else {
                jdbc.update("INSERT INTO health_alerts (rule, alert_key, message, first_at, last_at) "
                        + "VALUES (?, ?, ?, ?, ?)", rule, f.key(), f.message(), t, t);
                opened = opened == null ? f : opened;
            }
        }
        open.values().forEach(id -> jdbc.update("UPDATE health_alerts SET cleared_at = ? WHERE id = ?", t, id));
        if (opened == null) {
            return false;
        }
        List<Timestamp> lastPush = jdbc.queryForList("SELECT last_pushed_at FROM health_alert_pushes WHERE rule = ?",
                Timestamp.class, rule);
        if (!lastPush.isEmpty() && lastPush.get(0).toInstant().plus(PUSH_EVERY).isAfter(now)) {
            return false;
        }
        jdbc.update("INSERT INTO health_alert_pushes (rule, last_pushed_at) VALUES (?, ?) "
                + "ON DUPLICATE KEY UPDATE last_pushed_at = VALUES(last_pushed_at)", rule, t);
        notifier.systemAlert(rule, opened.message());
        return true;
    }

    private static String label(String name) {
        return switch (name) {
            case "student.checkin_refused" -> "check-in refused";
            case "api.error" -> "API error";
            default -> "screen error";
        };
    }

    private static String format(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(Math.round(v * 10) / 10.0);
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
