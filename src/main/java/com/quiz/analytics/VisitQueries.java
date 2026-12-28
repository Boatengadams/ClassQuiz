package com.quiz.analytics;

import com.quiz.analytics.HealthDtos.Click;
import com.quiz.analytics.HealthDtos.Count;
import com.quiz.analytics.HealthDtos.Day;
import com.quiz.analytics.HealthDtos.NextScreen;
import com.quiz.analytics.HealthDtos.VisitScreen;
import com.quiz.analytics.HealthDtos.Visits;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.ArgumentPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * B54: visits, navigation and clicks. A visit is a run of one account's screen views with no gap of 30 minutes or
 * more, worked out here from the times, so a reload or a second device isn't a new visit. The views are read once, in
 * order, and added up in memory. No analytics ID leaves this class, and groups of 1–4 accounts are hidden
 * ({@link Count}).
 */
@Component
class VisitQueries {

    static final Duration GAP = Duration.ofMinutes(30);
    static final int TOP = 20;
    /** B54 (owner, 28 Dec 2026): the same filters give the same answer for this long. */
    static final Duration REUSE = Duration.ofMinutes(5);
    private static final int FETCH = 1_000;

    private final JdbcTemplate jdbc;

    /** What a Visits answer depends on. {@code now} is left out: it only changes which visits may still go on. */
    private record Key(LocalDate from, LocalDate to, String device, Boolean installed) {
    }

    private final Cache<Key, Visits> answers;

    /**
     * B54: a 90-day scan reads every screen view of the range, so only one runs at a time and the others wait for
     * it. A {@link ReentrantLock}, not {@code synchronized}: on Java 21 a monitor also holds the virtual thread's
     * carrier while it waits.
     */
    private final ReentrantLock scanning = new ReentrantLock(true);

    @Autowired
    VisitQueries(JdbcTemplate jdbc) {
        this(jdbc, Ticker.systemTicker());
    }

    /** {@code ticker} only for tests, to move the 5 minutes on. */
    VisitQueries(JdbcTemplate jdbc, Ticker ticker) {
        this.jdbc = jdbc;
        this.answers = Caffeine.newBuilder().expireAfterWrite(REUSE).maximumSize(200).ticker(ticker).build();
    }

    private record View(String account, String screen, long at) {
    }

    /** Something counted, with the distinct accounts behind it. Views come one account after the other. */
    private static final class Tally {
        private long count;
        private long accounts;
        private String last;

        void add(String account) {
            count++;
            if (!account.equals(last)) {
                accounts++;
                last = account;
            }
        }

        Count shown() {
            return Count.of(count, accounts);
        }

        Count people() {
            return Count.of(accounts, accounts);
        }
    }

    private static final class ScreenTally {
        private final Tally views = new Tally();
        private final Tally ended = new Tally();
        private final Tally timed = new Tally();
        private long[] times = new long[16];

        void time(String account, long ms) {
            if (timed.count == times.length) {
                times = Arrays.copyOf(times, times.length * 2);
            }
            times[(int) timed.count] = ms;
            timed.add(account);
        }

        Integer medianMs() {
            if (timed.accounts < HealthDtos.MIN_ACCOUNTS) {
                return null;
            }
            int n = (int) timed.count;
            long[] sorted = Arrays.copyOf(times, n);
            Arrays.sort(sorted);
            return (int) (n % 2 == 1 ? sorted[n / 2] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2);
        }
    }

    private record Pair(String from, String to) {
    }

    /** Everything the screen views from {@code from} to {@code to} say. */
    private static final class Summary {
        private final long from;
        private final long to;
        private final long now;
        private final Tally all = new Tally();
        private final Tally started = new Tally();
        /** Views of the visits that started in the range: one that began before it belongs to an earlier day. */
        private final Tally ownViews = new Tally();
        private boolean own;
        private final Map<Long, Tally> days = new HashMap<>();
        private final Map<String, ScreenTally> screens = new HashMap<>();
        private final Map<Pair, Tally> next = new HashMap<>();

        Summary(Instant from, Instant to, Instant now) {
            this.from = from.toEpochMilli();
            this.to = to.toEpochMilli();
            this.now = now.toEpochMilli();
        }

        /** {@code before} and {@code after} are the same account's views around this one, or null. */
        void add(View before, View view, View after) {
            boolean starts = before == null || view.at - before.at >= GAP.toMillis();
            if (starts) {
                own = view.at >= from;
            }
            if (view.at < from || view.at >= to) {
                return;   // only read to see the gaps at the edges
            }
            all.add(view.account);
            if (own) {
                ownViews.add(view.account);
            }
            if (starts) {
                started.add(view.account);
                days.computeIfAbsent(Math.floorDiv(view.at, 86_400_000L), d -> new Tally()).add(view.account);
            }
            ScreenTally screen = screens.computeIfAbsent(view.screen, s -> new ScreenTally());
            screen.views.add(view.account);
            if (after != null && after.at - view.at < GAP.toMillis()) {
                screen.time(view.account, after.at - view.at);
                if (!after.screen.equals(view.screen)) {   // the same screen again is a reload
                    next.computeIfAbsent(new Pair(view.screen, after.screen), p -> new Tally()).add(view.account);
                }
            } else if (own && now - view.at >= GAP.toMillis()) {   // else the visit may still be going on
                screen.ended.add(view.account);
            }
        }
    }

    /** One screen-view scan at a time (B54); a caller waits for the one running. */
    private Summary summary(Instant from, Instant to, String device, Boolean installed, Instant now) {
        scanning.lock();
        try {
            return scan(from, to, device, installed, now);
        } finally {
            scanning.unlock();
        }
    }

