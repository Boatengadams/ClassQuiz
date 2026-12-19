package com.quiz.analytics;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

/**
 * B42: daily totals of the usage events, written each night for the day before (and any of the last 7 days still
 * missing, e.g. after downtime). Kept 400 days, long after the raw events (90 days) are gone. Counts only.
 */
@Component
public class DailyTotals {

    public static final int TOTALS_DAYS = 400;
    private static final Logger log = LoggerFactory.getLogger(DailyTotals.class);

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final VisitQueries visits;

    DailyTotals(JdbcTemplate jdbc, Clock clock, VisitQueries visits) {
        this.visits = visits;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Scheduled(cron = "0 10 2 * * *", zone = "UTC")
    void nightly() {
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        try {
            write(today.minusDays(1));
            for (int back = 2; back <= 7; back++) {
                LocalDate day = today.minusDays(back);
                Long has = jdbc.queryForObject("SELECT COUNT(*) FROM analytics_daily WHERE day = ?", Long.class, day);
                if (has == null || has == 0) {
                    write(day);
                }
            }
        } catch (RuntimeException e) {
            log.warn("Could not write daily usage totals: {}", e.getMessage());
        }
    }

    /** (Re)writes one day's totals from the raw events. */
    @Transactional
    public void write(LocalDate day) {
        Timestamp from = Timestamp.from(day.atStartOfDay(ZoneOffset.UTC).toInstant());
        Timestamp to = Timestamp.from(day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant());
        jdbc.update("DELETE FROM analytics_daily WHERE day = ?", day);
        String select = "FROM analytics_events WHERE at >= ? AND at < ?";
        jdbc.update("INSERT INTO analytics_daily (day, name, code, device_class, events, accounts) "
                + "SELECT ?, name, COALESCE(code, ''), device_class, COUNT(*), COUNT(DISTINCT analytics_id) " + select
                + " GROUP BY name, COALESCE(code, ''), device_class", day, from, to);
        jdbc.update("INSERT INTO analytics_daily (day, name, code, device_class, events, accounts) "
                + "SELECT ?, name, COALESCE(code, ''), 'all', COUNT(*), COUNT(DISTINCT analytics_id) " + select
                + " GROUP BY name, COALESCE(code, '')", day, from, to);
        jdbc.update("INSERT INTO analytics_daily (day, name, code, device_class, events, accounts) "
                + "SELECT ?, '_active', '', 'all', COUNT(*), COUNT(DISTINCT analytics_id) " + select
                + " HAVING COUNT(*) > 0", day, from, to);
        // B54: visits started that day, also when there were none. Not before the first recorded view: those days
        // would make the usual 0. Not on a day without any event either: it has no totals at all, as before
        Boolean recorded = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM analytics_events "
                + "WHERE name = 'screen.view' AND at < ?)", Boolean.class, to);
        if (!Boolean.TRUE.equals(recorded)) {
            return;
        }
        long[] v = visits.started(from.toInstant(), to.toInstant());
        jdbc.update("INSERT INTO analytics_daily (day, name, code, device_class, events, accounts) "
                + "SELECT ?, '_visits', '', 'all', ?, ? FROM analytics_daily WHERE day = ? AND name = '_active'",
                day, v[0], v[1], day);
    }

    /** Totals older than 400 days, and health checks and closed alerts older than 90 days. Rows deleted. */
    public int purge(Instant now) {
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        int totals = jdbc.update("DELETE FROM analytics_daily WHERE day < ?", today.minusDays(TOTALS_DAYS));
        Timestamp before = Timestamp.from(now.minusSeconds(86_400L * HealthFilter.MAX_DAYS_BACK));
        int checks = jdbc.update("DELETE FROM health_checks WHERE checked_at < ?", before);
        int alerts = jdbc.update("DELETE FROM health_alerts WHERE cleared_at < ?", before);
        return totals + checks + alerts;
    }
}
