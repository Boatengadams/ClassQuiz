package com.quiz.reporting;

import com.quiz.analytics.AnalyticsAccounts;
import com.quiz.analytics.DailyTotals;
import com.quiz.common.AuditService;
import com.quiz.push.PushService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * Data protection (Act 843): once a check-in is older than {@code app.retention.days} (default 400, about an
 * academic year and a margin for late allowance queries; env {@code APP_RETENTION_DAYS}), its location is cleared:
 * the rounded point, the accuracy and the inside/outside result. The attendance mark stays for the allowance
 * office. Push subscriptions with no successful send (or, never sent to, created) in the same period are deleted
 * (B40). Raw usage events and API timings older than 90 days are deleted (B41), and daily usage totals older than
 * 400 days (B42). Runs daily at 02:30 UTC; each purge
 * that clears rows is audited.
 */
@Component
class RetentionPurge {

    static final int DEFAULT_DAYS = 400;
    /** B41: raw usage events. */
    static final int ANALYTICS_DAYS = 90;
    private static final Logger log = LoggerFactory.getLogger(RetentionPurge.class);

    private final ReportRepository repo;
    private final PushService push;
    private final AnalyticsAccounts analytics;
    private final DailyTotals totals;
    private final AuditService audit;
    private final Clock clock;
    private final int days;

    RetentionPurge(ReportRepository repo, PushService push, AnalyticsAccounts analytics, DailyTotals totals,
                   AuditService audit, Clock clock,
                   @Value("${app.retention.days:" + DEFAULT_DAYS + "}") int days) {
        if (days < 1) {
            throw new IllegalStateException("app.retention.days must be at least 1");
        }
        this.repo = repo;
        this.push = push;
        this.analytics = analytics;
        this.totals = totals;
        this.audit = audit;
        this.clock = clock;
        this.days = days;
    }

    @Scheduled(cron = "0 30 2 * * *", zone = "UTC")
    void scheduled() {
        purge();
    }

    /** Clears locations older than the retention period; returns the check-ins cleared. */
    int purge() {
        Instant before = clock.instant().minus(Duration.ofDays(days));
        int cleared = repo.purgeLocations(before);
        if (cleared > 0) {
            audit.record(AuditService.Actor.SYSTEM, "retention.purge", "attendance", null,
                    Map.of("cleared", cleared, "before", before.toString(), "days", days));
            log.info("Retention purge cleared the location of {} check-ins older than {} days", cleared, days);
        }
        int subscriptions = push.purgeUnusedBefore(before);
        if (subscriptions > 0) {
            audit.record(AuditService.Actor.SYSTEM, "retention.purge_push", "push_subscriptions", null,
                    Map.of("deleted", subscriptions, "before", before.toString(), "days", days));
            log.info("Retention purge deleted {} push subscriptions unused for {} days", subscriptions, days);
        }
        // B41: raw usage events and API timings are kept 90 days, whatever the attendance retention
        Instant eventsBefore = clock.instant().minus(Duration.ofDays(ANALYTICS_DAYS));
        int events = analytics.purgeBefore(eventsBefore);
        if (events > 0) {
            audit.record(AuditService.Actor.SYSTEM, "retention.purge_analytics", "analytics_events", null,
                    Map.of("deleted", events, "before", eventsBefore.toString(), "days", ANALYTICS_DAYS));
        }
        // B42: daily usage totals are kept 400 days; health checks and closed alerts 90 days
        int health = totals.purge(clock.instant());
        if (health > 0) {
            audit.record(AuditService.Actor.SYSTEM, "retention.purge_health", "analytics_daily", null,
                    Map.of("deleted", health, "totalsDays", DailyTotals.TOTALS_DAYS));
        }
        return cleared;
    }

    int days() {
        return days;
    }
}
