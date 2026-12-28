package com.quiz.analytics;

import com.quiz.analytics.HealthDtos.Alert;
import com.quiz.analytics.HealthDtos.Count;
import com.quiz.analytics.HealthDtos.Day;
import com.quiz.analytics.HealthDtos.Devices;
import com.quiz.analytics.HealthDtos.Difficulties;
import com.quiz.analytics.HealthDtos.Difficulty;
import com.quiz.analytics.HealthDtos.Funnel;
import com.quiz.analytics.HealthDtos.FunnelStep;
import com.quiz.analytics.HealthDtos.Funnels;
import com.quiz.analytics.HealthDtos.Hour;
import com.quiz.analytics.HealthDtos.Metric;
import com.quiz.analytics.HealthDtos.Overview;
import com.quiz.analytics.HealthDtos.Route;
import com.quiz.analytics.HealthDtos.Screen;
import com.quiz.analytics.HealthDtos.Share;
import com.quiz.analytics.HealthDtos.Speed;
import com.quiz.analytics.HealthDtos.Vital;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * B42: the System health dashboard's numbers. Every group carries the distinct accounts behind it so that a group
 * of fewer than 5 is hidden ({@link Count}); no analytics ID leaves this class. Days and hours are UTC, taken from
 * epoch seconds so that they don't depend on the database session's time zone.
 */
@Component
class HealthQueries {

    static final String DAY = "FLOOR(UNIX_TIMESTAMP(e.at) / 86400)";
    static final List<String[]> STUDENT_FUNNEL = List.of(new String[] {"student.linked", null},
            new String[] {"student.passkey_added", null}, new String[] {"student.checkin_ok", null},
            new String[] {"quiz.lap_loaded", "lap1"}, new String[] {"quiz.results_seen", null});
    static final List<String[]> LECTURER_FUNNEL = List.of(new String[] {"lecturer.lecture_opened", null},
            new String[] {"lecturer.lap_unlocked", null}, new String[] {"lecturer.run_ended", null},
            new String[] {"lecturer.answers_released", null});
    static final List<String> DIFFICULTIES = List.of("student.checkin_refused", "api.error", "screen.error");
    static final List<String> VITALS = List.of("vitals.lcp", "vitals.inp", "vitals.cls");
    static final List<String> DEVICES = List.of("phone", "tablet", "desktop");

    private final JdbcTemplate jdbc;
    private final VisitQueries visits;

    HealthQueries(JdbcTemplate jdbc, VisitQueries visits) {
        this.jdbc = jdbc;
        this.visits = visits;
    }

    // ---- overview -------------------------------------------------------------------------------------------

    Overview overview(Instant now) {
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        Instant start = today.atStartOfDay(ZoneOffset.UTC).toInstant();
        List<LocalDate> usualDays = List.of(today.minusDays(7), today.minusDays(14), today.minusDays(21),
                today.minusDays(28));
        List<Metric> metrics = new ArrayList<>();

        long[] active = eventCount(start, now, null);
        metrics.add(metric("activeAccounts", active[1], active[1], median(dailyTotals("_active", usualDays,
                true))));
        long[] visited = visits.started(start, now);
        metrics.add(metric("visits", visited[0], visited[1], median(visits.totals(usualDays))));
        long[] checkIns = eventCount(start, now, List.of("student.checkin_ok"));
        metrics.add(metric("checkIns", checkIns[0], checkIns[1],
                median(dailyTotals("student.checkin_ok", usualDays, false))));
        long[] refusals = eventCount(start, now, List.of("student.checkin_refused"));
        metrics.add(metric("refusals", refusals[0], refusals[1],
                median(dailyTotals("student.checkin_refused", usualDays, false))));
        long[] errors = eventCount(start, now, List.of("api.error", "screen.error"));
        metrics.add(metric("errors", errors[0], errors[1], median(sumOf(dailyTotals("api.error", usualDays, false),
                dailyTotals("screen.error", usualDays, false)))));

        Integer p95 = apiP95(start, now);
        List<Double> usualP95 = new ArrayList<>();
        for (LocalDate d : usualDays) {
            Instant s = d.atStartOfDay(ZoneOffset.UTC).toInstant();
            Integer v = apiP95(s, s.plus(Duration.ofDays(1)));
            if (v != null) {
                usualP95.add(v.doubleValue());
            }
        }
        metrics.add(new Metric("apiP95Ms", p95 == null ? null : p95.doubleValue(), median(usualP95),
                p95 != null && p95 > 500, false));

        Double uptime = uptime(start, now);
        List<Double> usualUptime = new ArrayList<>();
        for (LocalDate d : usualDays) {
            Instant s = d.atStartOfDay(ZoneOffset.UTC).toInstant();
            Double v = uptime(s, s.plus(Duration.ofDays(1)));
            if (v != null) {
                usualUptime.add(v);
            }
        }
        metrics.add(new Metric("uptimePercent", uptime, median(usualUptime), uptime != null && uptime < 99.0,
                false));

        Integer open = jdbc.queryForObject("SELECT COUNT(*) FROM health_alerts WHERE cleared_at IS NULL",
                Integer.class);
        return new Overview(today.toString(), metrics, open == null ? 0 : open);
    }

