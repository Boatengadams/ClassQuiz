package com.quiz.analytics;

import com.quiz.analytics.AnalyticsDtos.Batch;
import com.quiz.analytics.AnalyticsDtos.Event;
import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.common.RateLimiter;
import com.quiz.common.RateLimiter.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** B41: stores a device's usage events against the account's analytics ID, unless sharing is off. */
@Service
public class AnalyticsService {

    static final Limit BATCHES = new Limit("analytics", 30, Duration.ofMinutes(1));
    /** Device clocks drift: events claiming a time further off than this are dropped. */
    static final Duration PAST = Duration.ofDays(2);
    static final Duration FUTURE = Duration.ofMinutes(10);

    /** Who sent it: STUDENT or LECTURER (lecturers, admins and TAs) and the account id. */
    public record Owner(String type, long id) {
    }

    private final AnalyticsAccounts accounts;
    private final JdbcTemplate jdbc;
    private final RateLimiter rateLimiter;
    private final AuditService audit;
    private final Clock clock;

    public AnalyticsService(AnalyticsAccounts accounts, JdbcTemplate jdbc, RateLimiter rateLimiter,
                            AuditService audit, Clock clock) {
        this.accounts = accounts;
        this.jdbc = jdbc;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.clock = clock;
    }

    /** Returns the events stored (0 when sharing is off or none were on the list). */
    public int accept(Owner owner, Batch batch) {
        rateLimiter.check(BATCHES, owner.type() + ":" + owner.id());
        requireActive(owner);
        if (!accounts.shareUsage(owner.type(), owner.id())) {
            return 0;
        }
        Instant now = clock.instant();
        List<Object[]> rows = new ArrayList<>();
        for (Event e : batch.events()) {
            Instant at = parse(e.at());
            if (!EventNames.ALLOWED.contains(e.name()) || at == null || at.isBefore(now.minus(PAST))
                    || at.isAfter(now.plus(FUTURE))) {
                continue;
            }
            boolean view = EventNames.VIEW.equals(e.name());
            boolean click = EventNames.CLICK.equals(e.name());
            if (view && (e.screen() == null || !EventNames.SCREENS.contains(e.screen()))
                    || click && (e.code() == null || !EventNames.CLICKS.contains(e.code()))) {
                continue;
            }
            boolean usage = view || click;   // B54: never tied to a course or lecture; a click has no screen
            rows.add(new Object[] {null, batch.sessionId(), e.name(), Timestamp.from(at), click ? null : e.screen(),
                    view ? null : e.code(), usage ? null : e.durationMs(), usage ? null : id(e.courseId()),
                    usage ? null : id(e.lectureSessionId()), batch.device().deviceClass(),
                    batch.device().os(), batch.device().osMajor(), batch.device().browser(),
                    batch.device().browserMajor(), batch.device().installed(), batch.appVersion()});
        }
        if (rows.isEmpty()) {
            return 0;
        }
        String analyticsId = accounts.idFor(owner.type(), owner.id());
        rows.forEach(r -> r[0] = analyticsId);
        jdbc.batchUpdate("INSERT INTO analytics_events (analytics_id, session_id, name, at, screen, code, duration_ms, "
                + "course_id, lecture_session_id, device_class, os, os_major, browser, browser_major, installed, "
                + "app_version) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", rows);
        return rows.size();
    }

    /** The caller's own switch. Audited. */
    public void setShareUsage(Owner owner, boolean share) {
        requireActive(owner);
        accounts.setShareUsage(owner.type(), owner.id(), share);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("shareUsage", share);
        audit.record(new Actor(owner.type(), String.valueOf(owner.id())), "analytics.settings",
                owner.type().toLowerCase(java.util.Locale.ROOT) + ":" + owner.id(), null, details);
    }

    /**
     * An access token outlives an unlink or a TA's removal by up to 15 minutes: without this check it could make a
     * new analytics ID and events after they were deleted. Only a linked student or an active staff account writes.
     */
    void requireActive(Owner owner) {
        String sql = "STUDENT".equals(owner.type())
                ? "SELECT EXISTS (SELECT 1 FROM students WHERE id = ? AND google_sub IS NOT NULL)"
                : "SELECT EXISTS (SELECT 1 FROM lecturers WHERE id = ? AND disabled_at IS NULL)";
        if (!Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, owner.id()))) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
    }

    private static Instant parse(String at) {
        try {
            return Instant.parse(at);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static Long id(String raw) {
        return raw == null ? null : Long.valueOf(raw);
    }
}
