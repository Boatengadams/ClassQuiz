package com.quiz.reporting;

import com.quiz.common.AuditService;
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
 * office. Runs daily at 02:30 UTC; each purge that clears rows is audited.
 */
@Component
class RetentionPurge {

    static final int DEFAULT_DAYS = 400;
    private static final Logger log = LoggerFactory.getLogger(RetentionPurge.class);

    private final ReportRepository repo;
    private final AuditService audit;
    private final Clock clock;
    private final int days;

    RetentionPurge(ReportRepository repo, AuditService audit, Clock clock,
                   @Value("${app.retention.days:" + DEFAULT_DAYS + "}") int days) {
        if (days < 1) {
            throw new IllegalStateException("app.retention.days must be at least 1");
        }
        this.repo = repo;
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
        return cleared;
    }

    int days() {
        return days;
    }
}