    /**
     * Today's value against the usual: out of line at 3× the usual or more (and at least 10), judged on the exact
     * numbers. Both are shown rounded to the nearest 5 (B54).
     */
    private static Metric metric(String key, long value, long accounts, Double usual) {
        if (accounts > 0 && accounts < HealthDtos.MIN_ACCOUNTS) {
            return new Metric(key, null, HealthDtos.rounded(usual), false, true);
        }
        boolean high = value >= 10 && usual != null && value >= 3 * usual;
        return new Metric(key, (double) HealthDtos.rounded(value), HealthDtos.rounded(usual), high, false);
    }

    /** {events, distinct accounts} between the two instants, for these names (null = every name). */
    private long[] eventCount(Instant from, Instant to, List<String> names) {
        List<Object> args = new ArrayList<>(List.of(Timestamp.from(from), Timestamp.from(to)));
        String sql = "SELECT COUNT(*), COUNT(DISTINCT analytics_id) FROM analytics_events e WHERE e.at >= ? "
                + "AND e.at < ?";
        if (names != null) {
            sql += " AND e.name IN (" + marks(names.size()) + ")";
            args.addAll(names);
        }
        return jdbc.queryForObject(sql, (rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}, args.toArray());
    }

    /**
     * The daily totals of one name (every device class) on each day that has them, as {total, accounts}. The
     * accounts are those of the largest group behind the total (B54): the groups may share accounts, so adding
     * them up could make a small day look big.
     */
    private Map<LocalDate, long[]> dailyTotals(String name, List<LocalDate> days, boolean accounts) {
        Map<LocalDate, long[]> out = new HashMap<>();
        for (LocalDate d : days) {
            long[] v = jdbc.queryForObject("SELECT COALESCE(SUM(" + (accounts ? "accounts" : "events") + "), 0), "
                    + "COALESCE(MAX(accounts), 0) FROM analytics_daily WHERE day = ? AND name = ? "
                    + "AND device_class = 'all'", (rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}, d, name);
            Long has = jdbc.queryForObject("SELECT COUNT(*) FROM analytics_daily WHERE day = ?", Long.class, d);
            if (has != null && has > 0) {   // a day with totals but none of this name counts as 0
                out.put(d, v);
            }
        }
        return out;
    }

    private static Map<LocalDate, long[]> sumOf(Map<LocalDate, long[]> a, Map<LocalDate, long[]> b) {
        Map<LocalDate, long[]> out = new HashMap<>(a);
        b.forEach((k, v) -> out.merge(k, v, (x, y) -> new long[] {x[0] + y[0], Math.max(x[1], y[1])}));
        return out;
    }

    /** B54: the median of the days' totals, leaving out a day with 1–4 accounts behind it. */
    private static Double median(Map<LocalDate, long[]> values) {
        return median(values.values().stream().filter(v -> !fewerThan5(v[1])).map(v -> (double) v[0]).toList());
    }

    /** 1–4 accounts: too few to show anything about. */
    static boolean fewerThan5(long accounts) {
        return accounts > 0 && accounts < HealthDtos.MIN_ACCOUNTS;
    }

    static Double median(List<Double> values) {
        if (values.isEmpty()) {
            return null;
        }
        List<Double> sorted = values.stream().sorted().toList();
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2;
    }