    private Summary scan(Instant from, Instant to, String device, Boolean installed, Instant now) {
        String sql = "SELECT e.analytics_id, e.screen, e.at FROM analytics_events e WHERE e.name = 'screen.view' "
                + "AND e.at >= ? AND e.at < ?";
        List<Object> args = new ArrayList<>(List.of(Timestamp.from(from.minus(GAP)), Timestamp.from(to.plus(GAP))));
        if (device != null) {
            sql += " AND e.device_class = ?";
            args.add(device);
        }
        if (installed != null) {
            sql += " AND e.installed = ?";
            args.add(installed);
        }
        Summary out = new Summary(from, to, now);
        View[] last = new View[2];   // the two views before the row being read
        String ordered = sql + " ORDER BY e.analytics_id, e.at, e.id";
        jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement(ordered);
            ps.setFetchSize(FETCH);   // without it the driver keeps every row in memory first
            new ArgumentPreparedStatementSetter(args.toArray()).setValues(ps);
            return ps;
        }, rs -> {
            View row = new View(rs.getString(1), rs.getString(2), rs.getTimestamp(3).getTime());
            step(out, last, row);
        });
        step(out, last, null);
        return out;
    }

    private static void step(Summary out, View[] last, View row) {
        View view = last[1];
        if (view != null) {
            View before = last[0] != null && last[0].account.equals(view.account) ? last[0] : null;
            View after = row != null && row.account.equals(view.account) ? row : null;
            out.add(before, view, after);
        }
        last[0] = view;
        last[1] = row;
    }

    /** {visits started, accounts that started one} between two instants, on every device. */
    long[] started(Instant from, Instant to) {
        Summary s = summary(from, to, null, null, to);
        return new long[] {s.started.count, s.started.accounts};
    }

    /** The stored visits of each day that has them, leaving out a day with 1–4 accounts behind it (B54). */
    List<Double> totals(List<LocalDate> days) {
        List<Double> out = new ArrayList<>();
        for (LocalDate d : days) {
            jdbc.query("SELECT events, accounts FROM analytics_daily WHERE day = ? AND name = '_visits' "
                    + "AND device_class = 'all'", rs -> {
                        if (!HealthQueries.fewerThan5(rs.getLong(2))) {
                            out.add(rs.getDouble(1));
                        }
                    }, d);
        }
        return out;
    }

    /**
     * B54: the answer for these filters, reused for {@link #REUSE}. Requests that miss wait their turn for the
     * scan; one that finds the answer ready when its turn comes uses it instead of scanning again.
     */
    Visits visits(HealthFilter f, Instant now) {
        Key key = new Key(f.from(), f.to(), f.device(), f.installed());
        Visits ready = answers.getIfPresent(key);
        if (ready != null) {
            return ready;
        }
        scanning.lock();
        try {
            ready = answers.getIfPresent(key);
            if (ready == null) {
                ready = compute(f, now);
                answers.put(key, ready);
            }
            return ready;
        } finally {
            scanning.unlock();
        }
    }

    /** Drops every reused answer. Only for tests, which add views and ask again at once. */
    void forget() {
        answers.invalidateAll();
    }

    private Visits compute(HealthFilter f, Instant now) {
        Summary s = summary(f.from().atStartOfDay(ZoneOffset.UTC).toInstant(),
                f.to().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant(), f.device(), f.installed(), now);
        Count visits = s.started.shown();
        Count people = s.all.people();
        // B54: from the rounded counts, so the ratio can't give the exact ones back
        long ownViews = HealthDtos.rounded(s.ownViews.count);
        Double perVisit = visits.fewerThan5() || people.fewerThan5() || visits.value() == null || visits.value() == 0
                ? null : Math.round(10.0 * ownViews / visits.value()) / 10.0;

        List<Day> days = new ArrayList<>();
        for (LocalDate d = f.from(); !d.isAfter(f.to()); d = d.plusDays(1)) {
            Tally t = s.days.get(d.toEpochDay());
            days.add(new Day(d.toString(), t == null ? Count.of(0, 0) : t.shown()));
        }
        List<VisitScreen> screens = s.screens.entrySet().stream()
                .sorted(Comparator.comparingLong((Map.Entry<String, ScreenTally> e) -> -e.getValue().views.count)
                        .thenComparing(Map.Entry::getKey))
                .limit(TOP)
                .map(e -> new VisitScreen(e.getKey(), e.getValue().views.shown(), e.getValue().views.people(),
                        e.getValue().medianMs(), e.getValue().ended.shown()))
                .toList();
        List<NextScreen> next = s.next.entrySet().stream()
                .sorted(Comparator.comparingLong((Map.Entry<Pair, Tally> e) -> -e.getValue().count)
                        .thenComparing(e -> e.getKey().from()).thenComparing(e -> e.getKey().to()))
                .limit(TOP)
                .map(e -> new NextScreen(e.getKey().from(), e.getKey().to(), e.getValue().shown()))
                .toList();

        List<Object> args = new ArrayList<>();
        String where = f.where(args);
        List<Click> clicks = jdbc.query("SELECT e.code, COUNT(*), COUNT(DISTINCT e.analytics_id) "
                + "FROM analytics_events e WHERE " + where + " AND e.name = 'ui.click' GROUP BY e.code "
                + "ORDER BY COUNT(*) DESC, e.code",
                (rs, n) -> new Click(rs.getString(1), Count.of(rs.getLong(2), rs.getLong(3)),
                        Count.of(rs.getLong(3), rs.getLong(3))), args.toArray());
        return new Visits(f.from().toString(), f.to().toString(), visits, people, s.all.shown(), perVisit, days, screens, next,
                clicks);
    }
}