    /** p95 API time (bucket upper bound) between two instants, or null with no requests. */
    Integer apiP95(Instant from, Instant to) {
        return jdbc.query("SELECT SUM(requests), SUM(le_50), SUM(le_100), SUM(le_250), SUM(le_500), SUM(le_1000), "
                + "SUM(le_2500), SUM(over_2500), MAX(max_ms) FROM api_timings WHERE minute >= ? AND minute < ?",
                rs -> {
                    rs.next();
                    long total = rs.getLong(1);
                    if (total == 0) {
                        return null;
                    }
                    long[] buckets = new long[7];
                    for (int i = 0; i < 7; i++) {
                        buckets[i] = rs.getLong(2 + i);
                    }
                    return percentile(buckets, total, rs.getInt(9), 0.95);
                }, Timestamp.from(from), Timestamp.from(to));
    }

    /** The bucket upper bound holding quantile {@code q}; above the last bound, the largest time seen. */
    static int percentile(long[] buckets, long total, int max, double q) {
        long need = (long) Math.ceil(q * total);
        long seen = 0;
        for (int i = 0; i < ApiTimings.BOUNDS.length; i++) {
            seen += buckets[i];
            if (seen >= need) {
                return ApiTimings.BOUNDS[i];
            }
        }
        return max;
    }

    /** Share of 5-minute health checks that passed, out of those due in the period (null before the first). */
    Double uptime(Instant from, Instant to) {
        long due = Duration.between(from, to).toMinutes() / 5;
        if (due < 1) {
            return null;
        }
        Long ok = jdbc.queryForObject("SELECT COUNT(*) FROM health_checks WHERE checked_at >= ? AND checked_at < ? "
                + "AND ok", Long.class, Timestamp.from(from), Timestamp.from(to));
        Long any = jdbc.queryForObject("SELECT COUNT(*) FROM health_checks WHERE checked_at >= ? AND checked_at < ?",
                Long.class, Timestamp.from(from), Timestamp.from(to));
        if (any == null || any == 0) {
            return null;   // no checks at all: not measured (e.g. before B42 was installed)
        }
        return Math.min(100.0, Math.round(1000.0 * (ok == null ? 0 : ok) / due) / 10.0);
    }

    // ---- funnels ----------------------------------------------------------------------------------------------

    Funnels funnels(HealthFilter f) {
        return new Funnels(f.from().toString(), f.to().toString(),
                List.of(funnel("student", STUDENT_FUNNEL, f), funnel("lecturer", LECTURER_FUNNEL, f)));
    }

    private Funnel funnel(String name, List<String[]> steps, HealthFilter f) {
        List<FunnelStep> out = new ArrayList<>();
        Count previous = null;
        for (String[] step : steps) {
            List<Object> args = new ArrayList<>();
            String where = f.where(args);
            String sql = "SELECT COUNT(DISTINCT e.analytics_id) FROM analytics_events e WHERE " + where
                    + " AND e.name = ?";
            args.add(step[0]);
            if (step[1] != null) {
                sql += " AND e.code = ?";
                args.add(step[1]);
            }
            Long accounts = jdbc.queryForObject(sql, Long.class, args.toArray());
            long a = accounts == null ? 0 : accounts;
            Count count = Count.of(a, a);
            Double drop = null;
            if (previous != null && previous.value() != null && count.value() != null && previous.value() > 0) {
                drop = Math.max(0.0, Math.round(1000.0 * (previous.value() - count.value()) / previous.value())
                        / 10.0);
            }
            out.add(new FunnelStep(step[0], count, drop));
            previous = count;
        }
        return new Funnel(name, out);
    }

    // ---- difficulties -----------------------------------------------------------------------------------------

    Difficulties difficulties(HealthFilter f) {
        List<Object> args = new ArrayList<>();
        String where = f.where(args);
        args.addAll(DIFFICULTIES);
        List<Object[]> top = jdbc.query("SELECT e.name, e.code, COUNT(*), COUNT(DISTINCT e.analytics_id) "
                + "FROM analytics_events e WHERE " + where + " AND e.name IN (" + marks(DIFFICULTIES.size()) + ") "
                + "AND e.code IS NOT NULL GROUP BY e.name, e.code ORDER BY COUNT(*) DESC, e.code LIMIT 20",
                (rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4)},
                args.toArray());
        List<Difficulty> items = new ArrayList<>();
        for (Object[] row : top) {
            String name = (String) row[0];
            String code = (String) row[1];
            List<Object> a = new ArrayList<>();
            String w = f.where(a);
            a.add(name);
            a.add(code);
            List<String> screens = jdbc.queryForList("SELECT e.screen FROM analytics_events e WHERE " + w
                    + " AND e.name = ? AND e.code = ? AND e.screen IS NOT NULL GROUP BY e.screen "
                    + "ORDER BY COUNT(*) DESC, e.screen LIMIT 1", String.class, a.toArray());
            Map<Long, long[]> perDay = new HashMap<>();
            jdbc.query("SELECT " + DAY + ", COUNT(*), COUNT(DISTINCT e.analytics_id) FROM analytics_events e WHERE "
                    + w + " AND e.name = ? AND e.code = ? GROUP BY 1", rs -> {
                        perDay.put(rs.getLong(1), new long[] {rs.getLong(2), rs.getLong(3)});
                    }, a.toArray());
            List<Day> trend = new ArrayList<>();
            for (LocalDate d = f.from(); !d.isAfter(f.to()); d = d.plusDays(1)) {
                long[] v = perDay.getOrDefault(d.toEpochDay(), new long[] {0, 0});
                trend.add(new Day(d.toString(), Count.of(v[0], v[1])));
            }
            long accounts = (Long) row[3];
            items.add(new Difficulty(name, code, screens.isEmpty() ? null : screens.get(0),
                    Count.of((Long) row[2], accounts), Count.of(accounts, accounts), trend));
        }
        return new Difficulties(f.from().toString(), f.to().toString(), items);
    }

    // ---- speed ------------------------------------------------------------------------------------------------

    Speed speed(HealthFilter f) {
        List<Vital> vitals = new ArrayList<>();
        Map<String, long[]> counts = new HashMap<>();
        List<Object> args = new ArrayList<>();
        String where = f.where(args);
        args.addAll(VITALS);
        String names = " AND e.name IN (" + marks(VITALS.size()) + ") AND e.duration_ms IS NOT NULL";
        jdbc.query("SELECT e.name, e.device_class, COUNT(*), COUNT(DISTINCT e.analytics_id) FROM analytics_events e "
                + "WHERE " + where + names + " GROUP BY e.name, e.device_class", rs -> {
                    counts.put(rs.getString(1) + "|" + rs.getString(2), new long[] {rs.getLong(3), rs.getLong(4)});
                }, args.toArray());
        Map<String, int[]> pct = percentiles("CONCAT(e.name, '|', e.device_class)", where + names, args);
        for (String name : VITALS) {
            for (String device : DEVICES) {
                long[] c = counts.get(name + "|" + device);
                if (c == null) {
                    continue;
                }
                Count samples = Count.of(c[0], c[1]);
                int[] p = pct.get(name + "|" + device);
                boolean shown = !samples.fewerThan5() && p != null;
                vitals.add(new Vital(name, device, samples, shown ? p[0] : null, shown ? p[1] : null));
            }
        }

        Timestamp from = Timestamp.from(f.from().atStartOfDay(ZoneOffset.UTC).toInstant());
        Timestamp to = Timestamp.from(f.to().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant());
        List<Route> routes = jdbc.query("SELECT method, route, SUM(requests), SUM(le_50), SUM(le_100), SUM(le_250), "
                + "SUM(le_500), SUM(le_1000), SUM(le_2500), SUM(over_2500), MAX(max_ms) FROM api_timings "
                + "WHERE minute >= ? AND minute < ? GROUP BY method, route ORDER BY SUM(requests) DESC, route "
                + "LIMIT 100", (rs, n) -> {
                    long total = rs.getLong(3);
                    long[] b = new long[7];
                    for (int i = 0; i < 7; i++) {
                        b[i] = rs.getLong(4 + i);
                    }
                    int max = rs.getInt(11);
                    return new Route(rs.getString(1), rs.getString(2), total, percentile(b, total, max, 0.5),
                            percentile(b, total, max, 0.95), max);
                }, from, to);

        List<Object> sArgs = new ArrayList<>();
        String sWhere = f.where(sArgs) + " AND e.name = 'vitals.lcp' AND e.duration_ms IS NOT NULL "
                + "AND e.screen IS NOT NULL";
        Map<String, long[]> perScreen = new HashMap<>();
        jdbc.query("SELECT e.screen, COUNT(*), COUNT(DISTINCT e.analytics_id) FROM analytics_events e WHERE "
                + sWhere + " GROUP BY e.screen", rs -> {
                    perScreen.put(rs.getString(1), new long[] {rs.getLong(2), rs.getLong(3)});
                }, sArgs.toArray());
        Map<String, int[]> screenPct = percentiles("e.screen", sWhere, sArgs);
        List<Screen> slowest = perScreen.entrySet().stream()
                .filter(e -> e.getValue()[1] >= HealthDtos.MIN_ACCOUNTS && screenPct.containsKey(e.getKey()))
                .map(e -> new Screen(e.getKey(), Count.of(e.getValue()[0], e.getValue()[1]),
                        screenPct.get(e.getKey())[1]))
                .sorted(Comparator.comparing(Screen::lcpP95).reversed().thenComparing(Screen::screen))
                .limit(10).toList();
        return new Speed(f.from().toString(), f.to().toString(), vitals, routes, slowest);
    }

    /** p50 and p95 of duration_ms per group. */
    private Map<String, int[]> percentiles(String group, String where, List<Object> args) {
        Map<String, int[]> out = new HashMap<>();
        jdbc.query("SELECT DISTINCT " + group + " AS g, "
                + "PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY e.duration_ms) OVER (PARTITION BY " + group + "), "
                + "PERCENTILE_CONT(0.95) WITHIN GROUP (ORDER BY e.duration_ms) OVER (PARTITION BY " + group + ") "
                + "FROM analytics_events e WHERE " + where, rs -> {
                    out.put(rs.getString(1), new int[] {(int) Math.round(rs.getDouble(2)),
                            (int) Math.round(rs.getDouble(3))});
                }, args.toArray());
        return out;
    }

    // ---- devices ----------------------------------------------------------------------------------------------

    Devices devices(HealthFilter f) {
        List<Share> os = shares("e.os", f);
        List<Share> browsers = shares("e.browser", f);
        List<Share> installed = shares("IF(e.installed, 'installed', 'browser')", f);
        Long subscribed = jdbc.queryForObject("SELECT COUNT(DISTINCT owner_role, owner_id) FROM push_subscriptions",
                Long.class);
        long s = subscribed == null ? 0 : subscribed;
        List<Object> args = new ArrayList<>();
        String where = f.where(args);
        Long active = jdbc.queryForObject("SELECT COUNT(DISTINCT e.analytics_id) FROM analytics_events e WHERE "
                + where, Long.class, args.toArray());
        long a = active == null ? 0 : active;
        List<Hour> hourly = jdbc.query("SELECT MOD(" + DAY + " + 3, 7) + 1 AS wd, "
                + "FLOOR(MOD(UNIX_TIMESTAMP(e.at), 86400) / 3600) AS h, COUNT(*), COUNT(DISTINCT e.analytics_id) "
                + "FROM analytics_events e WHERE " + where + " AND e.name NOT IN ('screen.view', 'ui.click') "
                + "GROUP BY wd, h ORDER BY wd, h",
                (rs, n) -> new Hour(rs.getInt(1), rs.getInt(2), Count.of(rs.getLong(3), rs.getLong(4))),
                args.toArray());
        return new Devices(f.from().toString(), f.to().toString(), os, browsers, installed, Count.of(s, s),
                Count.of(a, a), hourly);
    }

    private List<Share> shares(String column, HealthFilter f) {
        List<Object> args = new ArrayList<>();
        String where = f.where(args);
        return jdbc.query("SELECT " + column + " AS k, COUNT(DISTINCT e.analytics_id) AS a FROM analytics_events e "
                + "WHERE " + where + " GROUP BY k ORDER BY a DESC, k",
                (rs, n) -> new Share(rs.getString(1), Count.of(rs.getLong(2), rs.getLong(2))), args.toArray());
    }

    // ---- alerts -----------------------------------------------------------------------------------------------

    List<Alert> alerts(Instant now) {
        return jdbc.query("SELECT id, rule, alert_key, message, first_at, last_at, cleared_at FROM health_alerts "
                + "WHERE last_at >= ? ORDER BY cleared_at IS NOT NULL, last_at DESC, id DESC LIMIT 200",
                (rs, n) -> new Alert(String.valueOf(rs.getLong(1)), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getTimestamp(5).toInstant().toString(),
                        rs.getTimestamp(6).toInstant().toString(), rs.getTimestamp(7) == null),
                Timestamp.from(now.minus(Duration.ofDays(7))));
    }

    static String marks(int n) {
        return String.join(", ", java.util.Collections.nCopies(n, "?"));
    }
}
